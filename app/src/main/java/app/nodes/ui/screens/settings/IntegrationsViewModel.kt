/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.core.integrations.IntegrationSecrets
import app.nodes.core.integrations.IntegrationSettings
import app.nodes.core.integrations.Pkce
import app.nodes.core.integrations.discord.DiscordPresence
import app.nodes.core.integrations.lastfm.LastFmClient
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyAuth
import app.nodes.core.integrations.spotify.SpotifyCanvas
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the Integrations screen draws, in one snapshot. */
data class IntegrationsUiState(
    val settings: IntegrationSettings = IntegrationSettings(),
    val lastFmConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val spotifyName: String? = null,
    val discordConnected: Boolean = false,
    val canvasConnected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    /** Set once per tap; the screen opens it and calls [IntegrationsViewModel.onAuthUrlOpened]. */
    val authUrl: String? = null,
    /** True when the consent page opens in the app's own sheet instead of a browser. */
    val authInsideApp: Boolean = false,
)

/**
 * The settings screen's only state holder: two OAuth flows, one password
 * login, and the switches that configure what the bridges send.
 *
 * The OAuth redirect arrives on a [IntegrationRedirects] flow that outlives a
 * configuration change, so the verifier and state are kept here as plain
 * fields and cleared as soon as the code is exchanged. A redirect that does
 * not match the pending flow is ignored, which is what makes a stale browser
 * tab harmless.
 */
