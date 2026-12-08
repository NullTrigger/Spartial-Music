/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.player

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.core.data.LyricsResult
import app.nodes.core.model.ArtistCredits
import app.nodes.core.model.LyricLine
import app.nodes.core.model.SourceId
import app.nodes.core.model.Track
import app.nodes.core.util.formatDuration
import app.nodes.playback.PlayerUiState
import app.nodes.playback.RepeatMode
import app.nodes.ui.components.AddToPlaylistBus
import app.nodes.ui.components.AddToStoryBus
import app.nodes.ui.components.Artwork
import app.nodes.ui.components.CastRouteButton
import app.nodes.ui.components.CircleIconButton
import app.nodes.ui.components.EmptyState
import app.nodes.ui.components.KeepScreenOn
import app.nodes.ui.components.LoadingRows
import app.nodes.ui.components.LiquidGlassDefaults
import app.nodes.ui.components.rememberGlassBlur
import app.nodes.ui.components.rememberLiquidTouch
import app.nodes.ui.components.PlayerEdgeBackdrop
import app.nodes.ui.components.liquidGlass
import app.nodes.ui.components.liquidGlassPress
import app.nodes.ui.components.liquidGlassTouch
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.platform.LocalHapticFeedback
import app.nodes.ui.components.TrackMenuButton
import app.nodes.ui.components.glass
import app.nodes.ui.components.trackSupportingLine
import app.nodes.ui.components.rememberReducedMotion
import app.nodes.ui.navigation.PlayerDismiss
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialSpacing
import app.nodes.ui.theme.SpartialSurface
import app.nodes.ui.theme.SpartialType
import app.nodes.ui.theme.SpartialWhite
import app.nodes.ui.theme.ArtworkPalette
import app.nodes.ui.theme.rememberArtworkPalette
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.YouTubePlayerCallback
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class PlayerMode { CONTROLS, LYRICS, QUEUE }

private val TranslationLanguageTags = listOf(
    "en", "ml", "hi", "ta", "te", "kn", "bn", "es", "fr", "de",
    "it", "pt", "ru", "ja", "ko", "zh", "ar", "id", "th", "tr",
)

/**
 * How long the close waits before deciding that the pop never happened. It is
 * longer than the navigation's exit transition, so a normal pop is never
 * mistaken for a refused one.
 */
private const val POP_GRACE_MS = 500L

/**
 * The clip shape the sheet wears while it is being dismissed. It is constant
 * on purpose: a shape that grew its corner radius every frame forced the whole
 * blur tree under it to re-rasterise each frame, which is what made the fall
 * stutter. With a constant shape the sheet is a cached layer being moved.
 */
private val DismissSheetShape = RoundedCornerShape(26.dp)

/**
 * Full Now Playing, built around the three views in the reference design:
 *
 *  - **Controls** — the cover fills the upper screen, scaled to the width, and
 *    dissolves into a colour wash derived from its own edge colour: the bottom
 *    strip of the visible artwork is averaged and used as the gradient, so
 *    there is no tint to disagree with the cover. The title, actions, progress
 *    and transport sit over that gradient.
 *  - **Lyrics** — the current line is sharp and white; upcoming lines are
 *    progressively blurred and dimmed so the eye stays on the line being sung.
 *    The backdrop is the same gradient, without the cover.
 *  - **Queue** — “Playing from”, the next rows and their artwork menus.
 *
 * All three share one bottom dock, so the transport never moves. The screen has
 * three internal modes rather than three navigation routes. The embedded
 * YouTube player stays composed above every mode; leaving Now Playing pauses it
 * and drops the handle (YOUTUBE.md).
 *
 * The surface behind everything is a gradient built from the artwork's own
 * colours: the palette is sampled off the main thread by
 * [rememberArtworkPalette] and crossfades when the song changes; see
 * [PlayerEdgeBackdrop]. The wash is pure geometry, identical on every device.
 */
