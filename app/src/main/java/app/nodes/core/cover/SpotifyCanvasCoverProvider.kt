/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.cover

import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.core.integrations.spotify.SpotifyCanvasMatcher
import app.nodes.core.model.Track
import javax.inject.Inject
import javax.inject.Singleton

/** Resolves a Spotify Canvas only when Spotify metadata identifies the recording confidently. */
@Singleton
class SpotifyCanvasCoverProvider @Inject constructor(
    private val spotify: SpotifyApi,
) : AnimatedCoverProvider {
    override val id: String = CoverProviderIds.SPOTIFY_CANVAS

    override suspend fun find(track: Track): AnimatedCover? {
        if (!spotify.isConnected()) return null
        val match = SpotifyCanvasMatcher.bestMatch(
            track = track,
            candidates = spotify.searchCanvasCandidates(track),
        ) ?: return null
        val url = spotify.canvasUrl(match.id) ?: return null
        return AnimatedCover(url = url, providerId = id)
    }
}
