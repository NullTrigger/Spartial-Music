/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nodes.R
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.spotify.SpotifyContent
import app.nodes.core.integrations.spotify.SpotifyPlaylist
import app.nodes.playback.PlaybackController
import app.nodes.ui.theme.SpartialSurface
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialWhite
import coil.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Library rail shows what Spotify's account holds, not what it plays. */
data class SpotifyRailState(
    val libraryEnabled: Boolean = false,
    val homeEnabled: Boolean = false,
    val connected: Boolean = false,
    val loading: Boolean = false,
    val account: String? = null,
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val busyPlaylistId: String? = null,
    val message: String? = null,
) {
    val madeForYou: List<SpotifyPlaylist> get() = playlists.filter { it.isMadeForYou }
    val mine: List<SpotifyPlaylist> get() = playlists.filterNot { it.isMadeForYou }
}

@HiltViewModel
class SpotifyRailViewModel @Inject constructor(
    private val prefs: IntegrationPreferences,
    private val content: SpotifyContent,
    private val playback: PlaybackController,
) : ViewModel() {

    private val _state = MutableStateFlow(SpotifyRailState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            prefs.flow.collect { settings ->
                val wasEnabled = _state.value.libraryEnabled || _state.value.homeEnabled
                val nowEnabled = settings.spotifyPlaylistsInLibrary || settings.spotifyRecommendationsOnHome
                _state.update {
                    it.copy(
                        libraryEnabled = settings.spotifyPlaylistsInLibrary,
                        homeEnabled = settings.spotifyRecommendationsOnHome,
                    )
                }
                if (nowEnabled && !wasEnabled) load()
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null) }
            val playlists = runCatching { content.playlists() }.getOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    connected = playlists != null,
                    playlists = playlists.orEmpty(),
                )
            }
        }
    }

    fun play(playlist: SpotifyPlaylist) {
        if (_state.value.busyPlaylistId != null) return
        viewModelScope.launch {
            _state.update { it.copy(busyPlaylistId = playlist.id, message = null) }
            val spotifyTracks = runCatching { content.playlistTracks(playlist.id) }.getOrNull().orEmpty()
            val tracks = content.resolveAll(spotifyTracks)
            _state.update { it.copy(busyPlaylistId = null) }
            if (tracks.isEmpty()) {
                _state.update { it.copy(message = "no-match") }
            } else {
                playback.playNow(tracks.first(), tracks)
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null) }
    }
}

/**
 * The "From Spotify" block, self-contained: it has its own view model so the
 * Library screen's list does not have to learn about Spotify's API, and it
 * draws nothing at all when the integration is off or not connected.
 */
@Composable
fun SpotifyLibraryRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.libraryEnabled) return
    if (!state.loading && !state.connected) return

    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.library_spotify_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = SpartialWhite,
                )
                Text(
                    text = stringResource(R.string.library_spotify_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGreyDim,
                )
            }
            if (state.busyPlaylistId != null) {
                Text(
                    text = stringResource(R.string.spotify_playlist_importing),
                    style = MaterialTheme.typography.labelSmall,
                    color = SpartialGrey,
                )
            }
        }

        if (state.loading) {
            Text(
                text = stringResource(R.string.integrations_working),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialGreyDim,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp),
            )
            return@Column
        }

        Rail(
            title = stringResource(R.string.home_spotify_section),
            playlists = state.madeForYou,
            busyId = state.busyPlaylistId,
            onPlay = viewModel::play,
        )
        Rail(
            title = stringResource(R.string.library_spotify_section),
            playlists = state.mine,
            busyId = state.busyPlaylistId,
            onPlay = viewModel::play,
        )

        if (state.message == "no-match") {
            Text(
                text = stringResource(R.string.spotify_match_failed),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialGrey,
                modifier = Modifier.padding(start = 16.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun Rail(
    title: String,
    playlists: List<SpotifyPlaylist>,
    busyId: String?,
    onPlay: (SpotifyPlaylist) -> Unit,
) {
    if (playlists.isEmpty()) return
    if (title.isNotBlank()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = SpartialGreyDim,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
        )
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(playlists, key = { it.id }) { playlist ->
            SpotifyPlaylistCard(
                playlist = playlist,
                busy = busyId == playlist.id,
                onClick = { onPlay(playlist) },
            )
        }
    }
}

@Composable
private fun SpotifyPlaylistCard(
    playlist: SpotifyPlaylist,
    busy: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = !busy, onClick = onClick)
            .padding(bottom = 4.dp),
    ) {
        AsyncImage(
            model = playlist.artworkUrl,
            contentDescription = null,
            modifier = Modifier
                .size(148.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(SpartialSurface),
        )
        Text(
            text = if (busy) stringResource(R.string.spotify_playlist_importing) else playlist.name,
            style = MaterialTheme.typography.bodyMedium,
            color = SpartialWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = playlist.owner ?: "",
            style = MaterialTheme.typography.labelSmall,
            color = SpartialGreyDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp),
        )
    }
}

/**
 * The Home version: only Spotify's own algorithmic playlists, which is what
 * "the same recommendations Spotify shows" means in practice - Discover
 * Weekly, Daily Mixes and the rest are playlists the account already owns.
 */
@Composable
fun SpotifyHomeRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.homeEnabled) return
    if (!state.loading && !state.connected) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.home_spotify_section),
                    style = MaterialTheme.typography.titleMedium,
                    color = SpartialWhite,
                )
                Text(
                    text = stringResource(R.string.home_spotify_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGreyDim,
                )
            }
            if (state.busyPlaylistId != null) {
                Text(
                    text = stringResource(R.string.spotify_playlist_importing),
                    style = MaterialTheme.typography.labelSmall,
                    color = SpartialGrey,
                )
            }
        }
        if (state.loading) {
            Text(
                text = stringResource(R.string.integrations_working),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialGreyDim,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp),
            )
        } else {
            Rail(
                title = "",
                playlists = state.madeForYou,
                busyId = state.busyPlaylistId,
                onPlay = viewModel::play,
            )
        }
        if (state.message == "no-match") {
            Text(
                text = stringResource(R.string.spotify_match_failed),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialGrey,
                modifier = Modifier.padding(start = 16.dp, top = 6.dp),
            )
        }
    }
}