@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit = {},
    onOpenAlbum: (String, String?) -> Unit = { _, _ -> },
    onOpenEqualizer: () -> Unit = {},
    viewModel: NowPlayingViewModel = hiltViewModel(),
    playerViewModel: PlayerViewModel = hiltViewModel(),
) {
    val playerState by playerViewModel.state.collectAsStateWithLifecycle()
    val suggestions by playerViewModel.suggestions.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val lyricsLoading by viewModel.lyricsLoading.collectAsStateWithLifecycle()
    val translatedLyrics by viewModel.translatedLyrics.collectAsStateWithLifecycle()
    val translatedLanguage by viewModel.translatedLanguage.collectAsStateWithLifecycle()
    val showTranslatedLyricsState by viewModel.showTranslatedLyrics.collectAsStateWithLifecycle()
    val translationLoading by viewModel.translationLoading.collectAsStateWithLifecycle()
    val translationError by viewModel.translationError.collectAsStateWithLifecycle()
    val liked by viewModel.liked.collectAsStateWithLifecycle()
    val keepScreenOn by viewModel.keepScreenOn.collectAsStateWithLifecycle()
    val lyricsAutoScroll by viewModel.lyricsAutoScroll.collectAsStateWithLifecycle()
    val animatedCover by viewModel.animatedCover.collectAsStateWithLifecycle()
    val animatedCoversEnabled by viewModel.animatedCoversEnabled.collectAsStateWithLifecycle()
    val track = playerState.current
    val deviceLanguage = LocalConfiguration.current.locales.get(0)?.language
        ?.takeIf { it.isNotBlank() && it != "und" }
        ?: Locale.getDefault().language.takeIf { it.isNotBlank() && it != "und" }
        ?: "en"
    var targetLanguage by rememberSaveable { mutableStateOf(deviceLanguage) }
    val targetLanguageName = remember(targetLanguage) {
        Locale.forLanguageTag(targetLanguage).getDisplayLanguage(Locale.getDefault())
    }
    val translationLanguageOptions = remember {
        TranslationLanguageTags.map { language ->
            language to Locale.forLanguageTag(language).getDisplayLanguage(Locale.getDefault())
        }
    }
    val showTranslatedLyrics = showTranslatedLyricsState &&
        translatedLanguage?.substringBefore('-') == targetLanguage.substringBefore('-')
    val translationCached = translatedLyrics != null &&
        translatedLanguage?.substringBefore('-') == targetLanguage.substringBefore('-')

    KeepScreenOn(keepScreenOn)

    var mode by rememberSaveable { mutableStateOf(PlayerMode.CONTROLS) }
    var followLyrics by rememberSaveable { mutableStateOf(true) }
    var showTrackOptions by remember { mutableStateOf(false) }
    var lyricProviders by remember { mutableStateOf(emptyList<Pair<String, String>>()) }

    // Re-read every time the lyrics panel opens: Settings can switch a source
    // off or reorder them between two visits, and a menu offering a source the
    // lookup no longer enables is one way a pick ends up changing nothing.
    LaunchedEffect(mode == PlayerMode.LYRICS) {
        if (mode == PlayerMode.LYRICS) lyricProviders = viewModel.providerOptions()
    }

    LaunchedEffect(track?.id) {
        viewModel.onTrackChanged(track)
        followLyrics = true
    }

    BackHandler(enabled = mode != PlayerMode.CONTROLS) { mode = PlayerMode.CONTROLS }

    // Opening the queue while paused asks for the similar shelf directly; while
    // playing the controller keeps it current on its own.
    LaunchedEffect(mode) {
        if (mode == PlayerMode.QUEUE) playerViewModel.requestSuggestions()
    }

    if (track == null) {
        Column(
            Modifier
                .fillMaxSize()
                .background(SpartialBlack)
                .statusBarsPadding()
                .padding(SpartialSpacing.gutter),
        ) {
            CircleIconButton(
                icon = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.action_close),
                onClick = onBack,
            )
            EmptyState(
                title = stringResource(R.string.player_queue_empty_title),
                description = stringResource(R.string.player_queue_empty_body),
            )
        }
        return
    }

    // The screen's own backdrop capture: the glass controls read it.
    val hazeState = remember { HazeState() }
    // System "remove animations": the finger still drags the sheet, because
    // that is the gesture rather than an animation, but the extras - the
    // receding scale, the rounding corners, the parallax - are dropped.
    val context = LocalContext.current
    val reduceMotion = remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    // The palette follows the artwork: the background, the seek bar and the
    // control icons all take their colour from it, and it crossfades when the
    // song changes.
    val palette = rememberArtworkPalette(
        trackId = track.id,
        artworkUri = track.artworkUri,
    )
    val sourceName = playerSourceName(track.sourceId)
    val queueTitle = track.album?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.player_playing_from_queue)
    val playAll: (List<Track>) -> Unit = { tracks ->
        tracks.firstOrNull()?.let { playerViewModel.play(it, tracks) }
    }

    // Swipe the controls page down and the player follows the finger, then
    // closes past a third of the screen or on a downward fling. Only the
    // controls page owns the gesture: Lyrics and Queue hold scrollable lists
    // that need vertical drag for themselves.
    val screenHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    val dismissScope = rememberCoroutineScope()
    // The dismissal offset is plain state, written straight from the pointer
    // deltas: an Animatable here launched a coroutine per delta, which stuttered
    // the follow on a slow device. Springs write the same state each frame.
    var dismissOffset by remember { mutableFloatStateOf(0f) }
    var dismissed by rememberSaveable { mutableStateOf(false) }

    /** Drives [dismissOffset] to [target] along [spec], then runs [onEnd]. */
    fun settleDismiss(
        target: Float,
        spec: androidx.compose.animation.core.AnimationSpec<Float>,
        onEnd: () -> Unit = {},
    ) {
        dismissScope.launch {
            androidx.compose.animation.core.animate(
                initialValue = dismissOffset,
                targetValue = target,
                animationSpec = spec,
            ) { value, _ ->
                dismissOffset = value
                PlayerDismiss.fraction = (value / screenHeightPx).coerceIn(0f, 1f)
            }
            onEnd()
        }
    }

    // A fresh player starts fully on screen: the previous close left its
    // position behind in PlayerDismiss for the exit transition to read.
    LaunchedEffect(Unit) {
        PlayerDismiss.fraction = 0f
        PlayerDismiss.handover = false
    }

    // The safety net for a refused pop: if the screen is still here a moment
    // after the close, the pop never happened, so the player must come back
    // instead of staying stuck half off screen.
    LaunchedEffect(dismissed) {
        if (dismissed) {
            delay(POP_GRACE_MS)
            if (dismissed) {
                dismissed = false
                settleDismiss(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                )
            }
        }
    }
    val dismissDragModifier = Modifier
        .draggable(
            state = rememberDraggableState { delta ->
                if (delta > 0f || dismissOffset > 0f) {
                    dismissOffset = (dismissOffset + delta).coerceIn(0f, screenHeightPx)
                    PlayerDismiss.fraction = (dismissOffset / screenHeightPx).coerceIn(0f, 1f)
                }
            },
            orientation = Orientation.Vertical,
            enabled = mode == PlayerMode.CONTROLS && !dismissed,
            startDragImmediately = dismissOffset > 0f,
            onDragStopped = { velocity ->
                // A quarter of the screen or a firm flick closes it: the third
                // of a screen the old threshold asked for made the sheet feel
                // stuck when the user clearly meant to leave.
                val shouldClose = dismissOffset > screenHeightPx / 4f || velocity > 1_000f
                if (shouldClose) {
                    dismissed = true
                    // The exit transition continues from exactly here, and the
                    // bar below knows the sheet is on its way out.
                    PlayerDismiss.fraction = (dismissOffset / screenHeightPx).coerceIn(0f, 1f)
                    PlayerDismiss.handover = true
                    // Hand the gesture over to the navigation's exit
                    // transition, which reads PlayerDismiss and slides only
                    // the remaining distance - so the sheet keeps travelling
                    // the moment the finger lets go instead of snapping back
                    // to the top and sliding a token distance.
                    onBack()
                } else {
                    // A firm, non-bouncy return: the old low-bouncy spring
                    // overshot and made the sheet wobble after a short drag.
                    settleDismiss(
                        0f,
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                    dismissed = false
                }
            },
        )
        .graphicsLayer {
            translationY = dismissOffset
            val progress = (dismissOffset / screenHeightPx).coerceIn(0f, 1f)
            // The sheet keeps its body almost to the end, so the fade never
            // turns it into a ghost under the finger. There is deliberately no
            // recede scale here: scaling a layer re-renders every blur under it
            // per frame - the bed and the glass captures - and that is what
            // made the fall stutter. Translation and alpha are pure layer
            // transforms and cost nothing per frame.
            alpha = 1f - progress * progress * 0.22f
            // Its corners round on the way out, which is what makes the close
            // read as the player settling into the capsule. Nothing is clipped
            // at rest, so the full-bleed artwork is untouched until the sheet
            // is genuinely moving.
            if (!reduceMotion && progress > 0.02f) {
                clip = true
                shape = DismissSheetShape
            } else {
                clip = false
            }
        }

    Box(
        Modifier
            .fillMaxSize()
            .then(if (mode == PlayerMode.CONTROLS) dismissDragModifier else Modifier),
    ) {
        PlayerEdgeBackdrop(
            artworkUri = track.artworkUri,
            title = track.title,
            palette = palette,
            showArtwork = mode == PlayerMode.CONTROLS && playerState.embeddedVideoId == null,
            hazeState = hazeState,
            animatedCover = animatedCover.takeIf { animatedCoversEnabled },
        ) {
            // Parallax: the chrome rides a little behind the artwork it sits
            // on, so the two separate by a few per cent as the sheet falls and
            // the close has depth instead of being one flat rectangle moving
            // down. The offset is a layer transform, so nothing recomposes.
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .graphicsLayer {
                        if (!reduceMotion) translationY = -dismissOffset * 0.10f
                    },
            ) {
                PlayerTopBar(
                    mode = mode,
                    onExitMode = { mode = PlayerMode.CONTROLS },
                    onReFetchLyrics = { viewModel.refreshLyrics() },
                    onToggleTranslation = {
                        when {
                            showTranslatedLyrics -> viewModel.showOriginalLyrics()
                            // Only a translation in the picked language counts as
                            // cached; a stale one from another language would make
                            // this branch swallow the request and do nothing.
                            translationCached -> viewModel.showTranslatedLyrics()
                            else -> viewModel.translateLyrics(targetLanguage)
                        }
                    },
                    translated = showTranslatedLyrics,
                    translationLoading = translationLoading,
                    translationAvailable = lyrics.lines.isNotEmpty() && !lyricsLoading,
                    translationCached = translationCached,
                    translationTargetLanguage = targetLanguageName,
                    translationLanguage = targetLanguage,
                    translationLanguageOptions = translationLanguageOptions,
                    onPickTranslationLanguage = { code ->
                        targetLanguage = code
                        viewModel.onTranslationLanguagePicked(code)
                    },
                    lyricProviders = lyricProviders,
                    // The tick follows the source actually shown; a pick that
                    // missed says so above the lines instead.
                    activeProviderName = lyrics.provider,
                    onPickProvider = { viewModel.refreshLyrics(preferProvider = it) },
                )

                playerState.embeddedVideoId?.let { videoId ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SpartialSpacing.gutter, vertical = 6.dp),
                    ) {
                        YouTubeEmbeddedCard(
                            videoId = videoId,
                            onStop = playerViewModel::stopEmbedded,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.player_youtube_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = SpartialGrey,
                        )
                    }
                }

                // One body at a time, and the change between them is a short
                // fade with a few dp of lift, on the same spring language the
                // sheet and the mini player use. The old `when` swapped the
                // three bodies on a single frame, which read as a flash rather
                // than a change of mode.
                AnimatedContent(
                    targetState = mode,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val spec = spring<androidx.compose.ui.unit.IntOffset>(
                            dampingRatio = 0.9f,
                            stiffness = 480f,
                        )
                        (fadeIn(tween(durationMillis = 190, delayMillis = 40)) +
                            slideInVertically(spec) { height -> height / 14 })
                            .togetherWith(
                                fadeOut(tween(durationMillis = 130)) +
                                    slideOutVertically(spec) { height -> -height / 24 },
                            )
                    },
                    label = "playerMode",
                ) { activeMode ->
                    when (activeMode) {
                        PlayerMode.CONTROLS -> ControlsMode(
                            track = track,
                            isResolvingAudioQuality = playerState.isResolvingAudioQuality,
                            audioMimeType = playerState.audioMimeType,
                            audioBitrate = playerState.audioBitrate,
                            onOpenArtist = onOpenArtist,
                            modifier = Modifier.fillMaxSize(),
                        )

                        PlayerMode.LYRICS -> LyricsMode(
                            result = lyrics.copy(
                                lines = if (showTranslatedLyrics) translatedLyrics ?: lyrics.lines else lyrics.lines,
                            ),
                            translated = showTranslatedLyrics,
                            translationError = translationError,
                            translationLoading = translationLoading,
                            loading = lyricsLoading,
                            positionMs = playerState.positionMs,
                            autoScroll = lyricsAutoScroll,
                            follow = followLyrics,
                            onFollowChanged = { followLyrics = it },
                            onRetry = viewModel::refreshLyrics,
                            onRetryTranslation = { viewModel.translateLyrics(targetLanguage) },
                            onRetryProvider = { provider ->
                                viewModel.refreshLyrics(preferProvider = provider)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        PlayerMode.QUEUE -> QueueMode(
                            state = playerState,
                            queueTitle = queueTitle,
                            suggestions = suggestions,
                            onPlayIndex = playerViewModel::playQueueIndex,
                            onMove = playerViewModel::moveInQueue,
                            onRemove = playerViewModel::removeFromQueue,
                            onPlayNext = playerViewModel::playNext,
                            onAddToQueue = playerViewModel::addToQueue,
                            onPlaySuggestion = playerViewModel::playNextSuggestion,
                            onAddSuggestion = playerViewModel::addSuggestionToQueue,
                            onAddAllSuggestions = playerViewModel::addAllSuggestions,
                            onOpenArtist = onOpenArtist,
                            onOpenAlbum = onOpenAlbum,
                            onOpenControls = { mode = PlayerMode.CONTROLS },
                            onInfinite = playerViewModel::toggleInfiniteQueue,
                            onReshuffle = playerViewModel::reshuffle,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                PlayerDock(
                    mode = mode,
                    state = playerState,
                    track = track,
                    sourceName = sourceName,
                    palette = palette,
                    liked = liked,
                    hazeState = hazeState,
                    onToggleLike = { viewModel.toggleLike(track) },
                    onPlayPause = playerViewModel::togglePlayPause,
                    onPrevious = playerViewModel::previous,
                    onNext = playerViewModel::next,
                    onSeek = playerViewModel::seekTo,
                    onShuffle = playerViewModel::toggleShuffle,
                    onRepeat = { playerViewModel.cycleRepeat() },
                    onOpenLyrics = { mode = PlayerMode.LYRICS },
                    onOpenQueue = { mode = PlayerMode.QUEUE },
                    onOpenControls = { mode = PlayerMode.CONTROLS },
                    onAddToPlaylist = { AddToPlaylistBus.request(track) },
                    onMore = { showTrackOptions = true },
                )
            }
        }
    }

    if (showTrackOptions) {
        TrackOptionsSheet(
            track = track,
            liked = liked,
            onDismiss = { showTrackOptions = false },
            onOpenEqualizer = {
                showTrackOptions = false
                onOpenEqualizer()
            },
            onViewArtist = {
                showTrackOptions = false
                ArtistCredits.names(track.artist).firstOrNull()?.let(onOpenArtist)
            },
            onViewAlbum = {
                showTrackOptions = false
                track.album?.takeIf { it.isNotBlank() }?.let { album ->
                    onOpenAlbum(album, track.albumId)
                }
            },
            onToggleLibrary = {
                showTrackOptions = false
                viewModel.toggleLike(track)
            },
            onPlayNext = {
                showTrackOptions = false
                playerViewModel.playNext(track)
            },
            onAddToQueue = {
                showTrackOptions = false
                playerViewModel.addToQueue(track)
            },
            onAddToStory = {
                showTrackOptions = false
                AddToStoryBus.request(track)
            },
        )
    }
}

/**
 * The bar above the stage.
 *
 * The controls view has no button at all: the player is closed by the
 * swipe-down gesture or the system back button, and the chevron that used to
 * sit there was drawn on top of the artwork's own title. Lyrics and Queue
 * keep their back arrow, because they are modes inside the player rather
 * than the player itself.
 */
@Composable
private fun PlayerTopBar(
    mode: PlayerMode,
    onExitMode: () -> Unit,
    onReFetchLyrics: (() -> Unit)? = null,
    onToggleTranslation: (() -> Unit)? = null,
    translated: Boolean = false,
    translationLoading: Boolean = false,
    translationAvailable: Boolean = false,
    translationCached: Boolean = false,
    translationTargetLanguage: String = "",
    translationLanguage: String = "en",
    translationLanguageOptions: List<Pair<String, String>> = emptyList(),
    onPickTranslationLanguage: ((String) -> Unit)? = null,
    lyricProviders: List<Pair<String, String>> = emptyList(),
    activeProviderName: String? = null,
    onPickProvider: ((String) -> Unit)? = null,
) {
    if (mode == PlayerMode.CONTROLS) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.cd_back),
            onClick = onExitMode,
            filled = true,
            background = Color.Black.copy(alpha = 0.26f),
        )
        Spacer(Modifier.weight(1f))
        if (mode == PlayerMode.LYRICS && onReFetchLyrics != null && onPickProvider != null) {
            // The lyrics' own three-dot menu: ask again - the caches are
            // stepped over on purpose when a song's lyrics came back wrong or
            // empty - or point the lookup at one source first. Picking a
            // source only re-orders this song's lookup; Settings still owns
            // the permanent order.
            var expanded by remember { mutableStateOf(false) }
            var languageMenuExpanded by remember { mutableStateOf(false) }
            Box {
                CircleIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.player_lyrics_options),
                    onClick = { expanded = true },
                    filled = true,
                    background = Color.Black.copy(alpha = 0.26f),
                )
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    if (onToggleTranslation != null) {
                        DropdownMenuItem(
                            enabled = !translationLoading && (translated || translationCached || translationAvailable),
                            text = {
                                Column {
                                    Text(
                                        text = when {
                                            translationLoading -> stringResource(R.string.player_lyrics_translating)
                                            translated -> stringResource(R.string.player_lyrics_show_original)
                                            translationCached -> stringResource(R.string.player_lyrics_show_translated)
                                            else -> stringResource(
                                                R.string.player_lyrics_translate_to,
                                                translationTargetLanguage,
                                            )
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = SpartialWhite,
                                    )
                                    Text(
                                        text = stringResource(
                                            when {
                                                translated -> R.string.player_lyrics_translation_original_detail
                                                translationCached -> R.string.player_lyrics_translation_cached_detail
                                                else -> R.string.player_lyrics_translation_detail
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SpartialGrey,
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (translated || translationCached) Icons.Rounded.Check else Icons.Rounded.Lyrics,
                                    contentDescription = null,
                                    tint = SpartialGrey,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                expanded = false
                                onToggleTranslation()
                            },
                        )
                        HorizontalDivider()
                        if (onPickTranslationLanguage != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.player_lyrics_translation_language),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = SpartialWhite,
                                        )
                                        Text(
                                            text = translationTargetLanguage,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SpartialGrey,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Lyrics,
                                        contentDescription = null,
                                        tint = SpartialGrey,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    expanded = false
                                    languageMenuExpanded = true
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.player_lyrics_refetch),
                                style = MaterialTheme.typography.bodyMedium,
                                color = SpartialWhite,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = SpartialGrey,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            expanded = false
                            onReFetchLyrics()
                        },
                    )
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.player_lyrics_provider_header),
                        style = MaterialTheme.typography.labelMedium,
                        color = SpartialGrey,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    lyricProviders.forEach { (id, name) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (name == activeProviderName) SpartialWhite else SpartialWhite.copy(alpha = 0.75f),
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (name == activeProviderName) Icons.Rounded.Check else Icons.Rounded.Lyrics,
                                    contentDescription = null,
                                    tint = SpartialGrey,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                expanded = false
                                onPickProvider(id)
                            },
                        )
                    }
                }
                DropdownMenu(
                    expanded = languageMenuExpanded,
                    onDismissRequest = { languageMenuExpanded = false },
                ) {
                    Text(
                        text = stringResource(R.string.player_lyrics_translation_language),
                        style = MaterialTheme.typography.labelMedium,
                        color = SpartialGrey,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    translationLanguageOptions.forEach { (code, name) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = SpartialWhite,
                                )
                            },
                            leadingIcon = {
                                if (code == translationLanguage) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = SpartialGrey,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            onClick = {
                                onPickTranslationLanguage?.invoke(code)
                                languageMenuExpanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The stage above the dock: the full-bleed cover is already painted by
 * [PlayerBackdrop] and dissolves into the colour wash, so this carries only
 * the title block over the transition. The official card takes over when a
 * YouTube track is playing, because the API terms require that video to stay
 * visible.
 */
@Composable
private fun ControlsMode(
    track: Track,
    isResolvingAudioQuality: Boolean,
    audioMimeType: String?,
    audioBitrate: Int,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        TrackTitleBlock(
            track = track,
            isResolvingAudioQuality = isResolvingAudioQuality,
            audioMimeType = audioMimeType,
            audioBitrate = audioBitrate,
            onOpenArtist = onOpenArtist,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 28.dp)
                .padding(bottom = 18.dp),
        )
    }
}

@Composable
private fun TrackTitleBlock(
    track: Track,
    isResolvingAudioQuality: Boolean,
    audioMimeType: String?,
    audioBitrate: Int,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = track.title,
            style = SpartialType.sheetTitle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
            color = SpartialWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        // Every credited artist has its own tap target. The line only scrolls
        // when its names do not fit, revealing collaborators without truncation.
        val artists = ArtistCredits.names(track.artist)
        val reduceMotion = rememberReducedMotion(LocalContext.current)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (reduceMotion) Modifier else Modifier.basicMarquee(velocity = 30.dp),
                ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            artists.forEachIndexed { index, artist ->
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
                    color = SpartialWhite.copy(alpha = 0.80f),
                    maxLines = 1,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(
                            enabled = artists.isNotEmpty(),
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.player_view_artist),
                        ) { onOpenArtist(artist) }
                        .padding(horizontal = 3.dp, vertical = 3.dp),
                )
                if (index < artists.lastIndex) {
                    Text(
                        text = ", ",
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
                        color = SpartialWhite.copy(alpha = 0.80f),
                        maxLines = 1,
                    )
                }
            }
        }
        StreamQualityStatus(
            track = track,
            isResolving = isResolvingAudioQuality,
            animateDots = !reduceMotion,
            mimeType = audioMimeType,
            bitrate = audioBitrate,
        )
    }
}

