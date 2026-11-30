/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The DataStore file these preferences live in; separate from the main one so
 *  an integration reset never touches playback or library settings. */
private val Context.integrationDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "integrations")

/**
 * Everything the three integrations remember between launches.
 *
 * Deliberately not part of [app.nodes.core.data.AppSettings]: that class is
 * local-only user taste, while these fields describe third-party accounts and
 * change together with credentials held elsewhere. Nothing secret is here -
 * session keys and tokens live in [IntegrationSecrets].
 */
data class IntegrationSettings(
    val lastFmUsername: String = "",
    val lastFmScrobbling: Boolean = true,
    val lastFmNowPlaying: Boolean = true,
    val lastFmSendLikes: Boolean = true,
    /** Percentage of the track that must have played before a scrobble. */
    val scrobblePercent: Int = 50,
    /** Tracks shorter than this are never scrobbled, like Last.fm itself. */
    val scrobbleMinSeconds: Int = 30,
    /** Last.fm's four-minute rule: scrobble after this long however long the track is. */
    val scrobbleCapSeconds: Int = 180,
    val spotifyPlaylistsInLibrary: Boolean = true,
    val spotifyRecommendationsOnHome: Boolean = true,
    /** Canvas: the animated cover Spotify's own player shows. Unofficial. */
    val spotifyCanvas: Boolean = true,
    val discordPresence: Boolean = true,
    val discordStatus: String = "online",
    /** 2 is "Listening to" in Discord's activity enum. */
    val discordActivityType: Int = 2,
    val discordStateTemplate: String = "{artist.name}",
    val discordDetailsTemplate: String = "{song.name}",
    val discordButtonLabel: String = "",
    val discordButtonUrl: String = "",
) {
    /** True when Last.fm has a stored session, so the UI can say "connected". */
    val hasLastFmAccount: Boolean get() = lastFmUsername.isNotBlank()
}

