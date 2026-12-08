/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.core.circle.CircleMessage
import app.nodes.core.circle.CircleStory
import app.nodes.core.circle.CircleTrack
import app.nodes.ui.components.Artwork
import app.nodes.ui.components.EmptyState
import app.nodes.ui.theme.SpartialSpacing
import app.nodes.ui.theme.SpartialType
import app.nodes.ui.theme.SpartialWhite

/**
 * Circle: the social tab. A stories row of songs shared for 24 hours sits above
 * a world chat, with an accent "Add story" pill and a pinned composer.
 *
 * Phase 1 reads and writes [app.nodes.core.circle.CircleRepository]; nothing
 * here knows whether the data is local or networked.
 */
@Composable
fun CircleScreen(
    onNeedProfile: () -> Unit,
    viewModel: CircleViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // One-time messages (e.g. "Play a song first") land in a snackbar. The
    // event carries a string resource id; resolve it in composition with
    // stringResource so a configuration change (e.g. a locale switch) can
    // never leave a stale string queued.
    var pendingMessages by remember { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    var nextMessageId by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is CircleEvent.Message -> {
                    nextMessageId += 1
                    pendingMessages = pendingMessages + (nextMessageId to event.messageRes)
                }
            }
        }
    }
    val pendingMessage = pendingMessages.firstOrNull()
    val messageText = pendingMessage?.let { stringResource(it.second) }
    LaunchedEffect(pendingMessage?.first, messageText) {
        if (pendingMessage != null && messageText != null) {
            snackbarHostState.showSnackbar(messageText)
            pendingMessages = pendingMessages.drop(1)
        }
    }

    // Ask for a profile once per entry; after the user backs out we do not trap
    // them in a loop of "profile setup" screens.
    var askedProfile by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.loaded, state.profile) {
        if (state.loaded && state.profile == null && !askedProfile) {
            askedProfile = true
            onNeedProfile()
        }
    }

    val stories = state.stories
    var viewerOpen by rememberSaveable { mutableStateOf(false) }
    var viewerStart by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CircleBackground)
            .imePadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            CircleHeader(onAddStory = viewModel::addCurrentToStory)
            StoriesRow(
                stories = stories,
                seenIds = state.seenStoryIds,
                onOpen = { index ->
                    viewerStart = index
                    viewerOpen = true
                },
                onAddStory = viewModel::addCurrentToStory,
            )
            if (stories.isEmpty()) {
                Text(
                    text = stringResource(R.string.circle_no_stories),
                    style = MaterialTheme.typography.bodySmall,
                    color = CircleMuted,
                    modifier = Modifier.padding(horizontal = SpartialSpacing.gutter, vertical = 4.dp),
                )
            }
            WorldChatHeader(liveCount = state.liveCount)
            Box(Modifier.weight(1f)) {
                if (state.messages.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.circle_chat_empty_title),
                        description = stringResource(R.string.circle_chat_empty_body),
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else {
                    ChatList(
                        messages = state.messages,
                        onReply = viewModel::setReplyTarget,
                        onPlayTrack = { track -> viewModel.playStoryTrack(track) },
                    )
                }
            }
            Composer(
                draft = state.draft,
                replyTarget = state.replyTarget,
                onDraftChange = viewModel::onDraftChange,
                onSend = viewModel::sendMessage,
                onCancelReply = viewModel::clearReply,
                onShareSong = viewModel::sendCurrentTrackToChat,
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = SpartialSpacing.dockSpace),
        )
    }

    if (viewerOpen && stories.isNotEmpty()) {
        CircleStoryViewer(
            stories = stories,
            startIndex = viewerStart.coerceIn(0, stories.lastIndex),
            onClose = { viewerOpen = false },
            onSeen = viewModel::markStorySeen,
            onPlay = viewModel::playStoryTrack,
        )
    }
}

@Composable
private fun CircleHeader(onAddStory: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = SpartialSpacing.gutter, end = SpartialSpacing.md, top = SpartialSpacing.lg, bottom = SpartialSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.circle_title),
            style = MaterialTheme.typography.headlineLarge,
            color = SpartialWhite,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(CircleAccent)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = CircleOnAccent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.circle_add_story),
                style = SpartialType.pill,
                color = CircleOnAccent,
                modifier = Modifier
                    .clip(CircleShape)
                    .combinedClickableCompat(onClick = onAddStory),
            )
        }
    }
}

@Composable
private fun StoriesRow(
    stories: List<CircleStory>,
    seenIds: Set<String>,
    onOpen: (Int) -> Unit,
    onAddStory: () -> Unit,
) {
    val mine = stories.firstOrNull { it.isMine }
    LazyRow(
        contentPadding = PaddingValues(horizontal = SpartialSpacing.gutter),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.padding(bottom = SpartialSpacing.xs),
    ) {
        item(key = "your-story") {
            if (mine != null) {
                val index = stories.indexOf(mine)
                StoryItem(
                    story = mine,
                    label = stringResource(R.string.circle_your_story),
                    seen = mine.id in seenIds,
                    onClick = { onOpen(index) },
                )
            } else {
                YourStoryAddTile(onClick = onAddStory)
            }
        }
        itemsIndexed(
            items = stories.filterNot { it.isMine },
            key = { _, story -> story.id },
        ) { _, story ->
            val index = stories.indexOf(story)
            StoryItem(
                story = story,
                label = story.userName,
                seen = story.id in seenIds,
                onClick = { onOpen(index) },
            )
        }
    }
}

