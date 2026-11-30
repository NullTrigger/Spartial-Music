/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.components

import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nodes.R
import app.nodes.ui.theme.SpartialWhite
import app.nodes.ui.theme.darkened
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs

/**
 * One destination of the floating bar: a Phosphor glyph pair (MIT) at two
 * weights - [icon] filled for the selected tab, [iconOutline] at regular weight
 * for the rest. Both are drawn from the same library at the same version, so
 * the two weights are one design and the whole set shares the 256 grid.
 */
data class BottomNavItem(
    val route: String,
    @StringRes val labelRes: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val iconOutline: Int,
)

/* ------------------------------------------------------------------ colour */

/**
 * The bar's frost is deeper than the shared default: it sits over pages whose
 * backdrop below the fold is near-black, and a light blur of near-black is
 * indistinguishable from an opaque slab.
 */
private val BarBlurRadius = 16.dp

/**
 * How much of the playing track's hue the pill carries. A whisper: the bar has
 * to stay readable over any artwork, and its own shape is the thing on show.
 */
private const val PillTintAlpha = 0.12f

/**
 * How much the bubble carries. It *is* the selection, so it takes more colour
 * than the pill it rides in - the tinted frost the reference asks for, still
 * translucent enough that the blurred backdrop reads through it.
 */
private const val BubbleTintAlpha = 0.30f

/**
 * The hue the frost carries, as distinct from the hue the glyph carries.
 *
 * The palette's accent is deliberately light - it has to stay readable drawn on
 * the glass - and a light colour at 30% over a dark backdrop washes to a grey
 * block instead of colouring it. The same hue darkened does the opposite: it
 * deepens the capsule and lets the pale glyph sit on top of it, which is the
 * contrast the reference gets from its solid pill.
 */
private fun Color.glassHue(): Color = darkened(0.58f)

/* ---------------------------------------------------------------- geometry */

/** The pill's inner padding; the four items share what is left. */
private val PillInnerPadding = 4.dp

/**
 * Whether the mini player is being laid out inside the collapsed bar row
 * instead of on its own. The collapsed row gives the capsule only the width
 * left between the two bubbles - about 168dp on a 360dp phone - which is less
 * than the full transport asks for, so the capsule drops to play/pause there.
 * Read by [MiniPlayer] as the default for its `compact` parameter.
 */
val LocalBarCompact = compositionLocalOf { false }

/** The nav row's height, pill and Search circle alike. */
private val PillHeight = 64.dp

/** The bubble at rest is the item width by this height. */
private val BubbleRestHeight = 56.dp

/** Pressed, the lens stands just 2dp proud of the pill, as in the reference. */
private val BubblePressedHeight = 68.dp

/** Pressed, the bubble is only slightly wider; drag velocity adds the stretch. */
private const val BubblePressedWidthScale = 1.08f

/** A fast pull may widen the lens slightly; never enough to reach a neighbour. */
private const val BubbleMaxStretch = 0.18f

/** Keep the selected glyph legible rather than magnifying it excessively. */
private const val TabPressScale = 0.06f

/** Gap between the mini player and the nav row. */
private val MiniPlayerGap = 8.dp

/** Gap between the collapsed row's elements, and its clearance from the edge. */
private val CollapsedGap = 12.dp

/** The nav row sits this far above the system navigation inset. */
private val BarBottomPadding = 12.dp

/** Same horizontal inset for both states, so the circles line up. */
private val BarHorizontalPadding = 16.dp

