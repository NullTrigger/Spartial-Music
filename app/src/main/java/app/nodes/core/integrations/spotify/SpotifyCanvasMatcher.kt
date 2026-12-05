/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import app.nodes.core.model.Track
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

internal data class SpotifyCanvasCandidate(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String?,
    val durationMs: Long,
)

/** Conservative matcher: a false negative is preferable to another song's Canvas. */
internal object SpotifyCanvasMatcher {
    private const val MIN_SCORE = 0.89
    private const val MIN_LEAD = 0.08
    private val artistSeparators = Regex("\\s*(?:,|&|\\bfeat\\.?\\s+|\\bft\\.?\\s+|\\s+x\\s+)\\s*", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("\\s+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    fun bestMatch(track: Track, candidates: List<SpotifyCanvasCandidate>): SpotifyCanvasCandidate? {
        val wantedTitle = normalize(track.title)
        val wantedArtist = primaryArtist(track.artist)
        if (wantedTitle.isBlank() || wantedArtist.isBlank()) return null

        val ranked = candidates.mapNotNull { candidate ->
            if (candidate.id.isBlank() || normalize(candidate.title) != wantedTitle) return@mapNotNull null
            val candidateArtist = candidate.artists.firstOrNull()?.let(::normalize).orEmpty()
            if (candidateArtist != wantedArtist) return@mapNotNull null

            var score = 0.84
            val wantedAlbum = normalize(track.album.orEmpty())
            val candidateAlbum = normalize(candidate.album.orEmpty())
            if (wantedAlbum.isNotBlank() && candidateAlbum.isNotBlank()) {
                score += if (wantedAlbum == candidateAlbum) 0.10 else -0.14
            }

            if (track.durationMs > 0L && candidate.durationMs > 0L) {
                val toleranceMs = (track.durationMs * 0.03)
                    .toLong()
                    .coerceIn(MIN_DURATION_TOLERANCE_MS, MAX_DURATION_TOLERANCE_MS)
                val differenceMs = abs(track.durationMs - candidate.durationMs)
                if (differenceMs > toleranceMs) return@mapNotNull null
                score += 0.06 * (1.0 - differenceMs.toDouble() / toleranceMs)
            }

            candidate to score
        }.sortedByDescending { it.second }

        val (best, score) = ranked.firstOrNull() ?: return null
        if (score < MIN_SCORE) return null
        val runnerUpScore = ranked.getOrNull(1)?.second
        if (runnerUpScore != null && score - runnerUpScore < MIN_LEAD) return null
        return best
    }

    private fun primaryArtist(value: String): String =
        normalize(artistSeparators.split(value, limit = 2).firstOrNull().orEmpty())

    private fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
        val unaccented = buildString(decomposed.length) {
            decomposed.forEach { character ->
                val category = Character.getType(character)
                if (category != Character.NON_SPACING_MARK.toInt() &&
                    category != Character.COMBINING_SPACING_MARK.toInt() &&
                    category != Character.ENCLOSING_MARK.toInt()
                ) append(character)
            }
        }
        return unaccented.lowercase(Locale.ROOT)
            .replace(nonWord, " ")
            .replace(whitespace, " ")
            .trim()
    }

    private const val MIN_DURATION_TOLERANCE_MS = 3_000L
    private const val MAX_DURATION_TOLERANCE_MS = 10_000L
}