/** Non-secret integration preferences, with one setter per field. */
@Singleton
class IntegrationPreferences @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store: DataStore<Preferences> = context.integrationDataStore

    val flow: Flow<IntegrationSettings> = store.data.map { prefs ->
        IntegrationSettings(
            lastFmUsername = prefs[KEY_LASTFM_USERNAME].orEmpty(),
            lastFmScrobbling = prefs[KEY_LASTFM_SCROBBLING] ?: true,
            lastFmNowPlaying = prefs[KEY_LASTFM_NOW_PLAYING] ?: true,
            lastFmSendLikes = prefs[KEY_LASTFM_SEND_LIKES] ?: true,
            scrobblePercent = prefs[KEY_SCROBBLE_PERCENT] ?: 50,
            scrobbleMinSeconds = prefs[KEY_SCROBBLE_MIN] ?: 30,
            scrobbleCapSeconds = prefs[KEY_SCROBBLE_CAP] ?: 180,
            spotifyPlaylistsInLibrary = prefs[KEY_SPOTIFY_PLAYLISTS] ?: true,
            spotifyRecommendationsOnHome = prefs[KEY_SPOTIFY_RECOMMENDATIONS] ?: true,
            spotifyCanvas = prefs[KEY_SPOTIFY_CANVAS] ?: true,
            discordPresence = prefs[KEY_DISCORD_PRESENCE] ?: true,
            discordStatus = prefs[KEY_DISCORD_STATUS] ?: "online",
            discordActivityType = prefs[KEY_DISCORD_ACTIVITY_TYPE] ?: 2,
            discordStateTemplate = prefs[KEY_DISCORD_STATE] ?: "{artist.name}",
            discordDetailsTemplate = prefs[KEY_DISCORD_DETAILS] ?: "{song.name}",
            discordButtonLabel = prefs[KEY_DISCORD_BUTTON_LABEL].orEmpty(),
            discordButtonUrl = prefs[KEY_DISCORD_BUTTON_URL].orEmpty(),
        )
    }

    suspend fun setLastFmUsername(value: String) = put { it[KEY_LASTFM_USERNAME] = value }
    suspend fun setLastFmScrobbling(value: Boolean) = put { it[KEY_LASTFM_SCROBBLING] = value }
    suspend fun setLastFmNowPlaying(value: Boolean) = put { it[KEY_LASTFM_NOW_PLAYING] = value }
    suspend fun setLastFmSendLikes(value: Boolean) = put { it[KEY_LASTFM_SEND_LIKES] = value }
    suspend fun setScrobblePercent(value: Int) = put { it[KEY_SCROBBLE_PERCENT] = value }
    suspend fun setScrobbleMinSeconds(value: Int) = put { it[KEY_SCROBBLE_MIN] = value }
    suspend fun setScrobbleCapSeconds(value: Int) = put { it[KEY_SCROBBLE_CAP] = value }
    suspend fun setSpotifyPlaylistsInLibrary(value: Boolean) = put { it[KEY_SPOTIFY_PLAYLISTS] = value }
    suspend fun setSpotifyRecommendationsOnHome(value: Boolean) = put { it[KEY_SPOTIFY_RECOMMENDATIONS] = value }
    suspend fun setSpotifyCanvas(value: Boolean) = put { it[KEY_SPOTIFY_CANVAS] = value }
    suspend fun setDiscordPresence(value: Boolean) = put { it[KEY_DISCORD_PRESENCE] = value }
    suspend fun setDiscordStatus(value: String) = put { it[KEY_DISCORD_STATUS] = value }
    suspend fun setDiscordActivityType(value: Int) = put { it[KEY_DISCORD_ACTIVITY_TYPE] = value }
    suspend fun setDiscordStateTemplate(value: String) = put { it[KEY_DISCORD_STATE] = value }
    suspend fun setDiscordDetailsTemplate(value: String) = put { it[KEY_DISCORD_DETAILS] = value }
    suspend fun setDiscordButton(label: String, url: String) = put {
        it[KEY_DISCORD_BUTTON_LABEL] = label
        it[KEY_DISCORD_BUTTON_URL] = url
    }

    private suspend fun put(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit { prefs -> block(prefs) }
    }

    private companion object {
        val KEY_LASTFM_USERNAME = stringPreferencesKey("lastfm_username")
        val KEY_LASTFM_SCROBBLING = booleanPreferencesKey("lastfm_scrobbling")
        val KEY_LASTFM_NOW_PLAYING = booleanPreferencesKey("lastfm_now_playing")
        val KEY_LASTFM_SEND_LIKES = booleanPreferencesKey("lastfm_send_likes")
        val KEY_SCROBBLE_PERCENT = intPreferencesKey("scrobble_percent")
        val KEY_SCROBBLE_MIN = intPreferencesKey("scrobble_min_seconds")
        val KEY_SCROBBLE_CAP = intPreferencesKey("scrobble_cap_seconds")
        val KEY_SPOTIFY_PLAYLISTS = booleanPreferencesKey("spotify_playlists_in_library")
        val KEY_SPOTIFY_RECOMMENDATIONS = booleanPreferencesKey("spotify_recommendations_home")
        val KEY_SPOTIFY_CANVAS = booleanPreferencesKey("spotify_canvas")
        val KEY_DISCORD_PRESENCE = booleanPreferencesKey("discord_presence")
        val KEY_DISCORD_STATUS = stringPreferencesKey("discord_status")
        val KEY_DISCORD_ACTIVITY_TYPE = intPreferencesKey("discord_activity_type")
        val KEY_DISCORD_STATE = stringPreferencesKey("discord_state_template")
        val KEY_DISCORD_DETAILS = stringPreferencesKey("discord_details_template")
        val KEY_DISCORD_BUTTON_LABEL = stringPreferencesKey("discord_button_label")
        val KEY_DISCORD_BUTTON_URL = stringPreferencesKey("discord_button_url")
    }
}
