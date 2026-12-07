/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import android.webkit.CookieManager
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationVault
import app.nodes.core.model.Track
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
 * short-lived token the web player mints for itself, so no Spotify app
 * registration or Client ID is needed. This path is unofficial, outside the
 * Spotify Web API terms, and can break at any time. The app reads account and
 * playlist metadata; the opt-in Canvas path searches track metadata and streams
 * only the matched cover video. No audio is streamed, downloaded or re-encoded,
 * and no value read from the vault is ever logged.
 */
@Singleton
class SpotifyApi @Inject constructor(
    private val http: OkHttpClient,
    private val vault: IntegrationVault,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedToken: String? = null

    @Volatile
    private var cachedTokenExpiry: Long = 0L

    @Volatile
    private var cachedClientId: String? = null

    @Volatile
    private var cachedCanvasClientToken: String? = null

    @Volatile
    private var cachedCanvasClientTokenExpiry: Long = 0L

    private val canvasDeviceId = UUID.randomUUID().toString()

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

    suspend fun accountName(): String? = apiObject("/v1/me")?.let {
        (it.text("display_name") ?: it.text("id") ?: "Spotify").also { name ->
            vault.save(IntegrationService.SPOTIFY, "account", name)
        }
    }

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

    /** Fully follows Spotify pagination; limits are clamped to service-supported values. */
    suspend fun playlists(): Result<List<SpotifyPlaylist>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyPlaylist>()
        var path: String? = "/v1/me/playlists?limit=$PLAYLIST_PAGE_LIMIT"
        while (path != null) {
            val page = playlistApiObject(path)
            val playlistContainer = page["playlists"]
            val items = page["items"] as? JsonArray
                ?: (playlistContainer as? JsonObject)?.get("items") as? JsonArray
                ?: (playlistContainer as? JsonArray)
                ?: JsonArray(emptyList())
            items.forEach { value ->
                val wrapper = value as? JsonObject ?: return@forEach
                val p = wrapper["item"] as? JsonObject
                    ?: wrapper["playlist"] as? JsonObject
                    ?: wrapper
                val id = p.text("id")?.takeIf(String::isNotBlank)
                    ?: p.text("uri")?.substringAfterLast(':')?.takeIf(String::isNotBlank)
                    ?: return@forEach
                val name = p.text("name")?.takeIf(String::isNotBlank) ?: return@forEach
                result += SpotifyPlaylist(
                    id = id,
                    name = name,
                    ownerId = (p["owner"] as? JsonObject)?.text("id"),
                    artworkUrl = (p["images"] as? JsonArray)?.firstOrNull()
                        ?.let { (it as? JsonObject)?.text("url") },
                )
            }
            val next = page.text("next")?.let(::apiPath)
            path = when {
                next == null -> null
                next.substringBefore('?').let { it.startsWith("/v1/users/") && it.endsWith("/playlists") } -> {
                    // Spotify can return a legacy /users/{id}/playlists continuation
                    // even though that endpoint was removed. Continue through /me instead.
                    if (items.isEmpty()) {
                        null
                    } else {
                        val limit = (page.long("limit") ?: PLAYLIST_PAGE_LIMIT.toLong())
                            .coerceIn(1L, PLAYLIST_PAGE_LIMIT.toLong())
                        val offset = (page.long("offset") ?: result.size.toLong()) + limit
                        "/v1/me/playlists?limit=$limit&offset=$offset"
                    }
                }
                else -> next
            }
        }
        result
    } }
    }

    /**
     * Search metadata only; the strict matcher decides whether a result is
     * confidently the same recording before any Canvas lookup is attempted.
     */
    internal suspend fun searchCanvasCandidates(track: Track): List<SpotifyCanvasCandidate> {
        if (!isConnected()) return emptyList()
        val query = Uri.encode("${track.title} ${track.artist}")
        val root = apiObject("/v1/search?q=$query&type=track&limit=20") ?: return emptyList()
        return root["tracks"]?.jsonObject?.get("items")?.jsonArray.orEmpty().mapNotNull { value ->
            runCatching {
                val item = value.jsonObject
                val id = item.text("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val title = item.text("name") ?: return@mapNotNull null
                val artists = item["artists"]?.jsonArray?.mapNotNull { artist ->
                    runCatching { artist.jsonObject.text("name") }.getOrNull()
                }.orEmpty()
                if (artists.isEmpty()) return@mapNotNull null
                SpotifyCanvasCandidate(
                    id = id,
                    title = title,
                    artists = artists,
                    album = item["album"]?.jsonObject?.text("name"),
                    durationMs = item.long("duration_ms") ?: 0L,
                )
            }.getOrNull()
        }
    }

    /** Retrieves a Canvas only after the caller has established a confident track match. */
    internal suspend fun canvasUrl(trackId: String): String? {
        if (!isConnected() || trackId.isBlank()) return null
        val accessToken = accessToken() ?: return null
        val clientId = cachedClientId?.takeIf(String::isNotBlank) ?: return null
        val clientToken = canvasClientToken(clientId) ?: return null
        val requestBody = buildJsonObject {
            put("operationName", CANVAS_OPERATION)
            put("variables", buildJsonObject { put("trackUri", "spotify:track:$trackId") })
            put("extensions", buildJsonObject {
                put("persistedQuery", buildJsonObject {
                    put("version", 1)
                    put("sha256Hash", CANVAS_QUERY_HASH)
                })
            })
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(PATHFINDER_URL)
            .post(requestBody)
            .header("Authorization", "Bearer $accessToken")
            .header("client-token", clientToken)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("Origin", "https://open.spotify.com")
            .header("Referer", "https://open.spotify.com/")
            .header("User-Agent", USER_AGENT)
            .build()

        return withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                    val url = root["data"]?.jsonObject
                        ?.get("trackUnion")?.jsonObject
                        ?.get("canvas")?.jsonObject
                        ?.text("url")
                        ?: return@use null
                    allowedCanvasUrl(url)
                }
            }.getOrNull()
        }
    }

    /** February 2026 playlist API response shape: `items[].item`. */
    suspend fun playlistTracks(playlistId: String): Result<List<SpotifyTrack>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyTrack>()
        var path: String? = "/v1/playlists/${Uri.encode(playlistId)}/items?limit=100"
        while (path != null) {
            val page = playlistApiObject(path)
            page["items"]?.jsonArray.orEmpty().forEach { entry ->
                val item = entry.jsonObject["item"]?.jsonObject ?: return@forEach
                val title = item.text("name") ?: return@forEach
                val artists = item["artists"]?.jsonArray?.mapNotNull { runCatching { it.jsonObject.text("name") }.getOrNull() }.orEmpty()
                if (artists.isEmpty()) return@forEach
                result += SpotifyTrack(title, artists.joinToString(", "), item["album"]?.jsonObject?.text("name"), item.long("duration_ms") ?: 0L)
            }
            path = page.text("next")?.let(::apiPath)
        }
        result
    } }
    }

    private data class PlaylistApiResponse(val status: Int, val body: JsonObject?)

    private suspend fun playlistApiObject(path: String): JsonObject = withContext(Dispatchers.IO) {
        if (!path.startsWith("/") || path.startsWith("//")) {
            throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
        }

        suspend fun request(token: String): PlaylistApiResponse = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url("https://api.spotify.com$path")
                    .header("Authorization", "Bearer $token")
                    .header("User-Agent", USER_AGENT)
                    .build()
                http.newCall(req).execute().use { response ->
                    val body = if (response.isSuccessful) {
                        runCatching {
                            json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                        }.getOrNull()
                    } else {
                        null
                    }
                    PlaylistApiResponse(response.code, body)
                }
            } catch (error: IOException) {
                throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.NETWORK, error)
            }
        }

        var token = accessToken()
            ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.AUTHENTICATION)
        var response = request(token)
        if (response.status == 401) {
            clearTokenCache()
            token = accessToken()
                ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.AUTHENTICATION)
            response = request(token)
        }
        if (response.status !in 200..299) {
            val issue = when (response.status) {
                401 -> SpotifyPlaylistLoadIssue.AUTHENTICATION
                403 -> SpotifyPlaylistLoadIssue.ACCESS_DENIED
                429 -> SpotifyPlaylistLoadIssue.RATE_LIMITED
                in 500..599 -> SpotifyPlaylistLoadIssue.SERVICE
                else -> SpotifyPlaylistLoadIssue.RESPONSE
            }
            throw SpotifyPlaylistException(issue)
        }
        response.body ?: throw SpotifyPlaylistException(SpotifyPlaylistLoadIssue.RESPONSE)
    }

    private fun apiPath(next: String): String? = runCatching {
        val uri = Uri.parse(next)
        require(uri.scheme == "https" && uri.host == "api.spotify.com")
        (uri.encodedPath + (uri.encodedQuery?.let { "?$it" } ?: ""))
    }.getOrNull()

    private suspend fun apiObject(path: String): JsonObject? = withContext(Dispatchers.IO) {
        if (!path.startsWith("/") || path.startsWith("//")) return@withContext null
        suspend fun request(token: String) = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("https://api.spotify.com$path")
                    .header("Authorization", "Bearer $token").header("User-Agent", USER_AGENT).build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) null
                    else runCatching { json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject }.getOrNull()
                }
            }.getOrNull()
        }
        val first = accessToken()?.let { request(it) }
        if (first != null) return@withContext first
        // A rejected token is often just stale: mint a fresh one and try once more.
        cachedToken = null
        cachedTokenExpiry = 0L
        cachedClientId = null
        accessToken()?.let { request(it) }
    }

    /** The web player's own short-lived token, minted from the stored session cookie. */
    private suspend fun accessToken(): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cachedToken?.takeIf { cachedTokenExpiry > now + 60_000L }?.let { return@withContext it }
        val session = vault.read(IntegrationService.SPOTIFY, "web_session") ?: return@withContext null
        runCatching {
            val req = Request.Builder().url(TOKEN_URL)
                .header("Cookie", "sp_dc=$session")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val root = runCatching { json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }
                    .getOrNull() ?: return@use null
                val token = root.text("accessToken")?.takeIf(String::isNotBlank) ?: return@use null
                val clientId = root.text("clientId")
                if (clientId != null && clientId != cachedClientId) {
                    cachedCanvasClientToken = null
                    cachedCanvasClientTokenExpiry = 0L
                }
                cachedClientId = clientId
                cachedToken = token
                cachedTokenExpiry = root.long("accessTokenExpirationTimestampMs") ?: (now + 3_600_000L)
                token
            }
        }.getOrNull()
    }

    private suspend fun canvasClientToken(clientId: String): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cachedCanvasClientToken?.takeIf { cachedCanvasClientTokenExpiry > now + 60_000L }
            ?.let { return@withContext it }
        val body = buildJsonObject {
            put("client_data", buildJsonObject {
                put("client_version", CANVAS_CLIENT_VERSION)
                put("client_id", clientId)
                put("js_sdk_data", buildJsonObject {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "android")
                    put("os_version", "unknown")
                    put("device_id", canvasDeviceId)
                    put("device_type", "smartphone")
                })
            })
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(CLIENT_TOKEN_URL)
            .post(body)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("Origin", "https://open.spotify.com")
            .header("Referer", "https://open.spotify.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val grantedToken = json.parseToJsonElement(response.body?.string().orEmpty())
                    .jsonObject["granted_token"]?.jsonObject ?: return@use null
                val token = grantedToken.text("token")?.takeIf(String::isNotBlank)
                    ?: return@use null
                val expiresInSeconds = grantedToken.long("expires_after_seconds") ?: 3_600L
                cachedCanvasClientToken = token
                cachedCanvasClientTokenExpiry = now + expiresInSeconds.coerceAtLeast(60L) * 1_000L
                token
            }
        }.getOrNull()
    }

    private fun allowedCanvasUrl(value: String): String? = runCatching {
        val uri = Uri.parse(value)
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme == "https" && uri.userInfo == null)
        require(host == "scdn.co" || host.endsWith(".scdn.co"))
        uri.toString()
    }.getOrNull()

    private fun clearTokenCache() {
        cachedToken = null
        cachedTokenExpiry = 0L
        cachedClientId = null
        cachedCanvasClientToken = null
        cachedCanvasClientTokenExpiry = 0L
    }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(key: String): Long? = text(key)?.toLongOrNull()

    companion object {
        /** Where the listener's `sp_dc` session cookie is read from. Spotify
         *  sets it on `.spotify.com`, and some flows surface it under either
         *  host first, so both are checked. */
        private const val COOKIE_URL = "https://open.spotify.com"
        private const val COOKIE_URL_ACCOUNTS = "https://accounts.spotify.com"
        private const val TOKEN_URL =
            "https://open.spotify.com/get_access_token?reason=transport&productType=web_player"
        private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
        private const val PATHFINDER_URL = "https://api-partner.spotify.com/pathfinder/v2/query"
        private const val CANVAS_OPERATION = "canvas"
        private const val PLAYLIST_PAGE_LIMIT = 50
        // Spotify rotates persisted-query hashes as the web player is deployed.
        private const val CANVAS_QUERY_HASH =
            "575138ab27cd5c1b3e54da54d0a7cc8d85485402de26340c2145f0f6bb5e7a9f"
        private const val CANVAS_CLIENT_VERSION = "1.2.91.72.g5337566e"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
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
        private fun sessionCookie(): String? =
            sessionCookie(COOKIE_URL) ?: sessionCookie(COOKIE_URL_ACCOUNTS)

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