@Composable
private fun StreamQualityStatus(
    track: Track,
    isResolving: Boolean,
    animateDots: Boolean,
    mimeType: String?,
    bitrate: Int,
) {
    if (track.sourceId != SourceId.YOUTUBE_MUSIC) return

    val codec = when {
        mimeType?.contains("opus", ignoreCase = true) == true -> "Opus"
        mimeType?.contains("mp4a", ignoreCase = true) == true ||
            mimeType?.contains("audio/mp4", ignoreCase = true) == true -> "AAC"
        mimeType?.contains("vorbis", ignoreCase = true) == true -> "Vorbis"
        mimeType?.contains("flac", ignoreCase = true) == true -> "FLAC"
        mimeType?.contains("mpeg", ignoreCase = true) == true -> "MP3"
        mimeType?.contains("ac-3", ignoreCase = true) == true ||
            mimeType?.contains("ec-3", ignoreCase = true) == true -> "Dolby"
        mimeType?.contains("pcm", ignoreCase = true) == true -> "PCM"
        else -> null
    }
    val quality = when {
        codec != null && bitrate > 0 -> stringResource(
            R.string.player_quality_format,
            codec,
            (bitrate / 1_000).coerceAtLeast(1),
        )
        codec != null -> codec
        bitrate > 0 -> stringResource(R.string.player_quality_bitrate, (bitrate / 1_000).coerceAtLeast(1))
        else -> null
    }
    if (!isResolving && quality == null) return

    var dots by remember(track.id) { mutableStateOf(0) }
    LaunchedEffect(track.id, isResolving, animateDots) {
        dots = if (animateDots) 0 else 3
        if (isResolving && animateDots) {
            while (true) {
                delay(350L)
                dots = (dots + 1) % 4
            }
        }
    }

    Text(
        text = if (isResolving) {
            stringResource(R.string.player_quality_upgrading) + ".".repeat(dots)
        } else {
            quality.orEmpty()
        },
        style = MaterialTheme.typography.labelSmall,
        color = SpartialWhite.copy(alpha = 0.68f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun LyricsMode(
    result: LyricsResult,
    translated: Boolean,
    translationError: Boolean,
    translationLoading: Boolean,
    loading: Boolean,
    positionMs: Long,
    autoScroll: Boolean,
    follow: Boolean,
    onFollowChanged: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onRetryTranslation: () -> Unit,
    onRetryProvider: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (loading) {
        LoadingRows(modifier)
        return
    }
    // A pick from the lyrics menu that came back empty is said out loud.
    // Otherwise the screen fills with another source's lyrics - or with none -
    // and the tap reads as ignored, which is the whole complaint.
    val missedProviderId = result.requestedProviderId?.takeIf { result.requestedProviderMissed }
    val missedProviderName = missedProviderId?.let { result.requestedProviderName ?: it }

    if (result.lines.isEmpty()) {
        // Retrying has to ask that source again rather than clear every cache.
        EmptyState(
            title = stringResource(R.string.player_lyrics_empty_title),
            description = stringResource(R.string.player_lyrics_empty_body),
            actionLabel = if (missedProviderName != null) {
                stringResource(R.string.player_lyrics_provider_retry, missedProviderName)
            } else {
                stringResource(R.string.player_lyrics_retry)
            },
            onAction = if (missedProviderId != null) {
                { onRetryProvider(missedProviderId) }
            } else {
                onRetry
            },
            modifier = modifier,
        )
        return
    }

    val listState = rememberLazyListState()
    // Only synced lyrics drive a highlight and follow-scroll. Plain lyrics get
    // placeholder timings (one line per second from zero), so following them
    // would flash the entire song in the first seconds, ahead of the audio.
    val timed = result.synced
    val activeIndex = if (timed) {
        result.lines.indexOfLast {
            it.timeMs <= positionMs.coerceAtLeast(0L)
        }
    } else {
        -1
    }
    val dragging by listState.interactionSource.collectIsDraggedAsState()

    // The status rows sit above the lines, so following the song has to count
    // them: an index taken from result.lines alone lands that many lines early.
    val rowsAboveLyrics = (if (translationLoading) 1 else 0) +
        (if (translationError) 1 else 0) +
        (if (missedProviderName != null) 1 else 0)

    LaunchedEffect(dragging) {
        if (dragging) onFollowChanged(false)
    }
    LaunchedEffect(autoScroll, follow, activeIndex, timed, result.lines.size, rowsAboveLyrics) {
        if (!timed || activeIndex < 0 || !autoScroll || !follow) return@LaunchedEffect
        val viewport = listState.layoutInfo.viewportSize.height
        val offset = if (viewport > 0) -(viewport / 6) else 0
        try {
            listState.animateScrollToItem(activeIndex + rowsAboveLyrics, offset)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The lyrics list can be replaced while the animation runs.
        }
    }

    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 28.dp,
                end = 28.dp,
                top = 26.dp,
                bottom = 18.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (translationLoading) {
                item(key = "lyrics-translation-loading") {
                    Text(
                        text = stringResource(R.string.player_lyrics_translating),
                        style = MaterialTheme.typography.bodySmall,
                        color = SpartialGrey,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (translationError) {
                item(key = "lyrics-translation-error") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.player_lyrics_translation_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(onClick = onRetryTranslation) {
                            Text(
                                text = stringResource(R.string.player_lyrics_retry),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
            // A named pick that came back empty is said out loud: otherwise
            // the screen fills with another source's lyrics and the pick reads
            // as ignored. The button asks the same source again.
            if (missedProviderName != null) {
                item(key = "lyrics-provider-miss") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(
                                R.string.player_lyrics_provider_missed,
                                missedProviderName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = SpartialGrey,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = { missedProviderId?.let(onRetryProvider) },
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.player_lyrics_provider_retry,
                                    missedProviderName,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
            itemsIndexed(
                items = result.lines,
                key = { index, line -> "lyric-$index-${line.timeMs}" },
            ) { index, line ->
                LyricLineView(
                    line = line,
                    active = timed && index == activeIndex,
                    distance = if (timed) index - activeIndex else 0,
                    static = !timed || activeIndex < 0,
                )
            }
            // Credit: where the lyrics came from is always shown, never a
            // toggle - the network sources are other people's work.
            if (translated) {
                item(key = "lyrics-translation-credit") {
                    Text(
                        text = stringResource(R.string.player_lyrics_translation_credit),
                        style = MaterialTheme.typography.bodySmall,
                        color = SpartialGreyDim,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
            result.provider?.let { provider ->
                item(key = "lyrics-credit") {
                    Text(
                        text = stringResource(R.string.player_lyrics_credit, provider),
                        style = MaterialTheme.typography.bodySmall,
                        color = SpartialGreyDim,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = timed && activeIndex >= 0 && autoScroll && !follow,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            androidx.compose.material3.Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.12f),
            ) {
                Text(
                    text = stringResource(R.string.player_lyrics_resync),
                    style = SpartialType.pill,
                    color = SpartialWhite,
                    modifier = Modifier
                        .clickable { onFollowChanged(true) }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/**
 * Current line sharp; the next lines get both a growing blur (Android 12+,
 * where RenderEffect exists) and a fading alpha (every API). The alpha fallback
 * is what keeps the effect readable on Android 8–11.
 */
@Composable
private fun LyricLineView(line: LyricLine, active: Boolean, distance: Int, static: Boolean = false) {
    val upcoming = !static && distance > 0
    val alpha = if (static) {
        1f
    } else {
        when {
            active -> 1f
            distance < 0 -> 0.30f
            distance == 1 -> 0.62f
            distance == 2 -> 0.46f
            distance == 3 -> 0.33f
            distance == 4 -> 0.23f
            distance == 5 -> 0.16f
            else -> 0.10f
        }
    }
    val blurDp = if (upcoming) (distance * 2.4f).coerceAtMost(11f) else 0f
    Text(
        text = line.text.ifBlank { "♪" },
        style = if (active) {
            SpartialType.lyricActive.copy(fontWeight = FontWeight.Bold)
        } else {
            SpartialType.lyricIdle
        },
        color = SpartialWhite.copy(alpha = alpha),
        modifier = Modifier
            .fillMaxWidth()
            .lyricBlur(blurDp),
    )
}

private fun Modifier.lyricBlur(radiusDp: Float): Modifier = graphicsLayer {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radiusDp > 0.1f) {
        val radiusPx = radiusDp * density
        renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Decal)
    }
}

@Composable
private fun QueueMode(
    state: PlayerUiState,
    queueTitle: String,
    suggestions: List<Track>,
    onPlayIndex: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlaySuggestion: (Track) -> Unit,
    onAddSuggestion: (Track) -> Unit,
    onAddAllSuggestions: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String, String?) -> Unit,
    onOpenControls: () -> Unit,
    onInfinite: () -> Unit,
    onReshuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.queue.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.player_queue_empty_title),
            description = stringResource(R.string.player_queue_empty_body),
            modifier = modifier,
        )
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item(key = "queue-head") {
            QueueHeader(
                track = state.current,
                queueTitle = queueTitle,
                infiniteQueue = state.infiniteQueue,
                onOpenControls = onOpenControls,
                onInfinite = onInfinite,
                onReshuffle = onReshuffle,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_playing_next_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = SpartialWhite.copy(alpha = 0.92f),
                    modifier = Modifier.weight(1f),
                )
                if (state.isFindingMore) {
                    Text(
                        text = stringResource(R.string.player_finding_more),
                        style = MaterialTheme.typography.labelSmall,
                        color = SpartialWhite.copy(alpha = 0.64f),
                    )
                }
            }
        }
        itemsIndexed(
            items = state.queue,
            key = { index, track -> "queue-$index-${track.id}" },
        ) { index, track ->
            QueueRow(
                track = track,
                active = index == state.queueIndex,
                playing = index == state.queueIndex && state.isPlaying,
                onClick = { onPlayIndex(index) },
                menu = {
                    TrackMenuButton(
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        downloadTrack = track,
                        onViewArtist = if (ArtistCredits.names(track.artist).isNotEmpty()) {
                            { onOpenArtist(ArtistCredits.names(track.artist).first()) }
                        } else {
                            null
                        },
                        onViewAlbum = track.album?.takeIf { it.isNotBlank() }?.let { album ->
                            { onOpenAlbum(album, track.albumId) }
                        },
                        onRemoveFromQueue = { onRemove(index) },
                        removeEnabled = index != state.queueIndex,
                        onMoveUp = if (index > 0) {
                            { onMove(index, index - 1) }
                        } else {
                            null
                        },
                        onMoveDown = if (index < state.queue.lastIndex) {
                            { onMove(index, index + 1) }
                        } else {
                            null
                        },
                    )
                },
            )
        }
        // Glossy's "Similar content": the playing track's radio, offered under
        // the queue and folded in only when asked. It is never appended by
        // itself, and it is not the list the track happened to be tapped from.
        if (suggestions.isNotEmpty()) {
            item(key = "similar-head") {
                SimilarHeader(onAddAll = onAddAllSuggestions)
            }
            itemsIndexed(
                items = suggestions,
                key = { _, track -> "similar-${track.id}" },
            ) { _, track ->
                SimilarRow(
                    track = track,
                    onPlayNext = { onPlaySuggestion(track) },
                    onAddToQueue = { onAddSuggestion(track) },
                )
            }
        }
    }
}

/**
 * Header of the queue's similar shelf. "Add all" is the one deliberate
 * shortcut: the radio answer is a menu, not a fait accompli.
 */
@Composable
private fun SimilarHeader(onAddAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.player_similar_title),
                style = MaterialTheme.typography.titleMedium,
                color = SpartialWhite.copy(alpha = 0.92f),
            )
            Text(
                text = stringResource(R.string.player_similar_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialWhite.copy(alpha = 0.56f),
            )
        }
        Text(
            text = stringResource(R.string.player_similar_add_all),
            style = MaterialTheme.typography.labelLarge,
            color = SpartialWhite.copy(alpha = 0.86f),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(role = Role.Button, onClick = onAddAll)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** One row of the similar shelf: play next or append, never play now. */
@Composable
private fun SimilarRow(
    track: Track,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            artworkUri = track.artworkUri,
            title = track.title,
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(12.dp),
            targetPx = 256,
        )
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                color = SpartialWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = SpartialWhite.copy(alpha = 0.64f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SimilarAction(
            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
            description = stringResource(R.string.player_play_next),
            onClick = onPlayNext,
        )
        SimilarAction(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            description = stringResource(R.string.player_add_to_queue),
            onClick = onAddToQueue,
        )
    }
}

@Composable
private fun SimilarAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = SpartialWhite.copy(alpha = 0.72f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun QueueHeader(
    track: Track?,
    queueTitle: String,
    infiniteQueue: Boolean,
    onOpenControls: () -> Unit,
    onInfinite: () -> Unit,
    onReshuffle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (track != null) {
            Artwork(
                artworkUri = track.artworkUri,
                title = track.title,
                modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(14.dp),
                targetPx = 256,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.player_playing_from_label),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialWhite.copy(alpha = 0.64f),
            )
            Text(
                text = queueTitle,
                style = SpartialType.sectionTitle,
                color = SpartialWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onInfinite),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.AllInclusive,
                contentDescription = stringResource(R.string.player_infinite),
                tint = if (infiniteQueue) SpartialWhite else SpartialWhite.copy(alpha = 0.52f),
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onReshuffle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = stringResource(R.string.player_reshuffle),
                tint = SpartialWhite.copy(alpha = 0.72f),
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onOpenControls),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = stringResource(R.string.player_now_playing),
                tint = SpartialWhite.copy(alpha = 0.72f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun QueueRow(
    track: Track,
    active: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    menu: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .then(
                if (active) {
                    Modifier.background(SpartialWhite.copy(alpha = 0.08f))
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            artworkUri = track.artworkUri,
            title = track.title,
            modifier = Modifier.size(54.dp),
            shape = RoundedCornerShape(13.dp),
            targetPx = 256,
        )
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = SpartialType.rowTitle,
                color = SpartialWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = trackSupportingLine(track),
                style = SpartialType.rowMeta,
                color = SpartialWhite.copy(alpha = 0.56f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active && playing) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = SpartialWhite,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(2.dp))
        }
        menu()
    }
}

/**
 * The shared bottom dock. Controls shows the three-icon action pill from the
 * reference player; Lyrics and Queue show the current track pill instead. The
 * progress row and the five transport controls are identical in all modes.
 */
@Composable
private fun PlayerDock(
    mode: PlayerMode,
    state: PlayerUiState,
    track: Track,
    sourceName: String,
    palette: ArtworkPalette,
    liked: Boolean,
    hazeState: HazeState?,
    onToggleLike: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenControls: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            // The reference player leaves a band of empty backdrop below the
            // transport row - 62px of a 1280px screen, so about 5% of the
            // height - so the controls read as a row that sits on the screen
            // rather than as a row glued to its bottom edge. The system
            // navigation inset is part of that band; this is the app's share
            // of it, and it lands the whole gap at roughly the same 5%.
            .padding(bottom = SpartialSpacing.lg),
    ) {
        if (mode == PlayerMode.CONTROLS) {
            ControlsActionRow(
                liked = liked,
                onToggleLike = onToggleLike,
                onAddToPlaylist = onAddToPlaylist,
                onMore = onMore,
                onOpenLyrics = onOpenLyrics,
                onOpenQueue = onOpenQueue,
                hazeState = hazeState,
            )
        } else {
            ModeSelectorRow(
                mode = mode,
                track = track,
                onOpenControls = onOpenControls,
                onOpenLyrics = onOpenLyrics,
                onOpenQueue = onOpenQueue,
            )
        }

        Spacer(Modifier.height(24.dp))
        PlayerProgress(
            state = state,
            sourceName = sourceName,
            audioFormat = track.audioFormat,
            accent = palette.accent,
            onSeek = onSeek,
        )
        Spacer(Modifier.height(24.dp))
        PlayerTransport(
            state = state,
            accent = palette.accent,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onShuffle = onShuffle,
            onRepeat = onRepeat,
        )
    }
}

@Composable
private fun ControlsActionRow(
    liked: Boolean,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onMore: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    hazeState: HazeState?,
) {
    val lyricsTouch = rememberLiquidTouch()
    val queueTouch = rememberLiquidTouch()
    val capsuleTouch = rememberLiquidTouch()
    val haptics = LocalHapticFeedback.current
    val lyricsLabel = stringResource(R.string.player_lyrics)
    val queueLabel = stringResource(R.string.player_queue)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Row 1: a 44dp glass circle (lyrics, quote-bubble glyph), the glass
        // capsule, and the queue glass circle - all frosted Liquid Glass: a
        // deep blur of the artwork behind them, grain in the frost, the
        // specular rim and the chromatic edge where light catches it.
        Box(
            modifier = Modifier
                .liquidGlassTouch(lyricsTouch)
                .size(44.dp)
                .liquidGlass(
                    rememberGlassBlur(hazeState),
                    CircleShape,
                    lyricsTouch,
                    whiteOverlay = LiquidGlassDefaults.whiteOverlayFrosted,
                    blurRadius = LiquidGlassDefaults.playerBlurRadius,
                    noiseFactor = LiquidGlassDefaults.playerGrain,
                    // No backdrop blur below API 31, where a 12% fill over the
                    // artwork would leave nothing visible but a hairline.
                    fallbackOverlay = LiquidGlassDefaults.whiteOverlayFrostedFallback,
                    // A touch more lift than the bar's glass: these sit on the
                    // artwork, and the shadow is what separates them from it.
                    shadowElevation = 26,
                    shadowAlpha = 0.30f,
                )
                .liquidGlassPress(lyricsTouch, haptics)
                .clickable(role = Role.Button, onClick = onOpenLyrics)
                .semantics { this.contentDescription = lyricsLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.FormatQuote,
                contentDescription = null,
                tint = SpartialWhite,
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier = Modifier
                .liquidGlassTouch(capsuleTouch)
                .width(180.dp)
                .height(44.dp)
                .liquidGlass(
                    rememberGlassBlur(hazeState),
                    CircleShape,
                    capsuleTouch,
                    whiteOverlay = LiquidGlassDefaults.whiteOverlayFrosted,
                    blurRadius = LiquidGlassDefaults.playerBlurRadius,
                    noiseFactor = LiquidGlassDefaults.playerGrain,
                    // No backdrop blur below API 31, where a 12% fill over the
                    // artwork would leave nothing visible but a hairline.
                    fallbackOverlay = LiquidGlassDefaults.whiteOverlayFrostedFallback,
                    // A touch more lift than the bar's glass: these sit on the
                    // artwork, and the shadow is what separates them from it.
                    shadowElevation = 26,
                    shadowAlpha = 0.30f,
                )
                .liquidGlassPress(capsuleTouch, haptics),
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockAction(
                    icon = if (liked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = stringResource(R.string.player_like),
                    tint = SpartialWhite,
                    onClick = onToggleLike,
                )
                DockAction(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAddCheck,
                    contentDescription = stringResource(R.string.player_add_to_playlist),
                    tint = SpartialWhite,
                    onClick = onAddToPlaylist,
                )
                DockAction(
                    icon = Icons.Rounded.MoreHoriz,
                    contentDescription = stringResource(R.string.player_more),
                    tint = SpartialWhite,
                    onClick = onMore,
                )
            }
        }
        Box(
            modifier = Modifier
                .liquidGlassTouch(queueTouch)
                .size(44.dp)
                .liquidGlass(
                    rememberGlassBlur(hazeState),
                    CircleShape,
                    queueTouch,
                    whiteOverlay = LiquidGlassDefaults.whiteOverlayFrosted,
                    blurRadius = LiquidGlassDefaults.playerBlurRadius,
                    noiseFactor = LiquidGlassDefaults.playerGrain,
                    // No backdrop blur below API 31, where a 12% fill over the
                    // artwork would leave nothing visible but a hairline.
                    fallbackOverlay = LiquidGlassDefaults.whiteOverlayFrostedFallback,
                    // A touch more lift than the bar's glass: these sit on the
                    // artwork, and the shadow is what separates them from it.
                    shadowElevation = 26,
                    shadowAlpha = 0.30f,
                )
                .liquidGlassPress(queueTouch, haptics)
                .clickable(role = Role.Button, onClick = onOpenQueue)
                .semantics { this.contentDescription = queueLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                contentDescription = null,
                tint = SpartialWhite,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ModeSelectorRow(
    mode: PlayerMode,
    track: Track,
    onOpenControls: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassCircleButton(
            icon = Icons.Rounded.Lyrics,
            contentDescription = stringResource(R.string.player_lyrics),
            active = mode == PlayerMode.LYRICS,
            onClick = onOpenLyrics,
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp)
                .height(52.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .glass(shape = CircleShape, strong = true)
                .clickable(role = Role.Button, onClick = onOpenControls)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${track.title} • ${track.artist}",
                style = SpartialType.pill,
                color = SpartialWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        GlassCircleButton(
            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
            contentDescription = stringResource(R.string.player_queue),
            active = mode == PlayerMode.QUEUE,
            onClick = onOpenQueue,
        )
    }
}

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (active) 0.20f else 0.08f))
            .glass(shape = CircleShape, strong = true),
        contentAlignment = Alignment.Center,
    ) {
        CircleIconButton(
            icon = icon,
            contentDescription = contentDescription,
            onClick = onClick,
            size = 52.dp,
            iconSize = 22.dp,
        )
    }
}

@Composable
private fun DockAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            // The label lives on the button, not on the icon: a clickable
            // with no description of its own is announced as an unlabelled
            // button, and the icon's own label is a separate focus target.
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun PlayerProgress(
    state: PlayerUiState,
    sourceName: String,
    audioFormat: String?,
    accent: Color,
    onSeek: (Long) -> Unit,
) {
    val fraction = state.progress.coerceIn(0f, 1f)
    // The filled part takes the artwork's accent colour, so the bar belongs
    // to the song; the rest stays a quiet white line.
    // A flat bar with no knob, as in the reference: the filled part is the
    // only marker. Scrubbing tracks the finger and seeks when it lifts, so the
    // music does not restart on every pixel.
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val shown = if (scrubbing) scrubFraction else fraction
    val seekable = state.durationMs > 0L
    // iOS-style: the bar thickens while the finger is on it.
    val barHeight by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (scrubbing) 8.dp else 4.dp,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "seekBar",
    )

    val seekLabel = stringResource(R.string.player_seek_bar)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .semantics {
                contentDescription = seekLabel
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
            }
            .pointerInput(state.durationMs) {
                detectTapGestures { offset ->
                    if (seekable) {
                        onSeek(((offset.x / size.width).coerceIn(0f, 1f) * state.durationMs).toLong())
                    }
                }
            }
            .pointerInput(state.durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        scrubFraction = (offset.x / size.width).coerceIn(0f, 1f)
                        scrubbing = true
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        scrubFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        scrubbing = false
                        if (seekable) onSeek((scrubFraction * state.durationMs).toLong())
                    },
                    onDragCancel = { scrubbing = false },
                )
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(barHeight)
                .align(Alignment.CenterStart)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.25f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(shown)
                    .fillMaxHeight()
                    .background(if (seekable) accent else Color.White.copy(alpha = 0.35f)),
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatDuration(state.positionMs.coerceAtLeast(0L)),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = SpartialWhite.copy(alpha = 0.70f),
        )
        Spacer(Modifier.weight(1f))
        // The centre slot: the audio format when the source knows it, and the
        // source's name otherwise, so the attribution never disappears.
        if (!audioFormat.isNullOrBlank()) {
            AudioFormatBadge(label = audioFormat)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = SpartialWhite.copy(alpha = 0.64f),
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = sourceName.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = SpartialWhite.copy(alpha = 0.60f),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = formatDuration(state.durationMs.coerceAtLeast(0L)),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = SpartialWhite.copy(alpha = 0.70f),
        )
    }
}

/**
 * The audio format badge in the middle of the times row: a small, quiet
 * label for tracks whose format the source knows, such as a lossless local
 * file. It is only drawn when there is something to say.
 */
@Composable
private fun AudioFormatBadge(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        ),
        color = SpartialWhite.copy(alpha = 0.72f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PlayerTransport(
    state: PlayerUiState,
    accent: Color,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val playTouch = rememberLiquidTouch()
    // Play/pause presses scale to ~0.9 on a spring and crossfade the glyph.
    val playScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (playTouch.isPressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "playScale",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            CastRouteButton(
                unavailable = state.embeddedVideoId != null,
                tint = accent,
                onUnavailableTap = {
                    Toast.makeText(
                        context,
                        if (state.embeddedVideoId != null) {
                            R.string.player_cast_unavailable
                        } else {
                            R.string.player_cast_unsupported
                        },
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onChooserFailure = {
                    Toast.makeText(
                        context,
                        R.string.player_cast_chooser_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
        CircleIconButton(
            icon = Icons.Rounded.FastRewind,
            contentDescription = stringResource(R.string.action_previous),
            onClick = onPrevious,
            tint = accent,
            size = 52.dp,
            iconSize = 34.dp,
        )
        // Play/pause: the largest control at 64dp, press scales to ~0.9 on a
        // spring, glyph crossfades with play state.
        Box(
            modifier = Modifier
                .liquidGlassTouch(playTouch)
                .size(64.dp)
                .scale(playScale)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onPlayPause,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (state.isPlaying) {
                    Icons.Rounded.Pause
                } else {
                    Icons.Rounded.PlayArrow
                },
                contentDescription = stringResource(
                    if (state.isPlaying) R.string.action_pause else R.string.action_play,
                ),
                tint = accent,
                modifier = Modifier.size(46.dp),
            )
        }
        CircleIconButton(
            icon = Icons.Rounded.FastForward,
            contentDescription = stringResource(R.string.action_next),
            onClick = onNext,
            tint = accent,
            size = 52.dp,
            iconSize = 34.dp,
        )
        // The last slot holds both shuffle and repeat: the icon shows whichever
        // is active, a tap toggles shuffle and a long press cycles the repeat
        // mode, so neither function was lost.
        val repeatOn = state.repeatMode != RepeatMode.OFF
        val modeIcon = when {
            state.repeatMode == RepeatMode.ONE -> Icons.Rounded.RepeatOne
            repeatOn -> Icons.Rounded.Repeat
            else -> Icons.Rounded.Shuffle
        }
        val modeLabel = when {
            state.repeatMode == RepeatMode.ONE -> stringResource(R.string.player_repeat_one)
            repeatOn -> stringResource(R.string.player_repeat_all)
            state.shuffleOn -> stringResource(R.string.player_shuffle)
            else -> stringResource(R.string.player_shuffle)
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRepeat()
                    },
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onShuffle()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = modeIcon,
                contentDescription = modeLabel,
                tint = if (repeatOn || state.shuffleOn) accent else accent.copy(alpha = 0.55f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TrackOptionsSheet(
    track: Track,
    liked: Boolean,
    onDismiss: () -> Unit,
    onViewArtist: () -> Unit,
    onViewAlbum: () -> Unit,
    onToggleLibrary: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onAddToStory: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SpartialSurface,
    ) {
        val context = LocalContext.current
        val clipboard = LocalClipboardManager.current
        val link = track.externalUrl
            ?: track.videoId?.let { videoId -> "https://music.youtube.com/watch?v=$videoId" }

        Text(
            text = track.title,
            style = MaterialTheme.typography.titleMedium,
            color = SpartialWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        SheetAction(
            label = stringResource(R.string.player_add_to_story),
            subtitle = stringResource(R.string.player_add_to_story_detail),
            icon = Icons.Rounded.AddCircle,
            onClick = onAddToStory,
        )
        if (ArtistCredits.names(track.artist).isNotEmpty()) {
            SheetAction(
                label = stringResource(R.string.player_view_artist),
                icon = Icons.Rounded.Person,
                onClick = onViewArtist,
            )
        }
        if (!track.album.isNullOrBlank()) {
            SheetAction(
                label = stringResource(R.string.player_view_album),
                icon = Icons.Rounded.Album,
                onClick = onViewAlbum,
            )
        }
        SheetAction(
            label = stringResource(
                if (liked) R.string.player_remove_library else R.string.player_add_library,
            ),
            icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            onClick = onToggleLibrary,
        )
        SheetAction(
            label = stringResource(R.string.player_play_next),
            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
            onClick = onPlayNext,
        )
        SheetAction(
            label = stringResource(R.string.player_add_to_queue),
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            onClick = onAddToQueue,
        )
        SheetAction(
            label = stringResource(R.string.player_equalizer),
            icon = Icons.Rounded.GraphicEq,
            onClick = onOpenEqualizer,
        )
        if (link != null) {
            SheetAction(
                label = stringResource(R.string.player_copy_link),
                icon = Icons.Rounded.Link,
                onClick = {
                    onDismiss()
                    clipboard.setText(AnnotatedString(link))
                    Toast.makeText(context, R.string.player_link_copied, Toast.LENGTH_SHORT)
                        .show()
                },
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SheetAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = SpartialWhite,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = SpartialWhite,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGrey,
                )
            }
        }
    }
}

/**
 * The official YouTube embedded player, kept visible above every mode as the
 * YouTube API Services Terms require. On dispose the video pauses and the
 * controller drops the embedded handle.
 */
@Composable
private fun YouTubeEmbeddedCard(videoId: String, onStop: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember { mutableStateOf<YouTubePlayer?>(null) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(videoId) {
        onDispose {
            runCatching { player?.pause() }
            onStop()
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(24.dp))
            .background(Color.Black),
    ) {
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                YouTubePlayerView(context).also(lifecycle::addObserver).apply {
                    addYouTubePlayerListener(
                        object : AbstractYouTubePlayerListener() {
                            override fun onReady(youTubePlayer: YouTubePlayer) {
                                player = youTubePlayer
                                if (loadedVideoId != videoId) {
                                    youTubePlayer.loadVideo(videoId, 0f)
                                    loadedVideoId = videoId
                                }
                            }
                        },
                    )
                }
            },
            update = { view ->
                view.getYouTubePlayerWhenReady(
                    object : YouTubePlayerCallback {
                        override fun onYouTubePlayer(youTubePlayer: YouTubePlayer) {
                            player = youTubePlayer
                            if (loadedVideoId != videoId) {
                                youTubePlayer.loadVideo(videoId, 0f)
                                loadedVideoId = videoId
                            }
                        }
                    },
                )
            },
            onRelease = { view -> lifecycle.removeObserver(view) },
        )
    }
}

@Composable
private fun playerSourceName(sourceId: SourceId): String = stringResource(
    when (sourceId) {
        SourceId.LOCAL -> R.string.player_source_local
        SourceId.YOUTUBE -> R.string.player_source_youtube
        SourceId.YOUTUBE_MUSIC -> R.string.player_source_youtube_music
    },
)
