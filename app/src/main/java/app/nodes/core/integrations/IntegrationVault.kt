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

/** The two services currently supported by the integrations surface. */
enum class IntegrationService(val key: String) {
    LASTFM("lastfm"),
    SPOTIFY("spotify"),
}

/**
 * Encrypted, app-private storage for OAuth/session material and user-supplied
 * integration configuration. The master key is held by Android Keystore.
 * Creation can fail on damaged/unsupported keystore state: every operation is
 * then a safe no-op/null rather than taking playback or the settings screen
 * down. No caller should log a value read from here.
 */
@Singleton
class IntegrationVault @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val masterKey: MasterKey? = runCatching {
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    }.getOrNull()
    private val contextRef = context.applicationContext
    private val prefs: SharedPreferences? = runCatching {
        val key = masterKey ?: return@runCatching null
        EncryptedSharedPreferences.create(
            context, FILE_NAME, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ) as SharedPreferences
    }.getOrNull()

    init { migrateLegacy(context) }

    /** Move existing encrypted Last.fm/Spotify credentials, then discard the old file. */
    private fun migrateLegacy(context: Context) = runCatching {
        val key = masterKey ?: return@runCatching
        val target = prefs ?: return@runCatching
        val legacy = EncryptedSharedPreferences.create(
            context, "integrations_secrets", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        val mapping = mapOf(
            "lastfm_session_key" to "lastfm.session",
            "spotify_access_token" to "spotify.access",
            "spotify_refresh_token" to "spotify.refresh",
            "spotify_expires_at" to "spotify.expires_at",
        )
        val editor = target.edit()
        mapping.forEach { (old, new) ->
            val value = legacy.getString(old, null)
            if (!value.isNullOrBlank() && target.getString(new, null).isNullOrBlank()) editor.putString(new, value)
        }
        if (editor.commit()) {
            // Also erases obsolete Canvas cookies and Discord tokens held by
            // older app versions once the supported credentials are migrated.
            legacy.edit().clear().commit()
        }
    }

    /** Null for absent values or when encrypted storage cannot be read. */
    @Synchronized
    fun read(service: IntegrationService, name: String): String? = runCatching {
        prefs?.getString(key(service, name), null)?.takeIf(String::isNotBlank)
            ?: readLegacy(service, name)
    }.getOrNull()

    private fun readLegacy(service: IntegrationService, name: String): String? = runCatching {
        val context = contextRef ?: return@runCatching null
        val key = masterKey ?: return@runCatching null
        val old = EncryptedSharedPreferences.create(
            context, "integrations_secrets", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        val legacyKey = when (service to name) {
            IntegrationService.LASTFM to "session" -> "lastfm_session_key"
            IntegrationService.SPOTIFY to "access" -> "spotify_access_token"
            IntegrationService.SPOTIFY to "refresh" -> "spotify_refresh_token"
            IntegrationService.SPOTIFY to "expires_at" -> "spotify_expires_at"
            IntegrationService.SPOTIFY to "client_id" -> return@runCatching null
            IntegrationService.SPOTIFY to "account" -> return@runCatching null
            else -> return@runCatching null
        }
        old.getString(legacyKey, null)?.takeIf(String::isNotBlank)
    }.getOrNull()

    /** False if the vault is unavailable or the write could not be applied. */
    @Synchronized
    fun save(service: IntegrationService, name: String, value: String): Boolean = runCatching {
        require(value.isNotBlank())
        prefs?.edit()?.putString(key(service, name), value)?.commit() == true
    }.getOrDefault(false)

    @Synchronized
    fun clear(service: IntegrationService, vararg names: String): Boolean = runCatching {
        val editor = prefs?.edit() ?: return false
        names.forEach { editor.remove(key(service, it)) }
        editor.commit()
    }.getOrDefault(false)

    @Synchronized
    fun clearService(service: IntegrationService): Boolean = runCatching {
        val store = prefs ?: return false
        val editor = store.edit()
        store.all.keys.filter { it.startsWith("${service.key}.") }.forEach(editor::remove)
        if (service == IntegrationService.LASTFM) editor.remove("lastfm_session_key")
        if (service == IntegrationService.SPOTIFY) {
            listOf("spotify_access_token", "spotify_refresh_token", "spotify_expires_at").forEach(editor::remove)
        }
        editor.commit()
    }.getOrDefault(false)

    private fun key(service: IntegrationService, name: String): String =
        "${service.key}.${name.replace(Regex("[^a-zA-Z0-9_.-]"), "_")}"

    private companion object {
        const val FILE_NAME = "integrations_vault"
    }
}
