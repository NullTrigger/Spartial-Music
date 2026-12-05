/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.BuildConfig
import app.nodes.core.cover.CoverResolver
import app.nodes.core.data.LibraryRepository
import app.nodes.core.integrations.IntegrationCallback
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.IntegrationSettings
import app.nodes.core.integrations.IntegrationVault
import app.nodes.core.integrations.lastfm.LastFmClient
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyTrack
import app.nodes.core.source.SourceRegistry
import app.nodes.core.model.SourceResult
import app.nodes.core.model.Track
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the official browser-based integration screen displays. */
data class IntegrationsUiState(
    val settings: IntegrationSettings = IntegrationSettings(),
    val lastFmConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val playlists: List<ImportedPlaylistChoice> = emptyList(),
    val importedCount: Int? = null,
)

/** One request to open the sign-in page in its own activity. */
data class AuthRequest(val url: String, val service: IntegrationService)

data class ImportedPlaylistChoice(val id: String, val name: String)

@HiltViewModel
class IntegrationsViewModel @Inject constructor(
    private val prefs: IntegrationPreferences,
    private val vault: IntegrationVault,
    private val redirect: IntegrationRedirect,
    private val lastFm: LastFmClient,
    private val spotify: SpotifyApi,
    private val covers: CoverResolver,
    private val library: LibraryRepository,
    private val sources: SourceRegistry,
) : ViewModel() {
    private val _state = MutableStateFlow(IntegrationsUiState())
    val state = _state.asStateFlow()

    /** Sign-in page requests, consumed by the screen's activity launcher. */
    val authRequests = MutableSharedFlow<AuthRequest>(extraBufferCapacity = 1)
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
                spotifyConnected = _state.value.settings.spotifyConnected && spotify.isConnected(),
            )
        }
    }

    /** The password route: Last.fm's own auth.getMobileSession, sent once over HTTPS. */
    fun connectLastFmPassword(username: String, password: String) {
        if (!lastFm.isConfigured) {
            _state.update { it.copy(error = "Last.fm API credentials are not configured in this build.") }
            return
        }
        if (username.isBlank() || password.isBlank()) {
            _state.update { it.copy(error = "Enter your Last.fm username and password.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, message = null) }
            lastFm.mobileSession(username.trim(), password).fold(
                onSuccess = { session ->
                    val stored = vault.save(IntegrationService.LASTFM, "session", session.key)
                    if (stored) prefs.setLastFm(session.username)
                    _state.update {
                        it.copy(busy = false, error = if (stored) null else "Encrypted storage is unavailable.")
                    }
                    refreshConnectionState()
                },
                onFailure = {
                    _state.update { it.copy(busy = false, error = "Last.fm sign-in failed. Check the username and password.") }
                },
            )
        }
    }

    fun connectSpotify() {
        // The Spotify web session needs no app registration: the listener signs
        // in on Spotify's own page inside the app and the session cookie is
        // kept encrypted. Unofficial; it can break without notice.
        authRequests.tryEmit(AuthRequest(SpotifyApi.WEB_LOGIN, IntegrationService.SPOTIFY))
    }

    /** The sign-in page finished and the web session is in the cookie store. */
    fun onSpotifyWebSession() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            // Right after a sign-in - a Google verification flow especially -
            // the cookie or the first token mint can briefly fail. Retry the
            // capture for a few seconds before giving up, and on total
            // failure keep the stored session: a retry then succeeds without
            // signing in again. Only Disconnect deletes it.
            var account: String? = null
            var attempts = 0
            while (account == null && attempts < 6) {
                attempts++
                account = if (spotify.captureWebSession()) spotify.accountName() else null
                if (account == null) kotlinx.coroutines.delay(500L)
            }
            val name = account
            if (name == null) {
                _state.update {
                    it.copy(busy = false, error = "Spotify sign-in failed. Please sign in again.")
                }
                return@launch
            }
            covers.invalidateAll()
            prefs.setSpotifyConnected(name)
            _state.update { it.copy(busy = false, spotifyConnected = true) }
            loadPlaylists()
        }
    }

    /**
     * The paste route, for devices where the sign-in page will not paint: a
     * hand-copied `sp_dc` value, validated by minting a real token with it
     * before the account is marked connected. Nothing is logged.
     */
    fun connectSpotifySession(value: String) {
        viewModelScope.launch {
            val trimmed = value.trim()
            if (trimmed.length < 20) {
                _state.update { it.copy(error = "That does not look like a Spotify session value.") }
                return@launch
            }
            _state.update { it.copy(busy = true, error = null) }
            val account = if (spotify.storeSession(trimmed)) spotify.accountName() else null
            if (account == null) {
                spotify.disconnect()
                covers.invalidateAll()
                prefs.disconnectSpotify()
                _state.update {
                    it.copy(busy = false, spotifyConnected = false, error = "Spotify rejected that session value. Check it and try again.")
                }
                return@launch
            }
            covers.invalidateAll()
            prefs.setSpotifyConnected(account)
            _state.update { it.copy(busy = false, spotifyConnected = true) }
            loadPlaylists()
        }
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
                    authRequests.tryEmit(AuthRequest(lastFm.authorizeUrl(token, currentState), IntegrationService.LASTFM))
                },
                onFailure = {
                    redirect.cancel(IntegrationService.LASTFM)
                    _state.update { it.copy(busy = false, error = "Could not start Last.fm sign-in.") }
                },
            )
        }
    }

    /** The sign-in page finished and fed its callback through the redirect. */
    fun dismissAuth() {
        lastFmAuthToken = null
    }

    fun cancelAuth() {
        redirect.cancel(IntegrationService.LASTFM)
        lastFmAuthToken = null
    }

    private fun handleRedirect(callback: IntegrationCallback) {
        if (callback.service != IntegrationService.LASTFM) return
        val error = callback.uri.getQueryParameter("error")
        if (error != null) {
            _state.update { it.copy(busy = false, error = "Authorization was declined.") }
            return
        }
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

    fun disconnectLastFm() = viewModelScope.launch {
        vault.clearService(IntegrationService.LASTFM)
        prefs.disconnectLastFm()
        refreshConnectionState()
    }

    fun disconnectSpotify() = viewModelScope.launch {
        spotify.disconnect()
        covers.invalidateAll()
        prefs.disconnectSpotify()
        _state.update { it.copy(playlists = emptyList(), spotifyConnected = false) }
    }

    fun setScrobbling(value: Boolean) = viewModelScope.launch { prefs.setLastFmScrobbling(value) }
    fun setNowPlaying(value: Boolean) = viewModelScope.launch { prefs.setLastFmNowPlaying(value) }

    fun loadPlaylists() = viewModelScope.launch {
        _state.update { it.copy(busy = true, error = null, message = null) }
        spotify.playlists().fold(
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
        _state.update { it.copy(busy = true, error = null, message = null, importedCount = null) }
        val remote = spotify.playlistTracks(choice.id).getOrElse {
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
