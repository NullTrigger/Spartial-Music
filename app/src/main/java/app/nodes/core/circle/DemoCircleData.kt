/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.circle

/**
 * Canned Circle content for debug builds only.
 *
 * [LocalCircleRepository] seeds this when [app.nodes.BuildConfig.DEBUG] is set,
 * so a developer sees a populated stories row and world chat without a backend.
 * Release builds never call it and start from real empty states.
 */
internal object DemoCircleData {

    /** The local "people online" number shown next to World chat in debug. */
    const val LIVE_COUNT = 1284

    private const val MINUTE = 60_000L

    private data class DemoUser(val id: String, val name: String)

    private val users = listOf(
        DemoUser("demo-maya", "Maya Okafor"),
        DemoUser("demo-theo", "Theo Lindqvist"),
        DemoUser("demo-priya", "Priya Raman"),
        DemoUser("demo-noah", "Noah Bennett"),
        DemoUser("demo-lena", "Lena Costa"),
    )

    private fun track(title: String, artist: String) = CircleTrack(
        sourceId = "local",
        trackId = "demo-${title.lowercase().replace(' ', '-')}",
        title = title,
        artist = artist,
    )

    private val storyTracks = listOf(
        track("Midnight Drive", "Maya Okafor"),
        track("Paper Lanterns", "Theo Lindqvist"),
        track("Monsoon", "Priya Raman"),
        track("Cold Coffee", "Noah Bennett"),
        track("Neon Tide", "Lena Costa"),
    )

    /** Five active stories, staggered so their ages read naturally. */
    fun stories(now: Long): List<CircleStory> = users.mapIndexed { index, user ->
        val createdAt = now - (index + 1) * 37 * MINUTE
        CircleStory(
            id = "demo-story-${user.id}",
            userId = user.id,
            userName = user.name,
            avatarPath = null,
            track = storyTracks[index],
            createdAt = createdAt,
            expiresAt = createdAt + STORY_TTL_MS,
        )
    }

    /** A short conversation, including a reply and a shared song. */
    fun messages(now: Long): List<CircleMessage> {
        val replyId = "demo-message-2"
        return listOf(
            CircleMessage(
                id = "demo-message-1",
                userId = users[0].id,
                userName = users[0].name,
                text = "What is everyone listening to tonight?",
                createdAt = now - 42 * MINUTE,
            ),
            CircleMessage(
                id = replyId,
                userId = users[1].id,
                userName = users[1].name,
                text = "This one has been on repeat all week.",
                sharedTrack = storyTracks[1],
                createdAt = now - 39 * MINUTE,
            ),
            CircleMessage(
                id = "demo-message-3",
                userId = users[2].id,
                userName = users[2].name,
                text = "Adding that to my queue right now.",
                replyToId = replyId,
                createdAt = now - 31 * MINUTE,
            ),
            CircleMessage(
                id = "demo-message-4",
                userId = users[3].id,
                userName = users[3].name,
                text = "Late-night drive playlist, no skips.",
                createdAt = now - 18 * MINUTE,
            ),
            CircleMessage(
                id = "demo-message-5",
                userId = users[4].id,
                userName = users[4].name,
                text = "That cover art is unreal.",
                sharedTrack = storyTracks[4],
                createdAt = now - 6 * MINUTE,
            ),
        )
    }
}
