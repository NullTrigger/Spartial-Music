/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.components

import app.nodes.core.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Add to story" is offered from the player menu and the Circle header, but the
 * story has to be posted by something that outlives the requesting screen and
 * that can first make sure a Circle profile exists. This bus carries the chosen
 * track; the app shell posts it, or detours through profile setup first.
 *
 * Same contract as [AddToPlaylistBus]: a surface names a track, the shell owns
 * the result and clears the request.
 */
object AddToStoryBus {

    private val _track = MutableStateFlow<Track?>(null)
    val track: StateFlow<Track?> = _track.asStateFlow()

    fun request(track: Track) {
        _track.value = track
    }

    fun clear() {
        _track.value = null
    }
}
