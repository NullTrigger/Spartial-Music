/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import app.nodes.core.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyCanvasMatcherTest {
    @Test
    fun `matches normalized title and primary artist with album and duration support`() {
        val track = Track(
            id = "local-1",
            title = "Señorita!",
            artist = "Camila Cabello, Shawn Mendes",
            album = "Shawn Mendes",
            durationMs = 190_000L,
        )
        val candidate = SpotifyCanvasCandidate(
            id = "spotify-1",
            title = "Senorita",
            artists = listOf("Camila Cabello", "Shawn Mendes"),
            album = "Shawn Mendes",
            durationMs = 191_000L,
        )

        assertEquals(candidate, SpotifyCanvasMatcher.bestMatch(track, listOf(candidate)))
    }

    @Test
    fun `rejects a title with a different version suffix`() {
        val track = Track(id = "local-2", title = "Signal", artist = "Artist", durationMs = 200_000L)
        val liveRecording = SpotifyCanvasCandidate(
            id = "spotify-live",
            title = "Signal (Live)",
            artists = listOf("Artist"),
            album = "Live at the Hall",
            durationMs = 201_000L,
        )

        assertNull(SpotifyCanvasMatcher.bestMatch(track, listOf(liveRecording)))
    }

    @Test
    fun `rejects equally plausible duplicate recordings`() {
        val track = Track(
            id = "local-3",
            title = "Midnight Lights",
            artist = "The Example",
            album = "After Hours",
            durationMs = 210_000L,
        )
        val duplicates = listOf("spotify-a", "spotify-b").map { id ->
            SpotifyCanvasCandidate(
                id = id,
                title = "Midnight Lights",
                artists = listOf("The Example"),
                album = "After Hours",
                durationMs = 210_000L,
            )
        }

        assertNull(SpotifyCanvasMatcher.bestMatch(track, duplicates))
    }

    @Test
    fun `rejects candidates whose duration is outside tolerance`() {
        val track = Track(id = "local-4", title = "Same Song", artist = "Artist", durationMs = 200_000L)
        val differentRecording = SpotifyCanvasCandidate(
            id = "spotify-other",
            title = "Same Song",
            artists = listOf("Artist"),
            album = "Compilation",
            durationMs = 230_000L,
        )

        assertNull(SpotifyCanvasMatcher.bestMatch(track, listOf(differentRecording)))
    }
}
