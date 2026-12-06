/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistCreditsTest {
    @Test
    fun `names preserves credit order and handles common separators`() {
        assertEquals(
            listOf("Abgyankar", "Nargis Tenji", "Guest Artist", "Fourth"),
            ArtistCredits.names("Abgyankar, Nargis Tenji feat. Guest Artist, Fourth"),
        )
    }

    @Test
    fun `duplicate and empty credit entries are discarded`() {
        assertEquals(
            listOf("Artist", "Second"),
            ArtistCredits.names("Artist, , artist; Second"),
        )
        assertEquals(emptyList<String>(), ArtistCredits.names(" , ; "))
    }

    @Test
    fun `contains matches a complete credited artist case insensitively`() {
        assertTrue(ArtistCredits.contains("Abgyankar, Nargis Tenji", "nargis tenji"))
        assertFalse(ArtistCredits.contains("Abgyankar, Nargis Tenji", "Nargis"))
        assertFalse(ArtistCredits.contains("Abgyankar", ""))
    }
}
