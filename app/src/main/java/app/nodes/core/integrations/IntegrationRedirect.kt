/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations

import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class IntegrationCallback(val service: IntegrationService, val uri: Uri)

/** Validates and consumes one in-memory random state per official browser OAuth flow. */
@Singleton
class IntegrationRedirect @Inject constructor() {
    private val pending = mutableMapOf<IntegrationService, String>()
    private val deliveries = mutableMapOf<IntegrationService, IntegrationCallback>()
    private val callbacks = MutableSharedFlow<IntegrationService>(
        replay = 2,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val results = callbacks.asSharedFlow()

    @Synchronized
    fun begin(service: IntegrationService): String = randomState().also { pending[service] = it }

    @Synchronized
    fun cancel(service: IntegrationService) {
        pending.remove(service)
        deliveries.remove(service)
    }

    @Synchronized
    fun consume(service: IntegrationService): IntegrationCallback? = deliveries.remove(service)

    @Synchronized
    fun accept(uri: Uri): Boolean {
        if (uri.scheme != SCHEME || uri.host != HOST) return false
        val segments = uri.pathSegments
        val service = when (segments.firstOrNull()) {
            "lastfm" -> IntegrationService.LASTFM
            "spotify" -> IntegrationService.SPOTIFY
            else -> return false
        }
        val expected = pending[service] ?: return false
        // Last.fm's Web Authentication callback preserves this path and adds
        // its short-lived token as a query parameter.
        val received = when (service) {
            IntegrationService.LASTFM -> segments.getOrNull(1)
            IntegrationService.SPOTIFY -> uri.getQueryParameter("state")
        } ?: return false
        if (!MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), received.toByteArray(Charsets.UTF_8))) return false
        pending.remove(service)
        deliveries[service] = IntegrationCallback(service, uri)
        callbacks.tryEmit(service)
        return true
    }

    private fun randomState(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val SCHEME = "spartial"
        const val HOST = "integration"
        const val LASTFM_REDIRECT = "$SCHEME://$HOST/lastfm"
        const val SPOTIFY_REDIRECT = "$SCHEME://$HOST/spotify"
    }
}

/** RFC 7636 public-client PKCE. */
object Pkce {
    fun randomVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
}
