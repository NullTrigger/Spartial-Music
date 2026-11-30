/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The credentials the three integrations hold.
 *
 * Everything is in an [EncryptedSharedPreferences] file whose key lives in the
 * Android Keystore, so a copied app-data directory does not hand over a Last.fm
 * session or a Spotify cookie. Unlike the YouTube cookie this one is read and
 * written from several threads, hence the synchronized accessors.
 *
 * [Unreleased]: the Last.fm session key, the Spotify access/refresh pair and
 * the web-player cookie, and the Discord access/refresh pair. Each is cleared
 * by the matching sign-out.
 */
@Singleton
class IntegrationSecrets @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs: SharedPreferences? = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ) as SharedPreferences
    }.getOrNull()

    @Synchronized
    fun get(key: String): String? = prefs?.getString(key, null)?.takeIf { it.isNotBlank() }

    @Synchronized
    fun put(key: String, value: String?) {
        val editor = prefs?.edit() ?: return
        if (value.isNullOrBlank()) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    @Synchronized
    fun clear(vararg keys: String) {
        val editor = prefs?.edit() ?: return
        keys.forEach(editor::remove)
        editor.apply()
    }

    companion object {
        private const val FILE_NAME = "integrations_secrets"

        const val LASTFM_SESSION = "lastfm_session_key"
        const val SPOTIFY_ACCESS = "spotify_access_token"
        const val SPOTIFY_REFRESH = "spotify_refresh_token"
        const val SPOTIFY_EXPIRES_AT = "spotify_expires_at"
        const val SPOTIFY_SP_DC = "spotify_sp_dc"
        const val DISCORD_ACCESS = "discord_access_token"
        const val DISCORD_REFRESH = "discord_refresh_token"
        const val DISCORD_EXPIRES_AT = "discord_expires_at"
    }
}
