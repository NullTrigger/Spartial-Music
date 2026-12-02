/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.cover

import app.nodes.core.model.Track
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.jvm.JvmSuppressWildcards

/**
 * Asks registered [AnimatedCoverProvider]s in a fixed priority order and keeps
 * the first answer. Results - including "nothing found" - live in a small
 * in-memory LRU so swiping back never re-asks.
 *
 * A provider that throws is skipped: one broken source must never take the
 * cover down.
 */
@Singleton
class CoverResolver @Inject constructor(
    providers: Set<@JvmSuppressWildcards AnimatedCoverProvider>,
) {
    private val ordered: List<AnimatedCoverProvider> = providers.sortedBy { provider ->
        when (provider.id) {
            CoverProviderIds.USER_LOOP -> 0
            CoverProviderIds.YOUTUBE_MUSIC -> 1
            else -> 2
        }
    }

    private val cache = object : LinkedHashMap<String, AnimatedCover?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AnimatedCover?>) = size > 50
    }

    suspend fun find(track: Track): AnimatedCover? {
        synchronized(cache) { if (cache.containsKey(track.id)) return cache[track.id] }
        val result = ordered.firstNotNullOfOrNull { provider ->
            runCatching { provider.find(track) }.getOrNull()
        }
        synchronized(cache) { cache[track.id] = result }
        return result
    }

    fun invalidate(trackId: String) { synchronized(cache) { cache.remove(trackId) } }
}
