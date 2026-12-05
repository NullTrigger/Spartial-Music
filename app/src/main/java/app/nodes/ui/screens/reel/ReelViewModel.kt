/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.reel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.qualifiers.ApplicationContext
import app.nodes.core.cover.AnimatedCover
import app.nodes.core.cover.CoverResolver
import app.nodes.core.cover.UserLoopStore
import app.nodes.core.data.FollowRepository
import app.nodes.core.data.LibraryRepository
import app.nodes.core.data.SearchHistoryRepository
import app.nodes.core.data.SettingsRepository
import app.nodes.core.crash.AppLogger
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.data.db.PendingLikeDao
import app.nodes.core.data.db.PendingLikeEntity
import app.nodes.core.model.SourceId
import app.nodes.core.model.Track
import app.nodes.core.source.SourceRegistry
import app.nodes.core.suggestions.FeedSuggestions
import app.nodes.playback.PlaybackController
import app.nodes.playback.PlayerUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ReelTab { FOR_YOU, FOLLOWING }

data class ReelUiState(
    val tab: ReelTab = ReelTab.FOR_YOU,
    val cover: AnimatedCover? = null,
    /** Animated covers allowed by settings and network right now. */
    val allowAnimated: Boolean = true,
    val savedInPlaylist: Boolean = false,
    val followingEmpty: Boolean = false,
    /** One-shot line for the like-sync warning; the screen clears it. */
    val notice: String? = null,
)

/**
 * The Reel's brain. The feed IS the playback queue: the pager indexes
 * [PlaybackController.state]'s queue, a settled page plays that queue index,
 * and both tabs share one rule - when two or fewer upcoming items remain, a
 * background batch is appended without ever pausing playback.
 */