/**
 * The floating bar, expanded and collapsed.
 *
 * **Placement.** One [Column]: the mini player capsule first, then the nav row
 * last, so the nav row is always the bottom-most element and the mini player's
 * bottom edge sits 8dp above it. Both states bottom out on the same baseline,
 * `safeAreaBottom + 12dp`.
 *
 * **Expanded**: the glass pill (Home, Reel, Sessions, Library) with the
 * Search circle beside it. **Collapsed**: one row - the current tab's circle,
 * the mini player, Search - or, with nothing loaded, two equal circles centred
 * as a group.
 *
 * **Colour.** [accent] is the hue of whatever is playing. The tab the bubble
 * rests on takes it - glyph, label and the bubble's frost - and every other tab
 * stays a white outline. Null (nothing loaded) leaves the bar monochrome, which
 * is the look it had before the music was allowed to colour it.
 *
 * **The bubble** rides in the pill as its own unclipped layer. It is the single
 * source of truth for the selection: its centre decides which tab glows, how
 * much, and where it snaps on release. It grows on the raw pointer-down with no
 * touch slop, is clamped hard inside the pill's padding, and navigates only on
 * release.
 */
@Composable
fun FloatingTabBar(
    currentRoute: String?,
    items: List<BottomNavItem>,
    onSelect: (String) -> Unit,
    hazeState: HazeState? = null,
    collapsed: Boolean = false,
    miniPlayer: (@Composable () -> Unit)? = null,
    onExpand: () -> Unit = {},
    accent: Color? = null,
    modifier: Modifier = Modifier,
) {
    // Order comes from the caller; the last item is the circular search.
    val pillItems = items.dropLast(1)
    val searchItem = items.lastOrNull() ?: return
    if (pillItems.isEmpty()) return
    val context = LocalContext.current
    val reduceMotion = remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }

    if (reduceMotion) {
        BarContent(
            collapsed = collapsed,
            items = items,
            pillItems = pillItems,
            searchItem = searchItem,
            currentRoute = currentRoute,
            onSelect = onSelect,
            onExpand = onExpand,
            hazeState = hazeState,
            miniPlayer = miniPlayer,
            reduceMotion = reduceMotion,
            accent = accent,
            modifier = modifier,
        )
        return
    }

    // Collapsing on scroll used to swap the two layouts on a single frame, so
    // the pill, the capsule and the search circle jumped between arrangements.
    // Both layouts are now kept and cross-faded with the same spring language
    // the capsule uses when it hands over to the player, and the outgoing one
    // moves a few dp in the direction the finger went.
    AnimatedContent(
        targetState = collapsed,
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            val spec = spring<IntOffset>(dampingRatio = 0.88f, stiffness = 460f)
            (fadeIn(tween(durationMillis = 200, delayMillis = 50)) +
                slideInVertically(spec) { height -> height / 5 })
                .togetherWith(
                    fadeOut(tween(durationMillis = 150)) +
                        slideOutVertically(spec) { height -> height / 7 },
                )
                .using(SizeTransform(clip = false))
        },
        label = "barState",
    ) { isCollapsed ->
        BarContent(
            collapsed = isCollapsed,
            items = items,
            pillItems = pillItems,
            searchItem = searchItem,
            currentRoute = currentRoute,
            onSelect = onSelect,
            onExpand = onExpand,
            hazeState = hazeState,
            miniPlayer = miniPlayer,
            reduceMotion = reduceMotion,
            accent = accent,
        )
    }
}

/** The two arrangements of the bar, so either can be animated. */
@Composable
private fun BarContent(
    collapsed: Boolean,
    items: List<BottomNavItem>,
    pillItems: List<BottomNavItem>,
    searchItem: BottomNavItem,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    onExpand: () -> Unit,
    hazeState: HazeState?,
    miniPlayer: (@Composable () -> Unit)?,
    reduceMotion: Boolean,
    accent: Color?,
    modifier: Modifier = Modifier,
) {
    if (!collapsed) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = BarHorizontalPadding)
                .padding(bottom = BarBottomPadding),
        ) {
            // The mini player first, the nav row last - never the other way
            // round, or the capsule ends up below the bar it belongs above.
            if (miniPlayer != null) {
                // Height comes from the capsule itself. A fixed one clipped it
                // - the artwork, the title and the artist line together are
                // taller than the bar used to allow, so the artist's baseline
                // was cut in half under the progress hairline.
                Box(Modifier.fillMaxWidth()) {
                    miniPlayer()
                }
                Spacer(Modifier.height(MiniPlayerGap))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PillHeight),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    TabPill(
                        items = pillItems,
                        currentRoute = currentRoute,
                        onSelect = onSelect,
                        hazeState = hazeState,
                        reduceMotion = reduceMotion,
                        accent = accent,
                    )
                }
                SearchCircle(
                    item = searchItem,
                    selected = currentRoute == searchItem.route,
                    onSelect = onSelect,
                    hazeState = hazeState,
                    size = PillHeight,
                    accent = accent,
                )
            }
        }
    } else {
        CollapsedRow(
            pillItems = pillItems,
            currentRoute = currentRoute,
            onSelect = onSelect,
            onExpand = onExpand,
            hazeState = hazeState,
            searchItem = searchItem,
            miniPlayer = miniPlayer,
            accent = accent,
        )
    }
}

