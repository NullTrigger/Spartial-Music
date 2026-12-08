/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.R
import app.nodes.core.circle.CircleMessage
import app.nodes.core.circle.CircleProfile
import app.nodes.core.circle.CircleRepository
import app.nodes.core.circle.CircleStory
import app.nodes.core.circle.CircleTrack
import app.nodes.core.circle.toCircleTrack
import app.nodes.core.circle.toTrack
import app.nodes.core.model.Track
import app.nodes.playback.PlaybackController
import app.nodes.ui.components.AddToStoryBus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the Circle home draws. */
data class CircleUiState(
    /** False until the repository has answered once. */
    val loaded: Boolean = false,
    val profile: CircleProfile? = null,
    val stories: List<CircleStory> = emptyList(),
    val messages: List<CircleMessage> = emptyList(),
    val liveCount: Int = 0,
    /** The post the next message quotes, if any. */
    val replyTarget: CircleMessage? = null,
    /** Story ids opened this session; their ring turns grey. */
    val seenStoryIds: Set<String> = emptySet(),
    val draft: String = "",
)

/** One-time UI signals that must not be replayed on recomposition. */
sealed interface CircleEvent {
    data class Message(@StringRes val messageRes: Int) : CircleEvent
}

/**
 * Circle home logic: it only observes [CircleRepository] and forwards commands,
 * so the same class drives the screen and the app-level "add to story" handler.
 */
@HiltViewModel
class CircleViewModel @Inject constructor(
    private val repository: CircleRepository,
    private val player: PlaybackController,
) : ViewModel() {

    private val _state = MutableStateFlow(CircleUiState())
    val state: StateFlow<CircleUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<CircleEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<CircleEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.profile,
                repository.stories,
                repository.messages,
                repository.liveCount,
            ) { profile, stories, messages, live ->
                Snapshot(profile, stories, messages, live)
            }.collect { snapshot ->
                _state.update {
                    it.copy(
                        loaded = true,
                        profile = snapshot.profile,
                        stories = snapshot.stories,
                        messages = snapshot.messages,
                        liveCount = snapshot.live,
                        // A deleted reply target cannot stay pinned over the input.
                        replyTarget = it.replyTarget?.let { target ->
                            snapshot.messages.firstOrNull { message -> message.id == target.id }
                        },
                    )
                }
            }
        }
    }

    fun onDraftChange(value: String) {
        _state.update { it.copy(draft = value) }
    }

    fun setReplyTarget(message: CircleMessage) {
        _state.update { it.copy(replyTarget = message) }
    }

    fun clearReply() {
        _state.update { it.copy(replyTarget = null) }
    }

    fun markStorySeen(storyId: String) {
        _state.update { it.copy(seenStoryIds = it.seenStoryIds + storyId) }
    }

    /** Sends the typed message, quoting [CircleUiState.replyTarget] if set. */
    fun sendMessage() {
        val current = _state.value
        val text = current.draft.trim()
        if (text.isEmpty()) return
        val replyTo = current.replyTarget?.id
        _state.update { it.copy(draft = "") }
        viewModelScope.launch {
            repository.sendMessage(text = text, replyToId = replyTo)
        }
    }

    /** Shares the playing song as a chat card. */
    fun sendCurrentTrackToChat() {
        val track = player.state.value.current
        if (track == null) {
            _events.tryEmit(CircleEvent.Message(R.string.circle_play_song_first))
            return
        }
        val replyTo = _state.value.replyTarget?.id
        _state.update { it.copy(replyTarget = null) }
        viewModelScope.launch {
            repository.sendMessage(
                text = null,
                sharedTrack = track.toCircleTrack(),
                replyToId = replyTo,
            )
        }
    }

    /** The Circle header's "Add story": posts whatever is playing. */
    fun addCurrentToStory() {
        val track = player.state.value.current
        if (track == null) {
            _events.tryEmit(CircleEvent.Message(R.string.circle_play_song_first))
            return
        }
        AddToStoryBus.request(track)
    }

    /** Posts [track] to the owner's story; used by the app-level coordinator. */
    fun postStory(track: Track) {
        viewModelScope.launch {
            val posted = repository.postStory(track)
            _events.emit(
                CircleEvent.Message(
                    if (posted) R.string.circle_story_added else R.string.circle_story_failed,
                ),
            )
        }
    }

    fun playStoryTrack(track: CircleTrack) {
        val playable = track.toTrack()
        player.playNow(playable, listOf(playable))
    }

    private data class Snapshot(
        val profile: CircleProfile?,
        val stories: List<CircleStory>,
        val messages: List<CircleMessage>,
        val live: Int,
    )
}
