/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
import app.nodes.ui.components.Artwork
import app.nodes.ui.components.SectionHeader
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialSpacing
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

/**
 * Spotify's own made-for-you playlists on Home. Spotify no longer offers
 * recommendations to third-party apps, so this shows only the playlists
 * Spotify makes for the listener, and nothing is inferred or scraped.
 */
@Composable
fun SpotifyHomeRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val madeForYou = state.playlists.filter { it.isMadeForYou }
    if (!state.connected || madeForYou.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 26.dp)) {
        SectionHeader(title = stringResource(R.string.home_spotify_section))
        LazyRow(
            contentPadding = PaddingValues(horizontal = SpartialSpacing.gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = madeForYou, key = { it.id }) { playlist ->
                Column(Modifier.width(150.dp).clickable { viewModel.play(playlist) }) {
                    Artwork(
                        artworkUri = playlist.artworkUrl,
                        title = playlist.name,
                        modifier = Modifier.size(150.dp),
                    )
                    Text(
                        playlist.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = SpartialWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        if (state.message == "no-match") Text(
            stringResource(R.string.spotify_match_failed),
            color = SpartialGrey,
            modifier = Modifier.padding(horizontal = SpartialSpacing.gutter, vertical = 6.dp),
        )
    }
}
