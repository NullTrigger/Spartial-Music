/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.BuildConfig
import app.nodes.core.data.LibraryRepository
import app.nodes.core.integrations.IntegrationCallback
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationSettings
import app.nodes.core.integrations.IntegrationVault
import app.nodes.core.integrations.Pkce
import app.nodes.core.integrations.lastfm.LastFmClient
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyTrack
import app.nodes.core.source.SourceRegistry
import app.nodes.core.model.SourceResult
import app.nodes.core.model.Track
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the official browser-based integration screen displays. */
data class IntegrationsUiState(
    val settings: IntegrationSettings = IntegrationSettings(),
    val lastFmConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val authUrl: String? = null,
    val authService: IntegrationService? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val playlists: List<ImportedPlaylistChoice> = emptyList(),
    val importedCount: Int? = null,
)

data class ImportedPlaylistChoice(val id: String, val name: String)

@HiltViewModel
class IntegrationsViewModel @Inject constructor(
    private val prefs: IntegrationPreferences,
    private val vault: IntegrationVault,
    private val redirect: IntegrationRedirect,
    private val lastFm: LastFmClient,
    private val spotify: SpotifyApi,
    private val library: LibraryRepository,
    private val sources: SourceRegistry,
) : ViewModel() {
    private val _state = MutableStateFlow(IntegrationsUiState())
    val state = _state.asStateFlow()
    private var verifier: String? = null
    private var lastFmAuthToken: String? = null

    init {
        viewModelScope.launch {
            prefs.flow.collect { settings ->
                _state.update { it.copy(settings = settings) }
                refreshConnectionState()
            }
        }
        viewModelScope.launch {
            redirect.results.collect { service ->
                redirect.consume(service)?.let(::handleRedirect)
            }
        }
        IntegrationService.entries.forEach { service ->
            redirect.consume(service)?.let(::handleRedirect)
        }
    }

    private fun refreshConnectionState() {
        _state.update { current ->
            current.copy(
                lastFmConnected = vault.read(IntegrationService.LASTFM, "session") != null,
                spotifyConnected = _state.value.settings.spotifyConnected &&
                    vault.read(IntegrationService.SPOTIFY, "refresh") != null,
            )
        }
    }

    fun setSpotifyClientId(value: String) = viewModelScope.launch {
        prefs.setSpotifyClientId(value.trim())
    }

    fun connectLastFm() {
        if (!lastFm.isConfigured) {
            _state.update { it.copy(error = "Last.fm API credentials are not configured in this build.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, message = null) }
            lastFm.requestAuthToken().fold(
                onSuccess = { token ->
                    lastFmAuthToken = token
                    val currentState = redirect.begin(IntegrationService.LASTFM)
                    _state.update {
                        it.copy(busy = false, authUrl = lastFm.authorizeUrl(token, currentState), authService = IntegrationService.LASTFM)
                    }
                },
                onFailure = {
                    redirect.cancel(IntegrationService.LASTFM)
                    _state.update { it.copy(busy = false, error = "Could not start Last.fm sign-in.") }
                },
            )
        }
    }

    fun connectSpotify() {
        val clientId = _state.value.settings.spotifyClientId.trim()
        if (clientId.isBlank()) {
            _state.update { it.copy(error = "Enter your Spotify app Client ID first.") }
            return
        }
        val state = redirect.begin(IntegrationService.SPOTIFY)
        val pkceVerifier = Pkce.randomVerifier()
        verifier = pkceVerifier
        _state.update {
            it.copy(
                authUrl = spotify.authorizeUrl(clientId, state, pkceVerifier),
                authService = IntegrationService.SPOTIFY,
                error = null,
                message = null,
            )
        }
    }

    /** Called by the in-app sign-in page when it reaches a spartial:// callback. */
    fun onBrowserRedirect(uri: Uri) {
        val accepted = redirect.accept(uri)
        _state.update {
            it.copy(
                authUrl = null,
                authService = null,
                error = if (accepted) it.error else "Sign-in could not be completed. Please try again.",
            )
        }
    }

    fun cancelAuth() {
        redirect.cancel(IntegrationService.LASTFM)
        redirect.cancel(IntegrationService.SPOTIFY)
        verifier = null
        lastFmAuthToken = null
        _state.update { it.copy(authUrl = null, authService = null) }
    }

    private fun handleRedirect(callback: IntegrationCallback) {
        val error = callback.uri.getQueryParameter("error")
        if (error != null) {
            verifier = null
            _state.update { it.copy(busy = false, error = "Authorization was declined.") }
            return
        }
        when (callback.service) {
            IntegrationService.LASTFM -> {
                val token = callback.uri.getQueryParameter("token") ?: return
                if (token != lastFmAuthToken) return
                lastFmAuthToken = null
                viewModelScope.launch {
                    _state.update { it.copy(busy = true, error = null) }
                    lastFm.getSession(token).fold(
                        onSuccess = { session ->
                            val stored = vault.save(IntegrationService.LASTFM, "session", session.key)
                            if (stored) prefs.setLastFm(session.username)
                            _state.update {
                                it.copy(busy = false, error = if (stored) null else "Encrypted storage is unavailable.")
                            }
                            refreshConnectionState()
                        },
                        onFailure = { _state.update { it.copy(busy = false, error = "Last.fm sign-in failed.") } },
                    )
                }
            }
            IntegrationService.SPOTIFY -> {
                val code = callback.uri.getQueryParameter("code") ?: return
                val codeVerifier = verifier ?: return
                verifier = null
                val clientId = _state.value.settings.spotifyClientId
                viewModelScope.launch {
                    _state.update { it.copy(busy = true, error = null) }
                    val connected = spotify.exchange(clientId, code, codeVerifier)
                    val account = if (connected) spotify.accountName(clientId) else null
                    if (connected && account != null) prefs.setSpotifyConnected(account)
                    _state.update {
                        it.copy(
                            busy = false,
                            spotifyConnected = connected,
                            error = if (connected) null else "Spotify sign-in failed. Check your Client ID and redirect URI.",
                        )
                    }
                    if (connected) loadPlaylists()
                }
            }
        }
    }

    fun disconnectLastFm() = viewModelScope.launch {
        vault.clearService(IntegrationService.LASTFM)
        prefs.disconnectLastFm()
        refreshConnectionState()
    }

    fun disconnectSpotify() = viewModelScope.launch {
        spotify.disconnect()
        prefs.disconnectSpotify()
        _state.update { it.copy(playlists = emptyList(), spotifyConnected = false) }
    }

    fun setScrobbling(value: Boolean) = viewModelScope.launch { prefs.setLastFmScrobbling(value) }
    fun setNowPlaying(value: Boolean) = viewModelScope.launch { prefs.setLastFmNowPlaying(value) }

    fun loadPlaylists() = viewModelScope.launch {
        val clientId = _state.value.settings.spotifyClientId
        _state.update { it.copy(busy = true, error = null, message = null) }
        val result = spotify.playlists(clientId)
        result.fold(
            onSuccess = { rows ->
                _state.update { it.copy(busy = false, playlists = rows.map { ImportedPlaylistChoice(it.id, it.name) }) }
            },
            onFailure = { _state.update { it.copy(busy = false, error = "Could not load Spotify playlists.") } },
        )
    }

    /**
     * Imports a Spotify playlist as a local playlist. Spotify provides only
     * metadata; each row is matched against the app's active catalogue and no
     * Spotify audio is played or downloaded.
     */
    fun importPlaylist(choice: ImportedPlaylistChoice) = viewModelScope.launch {
        val clientId = _state.value.settings.spotifyClientId
        _state.update { it.copy(busy = true, error = null, message = null, importedCount = null) }
        val remote = spotify.playlistTracks(clientId, choice.id).getOrElse {
            _state.update { s -> s.copy(busy = false, error = "Could not read that Spotify playlist.") }
            return@launch
        }
        val source = sources.byId(app.nodes.core.model.SourceId.YOUTUBE_MUSIC) ?: return@launch
        val matched = remote.mapNotNull { item -> matchTrack(source, item) }
        if (matched.isEmpty()) {
            _state.update { it.copy(busy = false, error = "No tracks in that playlist could be matched.") }
            return@launch
        }
        val playlist = library.createPlaylist(choice.name)
        matched.forEach { track ->
            library.addToPlaylist(playlist.id, track.copy(id = "spotify-import:${choice.id}:${track.id}"))
        }
        _state.update { it.copy(busy = false, importedCount = matched.size, message = choice.name) }
    }

    fun importPlaylistFile(fileName: String, content: String) = viewModelScope.launch {
        val parsed = runCatching { app.nodes.core.integrations.spotify.SpotifyPlaylistFile.parse(content) }
            .getOrElse {
                _state.update { state -> state.copy(error = "Spotify playlist file is not valid CSV.") }
                return@launch
            }
        val playlistName = fileName.substringBeforeLast('.').ifBlank { "Spotify playlist" }
        val source = sources.byId(app.nodes.core.model.SourceId.YOUTUBE_MUSIC) ?: return@launch
        _state.update { it.copy(busy = true, error = null, importedCount = null) }
        val matched = parsed.tracks.mapNotNull { entry ->
            matchTrack(source, SpotifyTrack(entry.title, entry.artist, entry.album, entry.durationMs ?: 0L))
        }
        if (matched.isEmpty()) {
            _state.update { it.copy(busy = false, error = "No tracks in that file could be matched.") }
            return@launch
        }
        val playlist = library.createPlaylist(playlistName)
        matched.forEach { library.addToPlaylist(playlist.id, it) }
        _state.update { it.copy(busy = false, importedCount = matched.size, message = playlistName) }
    }

    private suspend fun matchTrack(source: app.nodes.core.source.MusicSource, remote: SpotifyTrack): Track? {
        val results = (source.search("${remote.title} ${remote.artist}", limit = 10) as? SourceResult.Success)?.data
            ?: return null
        val wantedTitle = normalize(remote.title)
        val wantedArtist = normalize(remote.artist.substringBefore(','))
        return results.firstOrNull { candidate ->
            val title = normalize(candidate.title)
            val artist = normalize(candidate.artist)
            title == wantedTitle && (artist.contains(wantedArtist) || wantedArtist.contains(artist))
        }
    }

    private fun normalize(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    fun showError(message: String) = _state.update { it.copy(error = message) }

    fun dismissMessage() = _state.update { it.copy(error = null, message = null, importedCount = null) }
}
