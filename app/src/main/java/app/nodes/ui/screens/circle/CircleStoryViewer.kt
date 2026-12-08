/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.nodes.R
import app.nodes.core.circle.CircleStory
import app.nodes.core.circle.CircleTrack
import app.nodes.ui.components.Artwork
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialWhite
import kotlinx.coroutines.delay

/** How long each story lingers before it advances on its own. */
private const val STORY_DURATION_MS = 6_000L

/** Drag distance that closes the viewer, in dp. */
private val CloseDragThreshold = 140.dp

/**
 * Full-screen story viewer: one song per story, tap the right or left half to
 * advance or go back, swipe down to close. Shown as a [Dialog] so it covers the
 * floating bar and the mini player while it is open.
 */
@Composable
internal fun CircleStoryViewer(
    stories: List<CircleStory>,
    startIndex: Int,
    onClose: () -> Unit,
    onSeen: (String) -> Unit,
    onPlay: (CircleTrack) -> Unit,
) {
    if (stories.isEmpty()) return
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, stories.lastIndex)) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val story = stories[index.coerceIn(0, stories.lastIndex)]

    LaunchedEffect(index) {
        onSeen(story.id)
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SpartialBlack)
                .pointerInput(stories, index) {
                    detectTapGestures { offset ->
                        if (offset.x < size.width / 2f) {
                            if (index > 0) index-- else onClose()
                        } else {
                            if (index < stories.lastIndex) index++ else onClose()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragY > CloseDragThreshold.toPx()) onClose() else dragY = 0f
                        },
                        onDragCancel = { dragY = 0f },
                        onVerticalDrag = { _, amount ->
                            if (amount > 0f || dragY > 0f) dragY = (dragY + amount).coerceAtLeast(0f)
                        },
                    )
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = dragY }
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StoryProgress(
                    count = stories.size,
                    current = index,
                    onClose = onClose,
                )
                Spacer(Modifier.height(24.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Artwork(
                        artworkUri = story.track.artworkUrl,
                        title = story.track.title,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.82f)
                            .aspectRatio(1f),
                    )
                }
                Spacer(Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircleAvatar(name = story.userName, avatarPath = story.avatarPath, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = story.userName,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = SpartialWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.circle_your_story_shares),
                            style = MaterialTheme.typography.bodySmall,
                            color = CircleMuted,
                        )
                    }
                    IconButton(
                        onClick = { onPlay(story.track) },
                        modifier = Modifier
                            .size(52.dp)
                            .background(CircleAccent, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.circle_play_song),
                            tint = CircleOnAccent,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = story.track.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = SpartialWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = story.track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CircleMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(40.dp))
            }
        }
    }

    // Auto-advance and reset the segment fill when the story changes.
    LaunchedEffect(index) {
        var elapsed = 0L
        while (elapsed < STORY_DURATION_MS) {
            delay(50)
            elapsed += 50
        }
        if (index < stories.lastIndex) index++ else onClose()
    }
}

@Composable
private fun StoryProgress(
    count: Int,
    current: Int,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(count) { segment ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp)
                    .background(
                        if (segment < current) CircleAccent else SpartialWhite.copy(alpha = 0.24f),
                        CircleShape,
                    ),
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.circle_close_story),
                tint = SpartialWhite,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
