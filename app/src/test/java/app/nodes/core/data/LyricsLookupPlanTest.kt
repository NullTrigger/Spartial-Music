/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.data

import app.nodes.core.lyrics.LyricsPayload
import app.nodes.core.lyrics.LyricsProvider
import app.nodes.core.lyrics.LyricsQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsLookupPlanTest {
    private val lrclib = StubProvider("lrclib")
    private val captions = StubProvider("youtube_captions")
    private val lyricsPlus = StubProvider("lyrics_plus")

    @Test
    fun `selected provider is isolated as first attempt and removed from fallback`() {
        val providers = listOf(lrclib, captions, lyricsPlus)

        val plan = planLyricsLookup(providers, "lyrics_plus")

        assertEquals(lyricsPlus, plan.selectedProvider)
        assertEquals(listOf(lrclib, captions), plan.fallbackProviders)
    }

    @Test
    fun `unknown selection leaves configured order as fallback`() {
        val providers = listOf(lrclib, captions)

        val plan = planLyricsLookup(providers, "not-enabled")

        assertNull(plan.selectedProvider)
        assertEquals(providers, plan.fallbackProviders)
    }

    @Test
    fun `normal lookup keeps configured order`() {
        val providers = listOf(lrclib, captions)

        val plan = planLyricsLookup(providers, null)

        assertNull(plan.selectedProvider)
        assertEquals(providers, plan.fallbackProviders)
    }

    @Test
    fun `pick disabled in settings is still asked first`() {
        // Settings can switch a source off while the player's menu is already
        // drawn; the tap still names it, so it has to be asked rather than
        // quietly answered with the ordinary order.
        val providers = listOf(lrclib, captions)

        val plan = planLyricsLookup(
            providers,
            "lyrics_plus",
            knownProviders = providers + lyricsPlus,
        )

        assertEquals(lyricsPlus, plan.selectedProvider)
        assertEquals(providers, plan.fallbackProviders)
    }

    private data class StubProvider(override val id: String) : LyricsProvider {
        override val displayName: String = id
        override suspend fun fetch(query: LyricsQuery): LyricsPayload = LyricsPayload.NotFound
    }
}
