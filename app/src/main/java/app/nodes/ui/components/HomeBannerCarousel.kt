/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.components

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.nodes.R
import app.nodes.core.model.Track
import app.nodes.core.util.thumbnailCandidates
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialType
import app.nodes.ui.theme.SpartialWhite
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * The home banner: a full-bleed carousel of song posters that owns the top of
 * the screen. The artwork fills the pager edge to edge, dissolves into the
 * background black over its lower third, and carries the "now playing" block,
 * the Play / Next pair and the page dots as overlays.
 *
 * Behaviour, per the design:
 *  - auto-advances every 5 s with a 500 ms ease, looping from the last banner
 *    back to the first;
 *  - pauses while the user touches the pager (drag or hold) and while the app
 *    is backgrounded, and never auto-advances at all when the system's
 *    reduced-motion setting is on;
 *  - decodes artwork at display size, keeps one page alive on either side as a
 *    preload, and shows a dark placeholder while a page loads.
 *
 * Posters listed in [upNextIds] are the queue's own next suggestions rather
 * than the provider's rails, and carry an "Up next" tag so the two sources are
 * never confused.
 *
 * The poster's own colour is carried out of the banner: [onActiveTrackChanged]
 * reports the slide that is showing, and [wash] - the colour the caller derived
 * from it - is what the artwork dissolves into at its foot. Home paints the
 * band below from the same colour, so the two halves meet without a seam. This
 * tinting exists only here; no other screen reads it.
 */
