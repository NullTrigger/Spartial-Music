/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import app.nodes.core.integrations.lastfm.LastFmScrobbler
import app.nodes.playback.PlaybackController
import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * One collector joins player state with Last.fm's settings and session scrobbler.
 */
@Singleton
class NowPlayingBridge @Inject constructor(
    private val playback: Lazy<PlaybackController>,
    private val prefs: IntegrationPreferences,
    private val scrobbler: LastFmScrobbler,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(playback.get().state, prefs.flow) { state, settings -> state to settings }
                .collect { (state, settings) ->
                    scrobbler.onState(state, settings.lastFmScrobbling, settings.lastFmNowPlaying)
                }
        }
    }
}
