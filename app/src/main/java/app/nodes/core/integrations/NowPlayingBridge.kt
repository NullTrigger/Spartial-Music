/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import app.nodes.core.integrations.discord.DiscordPresence
import app.nodes.core.integrations.lastfm.LastFmScrobbler
import app.nodes.playback.PlaybackController
import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * One collector, three consumers.
 *
 * Last.fm wants position and play state, Discord wants the track and the
 * elapsed time, and both need the current settings. Rather than a collector
 * per integration - each with its own idea of what "the current track" is -
 * this joins the player's state with the preferences once and hands the same
 * pair to everyone. Started from [app.nodes.SpartialApplication] and never
 * stopped, matching the player's own lifetime.
 */
@Singleton
class NowPlayingBridge @Inject constructor(
    private val playback: Lazy<PlaybackController>,
    private val prefs: IntegrationPreferences,
    private val scrobbler: LastFmScrobbler,
    private val discord: DiscordPresence,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(playback.get().state, prefs.flow) { state, settings -> state to settings }
                .collect { (state, settings) ->
                    scrobbler.onState(state, settings)
                    discord.onState(state, settings)
                }
        }
    }
}
