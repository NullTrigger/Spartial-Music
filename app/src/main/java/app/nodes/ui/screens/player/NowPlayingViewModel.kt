/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.core.cover.AnimatedCover
import app.nodes.core.cover.CoverResolver
import app.nodes.core.crash.AppLogger
import app.nodes.core.data.LibraryRepository
import app.nodes.core.data.LyricsRepository
import app.nodes.core.data.LyricsResult
import app.nodes.core.data.SettingsRepository
import app.nodes.core.lyrics.LyricsTranslation
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.model.LyricLine
import app.nodes.core.model.Track
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

/**
 * Lyrics and "liked" state for the Now Playing screen.
 *
 * Playback commands live on [PlayerViewModel]; this one resolves lyrics through
 * [LyricsRepository] — local file first, then whichever providers the user
 * enabled — and mirrors the favourite flag.
 */
@HiltViewModel
class NowPlayingViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: LyricsRepository,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
    private val integrationPreferences: IntegrationPreferences,
    private val coverResolver: CoverResolver,
    private val lyricsTranslation: LyricsTranslation,
) : ViewModel() {

    /** Drives the screen-awake flag while Now Playing is open. */
    val keepScreenOn: StateFlow<Boolean> = settings.settings
        .map { it.keepScreenOn }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Whether lyrics follow the current line. The player can still pause
     * following for the rest of a song when the user scrolls by hand, but the
     * preference is the starting point for every track.
     */
    val lyricsAutoScroll: StateFlow<Boolean> = settings.settings
        .map { it.lyricsAutoScroll }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _lyrics = MutableStateFlow(LyricsResult())
    val lyrics: StateFlow<LyricsResult> = _lyrics.asStateFlow()

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private val _translatedLyrics = MutableStateFlow<List<LyricLine>?>(null)
    val translatedLyrics: StateFlow<List<LyricLine>?> = _translatedLyrics.asStateFlow()

    private val _translatedLanguage = MutableStateFlow<String?>(null)
    val translatedLanguage: StateFlow<String?> = _translatedLanguage.asStateFlow()

    private val _showTranslatedLyrics = MutableStateFlow(false)
    val showTranslatedLyrics: StateFlow<Boolean> = _showTranslatedLyrics.asStateFlow()

    private val _translationLoading = MutableStateFlow(false)
    val translationLoading: StateFlow<Boolean> = _translationLoading.asStateFlow()

    private val _translationError = MutableStateFlow(false)
    val translationError: StateFlow<Boolean> = _translationError.asStateFlow()

    private val _liked = MutableStateFlow(false)
    val liked: StateFlow<Boolean> = _liked.asStateFlow()

    private val _animatedCover = MutableStateFlow<AnimatedCover?>(null)
    val animatedCover: StateFlow<AnimatedCover?> = _animatedCover.asStateFlow()

    private val _animatedCoversEnabled = MutableStateFlow(false)
    val animatedCoversEnabled: StateFlow<Boolean> = _animatedCoversEnabled.asStateFlow()

    private val _networkMetered = MutableStateFlow(isNetworkMetered())
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var animatedCoversOnMobile = false
    private var likedJob: Job? = null
    private var animatedCoverJob: Job? = null
    private var lyricsJob: Job? = null
    private var translationJob: Job? = null
    private var translationGeneration = 0
    private var current: Track? = null

    init {
        observeNetworkMetering()
        viewModelScope.launch { _networkMetered.collect { refreshAnimatedCover() } }
        viewModelScope.launch {
            settings.settings
                .map { it.animatedCovers to it.animatedCoversOnMobile }
                .distinctUntilChanged()
                .collect { (enabled, onMobile) ->
                    _animatedCoversEnabled.value = enabled
                    animatedCoversOnMobile = onMobile
                    refreshAnimatedCover()
                }
        }
        viewModelScope.launch {
            integrationPreferences.flow
                .map { it.spotifyConnected to it.spotifyAccountName }
                .distinctUntilChanged()
                .collect { refreshAnimatedCover() }
        }
    }

    /** Called by the screen whenever the playing track changes. */
    fun onTrackChanged(track: Track?) {
        current = track
        likedJob?.cancel()
        lyricsJob?.cancel()
        translationJob?.cancel()
        translationGeneration++
        clearTranslationState()
        if (track == null) {
            animatedCoverJob?.cancel()
            _animatedCover.value = null
            _lyrics.value = LyricsResult()
            _lyricsLoading.value = false
            _liked.value = false
            return
        }
        refreshAnimatedCover()
        _lyrics.value = LyricsResult()
        _lyricsLoading.value = true
        likedJob = viewModelScope.launch {
            // A flow failure here used to reach the default uncaught-exception
            // handler and kill the process: the library is not worth that.
            try {
                library.isLiked(track.id).collect { _liked.value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLogger.w("Player", "Reading the liked flag failed", error)
                _liked.value = false
            }
        }
        lyricsJob = viewModelScope.launch {
            try {
                // A cached answer costs nothing and is what replays see, so it
                // is shown before any waiting: the player never holds lyrics
                // back that are already on the device.
                val cached = repository.cachedFor(track)
                if (cached != null) {
                    _lyrics.value = cached
                    return@launch
                }
                // Only a cold lookup waits its turn. It races the top of the
                // provider order, and starting that burst at the same instant
                // as the tap makes it compete with the stream resolution for
                // the same connection - a large part of the "the song takes
                // time to load" people describe. The spinner is raised
                // immediately so opening Lyrics still looks busy; only the
                // network work waits, briefly.
                delay(LYRICS_START_DELAY_MS)
                _lyrics.value = resolveLyrics(track)
            } finally {
                _lyricsLoading.value = false
            }
        }
    }

    private fun refreshAnimatedCover() {
        val track = current
        animatedCoverJob?.cancel()
        if (track == null || !_animatedCoversEnabled.value) {
            _animatedCover.value = null
            return
        }
        _animatedCover.value = null
        animatedCoverJob = viewModelScope.launch {
            val cover = try {
                coverResolver.find(
                    track,
                    allowRemote = animatedCoversOnMobile || !_networkMetered.value,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLogger.w("Player", "Resolving animated cover failed", error)
                null
            }
            if (current?.id == track.id && _animatedCoversEnabled.value) {
                _animatedCover.value = cover?.takeIf {
                    it.isLocalFile || animatedCoversOnMobile || !_networkMetered.value
                }
            }
        }
    }

    private fun isNetworkMetered(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = manager.activeNetwork ?: return true
        val capabilities = manager.getNetworkCapabilities(network) ?: return true
        return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun observeNetworkMetering() {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                _networkMetered.value = isNetworkMetered()
            }

            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                _networkMetered.value = !networkCapabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                )
            }

            override fun onLost(network: android.net.Network) {
                _networkMetered.value = isNetworkMetered()
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (error: Exception) {
            AppLogger.w("Player", "Observing network metering failed", error)
        }
    }

    override fun onCleared() {
        networkCallback?.let { callback ->
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { manager?.unregisterNetworkCallback(callback) }
        }
        super.onCleared()
    }

    /**
     * Lyrics are resolved shortly after a track starts playing - after a short
     * pause so the stream gets the network first. Providers, the disk cache and
     * the parser all live outside this app's control, so a failure is answered
     * with "no lyrics" instead of an exception on the main-scoped coroutine -
     * which would close the app mid-playback.
     */
    private suspend fun resolveLyrics(
        track: Track,
        refresh: Boolean = false,
        preferProvider: String? = null,
    ): LyricsResult =
        try {
            repository.lyricsFor(track, refresh, preferProvider)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // An ExceptionInInitializerError from the parser is an Error; see
            // LyricsRepository for the crash this guard is here to prevent.
            AppLogger.e("Lyrics", "Showing lyrics failed for ${track.id}", error)
            LyricsResult()
        }

    /** "Refresh lyrics": steps over every cache and asks the providers again. */
    fun refreshLyrics(preferProvider: String? = null) {
        val track = current ?: return
        translationJob?.cancel()
        translationGeneration++
        clearTranslationState()
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _lyricsLoading.value = true
            try {
                _lyrics.value = resolveLyrics(track, refresh = true, preferProvider = preferProvider)
            } finally {
                _lyricsLoading.value = false
            }
        }
    }

    /** Starts an on-demand translation of the currently displayed lyric lines. */
    fun translateLyrics(targetLanguage: String) {
        val trackId = current?.id ?: return
        val sourceLines = _lyrics.value.lines
        if (sourceLines.isEmpty()) return

        // A failed attempt for another language must not block re-showing a
        // translation that is already in memory for this one.
        if (hasTranslationFor(targetLanguage)) {
            _showTranslatedLyrics.value = true
            _translationError.value = false
            return
        }

        translationJob?.cancel()
        val requestGeneration = ++translationGeneration
        _translationLoading.value = true
        _translationError.value = false
        translationJob = viewModelScope.launch {
            try {
                // One song can need several sequential requests (batches, then
                // per-line retries), each with its own 12s call timeout, so the
                // spinner could otherwise sit for minutes with no answer. The
                // deadline turns that into a visible, retryable error.
                val translated = withTimeout(TRANSLATION_TIMEOUT_MS) {
                    lyricsTranslation.translate(sourceLines, targetLanguage)
                }
                if (requestGeneration == translationGeneration &&
                    current?.id == trackId && _lyrics.value.lines == sourceLines
                ) {
                    _translatedLyrics.value = translated
                    _translatedLanguage.value = targetLanguage
                    _showTranslatedLyrics.value = true
                    _translationError.value = false
                }
            } catch (_: TimeoutCancellationException) {
                if (requestGeneration == translationGeneration && current?.id == trackId) {
                    _translationError.value = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration == translationGeneration && current?.id == trackId) {
                    _translationError.value = true
                }
            } finally {
                if (requestGeneration == translationGeneration) {
                    _translationLoading.value = false
                }
            }
        }
    }

    /**
     * Language was re-picked: drop a stale error from the previous target and,
     * when this language is already translated, show it immediately so a failed
     * attempt for Malayalam does not leave English looking broken.
     */
    fun onTranslationLanguagePicked(language: String) {
        _translationError.value = false
        if (hasTranslationFor(language)) {
            _showTranslatedLyrics.value = true
        }
    }

    private fun hasTranslationFor(language: String): Boolean =
        _translatedLyrics.value != null &&
            _translatedLanguage.value != null &&
            _translatedLanguage.value!!.substringBefore('-') == language.substringBefore('-')

    /** Returns to the original lyrics without discarding the translated copy. */
    fun showOriginalLyrics() {
        _showTranslatedLyrics.value = false
        _translationError.value = false
    }

    /** Shows a translation already resolved for the current lyrics. */
    fun showTranslatedLyrics() {
        if (_translatedLyrics.value != null) {
            _showTranslatedLyrics.value = true
            _translationError.value = false
        }
    }

    private fun clearTranslationState() {
        _translatedLyrics.value = null
        _translatedLanguage.value = null
        _showTranslatedLyrics.value = false
        _translationLoading.value = false
        _translationError.value = false
    }

    /** Sources for the lyrics menu, in the order the lookup asks them. */
    suspend fun providerOptions(): List<Pair<String, String>> = repository.providerOptions()

    fun toggleLike(track: Track) {
        viewModelScope.launch {
            _liked.value = library.toggleLike(track)
        }
    }

    private companion object {
        /**
         * How long a cold lyrics lookup leaves the network to the stream
         * resolution. Cached answers never wait at all; 250 ms is enough for
         * the stream's own request to leave first without making the spinner
         * feel slow.
         */
        const val LYRICS_START_DELAY_MS = 250L

        /**
         * Whole-song translation deadline. Each request already has its own
         * 12s call timeout, but a long song makes several of them back to
         * back; without this cap the "Translating…" row can outlast the song.
         */
        const val TRANSLATION_TIMEOUT_MS = 45_000L
    }
}
