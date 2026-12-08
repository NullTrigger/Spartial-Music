/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.circle

import app.nodes.core.model.SourceId
import app.nodes.core.model.Track
import kotlinx.coroutines.flow.Flow

/** The local user's Circle profile: a display name and an optional logo. */
data class CircleProfile(
    val id: String,
    val displayName: String,
    val avatarPath: String? = null,
)

/**
 * A frozen copy of a track as it was shared.
 *
 * Circle stores a snapshot rather than a live lookup so a story or a chat card
 * keeps its title and art even if the catalogue later changes. The provider and
 * its own id are kept so the song can still be played through
 * [app.nodes.playback.PlaybackController].
 */
data class CircleTrack(
    val sourceId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
)

/** A song shared for 24 hours. One active story per user. */
data class CircleStory(
    val id: String,
    val userId: String,
    val userName: String,
    val avatarPath: String? = null,
    val track: CircleTrack,
    val createdAt: Long,
    val expiresAt: Long,
) {
    val isMine: Boolean get() = userId == LOCAL_USER_ID

    fun isVisibleAt(now: Long): Boolean = now < expiresAt
}

/** A world-chat post. [text] may be blank when the post only carries a song. */
data class CircleMessage(
    val id: String,
    val userId: String,
    val userName: String,
    val avatarPath: String? = null,
    val text: String? = null,
    val sharedTrack: CircleTrack? = null,
    val replyToId: String? = null,
    val createdAt: Long,
) {
    val isMine: Boolean get() = userId == LOCAL_USER_ID
}

/** The id of the device owner's own profile, story and posts. */
const val LOCAL_USER_ID = "circle-me"

/** How long a story stays visible. */
const val STORY_TTL_MS: Long = 24L * 60L * 60L * 1000L

/** Maps a playable [Track] into the frozen snapshot Circle stores. */
fun Track.toCircleTrack(): CircleTrack = CircleTrack(
    sourceId = sourceId.key,
    trackId = id,
    title = title,
    artist = artist,
    artworkUrl = artworkUri,
    durationMs = durationMs,
)

/** Maps a stored snapshot back to a playable [Track]. */
fun CircleTrack.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artist = artist,
    artworkUri = artworkUrl,
    durationMs = durationMs,
    sourceId = SourceId.fromKey(sourceId),
)

/**
 * Everything the Circle UI reads and writes.
 *
 * Phase 1 ships [LocalCircleRepository]: the profile is persisted in DataStore
 * and stories/posts live in memory for the session. Phase 2 adds a network
 * implementation behind this same interface, so the screens and view models do
 * not have to change.
 */
interface CircleRepository {

    /** The device owner's profile, or null until one is created. */
    val profile: Flow<CircleProfile?>

    /** Active stories from everyone, newest first, expired ones removed. */
    val stories: Flow<List<CircleStory>>

    /** World-chat posts, newest last (reading order is top to bottom). */
    val messages: Flow<List<CircleMessage>>

    /** How many people are in the world chat right now. */
    val liveCount: Flow<Int>

    /** Creates or replaces the local profile. */
    suspend fun updateProfile(displayName: String, avatarPath: String?)

    /** Shares [track] on the owner's story for 24 hours. False without a profile. */
    suspend fun postStory(track: Track): Boolean

    /** Appends a world-chat post. False without a profile. */
    suspend fun sendMessage(
        text: String?,
        sharedTrack: CircleTrack? = null,
        replyToId: String? = null,
    ): Boolean
}
