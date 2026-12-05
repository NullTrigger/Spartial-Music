/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.cover

import app.nodes.core.model.Track

/**
 * A short looping video to play behind Reel or Now Playing in place of the static cover.
 *
 * [url] is either an `https` streaming URL from a provider or an absolute
 * path to a file the user picked. Nothing is ever written to disk except
 * user-picked files - remote covers are streamed and forgotten.
 */
data class AnimatedCover(
    val url: String,
    val providerId: String,
    val isLocalFile: Boolean = false,
)

/**
 * Finds an animated cover for a track, or null. Providers must be cheap:
 * [find] runs while the previous page is still on screen, and the resolver
 * caches the answer per track id for the session.
 *
 * Providers may use documented public APIs or files the user supplies. The
 * opt-in Spotify Canvas provider is the documented exception: it uses the
 * listener's encrypted Spotify web session for its unofficial lookup, never a
 * password, and never logs session material.
 */
interface AnimatedCoverProvider {
    val id: String

    suspend fun find(track: Track): AnimatedCover?
}

object CoverProviderIds {
    const val USER_LOOP = "user-loop"
    const val SPOTIFY_CANVAS = "spotify-canvas"
    const val YOUTUBE_MUSIC = "youtubemusic"
}
