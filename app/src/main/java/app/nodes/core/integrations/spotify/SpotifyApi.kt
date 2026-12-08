/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationVault
import app.nodes.core.model.Track
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Spotify playlists through the listener's own Spotify web session.
 *
 * The listener signs in on Spotify's own page inside the app (see
 * [app.nodes.ui.screens.settings.IntegrationLoginActivity]). The `sp_dc` session
 * cookie that page sets is kept in [IntegrationVault] and exchanged for the
 * short-lived token the web player mints for itself (see [SpotifyTokenHarvest]),
 * so no Spotify app registration or Client ID is needed. Library, playlist,
 * search and profile reads go through the web player's own Pathfinder GraphQL
 * API — `api.spotify.com/v1` answers a cookie-minted token with 429 since
 * Spotify's December 2025 restrictions, so those endpoints are never called.
 * This path is unofficial, outside the Spotify Web API terms, and can break at
 * any time. The app reads account and playlist metadata; the opt-in Canvas path
 * searches track metadata and streams only the matched cover video. No audio is
 * streamed, downloaded or re-encoded, and no value read from the vault is ever
 * logged.
 */
@Singleton
class SpotifyApi @Inject constructor(
    private val http: OkHttpClient,
    private val vault: IntegrationVault,
    private val harvest: SpotifyTokenHarvest,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cachedClientId: String? = null

    @Volatile
    private var cachedClientToken: String? = null

    @Volatile
    private var cachedClientTokenExpiry: Long = 0L

    private val clientTokenMutex = Mutex()

    private val deviceId = UUID.randomUUID().toString()

    /** True once a web session cookie is stored for this listener. */
    fun isConnected(): Boolean = vault.read(IntegrationService.SPOTIFY, "web_session") != null

    fun storedAccountName(): String? = vault.read(IntegrationService.SPOTIFY, "account")

    /** Stores the session cookie set by the in-app sign-in page. Call from the main thread. */
    fun captureWebSession(): Boolean {
        val value = sessionCookie() ?: return false
        if (vault.read(IntegrationService.SPOTIFY, "web_session") != value) clearTokenCache()
        return vault.save(IntegrationService.SPOTIFY, "web_session", value)
    }

    /** Deletes the stored session and the cookie itself. Call from the main thread. */
    fun disconnect(): Boolean {
        runCatching {
            CookieManager.getInstance().apply {
                setCookie(COOKIE_URL, "sp_dc=; Max-Age=0; Path=/; Domain=.spotify.com")
                flush()
            }
        }
        clearTokenCache()
        return vault.clearService(IntegrationService.SPOTIFY)
    }

    suspend fun accountName(): String? = runCatching {
        val profile = pathfinder(OPERATION_PROFILE, HASH_PROFILE, null, buildJsonObject {})
            .obj("data")?.obj("me")?.obj("profile")
            ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
        (profile.str("name") ?: profile.str("username") ?: "Spotify").also { name ->
            vault.save(IntegrationService.SPOTIFY, "account", name)
        }
    }.getOrNull()

    /**
     * Stores a hand-pasted `sp_dc` session value instead of one captured from
     * the sign-in page, for devices where that page will not paint. The caller
     * validates by minting a token with it before marking the account
     * connected.
     */
    fun storeSession(value: String): Boolean {
        val trimmed = value.trim()
        if (vault.read(IntegrationService.SPOTIFY, "web_session") != trimmed) clearTokenCache()
        return vault.save(IntegrationService.SPOTIFY, "web_session", trimmed)
    }

    /** Fully follows Pathfinder pagination; limits are clamped to service-supported values. */
    suspend fun playlists(): Result<List<SpotifyPlaylist>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
            val result = mutableListOf<SpotifyPlaylist>()
            var offset = 0
            while (true) {
                val page = pathfinder(OPERATION_LIBRARY, HASH_LIBRARY, HASH_LIBRARY_LEGACY, libraryVariables(offset))
                val library = page.obj("data")?.obj("me")?.obj("libraryV3")
                    ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
                val rawItems = library.arr("items").orEmpty()
                val skippedTypenames = linkedSetOf<String>()
                val beforePage = result.size
                rawItems.forEach { element ->
                    val wrapper = element.jsonObject.obj("item") ?: return@forEach
                    if (!wrapper.str("__typename").orEmpty().contains("Playlist", ignoreCase = true)) {
                        skippedTypenames += wrapper.str("__typename").orEmpty()
                        return@forEach
                    }
                    val data = wrapper.obj("data") ?: return@forEach
                    if (data.str("__typename") != "Playlist") {
                        skippedTypenames += "data:" + data.str("__typename").orEmpty()
                        return@forEach
                    }
                    val uri = wrapper.str("_uri") ?: run {
                        skippedTypenames += "no-uri"
                        return@forEach
                    }
                    val name = data.str("name").orEmpty().takeIf(String::isNotBlank) ?: run {
                        skippedTypenames += "no-name"
                        return@forEach
                    }
                    val ownerName = data.obj("ownerV2")?.obj("data")?.str("name")
                    result += SpotifyPlaylist(
                        id = uri.substringAfterLast(':'),
                        name = name,
                        // Pathfinder returns the owner's display name; the web
                        // API's id is what `isMadeForYou` compares against.
                        ownerId = ownerName?.takeIf { it.equals("Spotify", ignoreCase = true) }?.let { "spotify" }
                            ?: ownerName,
                        artworkUrl = largestImageUrl(data.obj("images")),
                    )
                }
                val total = library.int("totalCount") ?: rawItems.size
                Log.d(
                    DIAG_TAG,
                    "playlists page offset=$offset raw=${rawItems.size} parsed=${result.size - beforePage} " +
                        "total=$total skipped=${skippedTypenames.toList()}",
                )
                offset += rawItems.size
                if (rawItems.isEmpty() || offset >= total) break
            }
            Log.d(DIAG_TAG, "playlists done count=${result.size}")
            result
        } }
    }

    /**
     * Search metadata only; the strict matcher decides whether a result is
     * confidently the same recording before any Canvas lookup is attempted.
     */
    internal suspend fun searchCanvasCandidates(track: Track): List<SpotifyCanvasCandidate> {
        if (!isConnected()) return emptyList()
        val query = "${track.title} ${track.artist}"
        val root = runCatching {
            pathfinder(OPERATION_SEARCH, HASH_SEARCH, HASH_SEARCH_LEGACY, searchVariables(query))
        }.getOrNull() ?: return emptyList()
        // The live response moved the track list from tracksV2.items to
        // topResultsV2.itemsV2, where each entry is a typed wrapper; only
        // TrackResponseWrapper entries are candidate recordings.
        val entries = root.obj("data")?.obj("searchV2")?.obj("topResultsV2")?.arr("itemsV2").orEmpty()
        return entries.mapNotNull { entry ->
            runCatching {
                val wrapper = entry.jsonObject
                if (wrapper.str("__typename") != "TrackResponseWrapper") return@mapNotNull null
                // The live mapping destructures each entry as {item: e}, and
                // item carries the track fields; data is the GraphQL-alias
                // fallback some response variants use.
                val data = wrapper.obj("item") ?: wrapper.obj("data") ?: return@mapNotNull null
                val uri = data.str("uri") ?: data.str("_uri") ?: return@mapNotNull null
                val title = data.str("name").takeIf { !it.isNullOrBlank() } ?: return@mapNotNull null
                val artists = data.obj("artists")?.arr("items").orEmpty().mapNotNull { artist ->
                    artist.jsonObject.obj("profile")?.str("name")?.takeIf(String::isNotBlank)
                }
                if (artists.isEmpty()) return@mapNotNull null
                SpotifyCanvasCandidate(
                    id = uri.substringAfterLast(':'),
                    title = title,
                    artists = artists,
                    album = data.obj("albumOfTrack")?.str("name"),
                    durationMs = (data.obj("trackDuration") ?: data.obj("duration"))
                        ?.int("totalMilliseconds")?.toLong() ?: 0L,
                )
                }.getOrNull()
            }
    }

    /** Retrieves a Canvas only after the caller has established a confident track match. */
    internal suspend fun canvasUrl(trackId: String): String? {
        if (!isConnected() || trackId.isBlank()) return null
        val root = runCatching {
            pathfinder(OPERATION_CANVAS, HASH_CANVAS, null, buildJsonObject {
                put("trackUri", "spotify:track:$trackId")
            })
        }.getOrNull() ?: return null
        val url = root.obj("data")?.obj("trackUnion")?.obj("canvas")?.str("url") ?: return null
        return allowedCanvasUrl(url)
    }

    /** Every track of a playlist, however long Pathfinder pages it. */
    suspend fun playlistTracks(playlistId: String): Result<List<SpotifyTrack>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
            val result = mutableListOf<SpotifyTrack>()
            var offset = 0
            while (true) {
                val page = pathfinder(
                    OPERATION_FETCH_PLAYLIST,
                    HASH_FETCH_PLAYLIST,
                    HASH_FETCH_PLAYLIST_LEGACY,
                    buildJsonObject {
                        put("uri", "spotify:playlist:$playlistId")
                        put("offset", offset)
                        put("limit", TRACK_PAGE_LIMIT)
                        put("enableWatchFeedEntrypoint", false)
                        put("includeEpisodeContentRatingsV2", false)
                    },
                )
                val content = page.obj("data")?.obj("playlistV2")?.obj("content")
                    ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
                val rawItems = content.arr("items").orEmpty()
                rawItems.forEach { element ->
                    val data = element.jsonObject.obj("itemV2")?.obj("data") ?: return@forEach
                    val title = data.str("name").takeIf { !it.isNullOrBlank() } ?: return@forEach
                    val artists = data.obj("artists")?.arr("items").orEmpty().mapNotNull { artist ->
                        artist.jsonObject.obj("profile")?.str("name")?.takeIf(String::isNotBlank)
                    }
                    if (artists.isEmpty()) return@forEach
                    result += SpotifyTrack(
                        title = title,
                        artist = artists.joinToString(", "),
                        album = data.obj("albumOfTrack")?.str("name"),
                        durationMs = (data.obj("trackDuration") ?: data.obj("duration"))
                            ?.int("totalMilliseconds")?.toLong() ?: 0L,
                    )
                }
                val total = content.int("totalCount") ?: rawItems.size
                offset += rawItems.size
                if (rawItems.isEmpty() || offset >= total) break
            }
            result
        } }
    }

    /**
     * One Pathfinder GraphQL call. Sends the bearer and the client-token the
     * web player pairs with it — an endpoint that only carries the bearer has
     * answered 429 since Spotify's restrictions. A 401 mints one fresh token
     * and retries once; a `PersistedQueryNotFound` retries once against the
     * alternate known hash for that operation (Spotify rotates hashes as the
     * web player deploys).
     */
    private suspend fun pathfinder(
        operation: String,
        hash: String,
        alternateHash: String?,
        variables: JsonObject,
    ): JsonObject = withContext(Dispatchers.IO) {
        var token = bearer()
        var clientTokenHeader = clientToken()
        var attemptedHash = hash
        var retriedAuth = false
        var retriedHash = false
        var resolved: JsonObject? = null
        while (resolved == null) {
            val body = buildJsonObject {
                put("variables", variables)
                put("operationName", operation)
                putJsonObject("extensions") {
                    putJsonObject("persistedQuery") {
                        put("version", 1)
                        put("sha256Hash", attemptedHash)
                    }
                }
            }.toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(PATHFINDER_URL)
                .post(body)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json;charset=UTF-8")
                .header("App-Platform", "WebPlayer")
                .header("Origin", "https://open.spotify.com")
                .header("Referer", "https://open.spotify.com/")
                .header("User-Agent", USER_AGENT)
                .apply { clientTokenHeader?.let { header("Client-Token", it) } }
                .build()

            val response = try {
                http.newCall(request).execute().use { response ->
                    val payload = response.body?.string().orEmpty()
                    SpotifyResponse(response.code, payload)
                }
            } catch (error: IOException) {
                throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.NETWORK, error)
            }

            if (response.status == 401 && !retriedAuth) {
                Log.d(DIAG_TAG, "pathfinder op=$operation http=401 retrying with a fresh token")
                retriedAuth = true
                clearTokenCache()
                token = bearer()
                clientTokenHeader = clientToken()
                continue
            }
            if (response.status !in 200..299) {
                Log.d(DIAG_TAG, "pathfinder op=$operation http=${response.status}")
                val issue = when (response.status) {
                    401 -> SpotifyPlaylistLoadIssue.AUTHENTICATION
                    403 -> SpotifyPlaylistLoadIssue.ACCESS_DENIED
                    429 -> SpotifyPlaylistLoadIssue.RATE_LIMITED
                    in 500..599 -> SpotifyPlaylistLoadIssue.SERVICE
                    else -> SpotifyPlaylistLoadIssue.RESPONSE
                }
                throw SpotifyPlaylistException(issue)
            }

            val root = runCatching { json.parseToJsonElement(response.payload).jsonObject }
                .getOrElse {
                    Log.d(DIAG_TAG, "pathfinder op=$operation http=${response.status} unparsable json")
                    throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
                }
            val errors = root.arr("errors").orEmpty()
            val messages = errors.mapNotNull { it.jsonObject.str("message") }
            val notFound = messages.any { it.contains("PersistedQueryNotFound", ignoreCase = true) }
            Log.d(
                DIAG_TAG,
                "pathfinder op=$operation http=${response.status} errors=${messages.size}" +
                    if (messages.isEmpty()) "" else " messages=${messages.take(3)}",
            )
            if (notFound && alternateHash != null && !retriedHash && alternateHash != attemptedHash) {
                Log.d(DIAG_TAG, "pathfinder op=$operation PersistedQueryNotFound, retrying the alternate hash")
                retriedHash = true
                attemptedHash = alternateHash
                continue
            }
            if (messages.isNotEmpty() && root.obj("data") == null) {
                throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
            }
            resolved = root
        }
        // The loop only exits once a page has been accepted; the elvis keeps the
        // lambda statically typed as JsonObject instead of Unit.
        resolved ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
    }

    private data class SpotifyResponse(val status: Int, val payload: String)

    private suspend fun bearer(): String {
        val session = vault.read(IntegrationService.SPOTIFY, "web_session")
            ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.AUTHENTICATION)
        val token = harvest.accessToken(session)
            ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.AUTHENTICATION)
        val clientId = harvest.clientId()
        if (clientId != null && clientId != cachedClientId) {
            cachedClientToken = null
            cachedClientTokenExpiry = 0L
        }
        cachedClientId = clientId ?: cachedClientId
        return token
    }

    /**
     * The second header these endpoints demand alongside the bearer token.
     * Best-effort: a caller with no client token just sends the bearer alone
     * and takes whatever the endpoint does with that.
     */
    private suspend fun clientToken(): String? = clientTokenMutex.withLock {
        val now = System.currentTimeMillis()
        cachedClientToken?.takeIf { cachedClientTokenExpiry > now + 60_000L }?.let { return@withLock it }
        val clientId = cachedClientId ?: return@withLock null
        val body = buildJsonObject {
            putJsonObject("client_data") {
                put("client_version", clientVersion())
                put("client_id", clientId)
                putJsonObject("js_sdk_data") {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "android")
                    put("os_version", android.os.Build.VERSION.RELEASE.orEmpty())
                    put("device_id", deviceId)
                    put("device_type", "smartphone")
                }
            }
        }
        // The ByteArray overload, deliberately: the String overload rewrites a
        // charset-less MediaType to "application/json; charset=utf-8", and
        // clienttoken 400s on that exact header rather than the bare
        // "application/json" the real web player sends.
        val request = Request.Builder()
            .url(CLIENT_TOKEN_URL)
            .post(body.toString().toByteArray(Charsets.UTF_8).toRequestBody(BARE_JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Origin", "https://open.spotify.com")
            .header("Referer", "https://open.spotify.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withLock null
                val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                if (root.str("response_type") != "RESPONSE_GRANTED_TOKEN_RESPONSE") return@withLock null
                val granted = root.obj("granted_token") ?: return@withLock null
                val token = granted.str("token").takeIf { !it.isNullOrBlank() } ?: return@withLock null
                val ttlSeconds = granted.long("expires_after_seconds") ?: 3_600L
                cachedClientToken = token
                cachedClientTokenExpiry = now + ttlSeconds.coerceAtLeast(60L) * 1_000L
                token
            }
        }.getOrNull()
    }

    /** The web player's declared version, read once from its config blob. */
    @Volatile
    private var cachedClientVersion: String? = null

    private fun clientVersion(): String {
        cachedClientVersion?.let { return it }
        val version = runCatching {
            val request = Request.Builder().url(PLAYER_URL).header("User-Agent", USER_AGENT).build()
            http.newCall(request).execute().use { response ->
                val html = response.body?.string().orEmpty()
                val configB64 = Regex("""<script id="appServerConfig" type="text/plain">([^<]+)</script>""")
                    .find(html)?.groupValues?.get(1) ?: return@use null
                val configJson = String(android.util.Base64.decode(configB64, android.util.Base64.DEFAULT), Charsets.UTF_8)
                json.parseToJsonElement(configJson).jsonObject.str("clientVersion")
            }
        }.getOrNull() ?: DEFAULT_CLIENT_VERSION
        cachedClientVersion = version
        return version
    }

    private fun allowedCanvasUrl(value: String): String? = runCatching {
        val uri = Uri.parse(value)
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme == "https" && uri.userInfo == null)
        require(host == "scdn.co" || host.endsWith(".scdn.co"))
        uri.toString()
    }.getOrNull()

    private fun clearTokenCache() {
        harvest.invalidate()
        cachedClientId = null
        cachedClientToken = null
        cachedClientTokenExpiry = 0L
    }

    private fun libraryVariables(offset: Int): JsonObject = buildJsonObject {
        putJsonArray("filters") { add("Playlists") }
        put("order", JsonNull)
        put("textFilter", "")
        // Mirrors the live web-player call: with flatten on the player omits
        // expandedFolders and flattens folders in, so the full feature set is
        // what the persisted query expects.
        putJsonArray("features") {
            add("LIKED_SONGS")
            add("YOUR_EPISODES_V2")
            add("PRERELEASES")
            add("PRERELEASES_V2")
            add("CLIPS")
            add("EVENTS")
        }
        put("limit", PLAYLIST_PAGE_LIMIT)
        put("offset", offset)
        put("flatten", true)
        put("folderUri", JsonNull)
        put("includeFoldersWhenFlattening", true)
    }

    // The variable set the live searchSuggestions query reads: the term is
    // named query, and the album pre-release and episode ratings flags
    // replaced the older audiobook / pre-release ones.
    private fun searchVariables(query: String): JsonObject = buildJsonObject {
        put("query", query)
        put("offset", 0)
        put("limit", 30)
        put("numberOfTopResults", 30)
        put("includeAuthors", false)
        put("includeAlbumPreReleases", false)
        put("includeEpisodeContentRatingsV2", false)
    }

    /** The widest source of an image's first entry; Spotify lists sizes in no fixed order. */
    private fun largestImageUrl(images: JsonObject?): String? =
        images?.arr("items")?.firstOrNull()?.jsonObject?.arr("sources")
            ?.mapNotNull { source ->
                val url = source.jsonObject.str("url") ?: return@mapNotNull null
                url to (source.jsonObject.int("width") ?: 0)
            }
            ?.maxByOrNull { it.second }
            ?.first

    private fun JsonObject.obj(key: String): JsonObject? =
        this[key]?.takeIf { it !is JsonNull }?.let { runCatching { it.jsonObject }.getOrNull() }

    private fun JsonObject.arr(key: String): JsonArray? =
        this[key]?.takeIf { it !is JsonNull }?.let { runCatching { it.jsonArray }.getOrNull() }

    private fun JsonObject.str(key: String): String? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull

    private fun JsonObject.long(key: String): Long? = str(key)?.toLongOrNull()

    companion object {
        /** Temporary diagnostic tag; filter logcat with `adb logcat -s SpotifyDiag`. */
        private const val DIAG_TAG = "SpotifyDiag"

        /** Where the listener's `sp_dc` session cookie is read from. Spotify
         *  sets it on `.spotify.com`, and the sign-in flow surfaces it under
         *  one of these hosts first, so each is checked. */
        private const val COOKIE_URL = "https://open.spotify.com"
        private const val COOKIE_URL_ACCOUNTS = "https://accounts.spotify.com"
        private const val COOKIE_URL_WWW = "https://www.spotify.com"
        private val COOKIE_HOSTS = listOf(COOKIE_URL, COOKIE_URL_ACCOUNTS, COOKIE_URL_WWW)
        private const val PLAYER_URL = "https://open.spotify.com/"
        private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
        private const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v2/query"

        private const val OPERATION_LIBRARY = "libraryV3"
        private const val OPERATION_FETCH_PLAYLIST = "fetchPlaylist"
        private const val OPERATION_PROFILE = "profileAttributes"
        private const val OPERATION_SEARCH = "searchSuggestions"
        private const val OPERATION_CANVAS = "canvas"

        // Spotify rotates persisted-query hashes as the web player is deployed.
        // The live pair was read from the web player on 2026-12-08; the legacy
        // pair is what the previous build shipped and still answers on some
        // deploys, so a fresh rotation gets a second try before giving up.
        private const val HASH_LIBRARY = "83c39c86ce0bd2f045ba068154ef1bf7a75483951fa1c7f1bf28a77b9540f38c"
        private const val HASH_LIBRARY_LEGACY = "390c78e5b951029bad359785e69b07b536a509c581cbcd0aded5e5067f187455"
        private const val HASH_FETCH_PLAYLIST = "9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e"
        private const val HASH_FETCH_PLAYLIST_LEGACY = "21ea11a6ac75a5f3e01fd365d29c18e0a4a8b7dc09f89bbb5d73910190c6acaf"
        private const val HASH_PROFILE = "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0"
        private const val HASH_SEARCH = "384b40abf8539c17d0627bc004f87b92b98bead65ff7173f68895633c66b1c06"
        private const val HASH_SEARCH_LEGACY = "b02683192a98dde7966b5e6655a79eeb62713eab703eda9902c932818dd52751"
        private const val HASH_CANVAS = "575138ab27cd5c1b3e54da54d0a7cc8d85485402de26340c2145f0f6bb5e7a9f"

        private const val PLAYLIST_PAGE_LIMIT = 50
        private const val TRACK_PAGE_LIMIT = 100
        private const val DEFAULT_CLIENT_VERSION = "1.2.77.0"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BARE_JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

        /** Where the listener signs in on Spotify's own page, inside the app.
         *  Deliberately without a `continue` target: after sign-in the app
         *  captures the session cookie and closes the page, so the web player
         *  - which only answers a WebView with its "Playback disabled" DRM
         *  screen - is never asked to load. */
        const val WEB_LOGIN = "https://accounts.spotify.com/en/login"

        /** True while the in-app sign-in page holds a Spotify session cookie. */
        fun hasWebSessionCookie(): Boolean = sessionCookie() != null

        /** The listener's `sp_dc` session cookie, or null. Read once and never logged. */
        private fun sessionCookie(): String? {
            // The cookie is written by the page's process-global store and can
            // still be in memory only; flush so this read - and the caller's
            // later read - sees it.
            runCatching { CookieManager.getInstance().flush() }
            return COOKIE_HOSTS.firstNotNullOfOrNull { sessionCookie(it) }
        }

        private fun sessionCookie(url: String): String? = runCatching {
            CookieManager.getInstance().getCookie(url).orEmpty()
                .split(';')
                .map(String::trim)
                .firstOrNull { it.startsWith("sp_dc=") }
                ?.removePrefix("sp_dc=")
                ?.takeIf(String::isNotBlank)
        }.getOrNull()
    }
}

enum class SpotifyPlaylistLoadIssue {
    AUTHENTICATION,
    ACCESS_DENIED,
    RATE_LIMITED,
    NETWORK,
    SERVICE,
    RESPONSE,
}

class SpotifyPlaylistException(
    val issue: SpotifyPlaylistLoadIssue,
    cause: Throwable? = null,
) : IOException("Spotify playlist request failed: $issue", cause)

data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val ownerId: String? = null,
    val artworkUrl: String? = null,
) {
    /** Playlists Spotify makes for the listener itself (owner "spotify"). */
    val isMadeForYou: Boolean get() = ownerId == "spotify"
}
data class SpotifyTrack(val title: String, val artist: String, val album: String?, val durationMs: Long)
