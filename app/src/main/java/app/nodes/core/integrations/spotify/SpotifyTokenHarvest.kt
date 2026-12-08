/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * The bearer token behind Spotify's own web player, minted from the
 * listener's `sp_dc` session cookie rather than an app credential.
 *
 * Spotify retired the direct `get_access_token` endpoint this app used to
 * hit; its replacement (`/api/token`) checks a TOTP the web player computes
 * from a secret buried in its own JS bundle. Signing that request here gets a
 * 200 back with a token, but downstream endpoints refuse a forged one with a
 * 429 that reads exactly like rate limiting. So this loads open.spotify.com
 * for real in an offscreen WebView with the cookie applied, hooks fetch/XHR
 * before the player's bundle runs, and reads the token the page mints for
 * itself. Anonymous tokens are skipped: they cannot read a library or a
 * canvas.
 */
@Singleton
class SpotifyTokenHarvest @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val harvestMutex = Mutex()

    @Volatile
    private var cachedToken: String? = null

    @Volatile
    private var tokenExpiresAtMs: Long = 0L

    @Volatile
    private var cachedClientId: String? = null

    /** The `client_id` off the last successful mint, for the client-token request. */
    fun clientId(): String? = cachedClientId

    /** Drops every cached token so the next call harvests a fresh one. */
    fun invalidate() {
        cachedToken = null
        tokenExpiresAtMs = 0L
        cachedClientId = null
    }

    /**
     * The web player's own bearer for the signed-in listener, or null when
     * [session] is blank, the harvest failed, or the page only offered an
     * anonymous token. Cached until shortly before it expires. [session] is
     * the stored `sp_dc`: the paste route keeps it in the vault only, never
     * in CookieManager, so the caller always passes the vault's copy.
     */
    suspend fun accessToken(session: String): String? {
        if (session.isBlank()) return null
        val now = System.currentTimeMillis()
        cachedToken?.takeIf { now < tokenExpiresAtMs - 30_000L }?.let { return it }
        return harvestMutex.withLock {
            val stillNow = System.currentTimeMillis()
            cachedToken?.takeIf { stillNow < tokenExpiresAtMs - 30_000L }?.let { return@withLock it }
            val harvested = withContext(Dispatchers.Main) { harvestViaWebView(session) } ?: return@withLock null
            Log.d(DIAG_TAG, "harvest captured token (clientId present=${harvested.clientId != null})")
            cachedToken = harvested.token
            tokenExpiresAtMs = harvested.expiresAt
            harvested.clientId?.let { cachedClientId = it }
            harvested.token
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun harvestViaWebView(session: String): HarvestedToken? {
        val deferred = CompletableDeferred<HarvestedToken?>()

        val cookieManager = CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie(COOKIE_URL, "sp_dc=$session; Domain=.spotify.com; Path=/; Secure")
            setCookie(COOKIE_URL_ACCOUNTS, "sp_dc=$session; Domain=.spotify.com; Path=/; Secure")
            flush()
        }
        // The player caches its token in web storage and skips a fresh
        // /api/token request if a live one is already sitting there, leaving
        // the hook with nothing to see — wipe Spotify's own origins so every
        // harvest forces a real mint. Other origins are left alone.
        runCatching {
            val storage = WebStorage.getInstance()
            SPOTIFY_ORIGINS.forEach { storage.deleteOrigin(it) }
        }

        // Written on the UI thread, read on WebView's JavaBridge thread.
        val pageUrl = AtomicReference<String?>(null)
        var webView: WebView? = null
        return try {
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = USER_AGENT
                cookieManager.setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(TokenBridge(deferred) { pageUrl.get() }, BRIDGE_NAME)
                // Without a chrome client some OEM builds mis-render the page.
                webChromeClient = android.webkit.WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !isAllowedSpotifyWebUrl(request.url.toString())

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        pageUrl.set(url)
                        view.evaluateJavascript(HOOK_SCRIPT, null)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        pageUrl.set(url)
                        // Re-assert in case the player navigated client-side
                        // after the onPageStarted injection ran.
                        view.evaluateJavascript(HOOK_SCRIPT, null)
                    }
                }
                loadUrl(PLAYER_URL)
            }
            withTimeoutOrNull(HARVEST_TIMEOUT_MS) { deferred.await() }.also { token ->
                if (token == null) Log.d(DIAG_TAG, "harvest timed out after ${HARVEST_TIMEOUT_MS}ms")
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching {
                webView?.removeJavascriptInterface(BRIDGE_NAME)
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    /** Receives raw `/api/token` response bodies from the hooked page. */
    private inner class TokenBridge(
        private val deferred: CompletableDeferred<HarvestedToken?>,
        private val pageUrl: () -> String?,
    ) {
        @JavascriptInterface
        fun onTokenPayload(payload: String?) {
            if (payload.isNullOrBlank() || deferred.isCompleted) return
            // A page that navigated off Spotify must not feed the bridge.
            if (!isAllowedSpotifyWebUrl(pageUrl())) return
            runCatching {
                val root = JSONObject(payload)
                val token = root.optString("accessToken").takeIf(String::isNotBlank) ?: return
                // The player also mints an anonymous token before the cookie
                // takes effect; that one cannot read a library or a canvas.
                if (root.optBoolean("isAnonymous", false)) return
                val expiresAt = root.optLong("accessTokenExpirationTimestampMs", 0L)
                    .takeIf { it > System.currentTimeMillis() }
                    ?: (System.currentTimeMillis() + DEFAULT_TOKEN_LIFETIME_MS)
                val clientId = root.optString("clientId").takeIf(String::isNotBlank)
                deferred.complete(HarvestedToken(token, expiresAt, clientId))
            }
        }
    }

    private fun isAllowedSpotifyWebUrl(url: String?): Boolean {
        val host = runCatching { java.net.URI(url ?: return false).host?.lowercase() }.getOrNull() ?: return false
        return host == "open.spotify.com" || host == "accounts.spotify.com" || host.endsWith(".spotify.com")
    }

    private data class HarvestedToken(val token: String, val expiresAt: Long, val clientId: String?)

    private companion object {
        /** Temporary diagnostic tag; filter logcat with `adb logcat -s SpotifyDiag`. */
        const val DIAG_TAG = "SpotifyDiag"
        const val BRIDGE_NAME = "SpartialSpotifyTokenBridge"
        const val HARVEST_TIMEOUT_MS = 20_000L
        const val DEFAULT_TOKEN_LIFETIME_MS = 3_600_000L
        const val COOKIE_URL = "https://open.spotify.com"
        const val COOKIE_URL_ACCOUNTS = "https://accounts.spotify.com"
        const val PLAYER_URL = "https://open.spotify.com/"
        val SPOTIFY_ORIGINS = listOf(COOKIE_URL, COOKIE_URL_ACCOUNTS)
        val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        /** Installed before the player's own bundle runs; captures `/api/token`. */
        val HOOK_SCRIPT = """
            (function () {
              if (window.__spartialTokenHook) return;
              window.__spartialTokenHook = true;
              var report = function (body) {
                try { $BRIDGE_NAME.onTokenPayload(body); } catch (e) {}
              };
              var isToken = function (u) {
                try { return String(u).indexOf('/api/token') !== -1; } catch (e) { return false; }
              };
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function (input, init) {
                  var url = (input && input.url) ? input.url : input;
                  var result = origFetch.apply(this, arguments);
                  if (isToken(url)) {
                    try {
                      result.then(function (res) {
                        res.clone().text().then(report).catch(function () {});
                      }).catch(function () {});
                    } catch (e) {}
                  }
                  return result;
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__spartialUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                try {
                  xhr.addEventListener('load', function () {
                    if (isToken(xhr.__spartialUrl)) {
                      try { report(xhr.responseText); } catch (e) {}
                    }
                  });
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}