/**
 * The collapsed bar: one [Row] for both cases.
 *
 * With a song loaded the mini player takes the middle at weight 1f and the
 * circles sit at the edges. With nothing loaded the capsule is gone and the two
 * circles centre as a group. The gap between them is the only thing that moves
 * (8dp to 12dp), and it springs, so starting or stopping a song slides the
 * circles apart or together instead of snapping them.
 */
@Composable
private fun CollapsedRow(
    pillItems: List<BottomNavItem>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    onExpand: () -> Unit,
    hazeState: HazeState?,
    searchItem: BottomNavItem,
    miniPlayer: (@Composable () -> Unit)?,
    accent: Color?,
) {
    val hasSong = miniPlayer != null
    val settle = spring<Dp>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMediumLow,
    )
    val gap by animateDpAsState(
        targetValue = if (hasSong) MiniPlayerGap else CollapsedGap,
        animationSpec = settle,
        label = "collapsedGap",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BarHorizontalPadding)
            .padding(bottom = BarBottomPadding),
        // Centred as a group when there is nothing between the circles.
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The circle shows the current pill tab. Search is deliberately not a
        // candidate: the right circle already owns it, and matching it here put
        // the Search glyph on both sides of the collapsed row.
        val current = pillItems.firstOrNull { it.route == currentRoute } ?: pillItems.first()
        Box(
            modifier = Modifier
                .size(BubbleRestHeight)
                .liquidGlass(
                    hazeState = hazeState,
                    shape = CircleShape,
                    blurRadius = BarBlurRadius,
                    tint = accent?.glassHue(),
                    tintAlpha = BubbleTintAlpha,
                )
                .clickable(role = Role.Button, onClick = onExpand),
            contentAlignment = Alignment.Center,
        ) {
            // The circle stands for the current tab, so it wears the current
            // tab's colour: the playing track's hue, or white with nothing
            // loaded. It no longer holds a fixed blue of its own.
            Icon(
                painter = painterResource(current.icon),
                contentDescription = stringResource(R.string.nav_expand),
                tint = accent ?: SpartialWhite,
                modifier = Modifier.size(26.dp),
            )
        }
        if (hasSong) {
            // As above: the capsule's own height, so nothing inside it is
            // clipped when the bar is collapsed.
            Box(Modifier.weight(1f)) {
                CompositionLocalProvider(LocalBarCompact provides true) {
                    miniPlayer?.invoke()
                }
            }
        }
        SearchCircle(
            item = searchItem,
            selected = currentRoute == searchItem.route,
            onSelect = onSelect,
            hazeState = hazeState,
            size = BubbleRestHeight,
            accent = accent,
        )
    }
}

