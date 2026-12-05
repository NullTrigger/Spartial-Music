/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import android.webkit.CookieManager
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationVault
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Spotify playlists through the listener's own Spotify web session.
 *
 * The listener signs in on Spotify's own page inside the app (see
 * [app.nodes.ui.screens.settings.IntegrationLoginActivity]). The `sp_dc` session
 * cookie that page sets is kept in [IntegrationVault] and exchanged for the
 * short-lived token the web player mints for itself, so no Spotify app
 * registration or Client ID is needed. This path is unofficial, outside the
 * Spotify Web API terms, and can break at any time. Only playlist metadata is
 * read: no audio is streamed, downloaded or re-encoded, and no value read from
 * the vault is ever logged.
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

    /** True once a web session cookie is stored for this listener. */
    fun isConnected(): Boolean = vault.read(IntegrationService.SPOTIFY, "web_session") != null

    fun storedAccountName(): String? = vault.read(IntegrationService.SPOTIFY, "account")

    /** Stores the session cookie set by the in-app sign-in page. Call from the main thread. */
    fun captureWebSession(): Boolean {
        val value = sessionCookie() ?: return false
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
        cachedToken = null
        cachedTokenExpiry = 0L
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
    fun storeSession(value: String): Boolean =
        vault.save(IntegrationService.SPOTIFY, "web_session", value.trim())

    /** Fully follows Spotify pagination; limits are clamped to service-supported values. */
    suspend fun playlists(): Result<List<SpotifyPlaylist>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyPlaylist>()
        var path: String? = "/v1/me/playlists?limit=50"
        while (path != null) {
            val page = apiObject(path) ?: error("Spotify playlist request failed")
            page["items"]?.jsonArray.orEmpty().forEach { value ->
                val p = value.jsonObject
                val id = p.text("id") ?: return@forEach
                result += SpotifyPlaylist(
                    id = id,
                    name = p.text("name").orEmpty(),
                    ownerId = p["owner"]?.jsonObject?.text("id"),
                    artworkUrl = p["images"]?.jsonArray?.firstOrNull()?.jsonObject?.text("url"),
                )
            }
            path = page.text("next")?.let(::apiPath)
        }
        result
    } }
    }

    /** February 2026 playlist API response shape: `items[].item`. */
    suspend fun playlistTracks(playlistId: String): Result<List<SpotifyTrack>> {
        if (!isConnected()) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyTrack>()
        var path: String? = "/v1/playlists/${Uri.encode(playlistId)}/items?limit=100"
        while (path != null) {
            val page = apiObject(path) ?: error("Spotify playlist request failed")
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
                cachedToken = token
                cachedTokenExpiry = root.long("accessTokenExpirationTimestampMs") ?: (now + 3_600_000L)
                token
            }
        }.getOrNull()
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