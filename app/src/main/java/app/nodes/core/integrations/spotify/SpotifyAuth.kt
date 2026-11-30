/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import app.nodes.BuildConfig
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.core.integrations.IntegrationSecrets
import app.nodes.core.integrations.Pkce
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** The account behind a connected Spotify login, as the Web API reports it. */
data class SpotifyAccount(
    val id: String,
    val displayName: String,
    val imageUrl: String?,
)

/**
 * Spotify's Authorization Code flow with PKCE, run in the user's own browser.
 *
 * There is no client secret in an Android app worth shipping, and Spotify
 * supports the public-client PKCE flow, so the app opens the real Spotify
 * login page in the browser and comes back through
 * `spartial://oauth/spotify`. Nothing is scraped, no cookie is read: the user
 * sees Spotify's own page and gives the app nothing but an authorization code.
 *
 * (This is the official side of the integration. The Canvas provider uses a
 * separate web-player session cookie and is documented in SPOTIFY.md.)
 */
@Singleton
class SpotifyAuth @Inject constructor(
    private val client: OkHttpClient,
    private val secrets: IntegrationSecrets,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var tokens: SpotifyTokens? = null

    val isConfigured: Boolean get() = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank()

    val isConnected: Boolean
        get() = secrets.get(IntegrationSecrets.SPOTIFY_REFRESH) != null

    /** The URL the browser should open. The verifier is kept for [exchange]. */
    fun authorizeUrl(verifier: String, state: String): String {
        val challenge = Pkce.challenge(verifier)
        return Uri.parse(AUTHORIZE)
            .buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", IntegrationRedirects.SPOTIFY_REDIRECT)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", SCOPES)
            .build()
            .toString()
    }

    suspend fun exchange(code: String, verifier: String): Result<Unit> = withContext(Dispatchers.IO) {
        tokenRequest(
            FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", IntegrationRedirects.SPOTIFY_REDIRECT)
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
                .add("code_verifier", verifier)
                .build(),
        )
    }

    /** A valid access token, refreshed from the stored refresh token when stale. */
    suspend fun accessToken(): String? {
        if (!isConnected) return null
        val cached = tokens
        if (cached != null && cached.expiresAtMs - 60_000L > System.currentTimeMillis()) return cached.access

        val stored = secrets.get(IntegrationSecrets.SPOTIFY_ACCESS)
        val expiresAt = secrets.get(IntegrationSecrets.SPOTIFY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (stored != null && expiresAt - 60_000L > System.currentTimeMillis()) {
            tokens = SpotifyTokens(stored, expiresAt)
            return stored
        }
        return refresh()
    }

    private suspend fun refresh(): String? = withContext(Dispatchers.IO) {
        val refreshToken = secrets.get(IntegrationSecrets.SPOTIFY_REFRESH) ?: return@withContext null
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .build()
        val request = Request.Builder().url(TOKEN).post(body).build()
        runCatching {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@use null
                val root = json.parseToJsonElement(text).jsonObject
                val access = root["access_token"]?.jsonPrimitive?.contentOrNull ?: return@use null
                val expiresIn = root["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
                val expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                root["refresh_token"]?.jsonPrimitive?.contentOrNull?.let {
                    secrets.put(IntegrationSecrets.SPOTIFY_REFRESH, it)
                }
                secrets.put(IntegrationSecrets.SPOTIFY_ACCESS, access)
                secrets.put(IntegrationSecrets.SPOTIFY_EXPIRES_AT, expiresAtMs.toString())
                tokens = SpotifyTokens(access, expiresAtMs)
                access
            }
        }.getOrNull()
    }

    private suspend fun tokenRequest(body: FormBody): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(TOKEN).post(body).build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    ?: error("Spotify answered ${response.code}")
                if (!response.isSuccessful) {
                    error(root["error_description"]?.jsonPrimitive?.contentOrNull ?: "Spotify login failed")
                }
                val access = root["access_token"]?.jsonPrimitive?.contentOrNull
                    ?: error("Spotify login returned no access token")
                val refresh = root["refresh_token"]?.jsonPrimitive?.contentOrNull
                val expiresIn = root["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
                val expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                secrets.put(IntegrationSecrets.SPOTIFY_ACCESS, access)
                secrets.put(IntegrationSecrets.SPOTIFY_EXPIRES_AT, expiresAtMs.toString())
                if (refresh != null) secrets.put(IntegrationSecrets.SPOTIFY_REFRESH, refresh)
                tokens = SpotifyTokens(access, expiresAtMs)
            }
        }
    }

    fun logout() {
        tokens = null
        secrets.clear(
            IntegrationSecrets.SPOTIFY_ACCESS,
            IntegrationSecrets.SPOTIFY_REFRESH,
            IntegrationSecrets.SPOTIFY_EXPIRES_AT,
        )
    }

    private data class SpotifyTokens(val access: String, val expiresAtMs: Long)

    private companion object {
        const val AUTHORIZE = "https://accounts.spotify.com/authorize"
        const val TOKEN = "https://accounts.spotify.com/api/token"
        const val SCOPES =
            "user-read-private user-read-email playlist-read-private playlist-read-collaborative " +
                "user-top-read user-read-recently-played"
    }
}