@Composable
private fun SearchCircle(
    item: BottomNavItem,
    selected: Boolean,
    onSelect: (String) -> Unit,
    hazeState: HazeState?,
    size: Dp,
    accent: Color?,
) {
    val touch = rememberLiquidTouch()
    val haptics = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .liquidGlassTouch(touch)
            .size(size)
            .liquidGlass(
                hazeState = hazeState,
                shape = CircleShape,
                touchState = touch,
                blurRadius = BarBlurRadius,
                // Search sits outside the pill, so it carries the hue only
                // while it is the selection: one coloured thing per selection,
                // in either state of the bar.
                tint = if (selected) accent?.glassHue() else null,
                tintAlpha = BubbleTintAlpha,
            )
            .liquidGlassPress(touch, haptics)
            .clickable(role = Role.Tab, onClick = { onSelect(item.route) })
            .testTag("tab-${item.route}")
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (selected) item.icon else item.iconOutline),
            contentDescription = stringResource(item.labelRes),
            tint = if (selected) accent ?: SpartialWhite else SpartialWhite,
            modifier = Modifier.size(26.dp),
        )
    }
}

/**
 * The pill: one glass layer, one bubble layer, one icon layer.
 *
 * The three are siblings, in that order, and none of them is an ancestor of the
 * next - which is what lets the bubble protrude past the pill without being
 * clipped, and what keeps exactly one icon per tab on screen. The bubble is the
 * only thing that moves.
 */