@HiltViewModel
class ReelViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val player: PlaybackController,
    private val library: LibraryRepository,
    private val searchHistory: SearchHistoryRepository,
    private val follows: FollowRepository,
    private val settings: SettingsRepository,
    private val integrationPreferences: IntegrationPreferences,
    private val registry: SourceRegistry,
    private val covers: CoverResolver,
    private val userLoops: UserLoopStore,
    private val pendingLikes: PendingLikeDao,
) : ViewModel() {

    val playerState: StateFlow<PlayerUiState> = player.state

    private val _state = MutableStateFlow(ReelUiState())
    val state: StateFlow<ReelUiState> = _state.asStateFlow()

    val likedIds: StateFlow<Set<String>> = library.likedTracks
        .map { tracks -> tracks.mapTo(HashSet()) { it.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Tracks whose cover video failed this session: no retry loop. */
    private val coverFailures = HashSet<String>()
    private val networkMetered = MutableStateFlow(isNetworkMetered())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var coverJob: Job? = null

    private var extending = false

    init {
        observeNetworkMetering()
        viewModelScope.launch {
            networkMetered.distinctUntilChanged().collect { refreshForCurrent() }
        }
        viewModelScope.launch {
            val current = settings.current()
            _state.update { it.copy(allowAnimated = current.animatedCovers) }
        }
        viewModelScope.launch {
            integrationPreferences.flow
                .map { it.spotifyConnected to it.spotifyAccountName }
                .distinctUntilChanged()
                .collect { refreshForCurrent() }
        }
        retryPendingLikes()
    }

    // ------------------------------------------------------------------ pages

    /** The pager settled on [index]: make the player agree. */
    fun onPageSettled(index: Int) {
        val queue = playerState.value.queue
        if (index in queue.indices && index != playerState.value.queueIndex) {
            player.playQueueIndex(index)
        }
        refreshForCurrent()
    }

    fun togglePlayPause() = player.togglePlayPause()

    fun skipNext() = player.next()

    fun skipPrevious() = player.previous()

    private fun refreshForCurrent() {
        val current = playerState.value.current
        if (current == null) {
            coverJob?.cancel()
            _state.update { it.copy(cover = null, savedInPlaylist = false) }
            return
        }
        coverJob?.cancel()
        coverJob = viewModelScope.launch {
            val settingsNow = settings.current()
            val metered = networkMetered.value
            var cover = if (!settingsNow.animatedCovers || current.id in coverFailures) {
                null
            } else {
                try {
                    covers.find(
                        current,
                        allowRemote = settingsNow.animatedCoversOnMobile || !metered,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            // Remote covers stop being shown on metered networks unless allowed.
            if (cover != null && !cover.isLocalFile &&
                !settingsNow.animatedCoversOnMobile && networkMetered.value
            ) {
                cover = null
            }
            val savedId = settingsNow.savedPlaylistId
            val inSaved = if (savedId == null) {
                false
            } else {
                try {
                    library.playlistDetail(savedId)?.tracks?.any { it.id == current.id } == true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
            }
            _state.update {
                if (playerState.value.current?.id != current.id) it else it.copy(
                    cover = cover,
                    savedInPlaylist = inSaved,
                    allowAnimated = settingsNow.animatedCovers,
                )
            }
        }
        // Two or fewer upcoming: fetch the next batch now, in the background.
        maybeExtend()
    }

    private fun isNetworkMetered(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(network) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun observeNetworkMetering() {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                networkMetered.value = isNetworkMetered()
            }

            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                networkMetered.value = !networkCapabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                )
            }

            override fun onLost(network: android.net.Network) {
                networkMetered.value = isNetworkMetered()
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (error: Exception) {
            AppLogger.w("Reel", "Observing network metering failed", error)
        }
    }

    override fun onCleared() {
        networkCallback?.let { callback ->
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { manager?.unregisterNetworkCallback(callback) }
        }
        super.onCleared()
    }

    // ------------------------------------------------------------------- feed

    /**
     * Append a batch when the queue runs low. Selection order: related
     * tracks from the active source, then the local candidate pool
     * (recents and likes), then a shuffle of the whole library. Never blocks
     * playback; never duplicates an id that is queued or just played.
     */
    /** Keep one copy of each recording in the live queue, preserving current. */
    private fun removeEchoesFromQueue() {
        val queue = playerState.value.queue
        if (queue.size < 2) return
        val currentId = playerState.value.current?.id
        val seen = HashSet<String>()
        currentId?.let { id -> queue.firstOrNull { it.id == id }?.let { seen += ReelFeed.identity(it) } }
        val remove = ArrayList<Int>()
        queue.forEachIndexed { index, track ->
            if (track.id == currentId) return@forEachIndexed
            if (!seen.add(ReelFeed.identity(track))) remove += index
        }
        remove.asReversed().forEach(player::removeFromQueue)
    }

    private fun maybeExtend() {
        if (extending) return
        val state = playerState.value
        val upcoming = state.queue.size - state.queueIndex - 1
        if (state.queue.isEmpty() || upcoming > 2) return
        extending = true
        viewModelScope.launch {
            try {
                val batch = nextBatch(state)
                batch.forEach(player::addToQueue)
            } finally {
                extending = false
            }
        }
    }

    private suspend fun nextBatch(state: PlayerUiState): List<Track> {
        val current = state.current ?: return emptyList()
        val exclude = HashSet(state.queue.map { it.id })
        val recentPlays = library.recentlyPlayedTracks(RECENT_EXCLUDE)
        exclude += recentPlays.map { it.id }
        val likedTracks = library.likedTracks.first()
        val recentQueries = searchHistory.recent.first()
        val excludeMusic = (state.queue + recentPlays)
            .mapTo(HashSet()) { ReelFeed.identity(it) }
        val candidates = ArrayList<Track>()

        if (_state.value.tab == ReelTab.FOLLOWING) {
            candidates += followingCandidates(exclude, BATCH)
        }
        if (candidates.isEmpty()) {
            // 1. The playing track's radio - the same mechanism, and the same
            // call, the queue grows with. The Reel is the queue, so the feed
            // and the queue must agree on what "similar" means.
            candidates += player.radioSuggestions(current, BATCH * 2)
        }
        // The same shaped home feed the For You screen and the queue use: the
        // playing track's echo first, then the provider's picks, then variety.
        // Offline, the local catalogue keeps its behavior rank instead.
        val shaped = FeedSuggestions.shaped(
            registry.byId(current.sourceId) ?: registry.primary(),
            current,
        )
        val ranked = if (shaped != null) {
            candidates + shaped.ordered
        } else {
            ReelFeed.personalize(
                candidates = candidates + likedTracks + library.allTracks.first(),
                recentQueries = recentQueries,
                recentlyPlayed = recentPlays,
                liked = likedTracks,
            )
        }
        return ReelFeed.batch(ranked, exclude, BATCH, excludeMusic)
    }

    /** One cached track list per followed artist, newest follow first. */
    private suspend fun followingPools(): List<List<Track>> {
        val artists = follows.mostRecent(FOLLOWING_ARTISTS)
        if (artists.isEmpty()) return emptyList()
        return artists.map { followed ->
            runCatching { library.artistTracks(followed.name).first() }
                .getOrDefault(emptyList())
        }
    }

    /** More songs from the followed artists, for the Following refill. */
    private suspend fun followingCandidates(exclude: Set<String>, limit: Int): List<Track> {
        val recentPlays = library.recentlyPlayedTracks(RECENT_EXCLUDE)
        val recentMusic = recentPlays.mapTo(HashSet()) { ReelFeed.identity(it) }
        val queuedMusic = playerState.value.queue.mapTo(HashSet()) { ReelFeed.identity(it) }
        val recentQueries = searchHistory.recent.first()
        val likedTracks = library.likedTracks.first()
        val rankedPools = followingPools().map { pool ->
            ReelFeed.personalize(pool, recentQueries, recentPlays, likedTracks)
        }
        return ReelFeed.interleaveByArtist(
            byArtist = rankedPools,
            exclude = exclude,
            limit = limit,
            excludeMusic = recentMusic + queuedMusic,
        )
    }

    /** Switch the pager between For you (the live queue) and Following. */
    fun selectTab(tab: ReelTab) {
        if (tab == _state.value.tab) return
        _state.update { it.copy(tab = tab) }
        if (tab == ReelTab.FOLLOWING) {
            viewModelScope.launch { startFollowingFeed() }
        }
    }

    /**
     * Build the Following feed: the 10 most recently followed artists, each
     * loaded with the same Room loader the artist page uses, interleaved so
     * no artist floods the pager, minus the queue and the last played.
     */
    private suspend fun startFollowingFeed() {
        val artists = follows.mostRecent(FOLLOWING_ARTISTS)
        if (artists.isEmpty()) {
            _state.update { it.copy(followingEmpty = true) }
            return
        }
        _state.update { it.copy(followingEmpty = false) }
        // Every followed artist's song may already be queued or just played.
        var feed = followingCandidates(
            playerState.value.queue.mapTo(HashSet()) { it.id } +
                library.recentlyPlayedIds(RECENT_EXCLUDE),
            FOLLOWING_FEED_SIZE,
        )
        if (feed.isEmpty()) {
            // Followed artists whose music the device has never seen.
            _state.update { it.copy(followingEmpty = true) }
            return
        }
        player.playNow(feed.first(), feed)
    }

    /**
     * Nothing is playing when the Reel opens: seed the queue from the shaped
     * feed so the pager always has a first page. Related tracks take over
     * from the first extension; offline, the local pool stands in.
     */
    fun seedFeed() {
        viewModelScope.launch {
            if (playerState.value.queue.isNotEmpty()) return@launch
            val recentPlays = library.recentlyPlayedTracks(RECENT_EXCLUDE)
            val likedTracks = library.likedTracks.first()
            val recentQueries = searchHistory.recent.first()
            val shaped = FeedSuggestions.shaped(registry.primary(), recentPlays.firstOrNull())
            val ranked = shaped?.ordered ?: ReelFeed.personalize(
                candidates = likedTracks + library.allTracks.first(),
                recentQueries = recentQueries,
                recentlyPlayed = recentPlays,
                liked = likedTracks,
            )
            val recentIds = recentPlays.mapTo(HashSet()) { it.id }
            val recentMusic = recentPlays.mapTo(HashSet()) { ReelFeed.identity(it) }
            val fresh = ReelFeed.batch(ranked, recentIds, BATCH, recentMusic)
            // When the whole local catalogue is inside the recent window, fall
            // back to a unique batch rather than leaving the Reel without a page.
            val feed = fresh.ifEmpty { ReelFeed.batch(ranked, emptySet(), BATCH) }
            if (feed.isNotEmpty()) player.playNow(feed.first(), feed)
        }
    }

    /** Opening the screen: make sure there is a first page, then sync. */
    fun onScreenShown() {
        removeEchoesFromQueue()
        if (playerState.value.queue.isEmpty()) {
            seedFeed()
        } else {
            refreshForCurrent()
        }
        // The other retry moment for pending likes is the next app start.
        retryPendingLikes()
    }

    // ------------------------------------------------------------------ likes

    /**
     * Optimistic like: the local write happens first and always sticks. For
     * a signed-in user's YouTube Music track, and only while "Auto-sync with
     * account" is on, the like is then pushed with the existing replay
     * mechanism; if the push fails the like stays local, the track is
     * remembered as pending, and the screen shows one quiet line. Unlikes stay
     * local: no unlike request is verified (REVIEW_NOTES).
     */
    fun toggleLike(track: Track) {
        viewModelScope.launch {
            val nowLiked = !likedIds.value.contains(track.id)
            library.setLiked(track, nowLiked)
            val current = settings.current()
            val decision = likeAction(
                signedIn = current.youtubeSignedIn,
                syncEnabled = current.syncYouTube,
                sourceId = track.sourceId,
                liked = nowLiked,
            )
            when (decision) {
                LikeAction.LOCAL_ONLY -> Unit

                LikeAction.LOCAL_ONLY_UNLIKE -> Unit

                LikeAction.LOCAL_AND_PUSH -> {
                    val videoId = track.videoId ?: return@launch
                    val source = registry.byId(SourceId.YOUTUBE_MUSIC)
                        as? app.nodes.core.source.youtubemusic.YouTubeMusicSource
                        ?: return@launch
                    val ok = runCatching {
                        source.pushLikes(listOf(videoId)).failed == 0
                    }.getOrDefault(false)
                    if (!ok) {
                        pendingLikes.add(
                            PendingLikeEntity(
                                trackId = track.id,
                                videoId = videoId,
                                attempts = 1,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        _state.update { it.copy(notice = NOTICE_LIKE_UNSYNCED) }
                    }
                }
            }
        }
    }

    /**
     * Replay likes that failed before: on open (here) and on the next open
     * after a reconnect. Capped attempts, oldest first, and a track that
     * succeeded is dropped from the table.
     */
    fun retryPendingLikes() {
        viewModelScope.launch {
            val rows = pendingLikes.oldest(PENDING_RETRY_BATCH)
            if (rows.isEmpty()) return@launch
            val current = settings.current()
            // These are account writes: they wait for the switch like every
            // other write does.
            if (!current.youtubeSignedIn || !current.syncYouTube) return@launch
            val source = registry.byId(SourceId.YOUTUBE_MUSIC)
                as? app.nodes.core.source.youtubemusic.YouTubeMusicSource
                ?: return@launch
            for (row in rows) {
                if (row.attempts >= PENDING_ATTEMPT_CAP) {
                    pendingLikes.remove(row.trackId)
                    continue
                }
                val ok = runCatching {
                    source.pushLikes(listOf(row.videoId)).failed == 0
                }.getOrDefault(false)
                if (ok) pendingLikes.remove(row.trackId) else pendingLikes.bumpAttempts(row.trackId, row.attempts + 1)
            }
            pendingLikes.dropExhausted(PENDING_ATTEMPT_CAP)
        }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    // ------------------------------------------------------------------ saved

    /**
     * Toggle membership in the built-in "Saved" playlist, created (and
     * pinned once) on first use. The id lives in the settings DataStore, so
     * this costs no schema change.
     */
    fun toggleSaved(track: Track) {
        viewModelScope.launch {
            val current = settings.current()
            val id = current.savedPlaylistId
                ?: library.createPlaylist(SAVED_PLAYLIST_SEED).id.also { newId ->
                    settings.setSavedPlaylistId(newId)
                    // Show it in the Library Pins row from the start.
                    runCatching { library.setPinned(newId, true) }
                }
            val detail = runCatching { library.playlistDetail(id) }.getOrNull()
            val inSaved = detail?.tracks?.any { it.id == track.id } == true
            if (inSaved) {
                library.removeFromPlaylist(id, track.id)
            } else {
                library.addToPlaylist(id, track)
            }
            _state.update { it.copy(savedInPlaylist = !inSaved) }
        }
    }

    // ------------------------------------------------------------------ cover

    /** The user picked a loop file for [track]: adopt it immediately. */
    fun setCoverFile(track: Track, uri: Uri) {
        coverJob?.cancel()
        viewModelScope.launch {
            if (userLoops.setCover(track.id, uri)) {
                covers.invalidate(track.id)
                coverFailures.remove(track.id)
                if (playerState.value.current?.id == track.id) {
                    refreshForCurrent()
                }
            }
        }
    }

    fun removeCover(track: Track) {
        coverJob?.cancel()
        viewModelScope.launch {
            userLoops.removeCover(track.id)
            covers.invalidate(track.id)
            if (playerState.value.current?.id == track.id) {
                refreshForCurrent()
            }
        }
    }

    /** The cover video failed: remember it for this session, no retry. */
    fun onCoverFailure(track: Track) {
        coverFailures += track.id
        _state.update { it.copy(cover = null) }
    }

    /** Re-evaluate the animated-cover settings after the user visited Settings. */
    fun refreshCoverSettings() {
        viewModelScope.launch {
            val current = settings.current()
            _state.update { it.copy(allowAnimated = current.animatedCovers) }
            refreshForCurrent()
        }
    }

    companion object {
        const val BATCH = 10
        const val RECENT_EXCLUDE = 50
        const val FOLLOWING_ARTISTS = 10
        const val FOLLOWING_FEED_SIZE = 60
        const val PENDING_RETRY_BATCH = 12
        const val PENDING_ATTEMPT_CAP = 3
        const val SAVED_PLAYLIST_SEED = "Saved"

        /** Key the screen resolves to the sync-failure sentence. */
        const val NOTICE_LIKE_UNSYNCED = "like-unsynced"
    }
}
