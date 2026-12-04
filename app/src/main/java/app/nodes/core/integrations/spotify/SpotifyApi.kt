/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationVault
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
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
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class SpotifyApi @Inject constructor(
    private val http: OkHttpClient,
    private val vault: IntegrationVault,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun authorizeUrl(clientId: String, state: String, verifier: String): String =
        Uri.parse(AUTHORIZE).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", IntegrationRedirect.SPOTIFY_REDIRECT)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", "playlist-read-private playlist-read-collaborative")
            .build().toString()

    suspend fun exchange(clientId: String, code: String, verifier: String): Boolean = withContext(Dispatchers.IO) {
        tokenRequest(clientId, FormBody.Builder()
            .add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", IntegrationRedirect.SPOTIFY_REDIRECT)
            .add("client_id", clientId).add("code_verifier", verifier).build())
    }

    private suspend fun refresh(clientId: String): Boolean {
        val refresh = vault.read(IntegrationService.SPOTIFY, "refresh") ?: return false
        return tokenRequest(clientId, FormBody.Builder()
            .add("grant_type", "refresh_token").add("refresh_token", refresh)
            .add("client_id", clientId).build())
    }

    private suspend fun tokenRequest(clientId: String, body: FormBody): Boolean = runCatching {
        val req = Request.Builder().url(TOKEN).post(body).build()
        http.newCall(req).execute().use { response ->
            val root = runCatching { json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
                ?: return@use false
            if (!response.isSuccessful) return@use false
            val access = root.text("access_token") ?: return@use false
            val refresh = root.text("refresh_token") ?: vault.read(IntegrationService.SPOTIFY, "refresh")
                ?: return@use false
            val expiry = System.currentTimeMillis() + (root.long("expires_in") ?: 3600L) * 1000L
            val oldValues = listOf("client_id", "access", "refresh", "expires_at", "account")
                .map { name -> name to vault.read(IntegrationService.SPOTIFY, name) }
            val values = buildList {
                add("client_id" to clientId); add("access" to access)
                add("refresh" to refresh); add("expires_at" to expiry.toString())
                oldValues.firstOrNull { it.first == "account" }?.second?.let { add("account" to it) }
            }
            val saved = values.all { (name, value) -> vault.save(IntegrationService.SPOTIFY, name, value) }
            if (!saved) {
                vault.clearService(IntegrationService.SPOTIFY)
                oldValues.forEach { (name, value) -> value?.let { vault.save(IntegrationService.SPOTIFY, name, it) } }
            }
            saved
        }
    }.getOrDefault(false)

    suspend fun accountName(clientId: String): String? = apiObject(clientId, "/v1/me")?.let {
        (it.text("display_name") ?: it.text("id") ?: "Spotify").also {
            vault.save(IntegrationService.SPOTIFY, "account", it)
        }
    }

    fun storedAccountName(): String? = vault.read(IntegrationService.SPOTIFY, "account")

    suspend fun isConnected(clientId: String): Boolean =
        vault.read(IntegrationService.SPOTIFY, "client_id") == clientId &&
            vault.read(IntegrationService.SPOTIFY, "refresh") != null

    /** Fully follows Spotify pagination; limits are clamped to service-supported values. */
    suspend fun playlists(clientId: String): Result<List<SpotifyPlaylist>> {
        if (!isConnected(clientId)) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyPlaylist>()
        var path: String? = "/v1/me/playlists?limit=50"
        while (path != null) {
            val page = apiObject(clientId, path) ?: error("Spotify playlist request failed")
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
    suspend fun playlistTracks(clientId: String, playlistId: String): Result<List<SpotifyTrack>> {
        if (!isConnected(clientId)) return Result.failure(IllegalStateException("not_connected"))
        return withContext(Dispatchers.IO) { runCatching {
        val result = mutableListOf<SpotifyTrack>()
        var path: String? = "/v1/playlists/${Uri.encode(playlistId)}/items?limit=100"
        while (path != null) {
            val page = apiObject(clientId, path) ?: error("Spotify playlist request failed")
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

    private suspend fun apiObject(clientId: String, path: String): JsonObject? = withContext(Dispatchers.IO) {
        if (!path.startsWith("/") || path.startsWith("//")) return@withContext null
        if (vault.read(IntegrationService.SPOTIFY, "client_id") != clientId) return@withContext null
        val expires = vault.read(IntegrationService.SPOTIFY, "expires_at")?.toLongOrNull() ?: 0L
        var access = vault.read(IntegrationService.SPOTIFY, "access")
        if (access == null || expires < System.currentTimeMillis() + 60_000L) {
            if (!refresh(clientId)) return@withContext null
            access = vault.read(IntegrationService.SPOTIFY, "access") ?: return@withContext null
        }
        suspend fun doRequest(token: String) = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("https://api.spotify.com$path")
                    .header("Authorization", "Bearer $token").build()
                http.newCall(req).execute().use { r ->
                    if (r.code == 401 || !r.isSuccessful) null
                    else runCatching { json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject }.getOrNull()
                }
            }.getOrNull()
        }
        doRequest(access!!)?.let { return@withContext it }
        if (!refresh(clientId)) return@withContext null
        access = vault.read(IntegrationService.SPOTIFY, "access") ?: return@withContext null
        doRequest(access)
    }

    fun disconnect(): Boolean = vault.clearService(IntegrationService.SPOTIFY)

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(key: String): Long? = text(key)?.toLongOrNull()

    private companion object {
        const val AUTHORIZE = "https://accounts.spotify.com/authorize"
        const val TOKEN = "https://accounts.spotify.com/api/token"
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

internal fun spotifyVerifier(): String {
    val bytes = ByteArray(64).also(SecureRandom()::nextBytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

internal fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
