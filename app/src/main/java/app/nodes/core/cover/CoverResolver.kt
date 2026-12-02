/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.cover

import app.nodes.core.model.Track
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.jvm.JvmSuppressWildcards

/** Resolves user-provided loops only; service-account sessions are never consulted. */
@Singleton
class CoverResolver @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards AnimatedCoverProvider>,
) {
    private val cache = object : LinkedHashMap<String, AnimatedCover?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AnimatedCover?>) = size > 50
    }

    suspend fun find(track: Track): AnimatedCover? {
        synchronized(cache) { if (cache.containsKey(track.id)) return cache[track.id] }
        val result = providers.firstNotNullOfOrNull { provider -> runCatching { provider.find(track) }.getOrNull() }
        synchronized(cache) { cache[track.id] = result }
        return result
    }

    fun invalidate(trackId: String) { synchronized(cache) { cache.remove(trackId) } }
}
