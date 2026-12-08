/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.library

import android.util.Log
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
import androidx.compose.runtime.LaunchedEffect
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
import app.nodes.core.data.LibraryRepository
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyPlaylist
import app.nodes.core.integrations.spotify.SpotifyPlaylistException
import app.nodes.core.integrations.spotify.SpotifyPlaylistLoadIssue
import app.nodes.core.model.AddToPlaylistResult
import app.nodes.core.model.SourceResult
import app.nodes.core.source.SourceRegistry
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
import kotlinx.coroutines.launch

/** Temporary diagnostic tag; filter logcat with `adb logcat -s SpotifyDiag`. */
private const val SPOTIFY_DIAG_TAG = "SpotifyDiag"

data class SpotifyRailState(
    val enabled: Boolean = false,
    val connected: Boolean = false,
    val loading: Boolean = false,
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val busy: Boolean = false,
    val loadFailed: Boolean = false,
    val loadIssue: SpotifyPlaylistLoadIssue? = null,
    val message: String? = null,
    val importedCount: Int? = null,
    val importedName: String? = null,
    /**
     * Spotify playlist ids that already have a local copy. The Library hides
     * those rows; Home and Settings keep showing every playlist.
     */
    val importedIds: Set<String> = emptySet(),
) {
    /** The playlists the Library still offers to import. */
    val pendingPlaylists: List<SpotifyPlaylist>
        get() = playlists.filterNot { it.id in importedIds }
}