@HiltViewModel
class IntegrationsViewModel @Inject constructor(
    private val prefs: IntegrationPreferences,
    private val secrets: IntegrationSecrets,
    private val lastFm: LastFmClient,
    private val spotify: SpotifyAuth,
    private val spotifyApi: SpotifyApi,
    private val canvas: SpotifyCanvas,
    private val discord: DiscordPresence,
    private val redirects: IntegrationRedirects,
) : ViewModel() {

    private val _state = MutableStateFlow(IntegrationsUiState())
    val state = _state.asStateFlow()

    private var pendingVerifier: String? = null
    private var pendingState: String? = null
    private var pendingService: String? = null
    private var pendingLastFmToken: String? = null

    init {
        viewModelScope.launch {
            prefs.flow.collect { settings -> _state.update { it.copy(settings = settings) } }
        }
        viewModelScope.launch {
            redirects.results.collect(::handleRedirect)
        }
        refreshConnections()
    }

    private fun refreshConnections() {
        _state.update {
            it.copy(
                lastFmConnected = secrets.get(IntegrationSecrets.LASTFM_SESSION) != null,
                spotifyConnected = spotify.isConnected,
                discordConnected = discord.isAuthorized,
                canvasConnected = secrets.get(IntegrationSecrets.SPOTIFY_SP_DC) != null,
                spotifyName = it.spotifyName,
            )
        }
        if (spotify.isConnected && _state.value.spotifyName == null) {
            viewModelScope.launch {
                // Best effort: the name is cosmetic, a revoked token just
                // leaves it blank and the Library rail stays empty.
                runCatching { spotifyApi.account() }.getOrNull()?.let { account ->
                    _state.update { it.copy(spotifyName = account.displayName) }
                }
            }
        }
    }

    fun loginLastFm(username: String, password: String) {
        if (username.isBlank() || password.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            lastFm.mobileSession(username.trim(), password).fold(
                onSuccess = { session ->
                    secrets.put(IntegrationSecrets.LASTFM_SESSION, session)
                    prefs.setLastFmUsername(username.trim())
                    _state.update { it.copy(busy = false, lastFmConnected = true) }
                },
                onFailure = { error ->
                    _state.update { it.copy(busy = false, error = error.message) }
                },
            )
        }
    }

    fun logoutLastFm() {
        secrets.clear(IntegrationSecrets.LASTFM_SESSION)
        viewModelScope.launch { prefs.setLastFmUsername("") }
        refreshConnections()
    }

    fun connectSpotify() {
        if (!spotify.isConfigured) {
            _state.update { it.copy(error = "Spotify sign-in needs SPOTIFY_CLIENT_ID in local.properties.") }
            return
        }
        val verifier = Pkce.randomString()
        val state = Pkce.randomString(16)
        pendingVerifier = verifier
        pendingState = state
        pendingService = SPOTIFY
        _state.update {
            it.copy(authUrl = spotify.authorizeUrl(verifier, state), authInsideApp = false, error = null)
        }
    }

    /**
     * Last.fm's own web sign-in: no password leaves the listener's keyboard, and
     * the grant page opens in the same sheet Discord uses.
     */
    fun connectLastFm() {
        if (!lastFm.isConfigured) {
            _state.update {
                it.copy(error = "Last.fm sign-in needs LASTFM_API_KEY and LASTFM_API_SECRET in local.properties.")
            }
            return
        }
        pendingVerifier = null
        pendingState = null
        pendingService = LASTFM
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            lastFm.requestToken().fold(
                onSuccess = { token ->
                    if (pendingService == LASTFM) {
                        pendingLastFmToken = token
                        _state.update {
                            it.copy(
                                authUrl = lastFm.authorizeUrl(token),
                                authInsideApp = true,
                                busy = false,
                            )
                        }
                    }
                },
                onFailure = { failure ->
                    pendingService = null
                    _state.update { it.copy(busy = false, error = failure.message) }
                },
            )
        }
    }

    fun connectDiscord() {
        if (!discord.isConfigured) {
            _state.update { it.copy(error = "Discord sign-in needs DISCORD_APP_ID in local.properties.") }
            return
        }
        val verifier = Pkce.randomString()
        val state = Pkce.randomString(16)
        pendingVerifier = verifier
        pendingState = state
        pendingService = DISCORD
        _state.update {
            it.copy(authUrl = discord.authorizeUrl(verifier, state), authInsideApp = true, error = null)
        }
    }

    /** A consent page was handed to the system browser instead of the sheet. */
    fun onAuthUrlOpened() {
        _state.update { it.copy(authUrl = null) }
    }

    /** The sheet was closed without a grant; the pending flow is dropped. */
    fun cancelAuth() {
        _state.update { it.copy(authUrl = null, authInsideApp = false) }
        pendingVerifier = null
        pendingState = null
        pendingService = null
        pendingLastFmToken = null
    }

    /** A redirect the sheet intercepted before the WebView could load it. */
    fun onAuthRedirect(uri: Uri) {
        handleRedirect(uri)
    }

    private fun handleRedirect(uri: Uri) {
        val service = serviceOf(uri) ?: return
        if (service != pendingService) return
        _state.update { it.copy(authUrl = null, authInsideApp = false) }
        if (service == LASTFM) {
            finishLastFm(uri)
            return
        }
        val error = uri.getQueryParameter("error")
        if (error != null) {
            pendingVerifier = null
            pendingState = null
            pendingService = null
            _state.update { it.copy(error = uri.getQueryParameter("error_description") ?: error) }
            return
        }
        if (uri.getQueryParameter("state") != pendingState) return
        val code = uri.getQueryParameter("code") ?: return
        val verifier = pendingVerifier ?: return
        pendingVerifier = null
        pendingState = null
        pendingService = null

        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            val result = when (service) {
                SPOTIFY -> spotify.exchange(code, verifier)
                DISCORD -> discord.exchange(code, verifier)
                else -> null
            } ?: return@launch
            result.fold(
                onSuccess = {
                    _state.update { it.copy(busy = false) }
                    refreshConnections()
                },
                onFailure = { failure ->
                    _state.update { it.copy(busy = false, error = failure.message) }
                },
            )
        }
    }

    /** The redirect the sheet caught, named the way the pending flow is. */
    private fun serviceOf(uri: Uri): String? {
        if (uri.scheme == IntegrationRedirects.SCHEME) return uri.pathSegments.firstOrNull()
        return if (uri.toString().startsWith(IntegrationRedirects.LASTFM_REDIRECT)) LASTFM else null
    }

    /** Last.fm's callback carries a token; the session key comes from the API. */
    private fun finishLastFm(uri: Uri) {
        val token = uri.getQueryParameter("token") ?: return
        if (token != pendingLastFmToken) return
        pendingService = null
        pendingLastFmToken = null
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            lastFm.webSession(token).fold(
                onSuccess = { session ->
                    secrets.put(IntegrationSecrets.LASTFM_SESSION, session.key)
                    if (session.username.isNotBlank()) prefs.setLastFmUsername(session.username)
                    _state.update { it.copy(busy = false) }
                    refreshConnections()
                },
                onFailure = { failure ->
                    _state.update { it.copy(busy = false, error = failure.message) }
                },
            )
        }
    }

    fun logoutSpotify() {
        spotify.logout()
        _state.update { it.copy(spotifyName = null) }
        refreshConnections()
    }

    fun logoutDiscord() {
        discord.logout()
        refreshConnections()
    }

    /**
     * The Canvas login is a WebView at Spotify's own sign-in page; the cookie
     * it leaves behind is read by the sheet and handed here. Trimmed and
     * rejected when it clearly is not a session value.
     */
    fun saveCanvasCookie(raw: String?) {
        val cookie = raw?.trim().orEmpty()
        if (cookie.length < 20 || cookie.contains(';') || cookie.any { it.isWhitespace() }) {
            _state.update { it.copy(error = "That did not look like a Spotify session cookie.") }
            return
        }
        secrets.put(IntegrationSecrets.SPOTIFY_SP_DC, cookie)
        canvas.invalidate()
        refreshConnections()
    }

    fun forgetCanvasCookie() {
        secrets.clear(IntegrationSecrets.SPOTIFY_SP_DC)
        canvas.invalidate()
        refreshConnections()
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun setScrobbling(value: Boolean) = viewModelScope.launch { prefs.setLastFmScrobbling(value) }
    fun setNowPlaying(value: Boolean) = viewModelScope.launch { prefs.setLastFmNowPlaying(value) }
    fun setSpotifyLibrary(value: Boolean) = viewModelScope.launch { prefs.setSpotifyPlaylistsInLibrary(value) }
    fun setSpotifyHome(value: Boolean) = viewModelScope.launch { prefs.setSpotifyRecommendationsOnHome(value) }
    fun setCanvasEnabled(value: Boolean) = viewModelScope.launch { prefs.setSpotifyCanvas(value) }
    fun setDiscordPresence(value: Boolean) = viewModelScope.launch { prefs.setDiscordPresence(value) }

    private companion object {
        const val SPOTIFY = "spotify"
        const val DISCORD = "discord"
        const val LASTFM = "lastfm"
    }
}
