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
    val lastFmConfigured: Boolean = false,
    val spotifyConfigured: Boolean = false,
    val discordConfigured: Boolean = false,
    val lastFmConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val spotifyName: String? = null,
    val discordConnected: Boolean = false,
    val canvasConnected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    /** Set once per tap; the screen opens it and calls [IntegrationsViewModel.onAuthUrlOpened]. */
    val authUrl: String? = null,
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
                lastFmConfigured = lastFm.isConfigured,
                spotifyConfigured = spotify.isConfigured,
                discordConfigured = discord.isConfigured,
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
        if (!spotify.isConfigured) return
        val verifier = Pkce.randomString()
        val state = Pkce.randomString(16)
        pendingVerifier = verifier
        pendingState = state
        pendingService = SPOTIFY
        _state.update { it.copy(authUrl = spotify.authorizeUrl(verifier, state), error = null) }
    }

    fun connectDiscord() {
        if (!discord.isConfigured) return
        val verifier = Pkce.randomString()
        val state = Pkce.randomString(16)
        pendingVerifier = verifier
        pendingState = state
        pendingService = DISCORD
        _state.update { it.copy(authUrl = discord.authorizeUrl(verifier, state), error = null) }
    }

    fun onAuthUrlOpened() {
        _state.update { it.copy(authUrl = null) }
    }

    private fun handleRedirect(uri: Uri) {
        val service = uri.pathSegments.firstOrNull() ?: return
        if (service != pendingService) return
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
    }
}