@Composable
fun HomeBannerCarousel(
    banners: List<Track>,
    loading: Boolean,
    onPlay: (Track, List<Track>) -> Unit,
    onActiveTrackChanged: (Track) -> Unit,
    modifier: Modifier = Modifier,
    upNextIds: Set<String> = emptySet(),
    wash: Color = SpartialBlack,
    header: @Composable () -> Unit = {},
) {
    if (banners.isEmpty()) {
        // Loading state: a dark block the size of the banner, no skeleton rows.
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(bannerHeight())
                .background(SpartialBlack),
        ) {
            if (loading) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(SpartialWhite.copy(alpha = 0.03f)),
                )
            }
            header()
        }
        return
    }

    val count = banners.size
    val pagerState = key(count) {
        rememberPagerState(
            initialPage = if (count > 1) LOOP_START(count) else 0,
            pageCount = { if (count > 1) Int.MAX_VALUE else count },
        )
    }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val dragging by pagerState.interactionSource.collectIsDraggedAsState()
    val context = LocalContext.current
    // System reduced motion: the animator scale the user (or a battery saver)
    // sets to 0. Auto-advance is motion the user cannot see arrive, so it is
    // disabled outright rather than snapping silently between posters.
    val reducedMotion = rememberReducedMotion(context)

    LaunchedEffect(pagerState, count, lifecycleState, dragging, reducedMotion) {
        if (count <= 1 || lifecycleState != Lifecycle.State.RESUMED || dragging || reducedMotion) {
            return@LaunchedEffect
        }
        delay(AUTO_ADVANCE_MS)
        while (true) {
            try {
                pagerState.animateScrollToPage(
                    page = pagerState.currentPage + 1,
                    animationSpec = tween(SLIDE_MS, easing = FastOutSlowInEasing),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                break
            }
            delay(AUTO_ADVANCE_MS)
        }
    }

    val height = bannerHeight()
    val active = pagerState.currentPage.mod(count)
    val slide = banners[active]

    // Reported so Home can take this poster's colour for the page beneath it.
    // Home owns that colour and hands it back as [wash]: one animation, so the
    // blend below the poster and the band below the banner can never disagree.
    LaunchedEffect(slide) { onActiveTrackChanged(slide) }

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
        ) { page ->
            BannerArtwork(
                track = banners[page.mod(count)],
                targetPx = with(LocalDensity.current) {
                    (LocalConfiguration.current.screenWidthDp.dp.toPx()).toInt()
                },
            )
        }

        // Bottom blend: the poster fades out over its lower third, and into the
        // song's own colour rather than plain black, so the band Home paints
        // below starts on exactly this tone instead of meeting a seam.
        Box(
            Modifier
                .fillMaxWidth()
                .height(height * 0.38f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to wash.copy(alpha = 0.55f),
                        0.80f to wash.copy(alpha = 0.94f),
                        1f to wash,
                    ),
                ),
        )

        // Top scrim: keeps the header and the source badge legible over bright
        // artwork without dimming the poster's centre.
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        0f to SpartialBlack.copy(alpha = 0.55f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            header()
            Spacer(Modifier.weight(1f))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (banners[active].id in upNextIds) {
                    Text(
                        text = stringResource(R.string.home_hero_up_next).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = SpartialWhite.copy(alpha = 0.70f),
                        letterSpacing = 1.4.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    text = banners[active].title,
                    style = SpartialType.sheetTitle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                    color = SpartialWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    text = banners[active].artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SpartialWhite.copy(alpha = 0.70f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                // Play: centred pill at about half the screen width. The
                // carousel itself advances (auto-advance, or a swipe either
                // way) - there is no separate Next control.
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(SpartialWhite.copy(alpha = 0.18f))
                        .clickable(role = Role.Button) {
                            onPlay(banners[active], banners)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.action_play),
                        style = SpartialType.pill.copy(fontSize = 15.sp),
                        color = SpartialWhite,
                    )
                }
                Spacer(Modifier.height(14.dp))
                // Page dots: the active one elongates into a pill.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.weight(1f))
                    repeat(count) { index ->
                        val isActive = index == active
                        Box(
                            Modifier
                                .then(
                                    if (isActive) {
                                        Modifier
                                            .width(16.dp)
                                            .height(6.dp)
                                    } else {
                                        Modifier
                                            .size(6.dp)
                                    },
                                )
                                .clip(CircleShape)
                                .background(SpartialWhite.copy(alpha = if (isActive) 1f else 0.30f)),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** One full-bleed poster, decoded at display size with a dark placeholder. */
@Composable
private fun BannerArtwork(track: Track, targetPx: Int) {
    val context = LocalContext.current
    val candidates = remember(track.artworkUri, targetPx) {
        thumbnailCandidates(track.artworkUri, targetPx)
    }
    val primary = candidates.firstOrNull()
    if (primary == null) {
        GeneratedArt(title = track.title, modifier = Modifier.fillMaxSize(), showInitial = false)
        return
    }
    SubcomposeAsyncImage(
        model = ImageRequest.Builder(context)
            .data(primary)
            .size(targetPx)
            .crossfade(false)
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        loading = { Box(Modifier.fillMaxSize().background(SpartialBlack)) },
        error = {
            val fallback = candidates.getOrNull(1)
            if (fallback == null) {
                GeneratedArt(title = track.title, modifier = Modifier.fillMaxSize(), showInitial = false)
            } else {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(context).data(fallback).size(targetPx).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = { Box(Modifier.fillMaxSize().background(SpartialBlack)) },
                    error = {
                        GeneratedArt(
                            title = track.title,
                            modifier = Modifier.fillMaxSize(),
                            showInitial = false,
                        )
                    },
                )
            }
        },
    )
}

@Composable
internal fun rememberReducedMotion(context: android.content.Context): Boolean {
    return remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}

/** The hero's height. Home measures its colour band from the same number. */
@Composable
internal fun bannerHeight(): androidx.compose.ui.unit.Dp =
    (LocalConfiguration.current.screenHeightDp * 0.60f).dp.coerceIn(420.dp, 560.dp)

private fun LOOP_START(count: Int): Int = (Int.MAX_VALUE / 2) - (Int.MAX_VALUE / 2) % count

private const val AUTO_ADVANCE_MS = 5_000L
private const val SLIDE_MS = 500

/** How long the hero takes to move from one poster's colour to the next's. */
const val HERO_WASH_MS = 420
