/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun `plain timed lyrics parse stamps in order`() {
        val parsed = LyricsParser.parse(
            """
            [00:01.00]First line
            [00:02.50]Second line
            """,
        )
        assertTrue(parsed.synced)
        assertEquals(2, parsed.lines.size)
        assertEquals(1_000L, parsed.lines[0].timeMs)
        assertEquals(2_500L, parsed.lines[1].timeMs)
        assertEquals(2_500L, parsed.lines[0].endMs)
    }

    @Test
    fun `positive offset shifts every line earlier`() {
        val parsed = LyricsParser.parse(
            """
            [offset:18500]
            [00:30.00]First line
            [00:35.00]Second line
            """,
        )
        assertEquals(11_500L, parsed.lines[0].timeMs)
        assertEquals(16_500L, parsed.lines[1].timeMs)
        // Ends follow the shifted starts, not the unshifted tail.
        assertEquals(16_500L, parsed.lines[0].endMs)
    }

    @Test
    fun `negative offset shifts every line later`() {
        val parsed = LyricsParser.parse(
            """
            [offset:-3000]
            [00:02.00]First line
            [00:06.00]Second line
            """,
        )
        assertEquals(5_000L, parsed.lines[0].timeMs)
        assertEquals(9_000L, parsed.lines[1].timeMs)
    }

    @Test
    fun `a large positive offset clamps timestamps at zero`() {
        val parsed = LyricsParser.parse(
            """
            [offset:5000]
            [00:01.00]First line
            [00:04.00]Second line
            """,
        )
        assertEquals(0L, parsed.lines[0].timeMs)
        assertEquals(0L, parsed.lines[1].timeMs)
        assertEquals(5_000L, parsed.lines[0].endMs)
    }

    @Test
    fun `with several offset tags the last one wins`() {
        val parsed = LyricsParser.parse(
            """
            [offset:1000]
            [offset:3000]
            [00:02.00]First line
            [00:05.00]Second line
            """,
        )
        assertEquals(0L, parsed.lines[0].timeMs)
        assertEquals(2_000L, parsed.lines[1].timeMs)
    }

    @Test
    fun `offset after the stamps still applies to the whole file`() {
        // Providers place the tag wherever; the correction covers the track.
        val parsed = LyricsParser.parse(
            """
            [00:02.00]First line
            [offset:500]
            [00:05.00]Second line
            """,
        )
        assertEquals(1_500L, parsed.lines[0].timeMs)
        assertEquals(4_500L, parsed.lines[1].timeMs)
    }

    @Test
    fun `offset shifts word-level timing too`() {
        val parsed = LyricsParser.parse(
            """
            [offset:1000]
            [00:02.00]<00:02.00>Hello <00:02.40>world
            """,
        )
        val line = parsed.lines[0]
        assertEquals(1_000L, line.timeMs)
        assertEquals("Hello world", line.text)
        assertEquals(1_000L, line.words[0].startMs)
        assertEquals(1_400L, line.words[0].endMs)
        assertEquals(1_400L, line.words[1].startMs)
    }

    @Test
    fun `offset text embedded in a lyric line stays text`() {
        // Only a whole `[offset:…]` line corrects timestamps; the same bracket
        // inside lyric text is part of the line.
        val parsed = LyricsParser.parse(
            """
            [offset:1000]
            [00:02.00]Singing [offset:1000] in the rain
            """,
        )
        assertEquals("Singing [offset:1000] in the rain", parsed.lines[0].text)
        assertEquals(1_000L, parsed.lines[0].timeMs)
    }
}