@HiltViewModel
class SpotifyRailViewModel @Inject constructor(
    prefs: IntegrationPreferences,
    private val api: SpotifyApi,
    private val sources: SourceRegistry,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
) : ViewModel() {
    private val _state = MutableStateFlow(SpotifyRailState())
    val state = _state.asStateFlow()
    private var loaded = false

    init {
        viewModelScope.launch {
            library.importedSpotifyPlaylistIds.collect { ids ->
                _state.value = _state.value.copy(importedIds = ids)
            }
        }
        viewModelScope.launch {
            prefs.flow.collect { settings ->
                val hasSession = api.isConnected()
                val shouldShow = settings.spotifyConnected || hasSession
                Log.d(
                    SPOTIFY_DIAG_TAG,
                    "rail prefs emission: prefConnected=${settings.spotifyConnected} hasSession=$hasSession enabled=$shouldShow",
                )
                _state.value = _state.value.copy(
                    enabled = shouldShow,
                    connected = hasSession,
                )
                if (hasSession) {
                    load()
                } else {
                    loaded = false
                    _state.value = _state.value.copy(
                        loading = false,
                        playlists = emptyList(),
                        loadFailed = shouldShow,
                    )
                }
            }
        }
    }

    private fun load(force: Boolean = false) = viewModelScope.launch {
        Log.d(SPOTIFY_DIAG_TAG, "rail load start: force=$force alreadyLoaded=$loaded")
        if (!force && loaded) {
            Log.d(SPOTIFY_DIAG_TAG, "rail load skipped: already loaded")
            return@launch
        }
        _state.value = _state.value.copy(loading = true, loadFailed = false, loadIssue = null)
        val result = api.playlists()
        val issue = (result.exceptionOrNull() as? SpotifyPlaylistException)?.issue
        if (result.isSuccess) {
            Log.d(SPOTIFY_DIAG_TAG, "rail load ok: count=${result.getOrNull()?.size ?: 0}")
        } else {
            Log.d(
                SPOTIFY_DIAG_TAG,
                "rail load failed: issue=${issue ?: "none"} error=${result.exceptionOrNull()?.javaClass?.simpleName}",
            )
        }
        _state.value = _state.value.copy(
            loading = false,
            connected = api.isConnected(),
            playlists = result.getOrNull() ?: _state.value.playlists,
            loadFailed = result.isFailure,
            loadIssue = issue,
        )
        if (result.isSuccess) loaded = true
    }

    fun retryLoad() {
        loaded = false
        load(force = true)
    }

    /** Home cards remain a playback shortcut; Library rows perform imports. */
    fun play(playlist: SpotifyPlaylist) = viewModelScope.launch {
        if (_state.value.busy) return@launch
        _state.value = _state.value.copy(busy = true, message = null)
        try {
            val source = sources.primary()
            val remoteTracks = api.playlistTracks(playlist.id).getOrNull().orEmpty()
            val tracks = remoteTracks.mapNotNull { item ->
                val candidates = (source.search("${item.title} ${item.artist}", limit = 8) as? SourceResult.Success)
                    ?.data.orEmpty()
                val title = normalize(item.title)
                val artist = normalize(item.artist.substringBefore(','))
                candidates.firstOrNull { candidate ->
                    normalize(candidate.title) == title && normalize(candidate.artist).contains(artist)
                }
            }.distinctBy { it.videoId ?: it.id }
            if (tracks.isEmpty()) {
                _state.value = _state.value.copy(message = "no-match")
            } else {
                playback.playNow(tracks.first(), tracks)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _state.value = _state.value.copy(message = "no-match")
        } finally {
            _state.value = _state.value.copy(busy = false)
        }
    }

    fun importPlaylist(playlist: SpotifyPlaylist) = viewModelScope.launch {
        if (_state.value.busy) return@launch
        _state.value = _state.value.copy(
            busy = true,
            message = null,
            importedCount = null,
            importedName = null,
        )
        try {
            val remoteTracks = api.playlistTracks(playlist.id).getOrElse {
                _state.value = _state.value.copy(message = "playlist-failed")
                return@launch
            }
            val source = sources.primary()
            val matched = remoteTracks.mapNotNull { item ->
                val candidates = (source.search("${item.title} ${item.artist}", limit = 8) as? SourceResult.Success)
                    ?.data.orEmpty()
                val title = normalize(item.title)
                val artist = normalize(item.artist.substringBefore(','))
                candidates.firstOrNull { candidate ->
                    normalize(candidate.title) == title && normalize(candidate.artist).contains(artist)
                }
            }.distinctBy { it.videoId ?: it.id }
            if (matched.isEmpty()) {
                _state.value = _state.value.copy(message = "no-match")
                return@launch
            }

            val first = matched.first().copy(id = "spotify-import:${playlist.id}:${matched.first().id}")
            val local = library.createPlaylistAndAdd(playlist.name, first)
            val added = 1 + matched.drop(1).count { track ->
                when (library.addToPlaylist(local.id, track.copy(id = "spotify-import:${playlist.id}:${track.id}"))) {
                    AddToPlaylistResult.Added, AddToPlaylistResult.AlreadyExists -> true
                    is AddToPlaylistResult.Error -> false
                }
            }
            _state.value = _state.value.copy(
                message = if (added > 0) "imported" else "import-failed",
                importedCount = added.takeIf { it > 0 },
                importedName = playlist.name.takeIf { added > 0 },
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _state.value = _state.value.copy(message = "import-failed")
        } finally {
            _state.value = _state.value.copy(busy = false)
        }
    }

    private fun normalize(value: String) = value.lowercase().filter(Char::isLetterOrDigit)
}

@Composable
fun SpotifyLibraryRail(viewModel: SpotifyRailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.enabled, state.loading) {
        Log.d(SPOTIFY_DIAG_TAG, "rail composed: enabled=${state.enabled} loading=${state.loading}")
    }
    if (!state.enabled && !state.loading) return
    // An imported playlist already has a local copy, so its import row is gone.
    val pending = state.pendingPlaylists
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
        pending.forEach { playlist ->
            SettingsValueRow(
                title = playlist.name,
                subtitle = stringResource(R.string.integrations_spotify_import_action),
                icon = Icons.Rounded.MusicNote,
                onClick = { viewModel.importPlaylist(playlist) },
            )
        }
        if (state.loadFailed) {
            Text(
                stringResource(
                    if (state.connected) {
                        when (state.loadIssue) {
                            SpotifyPlaylistLoadIssue.AUTHENTICATION -> R.string.library_spotify_auth_failed
                            SpotifyPlaylistLoadIssue.ACCESS_DENIED -> R.string.library_spotify_access_denied
                            SpotifyPlaylistLoadIssue.RATE_LIMITED -> R.string.library_spotify_rate_limited
                            SpotifyPlaylistLoadIssue.NETWORK -> R.string.library_spotify_network_failed
                            SpotifyPlaylistLoadIssue.SERVICE -> R.string.library_spotify_service_failed
                            SpotifyPlaylistLoadIssue.RESPONSE, null -> R.string.library_spotify_load_failed
                        }
                    } else {
                        R.string.library_spotify_session_missing
                    },
                ),
                color = SpartialGrey,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (state.connected) {
                androidx.compose.material3.TextButton(
                    onClick = viewModel::retryLoad,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    Text(stringResource(R.string.action_retry))
                }
            }
        } else if (!state.loading && state.playlists.isEmpty() && state.connected) {
            Text(
                stringResource(R.string.library_spotify_empty),
                color = SpartialGrey,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        } else if (
            !state.loading &&
            state.connected &&
            pending.isEmpty() &&
            state.importedIds.isNotEmpty()
        ) {
            // Every playlist already has a local copy; the heading stays so the
            // section does not silently vanish.
            Text(
                stringResource(R.string.library_spotify_all_imported),
                color = SpartialGrey,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (state.busy) Text(stringResource(R.string.integrations_working), color = SpartialGrey, modifier = Modifier.padding(16.dp))
        when (state.message) {
            "no-match" -> Text(stringResource(R.string.spotify_match_failed), color = SpartialGrey, modifier = Modifier.padding(16.dp))
            "playlist-failed", "import-failed" -> Text(
                stringResource(R.string.library_spotify_import_failed),
                color = SpartialGrey,
                modifier = Modifier.padding(16.dp),
            )
            "imported" -> Text(
                stringResource(R.string.integrations_spotify_imported, state.importedCount ?: 0, state.importedName.orEmpty()),
                color = SpartialGrey,
                modifier = Modifier.padding(16.dp),
            )
        }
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
