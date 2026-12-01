/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.lastfm

import android.net.Uri
import app.nodes.BuildConfig
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.core.integrations.IntegrationSecrets
import app.nodes.core.integrations.IntegrationSettings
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
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Last.fm's scrobbling API, signed the way their documentation describes.
 *
 * Every call is a POST to the same endpoint with the same shape: `method`, the
 * key, the parameters, and an `api_sig` that is the MD5 of every parameter
 * name and value in alphabetical order followed by the shared secret. The
 * JSON body is parsed by hand rather than modelled: the response is a handful
 * of fields and an `error` code, and a serialization schema would have to grow
 * every time an endpoint answers with something new.
 *
 * The shared secret is compiled into the APK because a client-side signature
 * has no other option; that is a known constraint of Last.fm's auth model and
 * the reason the app never stores the user's Last.fm password.
 */
@Singleton
class LastFmClient @Inject constructor(
    private val client: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val isConfigured: Boolean
        get() = BuildConfig.LASTFM_API_KEY.isNotBlank() && BuildConfig.LASTFM_API_SECRET.isNotBlank()

    /**
     * Last.fm's web sign-in: the listener grants access on last.fm's own page
     * and the redirect carries a token, which [webSession] turns into the same
     * session key the password flow produces. No password ever reaches the app.
     */
    suspend fun requestToken(): Result<String> = call(
        "auth.getToken",
        emptyMap(),
        signed = true,
    ).mapCatching { body ->
        body["token"]?.jsonPrimitive?.contentOrNull ?: error("no token in the response")
    }

    /** The grant page for [token]; the redirect appends that same token back. */
    fun authorizeUrl(token: String): String = Uri.parse(AUTHORIZE)
        .buildUpon()
        .appendQueryParameter("api_key", BuildConfig.LASTFM_API_KEY)
        .appendQueryParameter("token", token)
        .appendQueryParameter("cb", IntegrationRedirects.LASTFM_REDIRECT)
        .build()
        .toString()

    suspend fun webSession(token: String): Result<LastFmSession> = call(
        "auth.getSession",
        mapOf("token" to token),
        signed = true,
    ).mapCatching { body ->
        val session = body["session"]?.jsonObject ?: error("no session in the response")
        LastFmSession(
            key = session["key"]?.jsonPrimitive?.contentOrNull ?: error("no session key"),
            username = session["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    /** Exchanges a username and password for the session key the rest of the API needs. */
    suspend fun mobileSession(username: String, password: String): Result<String> = call(
        "auth.getMobileSession",
        mapOf("username" to username, "password" to password),
        signed = true,
    ).mapCatching { body ->
        body["session"]?.jsonObject?.get("key")?.jsonPrimitive?.contentOrNull
            ?: error(body["message"]?.jsonPrimitive?.contentOrNull ?: "no session in the response")
    }

    suspend fun updateNowPlaying(track: Track, session: String): Result<Unit> = call(
        "track.updateNowPlaying",
        trackParams(track) + mapOf("sk" to session),
        signed = true,
    ).map { }

    suspend fun scrobble(track: Track, session: String, startedAtSeconds: Long): Result<Unit> = call(
        "track.scrobble",
        trackParams(track) + mapOf(
            "sk" to session,
            "timestamp" to startedAtSeconds.toString(),
        ),
        signed = true,
    ).map { }

    suspend fun setLoved(track: Track, loved: Boolean, session: String): Result<Unit> = call(
        if (loved) "track.love" else "track.unlove",
        trackParams(track) + mapOf("sk" to session),
        signed = true,
    ).map { }

    private fun trackParams(track: Track): Map<String, String> = buildMap {
        put("artist", track.artist)
        put("track", track.title)
        track.album?.takeIf { it.isNotBlank() }?.let { put("album", it) }
        if (track.durationMs > 0L) put("duration", (track.durationMs / 1000L).toString())
    }

    private suspend fun call(
        method: String,
        params: Map<String, String>,
        signed: Boolean,
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("Last.fm is not configured in this build"))
        }
        val all = params + mapOf("method" to method, "api_key" to BuildConfig.LASTFM_API_KEY)
        val form = FormBody.Builder().apply {
            all.forEach { (key, value) -> add(key, value) }
            add("format", "json")
            if (signed) add("api_sig", signature(all))
        }.build()
        val request = Request.Builder()
            .url(ENDPOINT)
            .post(form)
            .build()
        runCatching {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val body = json.parseToJsonElement(text).jsonObject
                val error = body["error"]?.jsonPrimitive?.contentOrNull
                if (error != null) {
                    error(body["message"]?.jsonPrimitive?.contentOrNull ?: "Last.fm error $error")
                }
                body
            }
        }
    }

    /** `md5(sortedKeyValuePairs + sharedSecret)`, Last.fm's exact recipe. */
    private fun signature(params: Map<String, String>): String {
        val builder = StringBuilder()
        params.toSortedMap().forEach { (key, value) -> builder.append(key).append(value) }
        builder.append(BuildConfig.LASTFM_API_SECRET)
        val digest = MessageDigest.getInstance("MD5").digest(builder.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val AUTHORIZE = "https://www.last.fm/api/auth/"
        const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
    }
}

/** What a web sign-in yields: the scrobbling key and the name to show. */
data class LastFmSession(val key: String, val username: String)

/**
 * Decides when a track has been listened to enough to scrobble, and talks to
 * [LastFmClient] when it has.
 *
 * The counter is fed from the player's own position, not a wall clock: pausing
 * simply stops adding, seeking backwards adds nothing, and a skipped track
 * never reaches the threshold. That is Last.fm's own rule expressed in the
 * player's terms - a track counts after `min(percent of duration, cap)`, and
 * never when it is shorter than [IntegrationSettings.scrobbleMinSeconds].
 *
 * One state machine, one mutex: the bridge feeds it from a single collector,
 * so the only contention is a track change racing the previous scrobble.
 */
@Singleton
class LastFmScrobbler @Inject constructor(
    private val client: LastFmClient,
    private val secrets: IntegrationSecrets,
) {
    private val mutex = Mutex()

    private var trackId: String? = null
    private var currentTrack: Track? = null
    private var currentDurationMs: Long = 0L
    private var startedAtSeconds: Long = 0L
    private var listenedMs: Long = 0L
    private var lastPositionMs: Long = 0L
    private var nowPlayingSent: Boolean = false
    private var scrobbled: Boolean = false

    /**
     * Called for every player state the bridge sees. Cheap when Last.fm is off:
     * nothing is read and no request is made.
     */
    suspend fun onState(state: PlayerUiState, settings: IntegrationSettings) {
        mutex.withLock {
            val session = secrets.get(IntegrationSecrets.LASTFM_SESSION)
            if (!settings.lastFmScrobbling || session == null || !client.isConfigured) {
                reset()
                return
            }

            val track = state.current
            if (track == null) {
                finish(settings, session)
                reset()
                return
            }

            if (track.id != trackId) {
                finish(settings, session)
                start(track, state, settings, session)
                return
            }

            if (state.isPlaying) {
                // The step between two state emissions; clamp so a seek or a
                // resumed session cannot bank minutes in one tick.
                val delta = (state.positionMs - lastPositionMs).coerceIn(0L, MAX_TICK_MS)
                listenedMs += delta
            }
            lastPositionMs = state.positionMs

            val duration = durationOf(track, state)
            if (!scrobbled && isEligible(track, duration, settings) && listenedMs >= thresholdMs(duration, settings)) {
                scrobbled = true
                client.scrobble(track, session, startedAtSeconds)
            }
        }
    }

    private suspend fun start(
        track: Track,
        state: PlayerUiState,
        settings: IntegrationSettings,
        session: String,
    ) {
        trackId = track.id
        currentTrack = track
        currentDurationMs = durationOf(track, state)
        startedAtSeconds = System.currentTimeMillis() / 1000L
        listenedMs = 0L
        lastPositionMs = state.positionMs
        nowPlayingSent = false
        scrobbled = false

        val duration = currentDurationMs
        if (settings.lastFmNowPlaying && isEligible(track, duration, settings) && track.artist.isNotBlank() && track.title.isNotBlank()) {
            nowPlayingSent = true
            client.updateNowPlaying(track, session)
        }
    }

    private suspend fun finish(settings: IntegrationSettings, session: String) {
        val track = currentTrack ?: return
        if (scrobbled) return
        if (!isEligible(track, currentDurationMs, settings)) return
        if (listenedMs < thresholdMs(currentDurationMs, settings)) return
        scrobbled = true
        client.scrobble(track, session, startedAtSeconds)
    }

    private fun reset() {
        trackId = null
        currentTrack = null
        currentDurationMs = 0L
        listenedMs = 0L
        lastPositionMs = 0L
        nowPlayingSent = false
        scrobbled = false
    }

    private fun isEligible(track: Track, durationMs: Long, settings: IntegrationSettings): Boolean {
        if (track.artist.isBlank() || track.title.isBlank()) return false
        return durationMs >= settings.scrobbleMinSeconds * 1000L
    }

    private fun thresholdMs(durationMs: Long, settings: IntegrationSettings): Long {
        val percent = durationMs * settings.scrobblePercent / 100L
        val cap = settings.scrobbleCapSeconds * 1000L
        val threshold = if (percent in 1 until cap) percent else cap
        return threshold.coerceAtLeast(1L)
    }

    private fun durationOf(track: Track, state: PlayerUiState): Long =
        state.durationMs.takeIf { it > 0L } ?: track.durationMs

    private companion object {
        const val MAX_TICK_MS = 5_000L
    }
}
