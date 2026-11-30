/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import app.nodes.core.model.Track
import app.nodes.core.source.youtubemusic.InnerTubeClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Turns Spotify's catalogue into playable tracks.
 *
 * Spotify supplies the choice, never the audio: every track is looked up on
 * YouTube Music and only kept when the match is convincing - the same title
 * after normalisation and an overlapping artist - so a wrong match is a gap in
 * the queue rather than somebody else's song. Matches are remembered for the
 * process, misses too, and an unmatched entry keeps its Spotify link in the UI
 * so it can be opened there instead.
 */
@Singleton
class SpotifyContent @Inject constructor(
    private val api: SpotifyApi,
    private val innerTube: InnerTubeClient,
) {
    private val hits = HashMap<String, Track>()
    private val misses = HashSet<String>()

    suspend fun playlists(): List<SpotifyPlaylist> = api.playlists()

    suspend fun topTracks(): List<SpotifyTrack> = api.topTracks()

    suspend fun recentlyPlayed(): List<SpotifyTrack> = api.recentlyPlayed()

    suspend fun playlistTracks(playlistId: String): List<SpotifyTrack> = api.playlistTracks(playlistId)

    /**
     * Resolves in small batches: InnerTube is happy with a handful of parallel
     * searches and unhappy with fifty, and a playlist of fifty resolving in
     * about two seconds reads as "loading", not as "broken".
     */
    suspend fun resolveAll(tracks: List<SpotifyTrack>, limit: Int = 60): List<Track> =
        withContext(Dispatchers.IO) {
            tracks.take(limit).chunked(BATCH).flatMap { chunk ->
                coroutineScope {
                    chunk.map { async { resolve(it) } }.awaitAll()
                }
            }.filterNotNull()
        }

    suspend fun resolve(spotifyTrack: SpotifyTrack): Track? {
        val key = spotifyTrack.id
        synchronized(hits) { hits[key] }?.let { return it }
        synchronized(misses) { if (misses.contains(key)) return null }

        val query = listOf(spotifyTrack.title, spotifyTrack.artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val candidates = runCatching { innerTube.search(query, SEARCH_LIMIT) }.getOrNull().orEmpty()
        val match = candidates.firstOrNull { candidate -> matches(candidate, spotifyTrack) }
        if (match != null) {
            synchronized(hits) { hits[key] = match }
        } else {
            synchronized(misses) { misses.add(key) }
        }
        return match
    }

    fun forget() {
        synchronized(hits) { hits.clear() }
        synchronized(misses) { misses.clear() }
    }

    private fun matches(candidate: Track, wanted: SpotifyTrack): Boolean {
        val candidateTitle = normalise(candidate.title)
        val wantedTitle = normalise(wanted.title)
        if (candidateTitle.isBlank() || wantedTitle.isBlank()) return false
        if (candidateTitle != wantedTitle && !candidateTitle.contains(wantedTitle) && !wantedTitle.contains(candidateTitle)) {
            return false
        }
        val artist = normalise(candidate.artist)
        val wantedArtist = normalise(wanted.artist.substringBefore(","))
        if (artist.isBlank() || wantedArtist.isBlank()) return false
        if (!artist.contains(wantedArtist) && !wantedArtist.contains(artist)) return false
        // A live version and the studio cut differ by a word; the duration is
        // the only reliable tie-break when both exist.
        if (candidate.durationMs > 0L && wanted.durationMs > 0L) {
            val delta = kotlin.math.abs(candidate.durationMs - wanted.durationMs)
            if (delta > DURATION_TOLERANCE_MS) return false
        }
        return true
    }

    private fun normalise(value: String): String =
        value.lowercase().filter { it.isLetterOrDigit() }

    private companion object {
        const val BATCH = 5
        const val SEARCH_LIMIT = 8
        const val DURATION_TOLERANCE_MS = 20_000L
    }
}