@Composable
private fun StoryItem(
    story: CircleStory,
    label: String,
    seen: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickableCompat(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Box {
            StoryRing(size = 70.dp, seen = seen, dashed = false) {
                CircleAvatar(
                    name = story.userName,
                    avatarPath = story.avatarPath,
                    size = 56.dp,
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(20.dp)
                    .background(CircleAccent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = CircleOnAccent,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = SpartialWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun YourStoryAddTile(onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickableCompat(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        StoryRing(size = 70.dp, seen = false, dashed = true) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(CircleRaised, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.circle_add_story),
                    tint = CircleAccent,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.circle_your_story),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = SpartialWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WorldChatHeader(liveCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = SpartialSpacing.gutter, end = SpartialSpacing.gutter, top = SpartialSpacing.xs, bottom = SpartialSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.circle_world_chat),
            style = SpartialType.sectionTitle,
            color = SpartialWhite,
        )
        Spacer(Modifier.weight(1f))
        // The count is real, so an empty chat shows no "live" marker at all
        // rather than a made-up crowd.
        if (liveCount > 0) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(LiveGreen, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    R.string.circle_live_count,
                    java.text.NumberFormat.getIntegerInstance().format(liveCount),
                ),
                style = MaterialTheme.typography.labelMedium,
                color = CircleMuted,
            )
        }
    }
}

private val LiveGreen = Color(0xFF4ADE80)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatList(
    messages: List<CircleMessage>,
    onReply: (CircleMessage) -> Unit,
    onPlayTrack: (CircleTrack) -> Unit,
) {
    val byId = remember(messages) { messages.associateBy { it.id } }
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = SpartialSpacing.gutter, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(messages, key = { it.id }) { message ->
            ChatMessageRow(
                message = message,
                replyParent = message.replyToId?.let { byId[it] },
                replyCount = messages.count { it.replyToId == message.id },
                time = timeFormat.format(java.util.Date(message.createdAt)),
                onReply = { onReply(message) },
                onPlayTrack = onPlayTrack,
            )
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: CircleMessage,
    replyParent: CircleMessage?,
    replyCount: Int,
    time: String,
    onReply: () -> Unit,
    onPlayTrack: (CircleTrack) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickableCompat(onClick = {}, onLongClick = onReply),
        verticalAlignment = Alignment.Top,
    ) {
        CircleAvatar(name = message.userName, avatarPath = message.avatarPath, size = 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message.userName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = SpartialWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = CircleMuted,
                )
            }
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp))
                    .background(CircleSurface)
                    .padding(12.dp),
            ) {
                if (replyParent != null) {
                    Text(
                        text = stringResource(
                            R.string.circle_replying_to,
                            replyParent.userName,
                            replyParent.text?.trim()?.take(40).orEmpty(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = CircleAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                message.text?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SpartialWhite,
                    )
                }
                message.sharedTrack?.let { track ->
                    if (message.text != null) Spacer(Modifier.height(8.dp))
                    SharedSongCard(track = track, onPlay = { onPlayTrack(track) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onReply) {
                    Text(
                        text = stringResource(R.string.circle_reply),
                        style = MaterialTheme.typography.labelMedium,
                        color = CircleMuted,
                    )
                }
                if (replyCount > 0) {
                    TextButton(onClick = onReply) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.circle_reply_count,
                                replyCount,
                                replyCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = CircleAccent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedSongCard(track: CircleTrack, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CircleRaised)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            artworkUri = track.artworkUrl,
            title = track.title,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = SpartialWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = CircleMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onPlay,
            modifier = Modifier
                .size(36.dp)
                .background(CircleAccent, CircleShape),
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = stringResource(R.string.circle_play_song),
                tint = CircleOnAccent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Composer(
    draft: String,
    replyTarget: CircleMessage?,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancelReply: () -> Unit,
    onShareSong: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = SpartialSpacing.dockSpace),
    ) {
        if (replyTarget != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = SpartialSpacing.gutter, end = SpartialSpacing.md, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.circle_replying_to,
                        replyTarget.userName,
                        replyTarget.text?.trim()?.take(40).orEmpty(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = CircleAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCancelReply, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.circle_cancel_reply),
                        tint = CircleMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SpartialSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(CircleRaised)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        Text(
                            text = stringResource(R.string.circle_message_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = CircleMuted,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = SpartialWhite),
                        cursorBrush = SolidColor(CircleAccent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                IconButton(onClick = onShareSong, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = stringResource(R.string.circle_share_song),
                        tint = CircleMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onSend,
                enabled = draft.isNotBlank(),
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        if (draft.isNotBlank()) CircleAccent else CircleRaised,
                        CircleShape,
                    ),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = stringResource(R.string.circle_send),
                    tint = if (draft.isNotBlank()) CircleOnAccent else CircleMuted,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * Small wrapper so a slot cannot be both clickable and long-clickable by
 * accident: callers pass whichever they own.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
): Modifier = this.then(
    Modifier.combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
    ),
)
