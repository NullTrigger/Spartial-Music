/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.lastfm

import app.nodes.BuildConfig
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationVault
import app.nodes.core.model.Track
import app.nodes.playback.PlayerUiState
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class LastFmClient @Inject constructor(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    val isConfigured get() = BuildConfig.LASTFM_API_KEY.isNotBlank() && BuildConfig.LASTFM_API_SECRET.isNotBlank()

    suspend fun requestAuthToken(): Result<String> = request(mapOf("method" to "auth.getToken"))
        .mapCatching { root -> root["token"]?.jsonPrimitive?.contentOrNull ?: error("Last.fm sign-in failed") }

    fun authorizeUrl(token: String, state: String): String = "https://www.last.fm/api/auth/".toHttpUrl().newBuilder()
        .addQueryParameter("api_key", BuildConfig.LASTFM_API_KEY)
        .addQueryParameter("token", token)
        .addQueryParameter("cb", "spartial://integration/lastfm/$state")
        .build().toString()

    suspend fun getSession(token: String): Result<LastFmSession> = request(
        mapOf("method" to "auth.getSession", "token" to token),
    ).mapCatching(::parseSession)

    /**
     * Last.fm's documented `auth.getMobileSession`: the username and password
     * are sent once over HTTPS to Last.fm and exchanged for a session key.
     * Neither value is stored or logged here.
     */
    suspend fun mobileSession(username: String, password: String): Result<LastFmSession> = request(
        mapOf("method" to "auth.getMobileSession", "username" to username, "password" to password),
    ).mapCatching(::parseSession)

    private fun parseSession(root: JsonObject): LastFmSession {
        val session = root["session"]?.jsonObject ?: error("Last.fm sign-in failed")
        return LastFmSession(
            session["key"]?.jsonPrimitive?.contentOrNull ?: error("Last.fm sign-in failed"),
            session["name"]?.jsonPrimitive?.contentOrNull ?: error("Last.fm sign-in failed"),
        )
    }

    suspend fun updateNowPlaying(track: Track, session: String): Result<Unit> =
        trackRequest("track.updateNowPlaying", track, session, null)

    suspend fun scrobble(track: Track, session: String, timestamp: Long): Result<Unit> =
        trackRequest("track.scrobble", track, session, timestamp)

    private suspend fun trackRequest(method: String, track: Track, session: String, timestamp: Long?): Result<Unit> {
        val params = buildMap {
            put("method", method); put("sk", session); put("artist", track.artist); put("track", track.title)
            track.album?.takeIf(String::isNotBlank)?.let { put("album", it) }
            track.durationMs.takeIf { it > 0 }?.let { put("duration", (it / 1000).toString()) }
            timestamp?.let { put("timestamp", it.toString()) }
        }
        return request(params).map { Unit }
    }

    private suspend fun request(params: Map<String, String>): Result<JsonObject> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext Result.failure(IllegalStateException("Last.fm is not configured"))
        runCatching {
            val signed = params + ("api_key" to BuildConfig.LASTFM_API_KEY)
            val form = FormBody.Builder().apply {
                signed.forEach { (key, value) -> add(key, value) }
                add("api_sig", signature(signed)); add("format", "json")
            }.build()
            val req = Request.Builder().url("https://ws.audioscrobbler.com/2.0/").post(form).build()
            http.newCall(req).execute().use { response ->
                val root = runCatching { json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
                    ?: throw IllegalStateException("Last.fm request failed")
                if (!response.isSuccessful || root["error"] != null) throw IllegalStateException("Last.fm request failed")
                root
            }
        }
    }

    private fun signature(params: Map<String, String>): String {
        val content = params.toSortedMap().entries.joinToString("") { it.key + it.value } + BuildConfig.LASTFM_API_SECRET
        return MessageDigest.getInstance("MD5").digest(content.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

data class LastFmSession(val key: String, val username: String)

@Singleton
class LastFmScrobbler @Inject constructor(
    private val api: LastFmClient,
    private val vault: IntegrationVault,
) {
    private val mutex = Mutex()
    private var trackId: String? = null
    private var track: Track? = null
    private var startedAt = 0L
    private var lastPosition = 0L
    private var listened = 0L
    private var sentNowPlaying = false
    private var scrobbled = false

    suspend fun onState(state: PlayerUiState, scrobbling: Boolean, nowPlaying: Boolean) = mutex.withLock {
        val session = vault.read(IntegrationService.LASTFM, "session")
        if (!scrobbling || session == null || !api.isConfigured) { reset(); return@withLock }
        val current = state.current
        if (current?.id != trackId) {
            finish(session)
            reset()
            if (current == null) return@withLock
            trackId = current.id; track = current; startedAt = System.currentTimeMillis() / 1000L
            lastPosition = state.positionMs
            val duration = state.durationMs.takeIf { it > 0 } ?: current.durationMs
            if (nowPlaying && duration > 30_000L && current.artist.isNotBlank() && current.title.isNotBlank()) {
                sentNowPlaying = true
                api.updateNowPlaying(current, session)
            }
            return@withLock
        }
        if (current == null) { finish(session); reset(); return@withLock }
        if (state.isPlaying) listened += (state.positionMs - lastPosition).coerceIn(0L, 5_000L)
        lastPosition = state.positionMs
        val duration = state.durationMs.takeIf { it > 0 } ?: current.durationMs
        if (!scrobbled && duration > 30_000L && eligible(duration, listened)) {
            scrobbled = true
            api.scrobble(current, session, startedAt)
        }
    }

    private suspend fun finish(session: String) {
        val current = track ?: return
        val duration = current.durationMs
        if (!scrobbled && duration > 30_000L && eligible(duration, listened)) {
            scrobbled = true
            api.scrobble(current, session, startedAt)
        }
    }

    private fun reset() {
        trackId = null; track = null; startedAt = 0L; lastPosition = 0L
        listened = 0L; sentNowPlaying = false; scrobbled = false
    }

    private companion object {
        fun eligible(duration: Long, played: Long): Boolean =
            duration > 30_000L && played >= minOf(duration / 2L, 240_000L)
    }
}
