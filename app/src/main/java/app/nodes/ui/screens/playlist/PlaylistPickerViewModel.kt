/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.core.data.LibraryRepository
import app.nodes.core.model.AddToPlaylistResult
import app.nodes.core.model.Playlist
import app.nodes.core.model.Track
import app.nodes.core.source.youtubemusic.InnerTubeAuth
import app.nodes.core.source.youtubemusic.YouTubeMusicSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The one-shot outcome shown in the app-level notice after a picker action. */
sealed interface PlaylistNotice {
    val playlistName: String

    /** Undo is offered for adds: the row can be taken straight back out. */
    val canUndo: Boolean get() = false

    data class Added(
        val playlistId: String,
        val trackId: String,
        override val playlistName: String,
        /** Remote adds cannot be taken back from here: their rows are not local. */
        override val canUndo: Boolean = true,
    ) : PlaylistNotice

    data class AlreadyExists(override val playlistName: String) : PlaylistNotice

    /** The track has no YouTube match, so a remote playlist cannot take it. */
    data object NotFound : PlaylistNotice {
        override val playlistName: String get() = ""
    }

    data object Failed : PlaylistNotice {
        override val playlistName: String get() = ""
    }
}

/**
 * Serves the add-to-playlist picker and the notice it leaves behind. The
 * notice outlives the dialog so its Undo action still works after dismissal.
 */
@HiltViewModel
class PlaylistPickerViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val youTubeMusic: YouTubeMusicSource,
    private val auth: InnerTubeAuth,
) : ViewModel() {

    private val remotePlaylists = MutableStateFlow<List<Playlist>>(emptyList())

    /**
     * Local playlists first, then the account's own playlists. Albums are left
     * out of the remote half: an album page has nothing an added track could go
     * into. A failed fetch leaves the local half on screen.
     */
    val playlists: StateFlow<List<Playlist>> =
        combine(library.playlists, remotePlaylists) { local, remote -> local + remote }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            auth.account.collect { account ->
                if (account == null) {
                    remotePlaylists.value = emptyList()
                } else {
                    refreshAccountPlaylists()
                }
            }
        }
    }

    /**
     * Re-reads the account's playlists. Called when the picker opens as well as
     * when the account changes, so a playlist made on YouTube after the app
     * started is there the next time the picker is used.
     */
    fun refreshAccountPlaylists() {
        if (!auth.isSignedIn) {
            remotePlaylists.value = emptyList()
            return
        }
        viewModelScope.launch {
            remotePlaylists.value = youTubeMusic.userPlaylists().filterNot { it.isAlbum }
        }
    }

    private val _notice = MutableStateFlow<PlaylistNotice?>(null)
    val notice: StateFlow<PlaylistNotice?> = _notice.asStateFlow()

    /** Playlists already holding [trackId], so the picker can mark them. */
    fun containingPlaylists(trackId: String): Flow<Set<String>> =
        library.observePlaylistsContaining(trackId).map { rows ->
            rows.mapTo(HashSet()) { it.id }
        }

    fun add(track: Track, playlist: Playlist) {
        if (!playlist.isLocal) {
            addToRemotePlaylist(track, playlist)
            return
        }
        viewModelScope.launch {
            _notice.value = when (library.addToPlaylist(playlist.id, track)) {
                is AddToPlaylistResult.Added ->
                    PlaylistNotice.Added(playlist.id, track.id, playlist.title)

                is AddToPlaylistResult.AlreadyExists ->
                    PlaylistNotice.AlreadyExists(playlist.title)

                is AddToPlaylistResult.Error -> PlaylistNotice.Failed
            }
        }
    }

    /** Account playlists are written through the provider, never Room. */
    private fun addToRemotePlaylist(track: Track, playlist: Playlist) {
        viewModelScope.launch {
            _notice.value = when (youTubeMusic.addToPlaylist(playlist.id, track)) {
                YouTubeMusicSource.PlaylistAdd.Added ->
                    PlaylistNotice.Added(
                        playlistId = playlist.id,
                        trackId = track.id,
                        playlistName = playlist.title,
                        canUndo = false,
                    )

                YouTubeMusicSource.PlaylistAdd.AlreadyThere ->
                    PlaylistNotice.AlreadyExists(playlist.title)

                YouTubeMusicSource.PlaylistAdd.NotMatched -> PlaylistNotice.NotFound

                YouTubeMusicSource.PlaylistAdd.SignedOut,
                YouTubeMusicSource.PlaylistAdd.Failed -> PlaylistNotice.Failed
            }
        }
    }

    fun createAndAdd(name: String, track: Track) {
        viewModelScope.launch {
            val playlist = runCatching { library.createPlaylistAndAdd(name.trim(), track) }
                .getOrNull()
            _notice.value = if (playlist != null) {
                PlaylistNotice.Added(playlist.id, track.id, playlist.title)
            } else {
                PlaylistNotice.Failed
            }
        }
    }

    /** Takes an added row back out, the undo behind "Added to X". */
    fun undoAdd(notice: PlaylistNotice.Added) {
        if (!notice.canUndo) return
        viewModelScope.launch {
            library.removeFromPlaylist(notice.playlistId, notice.trackId)
            _notice.value = null
        }
    }

    fun clearNotice() {
        _notice.value = null
    }
}
