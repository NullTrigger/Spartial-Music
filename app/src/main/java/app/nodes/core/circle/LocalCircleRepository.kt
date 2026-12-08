/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.circle

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.nodes.BuildConfig
import app.nodes.core.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The DataStore file the Circle profile lives in; separate from every other
 *  preference so a profile edit never touches playback or library settings. */
private val Context.circleDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "circle_profile")

/**
 * Phase 1 Circle: the profile is persisted, everything social is in memory.
 *
 * A story is one song for 24 hours; messages are a flat world chat that can
 * quote an earlier post and carry a song card. Nothing here talks to a network
 * and nothing leaves the device. [DemoCircleData] fills the session in debug
 * builds so the UI has something to draw; release builds start empty.
 *
 * Phase 2 replaces this class behind [CircleRepository] with a networked
 * implementation and leaves the UI unchanged.
 */
@Singleton
class LocalCircleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : CircleRepository {

    private val store: DataStore<Preferences> = context.circleDataStore

    private val _stories = MutableStateFlow<List<CircleStory>>(emptyList())
    private val _messages = MutableStateFlow<List<CircleMessage>>(emptyList())

    init {
        if (BuildConfig.DEBUG) {
            val now = System.currentTimeMillis()
            _stories.value = DemoCircleData.stories(now)
            _messages.value = DemoCircleData.messages(now)
        }
    }

    override val profile: Flow<CircleProfile?> = store.data
        .map { prefs -> prefs.toProfile() }
        .distinctUntilChanged()

    override val stories: Flow<List<CircleStory>> = _stories
        .map { list ->
            val now = System.currentTimeMillis()
            list.filter { it.isVisibleAt(now) }
                .sortedWith(compareByDescending<CircleStory> { it.isMine }.thenByDescending { it.createdAt })
        }
        .distinctUntilChanged()

    override val messages: Flow<List<CircleMessage>> = _messages
        .map { list -> list.sortedBy { it.createdAt } }
        .distinctUntilChanged()

    override val liveCount: Flow<Int> =
        if (BuildConfig.DEBUG) {
            flowOf(DemoCircleData.LIVE_COUNT)
        } else {
            // Without a backend, "live" is simply how many distinct people have
            // posted this session. Release builds never invent users.
            _messages.map { list -> list.map { it.userId }.distinct().size }
        }

    override suspend fun updateProfile(displayName: String, avatarPath: String?) {
        store.edit { prefs ->
            prefs[KEY_DISPLAY_NAME] = displayName.trim()
            if (avatarPath != null) {
                prefs[KEY_AVATAR_PATH] = avatarPath
            } else {
                prefs.remove(KEY_AVATAR_PATH)
            }
        }
    }

    override suspend fun postStory(track: Track): Boolean {
        val profile = profile.first() ?: return false
        val now = System.currentTimeMillis()
        val story = CircleStory(
            id = UUID.randomUUID().toString(),
            userId = profile.id,
            userName = profile.displayName,
            avatarPath = profile.avatarPath,
            track = track.toCircleTrack(),
            createdAt = now,
            expiresAt = now + STORY_TTL_MS,
        )
        // One active story per user: a new share replaces the owner's old one.
        _stories.update { list -> list.filterNot { it.userId == LOCAL_USER_ID } + story }
        return true
    }

    override suspend fun sendMessage(
        text: String?,
        sharedTrack: CircleTrack?,
        replyToId: String?,
    ): Boolean {
        val profile = profile.first() ?: return false
        val body = text?.trim().orEmpty()
        if (body.isEmpty() && sharedTrack == null) return false
        val message = CircleMessage(
            id = UUID.randomUUID().toString(),
            userId = profile.id,
            userName = profile.displayName,
            avatarPath = profile.avatarPath,
            text = body.ifEmpty { null },
            sharedTrack = sharedTrack,
            replyToId = replyToId,
            createdAt = System.currentTimeMillis(),
        )
        _messages.update { it + message }
        return true
    }

    private fun Preferences.toProfile(): CircleProfile? {
        val name = this[KEY_DISPLAY_NAME]?.trim().orEmpty()
        if (name.isEmpty()) return null
        return CircleProfile(
            id = LOCAL_USER_ID,
            displayName = name,
            avatarPath = this[KEY_AVATAR_PATH],
        )
    }

    private companion object {
        val KEY_DISPLAY_NAME = stringPreferencesKey("circle_display_name")
        val KEY_AVATAR_PATH = stringPreferencesKey("circle_avatar_path")
    }
}
