/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialSurface
import app.nodes.ui.theme.SpartialSurfaceHigh
import app.nodes.ui.theme.SpartialWhite
import coil.compose.SubcomposeAsyncImage
import java.io.File

/**
 * Circle's look. It borrows the app's surface stack and text colours and adds
 * only the warm accent and the story-ring gradient the design calls for, so the
 * tab reads as part of Spartial Music rather than as a bolted-on app.
 */
internal val CircleAccent = Color(0xFFFF9F6B)

/** Text drawn on top of the accent fill. */
internal val CircleOnAccent = Color(0xFF1A0F08)

internal val CircleSurface = SpartialSurface
internal val CircleRaised = SpartialSurfaceHigh
internal val CircleMuted = Color(0xFFA3A9B3)

/** The ring around an unseen story. */
internal val StoryRingColors = listOf(
    Color(0xFFFF9F6B),
    Color(0xFFD9467A),
    Color(0xFF7A5CFF),
)

/** The ring around a story that has already been opened. */
internal val StoryRingSeen = SpartialGreyDim

/** A circular avatar drawn from a saved file, or a gradient letter when none. */
@Composable
internal fun CircleAvatar(
    name: String,
    avatarPath: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarPath != null) {
            SubcomposeAsyncImage(
                model = File(avatarPath),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { AvatarLetter(name, size) },
                error = { AvatarLetter(name, size) },
            )
        } else {
            AvatarLetter(name, size)
        }
    }
}

@Composable
private fun AvatarLetter(name: String, size: Dp) {
    val initial = name.trim().firstOrNull()?.uppercase() ?: "?"
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(StoryRingColors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = SpartialWhite,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

/**
 * The story ring around an avatar. Unseen stories get the warm-to-violet
 * gradient, seen stories a flat grey, and "your story" with nothing to show a
 * dashed grey ring that reads as an empty slot.
 */
@Composable
internal fun StoryRing(
    size: Dp,
    seen: Boolean,
    dashed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val strokeWidth = 3.dp
    val gap = 3.dp
    Box(modifier = modifier.size(size)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = strokeWidth.toPx()
            val radius = size.toPx() / 2f - stroke / 2f
            val brush = if (seen) {
                Brush.sweepGradient(listOf(StoryRingSeen, StoryRingSeen))
            } else {
                Brush.sweepGradient(StoryRingColors)
            }
            drawCircle(
                brush = brush,
                radius = radius,
                style = Stroke(
                    width = stroke,
                    pathEffect = if (dashed) {
                        PathEffect.dashPathEffect(floatArrayOf(9f, 7f), 0f)
                    } else {
                        null
                    },
                ),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(strokeWidth + gap),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** Backdrop shared by the Circle surfaces: the app's near-black. */
internal val CircleBackground = SpartialBlack
