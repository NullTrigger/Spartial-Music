/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.discord

import android.net.Uri
import app.nodes.BuildConfig
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.core.integrations.IntegrationSecrets
import app.nodes.core.integrations.IntegrationSettings
import app.nodes.core.integrations.Pkce
import app.nodes.core.model.Track
import app.nodes.playback.PlayerUiState
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * "Listening to ..." on Discord, through the account's own gateway session.
 *
 * Discord ships no public presence SDK for Android, so this does what the
 * client does: the OAuth PKCE login grants `sdk.social_layer_presence`, the
 * resulting token opens a gateway WebSocket, and presence is pushed with
 * `op 3`. That scope is not part of Discord's documented app scopes - it is the
 * one the official social SDK asks for - so this is the second unofficial
 * integration in the app, recorded in PRIVACY.md, and every failure here just
 * means no presence.
 *
 * The socket is started lazily on the first track and closed when Discord is
 * disconnected or the app stops. Heartbeats are sent from the interval the
 * gateway's HELLO carries, and a dropped connection is retried with a fixed
 * delay rather than a storm.
 */
@Singleton
class DiscordPresence @Inject constructor(
    private val client: OkHttpClient,
    private val secrets: IntegrationSecrets,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lock = Any()
    private var socket: WebSocket? = null
    private var heartbeat: Job? = null
    private var sequence: Int? = null
    private var pendingPresence: JsonObject? = null
    private var reconnectScheduled = false

    @Volatile private var connected = false

    val isConfigured: Boolean get() = BuildConfig.DISCORD_APP_ID.isNotBlank()
    val isAuthorized: Boolean get() = secrets.get(IntegrationSecrets.DISCORD_ACCESS) != null
    val isLive: Boolean get() = connected

    fun authorizeUrl(verifier: String, state: String): String =
        Uri.parse(AUTHORIZE)
            .buildUpon()
            .appendQueryParameter("client_id", BuildConfig.DISCORD_APP_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", IntegrationRedirects.DISCORD_REDIRECT)
            .appendQueryParameter("scope", "openid sdk.social_layer_presence")
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
            .appendQueryParameter("state", state)
            .appendQueryParameter("prompt", "consent")
            .build()
            .toString()

    suspend fun exchange(code: String, verifier: String): Result<Unit> {
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.DISCORD_APP_ID)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", IntegrationRedirects.DISCORD_REDIRECT)
            .add("code_verifier", verifier)
            .build()
        return tokenRequest(body)
    }

    private suspend fun refresh(): Boolean {
        val refreshToken = secrets.get(IntegrationSecrets.DISCORD_REFRESH) ?: return false
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.DISCORD_APP_ID)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .build()
        return tokenRequest(body).isSuccess
    }

    private suspend fun tokenRequest(body: FormBody): Result<Unit> = runCatching {
        val request = Request.Builder().url(TOKEN).post(body).build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            if (!response.isSuccessful || root == null) {
                error(root?.let { r -> r.stringOrNull("error_description") ?: r.stringOrNull("error") }
                    ?: "Discord login failed (HTTP ${response.code})")
            }
            val access = root.stringOrNull("access_token") ?: error("Discord login returned no token")
            val refresh = root.stringOrNull("refresh_token")
            val expiresIn = root.stringOrNull("expires_in")?.toLongOrNull() ?: 604_800L
            secrets.put(IntegrationSecrets.DISCORD_ACCESS, access)
            secrets.put(IntegrationSecrets.DISCORD_EXPIRES_AT, (System.currentTimeMillis() + expiresIn * 1000L).toString())
            if (refresh != null) secrets.put(IntegrationSecrets.DISCORD_REFRESH, refresh)
        }
    }

    fun logout() {
        disconnect()
        secrets.clear(IntegrationSecrets.DISCORD_ACCESS, IntegrationSecrets.DISCORD_REFRESH, IntegrationSecrets.DISCORD_EXPIRES_AT)
    }

    fun disconnect() {
        synchronized(lock) {
            heartbeat?.cancel()
            heartbeat = null
            socket?.close(1000, "Spartial signed out")
            socket = null
        }
        connected = false
    }

    /**
     * Called for every player state. Builds the activity from the templates,
     * stores it for a late connection, and pushes it when one is open.
     */
    fun onState(state: PlayerUiState, settings: IntegrationSettings) {
        if (!isConfigured || !isAuthorized) return
        val track = state.current
        if (track == null || !state.isPlaying) {
            // Clearing the presence on stop is what makes the status go away
            // instead of freezing on the last track.
            pendingPresence = null
            send(buildJsonObject {
                put("op", 3)
                putJsonObject("d") {
                    put("since", JsonNull)
                    putJsonArray("activities") {}
                    put("status", settings.discordStatus)
                    put("afk", false)
                }
            })
            return
        }
        if (!settings.discordPresence) return
        val presence = activity(track, state, settings)
        pendingPresence = presence
        send(presence)
        if (!connected) connect()
    }

    private fun activity(track: Track, state: PlayerUiState, settings: IntegrationSettings): JsonObject {
        val duration = state.durationMs.takeIf { it > 0L } ?: track.durationMs
        val now = System.currentTimeMillis()
        val start = now - state.positionMs.coerceAtLeast(0L)
        return buildJsonObject {
            put("op", 3)
            putJsonObject("d") {
                put("since", JsonNull)
                putJsonArray("activities") {
                    addJsonObject {
                        put("name", render(settings.discordDetailsTemplate, track).ifBlank { track.title })
                        put("type", settings.discordActivityType)
                        put("details", render(settings.discordStateTemplate, track).ifBlank { track.artist })
                        put("state", track.album ?: "Spartial Music")
                        putJsonObject("timestamps") {
                            put("start", start)
                            if (duration > 0L) put("end", start + duration)
                        }
                        putJsonObject("assets") {
                            put("large_text", track.album ?: track.title)
                        }
                        if (settings.discordButtonLabel.isNotBlank() && settings.discordButtonUrl.startsWith("http")) {
                            put("buttons", buildJsonArray {
                                addJsonObject {
                                    put("label", settings.discordButtonLabel.take(32))
                                    put("url", settings.discordButtonUrl)
                                }
                            })
                        }
                    }
                }
                put("status", settings.discordStatus)
                put("afk", false)
            }
        }
    }

    private fun render(template: String, track: Track): String = template
        .replace("{artist.name}", track.artist)
        .replace("{song.name}", track.title)
        .replace("{album.name}", track.album.orEmpty())
        .trim()

    private fun send(payload: JsonObject) {
        synchronized(lock) { socket }?.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    private fun connect() {
        synchronized(lock) {
            if (socket != null || reconnectScheduled) return
            val token = secrets.get(IntegrationSecrets.DISCORD_ACCESS) ?: return
            val request = Request.Builder().url(GATEWAY).build()
            socket = client.newWebSocket(request, Listener(token))
        }
    }

    private fun scheduleReconnect() {
        if (reconnectScheduled) return
        reconnectScheduled = true
        scope.launch {
            delay(RECONNECT_DELAY_MS)
            reconnectScheduled = false
            if (isAuthorized) connect()
        }
    }

    private inner class Listener(private var token: String) : WebSocketListener() {

        override fun onMessage(webSocket: WebSocket, text: String) {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            root["s"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()?.let { sequence = it }
            when (root["op"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()) {
                10 -> hello(webSocket, root)
                0 -> if (root.stringOrNull("t") == "READY") {
                    connected = true
                    pendingPresence?.let(::send)
                }
                7 -> scheduleReconnect()
                9 -> {
                    // Invalid session: a fresh identify is the only cure.
                    connected = false
                    scheduleReconnect()
                    webSocket.close(4000, "re-identify")
                }
            }
        }

        private fun hello(webSocket: WebSocket, root: JsonObject) {
            val interval = root["d"]?.jsonObject
                ?.stringOrNull("heartbeat_interval")?.toLongOrNull()
                ?: 41_250L
            heartbeat?.cancel()
            heartbeat = scope.launch {
                while (isActive) {
                    val beat = buildJsonObject {
                        put("op", 1)
                        put("d", sequence?.let { JsonPrimitive(it) } ?: JsonNull)
                    }
                    webSocket.send(json.encodeToString(JsonObject.serializer(), beat))
                    delay(interval)
                }
            }
            val identify = buildJsonObject {
                put("op", 2)
                putJsonObject("d") {
                    put("token", token)
                    putJsonObject("properties") {
                        put("os", "android")
                        put("browser", "Spartial Music")
                        put("device", "Spartial Music")
                    }
                    putJsonObject("presence") {
                        put("status", "online")
                        put("afk", false)
                    }
                    put("capabilities", 0)
                }
            }
            webSocket.send(json.encodeToString(JsonObject.serializer(), identify))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
            connected = false
            synchronized(lock) { if (socket === webSocket) socket = null }
            heartbeat?.cancel()
            // 4004 is "authentication failed"; a refresh is worth one try.
            if (response?.code == 4004) {
                scope.launch {
                    if (refresh()) {
                        token = secrets.get(IntegrationSecrets.DISCORD_ACCESS) ?: return@launch
                        connect()
                    } else {
                        logout()
                    }
                }
            } else {
                scheduleReconnect()
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            connected = false
            synchronized(lock) { if (socket === webSocket) socket = null }
            heartbeat?.cancel()
        }
    }

    private companion object {
        const val AUTHORIZE = "https://discord.com/oauth2/authorize"
        const val TOKEN = "https://discord.com/api/v10/oauth2/token"
        const val GATEWAY = "wss://gateway.discord.gg/?v=10&encoding=json"
        val RECONNECT_DELAY_MS = TimeUnit.SECONDS.toMillis(15)
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