@Composable
private fun TabPill(
    items: List<BottomNavItem>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    hazeState: HazeState?,
    reduceMotion: Boolean,
    accent: Color?,
) {
    val haptics = LocalHapticFeedback.current
    // -1 when the current route is not a pill tab at all (the Search circle,
    // or any nested screen). No pill tab may glow then; the bubble simply
    // rests where it rests.
    val selectedIndex = items.indexOfFirst { it.route == currentRoute }
    val restIndex = selectedIndex.coerceAtLeast(0)
    val bubbleTouch = rememberLiquidTouch()
    // Pointer input is a long-running coroutine. Always call the current
    // callback, not the one captured when the bar was first composed.
    val latestOnSelect by rememberUpdatedState(onSelect)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val pillWidthPx = with(density) { maxWidth.toPx() }
        val innerPaddingPx = with(density) { PillInnerPadding.toPx() }
        // Every item is (pillWidth - 2 x 4dp) / 4 wide.
        val itemWidthPx = (pillWidthPx - 2f * innerPaddingPx) / items.size
        val itemWidth = with(density) { itemWidthPx.toDp() }

        // Item centres, in the pill's own coordinate space.
        fun centreOf(index: Int): Float = innerPaddingPx + itemWidthPx * (index + 0.5f)

        // The bubble's centre is the single source of truth. Everything else -
        // which tab glows, by how much, and where the bubble lands on release -
        // is derived from this one value, so the highlight can never disagree
        // with the bubble.
        val bubbleCentre = remember(items.size, pillWidthPx) {
            Animatable(centreOf(restIndex))
        }
        var hoverIndex by remember(items.size, pillWidthPx) {
            mutableIntStateOf(restIndex)
        }
        // One revisioned target drives every settle animation. Repeated taps
        // on the current tab and external route changes use the same path.
        var settleIndex by remember(items.size, pillWidthPx) {
            mutableIntStateOf(restIndex)
        }
        var settleRevision by remember { mutableIntStateOf(0) }
        var pressed by remember { mutableStateOf(false) }
        var stretch by remember { mutableFloatStateOf(0f) }
        // While the finger is down the bubble *is* the finger. The Animatable
        // only owns it at rest, because `awaitPointerEventScope` is a
        // restricted suspending scope and cannot drive an animation from
        // inside it.
        var liveCentre by remember(items.size, pillWidthPx) {
            mutableFloatStateOf(centreOf(restIndex))
        }

        // Hard clamp: the bubble's bounds stay inside [4dp, pillWidth - 4dp].
        // No overshoot and no rubber band - a drag past the end simply stops.
        val minCentre = innerPaddingPx + itemWidthPx * BubblePressedWidthScale / 2f
        val maxCentre = pillWidthPx - innerPaddingPx - itemWidthPx * BubblePressedWidthScale / 2f
        // Chained rather than coerceIn: a degenerate measurement must clamp
        // to one end instead of throwing on min > max.
        fun clampCentre(x: Float): Float =
            x.coerceAtLeast(minCentre).coerceAtMost(maxCentre)

        fun hoverOf(x: Float): Int =
            (0 until items.size).minByOrNull { abs(x - centreOf(it)) } ?: 0

        // Rest is the item width; pressed it is 1.08x wider and 68dp tall,
        // standing just 2dp proud of the 64dp pill. A spring settles both.
        val geometry = spring<Float>(dampingRatio = 0.75f, stiffness = 400f)
        val grow = if (pressed) 1f else 0f
        val growAnimated = animateFloatAsState(
            targetValue = grow,
            animationSpec = geometry,
            label = "bubbleGrow",
        )
        val bubbleWidthDp = itemWidth * (1f + (BubblePressedWidthScale - 1f) * growAnimated.value)
        val bubbleHeightDp = BubbleRestHeight +
            (BubblePressedHeight - BubbleRestHeight) * growAnimated.value
        val shownCentre = if (pressed) liveCentre else bubbleCentre.value
        val animatedStretch by animateFloatAsState(
            targetValue = if (pressed && !reduceMotion) stretch else 0f,
            animationSpec = spring(dampingRatio = 0.68f, stiffness = 520f),
            label = "bubbleStretch",
        )

        // Keep the lens useful with its local coordinates. The gesture is on
        // the whole pill, while the refraction shader draws inside the bubble.
        fun updateTouch(x: Float, y: Float) {
            val width = itemWidthPx *
                (1f + (BubblePressedWidthScale - 1f) * growAnimated.value)
            val height = with(density) {
                (BubbleRestHeight +
                    (BubblePressedHeight - BubbleRestHeight) * growAnimated.value).toPx()
            }
            bubbleTouch.position = Offset(
                x = x - (liveCentre - width / 2f),
                y = y - (with(density) { PillHeight.toPx() } - height) / 2f,
            )
        }

        // Route changes can also come from Back, accessibility or another
        // control. They request a settle here; the effect below is the only
        // owner of the resting Animatable, so animations cannot cancel or
        // fight the gesture coroutine.
        LaunchedEffect(selectedIndex, pillWidthPx, itemWidthPx) {
            if (!pressed && selectedIndex >= 0 && settleIndex != selectedIndex) {
                settleIndex = selectedIndex
                settleRevision++
            }
        }
        LaunchedEffect(settleIndex, settleRevision, pillWidthPx, itemWidthPx, reduceMotion) {
            if (!pressed) {
                val target = centreOf(settleIndex)
                hoverIndex = settleIndex
                liveCentre = target
                if (reduceMotion) {
                    bubbleCentre.snapTo(target)
                } else {
                    bubbleCentre.animateTo(
                        targetValue = target,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
                    )
                }
            }
        }

        // Layer 1: the pill's own glass. A sibling of the bubble, never its
        // parent, or the clip that rounds the pill would also cut the bubble's
        // protrusion off.
        Box(
            Modifier
                .fillMaxSize()
                .liquidGlass(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(percent = 50),
                    // The lens carries the edge treatment on this bar. Painting
                    // the rim and the fringe on both surfaces doubles them
                    // where they overlap, which reads as a glitch.
                    chroma = false,
                    blurRadius = BarBlurRadius,
                    // The pill wears the hue faintly. Over a near-black page a
                    // blur alone is a black slab, so this is what makes the bar
                    // read as tinted glass rather than as a dark rounded rect.
                    tint = accent?.glassHue(),
                    tintAlpha = PillTintAlpha,
                ),
        )

        // Layer 2: the bubble. No clip on this box or anything above it.
        Box(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .offset(
                        x = with(density) {
                            (shownCentre - bubbleWidthDp.toPx() / 2f).toDp()
                        },
                        y = (PillHeight - bubbleHeightDp) / 2f,
                    )
                    .size(bubbleWidthDp, bubbleHeightDp)
                    .graphicsLayer {
                        // Stretch is animated back to rest as well, so release
                        // never turns the lens into a different shape in one frame.
                        scaleX = 1f + animatedStretch
                    }
                    .liquidGlass(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(percent = 50),
                        touchState = bubbleTouch,
                        refraction = pressed && !reduceMotion,
                        // The lens rides on top of the bar's glass, so it
                        // carries its own shadow. A full one on both surfaces
                        // piles up into a dark halo around the bubble.
                        shadowElevation = LiquidGlassDefaults.lensShadowElevation,
                        shadowAlpha = LiquidGlassDefaults.lensShadowAlpha,
                        // A flat hairline instead of the shared rim gradient:
                        // the bar's rim already provides the specular edge, and
                        // two gradients on top of each other band badly.
                        borderBrush = SolidColor(Color.White.copy(alpha = 0.30f)),
                        borderWidth = 1.dp,
                        // The bubble is the selection, so it carries the hue
                        // most strongly: a tinted frost, still translucent
                        // enough that the blurred backdrop reads through the
                        // colour rather than being replaced by it.
                        tint = accent?.glassHue(),
                        tintAlpha = BubbleTintAlpha,
                    )
                    .testTag("bubble"),
            )
        }

        // Layer 3: exactly one icon and one label per tab.
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { index, item ->
                Tab(
                    item = item,
                    selected = index == selectedIndex,
                    proximity = proximityOf(shownCentre, centreOf(index), itemWidthPx),
                    pressed = pressed,
                    onSelect = onSelect,
                    accent = accent,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // The gesture: raw pointer events on the whole pill. No drag detector
        // and no touch slop, so the bubble starts moving on the frame the finger
        // lands, and navigation happens once - on release.
        //
        // The loop is split in two on purpose. `awaitPointerEventScope` is a
        // restricted suspending scope: it may only await pointer events, so the
        // finger tracking below touches plain state and nothing else, and the
        // spring back to the nearest tab runs outside it.
        val dragModifier = Modifier.pointerInput(items, pillWidthPx, itemWidthPx) {
            while (true) {
                var pressedNow = false
                var releaseX = liveCentre
                var releaseIndex = hoverIndex
                awaitPointerEventScope {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Press) return@awaitPointerEventScope
                    val down = event.changes.firstOrNull() ?: return@awaitPointerEventScope
                    down.consume()
                    pressedNow = true
                    val pointerId = down.id
                    val dragOrigin = clampCentre(down.position.x)

                    pressed = true
                    stretch = 0f
                    bubbleTouch.pressed = true
                    liveCentre = dragOrigin
                    updateTouch(down.position.x, down.position.y)
                    hoverIndex = hoverOf(liveCentre)
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                    var lastX = down.position.x
                    var speed = 0f
                    while (true) {
                        val move = awaitPointerEvent(PointerEventPass.Initial)
                        val change = move.changes.firstOrNull { it.id == pointerId } ?: break
                        val x = change.position.x
                        speed = speed * 0.6f + abs(x - lastX) * 0.4f
                        lastX = x

                        val clamped = clampCentre(x)
                        liveCentre = clamped
                        updateTouch(x, change.position.y)

                        val hovered = hoverOf(clamped)
                        if (hovered != hoverIndex) {
                            hoverIndex = hovered
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }

                        // Travel gives a small liquid stretch; velocity adds
                        // a little extra on a flick. The available room limits
                        // it smoothly at either end instead of switching the
                        // stretch off in one frame.
                        val travel = abs(clamped - dragOrigin) / itemWidthPx * 0.16f
                        val velocity = speed / (itemWidthPx * 4f)
                        val candidate = (travel + velocity).coerceIn(0f, BubbleMaxStretch)
                        val baseWidth = itemWidthPx * BubblePressedWidthScale
                        val availableWidth = 2f * minOf(
                            clamped - innerPaddingPx,
                            pillWidthPx - innerPaddingPx - clamped,
                        )
                        val room = (availableWidth / baseWidth - 1f).coerceAtLeast(0f)
                        stretch = candidate.coerceAtMost(room)

                        change.consume()
                        if (!change.pressed) break
                    }

                    releaseX = liveCentre
                    releaseIndex = hoverOf(liveCentre)
                }
                if (!pressedNow) continue

                // Hand over the current position before returning ownership to
                // the spring. Navigation is deliberately not held until the
                // animation finishes. Always report a real release, including
                // Home: the caller decides whether to navigate or scroll top.
                stretch = 0f
                bubbleTouch.pressed = false
                hoverIndex = releaseIndex
                bubbleCentre.snapTo(releaseX)
                pressed = false
                settleIndex = releaseIndex
                settleRevision++
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                // Always report the release, including Home. The caller
                // decides between navigating and scrolling back to the top, so
                // the bubble can never swallow a tap by comparing against a
                // route it captured long ago.
                latestOnSelect(items[releaseIndex].route)
            }
        }
        Box(Modifier.fillMaxSize().then(dragModifier))
    }
}

