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

/** Non-secret display/consent settings; API keys and tokens live in IntegrationVault. */
data class IntegrationSettings(
    val lastFmUsername: String = "",
    val lastFmScrobbling: Boolean = true,
    val lastFmNowPlaying: Boolean = true,
    val spotifyClientId: String = "",
    val spotifyConnected: Boolean = false,
    val spotifyAccountName: String = "",
) {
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
            spotifyClientId = prefs[KEY_SPOTIFY_CLIENT_ID].orEmpty(),
            spotifyConnected = prefs[KEY_SPOTIFY_CONNECTED] ?: false,
            spotifyAccountName = prefs[KEY_SPOTIFY_ACCOUNT].orEmpty(),
        )
    }

    suspend fun setLastFm(username: String) = store.edit { prefs ->
        prefs[KEY_LASTFM_USERNAME] = username
        // Both switches are opt-out, on from the moment the listener connects.
        prefs[KEY_LASTFM_SCROBBLING] = true
        prefs[KEY_LASTFM_NOW_PLAYING] = true
    }

    suspend fun disconnectLastFm() = store.edit { prefs ->
        prefs.remove(KEY_LASTFM_USERNAME)
        prefs.remove(KEY_LASTFM_SCROBBLING)
        prefs.remove(KEY_LASTFM_NOW_PLAYING)
    }

    suspend fun setLastFmScrobbling(value: Boolean) = store.edit { it[KEY_LASTFM_SCROBBLING] = value }
    suspend fun setLastFmNowPlaying(value: Boolean) = store.edit { it[KEY_LASTFM_NOW_PLAYING] = value }
    suspend fun setSpotifyClientId(value: String) = store.edit { it[KEY_SPOTIFY_CLIENT_ID] = value }
    suspend fun setSpotifyConnected(name: String) = store.edit {
        it[KEY_SPOTIFY_CONNECTED] = true
        it[KEY_SPOTIFY_ACCOUNT] = name
    }
    suspend fun disconnectSpotify() = store.edit { prefs ->
        prefs.remove(KEY_SPOTIFY_CLIENT_ID)
        prefs.remove(KEY_SPOTIFY_CONNECTED)
        prefs.remove(KEY_SPOTIFY_ACCOUNT)
    }

    private companion object {
        val KEY_LASTFM_USERNAME = stringPreferencesKey("lastfm_username")
        val KEY_LASTFM_SCROBBLING = booleanPreferencesKey("lastfm_scrobbling")
        val KEY_LASTFM_NOW_PLAYING = booleanPreferencesKey("lastfm_now_playing")
        val KEY_SPOTIFY_CLIENT_ID = stringPreferencesKey("spotify_client_id")
        val KEY_SPOTIFY_CONNECTED = booleanPreferencesKey("spotify_connected")
        val KEY_SPOTIFY_ACCOUNT = stringPreferencesKey("spotify_account_name")
    }
}
