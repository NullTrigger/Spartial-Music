/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one place the app hears about an OAuth redirect.
 *
 * The browser comes back to this app through the `spartial://oauth/...`
 * intent filter on [app.nodes.MainActivity]; that activity hands the URI here
 * and whichever integration is waiting collects it. A [SharedFlow] rather than
 * a single deferred: a redirect that arrives while the screen is being
 * recreated should not be lost, and [extraBufferCapacity] keeps the emission
 * from needing a subscriber at the exact instant it happens.
 */
@Singleton
class IntegrationRedirects @Inject constructor() {

    private val _results = MutableSharedFlow<Uri>(extraBufferCapacity = 4)
    val results: SharedFlow<Uri> = _results.asSharedFlow()

    fun deliver(uri: Uri) {
        _results.tryEmit(uri)
    }

    companion object {
        const val SCHEME = "spartial"
        const val SPOTIFY_REDIRECT = "$SCHEME://oauth/spotify"
        const val DISCORD_REDIRECT = "$SCHEME://oauth/discord"

        /**
         * Last.fm has no registered redirect: `cb` is a parameter of every
         * authorize call, so the app names its own and never loads it. The
         * sheet stops the navigation at this URL and reads `token` from it.
         */
        const val LASTFM_REDIRECT = "https://nulltrigger.github.io/Spartial-Music/oauth/lastfm"
    }
}

/**
 * PKCE helpers shared by Spotify and Discord.
 *
 * Both providers accept a challenge derived with S256, so the verifier never
 * leaves the process and there is no client secret to ship. [randomString] is
 * base64url without padding, which both of them accept and which avoids the
 * escaping headache of `+` and `/`.
 */
internal object Pkce {

    private val random = SecureRandom()

    fun randomString(bytes: Int = 48): String {
        val buffer = ByteArray(bytes)
        random.nextBytes(buffer)
        return Base64Url.encode(buffer)
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64Url.encode(digest)
    }

    private object Base64Url {
        fun encode(bytes: ByteArray): String =
            android.util.Base64.encodeToString(
                bytes,
                android.util.Base64.URL_SAFE or
                    android.util.Base64.NO_WRAP or
                    android.util.Base64.NO_PADDING,
            )
    }
}