/** 1 under the bubble's centre, falling to 0 one item width away. */
private fun proximityOf(centre: Float, itemCentre: Float, itemWidth: Float): Float =
    (1f - abs(centre - itemCentre) / itemWidth).coerceIn(0f, 1f)

@Composable
private fun Tab(
    item: BottomNavItem,
    selected: Boolean,
    proximity: Float,
    pressed: Boolean,
    onSelect: (String) -> Unit,
    accent: Color?,
    modifier: Modifier = Modifier,
) {
    // The tab the bubble rests on takes the playing track's colour and fills
    // in; the others stay white outlines. The fade follows proximity rather
    // than the route, so the hue travels with the bubble during a drag.
    val inactive = SpartialWhite.copy(alpha = 0.62f)
    val tint = lerp(inactive, accent ?: SpartialWhite, proximity)
    // Magnification only while the bubble is held: at rest every icon is the
    // same size.
    val scale = 1f + TabPressScale * proximity * (if (pressed) 1f else 0f)
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .testTag("tab-${item.route}")
            // No clickable: the pill owns the gesture and the selection, so a
            // second detector here would fire alongside it. Activation is
            // still exposed to accessibility through the semantics action.
            .semantics {
                role = Role.Tab
                this.selected = selected
                onClick {
                    onSelect(item.route)
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // Two weights of one glyph, crossfaded on proximity: the tab fills in
        // as the lens arrives and drops back to an outline as it leaves. Only
        // the filled one carries the label, so the tab keeps exactly one
        // accessible name at any point in the drag.
        Box(
            modifier = Modifier.size(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(item.iconOutline),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(26.dp).alpha(1f - proximity),
            )
            Icon(
                painter = painterResource(item.icon),
                contentDescription = stringResource(item.labelRes),
                tint = tint,
                modifier = Modifier.size(26.dp).alpha(proximity),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(item.labelRes),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                letterSpacing = 0.2.sp,
            ),
            color = tint,
            maxLines = 1,
        )
    }
}

/**
 * The bar's destinations, in display order: the four primary tabs in the pill,
 * Search last (it renders as the separate circle). Glyphs are Phosphor drawables
 * at two weights - fill for the selected tab, regular for the rest - all from
 * the same release, so the set is one design on one grid.
 */
val SpartialNavItems = listOf(
    BottomNavItem(
        "home",
        R.string.nav_home,
        R.drawable.ic_nav_home,
        R.drawable.ic_nav_home_outline,
    ),
    BottomNavItem(
        "reel",
        R.string.nav_reel,
        R.drawable.ic_nav_reel,
        R.drawable.ic_nav_reel_outline,
    ),
    BottomNavItem(
        "sessions",
        R.string.nav_sessions,
        R.drawable.ic_nav_sessions,
        R.drawable.ic_nav_sessions_outline,
    ),
    BottomNavItem(
        "library",
        R.string.nav_library,
        R.drawable.ic_nav_library,
        R.drawable.ic_nav_library_outline,
    ),
    BottomNavItem(
        "search",
        R.string.nav_search,
        R.drawable.ic_nav_search,
        R.drawable.ic_nav_search_outline,
    ),
)
