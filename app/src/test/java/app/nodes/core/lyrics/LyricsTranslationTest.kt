/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.lyrics

import app.nodes.core.model.LyricLine
import app.nodes.core.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTranslationTest {
    @Test
    fun `translation preserves line timing and clears source word timing`() {
        val original = listOf(
            LyricLine(timeMs = 1_000L, text = "Hello there", endMs = 2_000L, words = listOf(
                LyricWord(text = "Hello", startMs = 1_000L, endMs = 1_400L),
            )),
            LyricLine(timeMs = 2_100L, text = "Goodbye", endMs = 3_000L),
        )

        val translated = applyTranslations(
            original,
            mapOf(0 to "Hola", 1 to "Adiós"),
        )

        assertEquals("Hola", translated[0].text)
        assertEquals(1_000L, translated[0].timeMs)
        assertEquals(2_000L, translated[0].endMs)
        assertEquals(emptyList<LyricWord>(), translated[0].words)
        assertEquals("Adiós", translated[1].text)
        assertEquals(2_100L, translated[1].timeMs)
        assertEquals(3_000L, translated[1].endMs)
    }

    @Test
    fun `untranslated blank lines keep their original line`() {
        val original = listOf(
            LyricLine(timeMs = 0L, text = "First"),
            LyricLine(timeMs = 1_000L, text = ""),
            LyricLine(timeMs = 2_000L, text = "Last"),
        )

        val translated = applyTranslations(original, mapOf(0 to "Primero", 2 to "Último"))

        assertEquals("Primero", translated[0].text)
        assertEquals(original[1], translated[1])
        assertEquals("Último", translated[2].text)
    }

    @Test
    fun `a response split one segment per line maps back to the input lines`() {
        assertEquals(
            listOf("पंक्ति एक", "पंक्ति दो"),
            splitTranslationChunks("पंक्ति एक\nपंक्ति दो", 2),
        )
    }

    @Test
    fun `a trailing newline carried by the last segment is dropped`() {
        // gtx may hand the newline to the following segment; the joined
        // response then ends with one and must not count as an extra line.
        assertEquals(
            listOf("Hello", "World"),
            splitTranslationChunks("Hello\nWorld\n", 2),
        )
    }

    @Test
    fun `a merged response falls back to the per-line path`() {
        // With a merged single segment the count no longer matches, so the
        // caller retries each line individually instead of misaligning them.
        assertEquals(
            emptyList<String>(),
            splitTranslationChunks("Hello World", 2),
        )
        assertEquals(
            emptyList<String>(),
            splitTranslationChunks("Hello\n\nWorld", 2),
        )
    }
}
