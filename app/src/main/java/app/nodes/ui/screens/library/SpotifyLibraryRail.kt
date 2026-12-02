/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nodes.R
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyPlaylist
import app.nodes.core.model.SourceResult
import app.nodes.core.source.SourceRegistry
import app.nodes.core.model.Track
import app.nodes.playback.PlaybackController
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialWhite
import app.nodes.ui.screens.settings.SettingsValueRow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class SpotifyRailState(
    val enabled: Boolean = false,
    val connected: Boolean = false,
    val loading: Boolean = false,
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class SpotifyRailViewModel @Inject constructor(
    prefs: IntegrationPreferences,
    private val api: SpotifyApi,
    private val sources: SourceRegistry,
    private val playback: PlaybackController,
) : ViewModel() {
    private val _state = MutableStateFlow(SpotifyRailState())
    val state = _state.asStateFlow()
    private var clientId = ""

    init {
        viewModelScope.launch {
            prefs.flow.collect { settings ->
                clientId = settings.spotifyClientId
                val connected = settings.spotifyConnected
                _state.value = _state.value.copy(enabled = connected, connected = connected)
                if (connected) load()
            }
        }
    }

    private var lastLoadedClientId: String? = null

    private fun load() = viewModelScope.launch {
        if (lastLoadedClientId == clientId && _state.value.playlists.isNotEmpty()) return@launch
        _state.value = _state.value.copy(loading = true)
        val result = api.playlists(clientId)
        val playlists = result.getOrNull().orEmpty()
        _state.value = _state.value.copy(
            loading = false,
            connected = result.isSuccess,
            playlists = playlists,
        )
        if (result.isSuccess) lastLoadedClientId = clientId
    }

    fun play(playlist: SpotifyPlaylist) = viewModelScope.launch {
        if (_state.value.busy) return@launch
        _state.value = _state.value.copy(busy = true, message = null)
        val source = sources.primary()
        val rows = api.playlistTracks(clientId, playlist.id).getOrNull().orEmpty()
        val tracks = rows.mapNotNull { item ->
            val candidates = (source.search("${item.title} ${item.artist}", 8) as? SourceResult.Success)?.data.orEmpty()
            val title = normalize(item.title)
            val artist = normalize(item.artist.substringBefore(','))
            candidates.firstOrNull { candidate ->
                normalize(candidate.title) == title && normalize(candidate.artist).contains(artist)
            }
        }
        _state.value = _state.value.copy(busy = false)
        if (tracks.isEmpty()) _state.value = _state.value.copy(message = "no-match")
        else playback.playNow(tracks.first(), tracks)
    }

    private fun normalize(value: String) = value.lowercase().filter(Char::isLetterOrDigit)
}

@Composable
fun SpotifyLibraryRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.connected && !state.loading) return
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(
            stringResource(R.string.library_spotify_section),
            style = MaterialTheme.typography.titleMedium,
            color = SpartialWhite,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (state.loading) Text(
            stringResource(R.string.integrations_working),
            color = SpartialGreyDim,
            modifier = Modifier.padding(16.dp),
        )
        state.playlists.forEach { playlist ->
            SettingsValueRow(
                title = playlist.name,
                subtitle = stringResource(R.string.integrations_spotify_import_action),
                icon = Icons.Rounded.MusicNote,
                onClick = { viewModel.play(playlist) },
            )
        }
        if (state.busy) Text(stringResource(R.string.integrations_working), color = SpartialGrey, modifier = Modifier.padding(16.dp))
        if (state.message == "no-match") Text(stringResource(R.string.spotify_match_failed), color = SpartialGrey, modifier = Modifier.padding(16.dp))
    }
}

@Composable
fun SpotifyHomeRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    // Official Spotify no longer exposes recommendations to third-party apps.
    // The feature intentionally renders nothing rather than infer or scrape them.
}
