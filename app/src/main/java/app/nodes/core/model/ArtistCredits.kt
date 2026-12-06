/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.model

/** Helpers for the display-form artist credits stored on a track. */
object ArtistCredits {
    private val separator = Regex(
        "\\s*(?:[,;]|\\s+&\\s+|\\b(?:feat\\.?|ft\\.?|featuring)(?=\\s|$)\\s*)",
        RegexOption.IGNORE_CASE,
    )

    /** Splits common collaboration separators while preserving spelling and order. */
    fun names(credit: String): List<String> = credit
        .split(separator)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase() }

    /** True when [artist] is one of the individually credited names. */
    fun contains(credit: String, artist: String): Boolean {
        val wanted = artist.trim()
        return wanted.isNotEmpty() && names(credit).any { it.equals(wanted, ignoreCase = true) }
    }
}
