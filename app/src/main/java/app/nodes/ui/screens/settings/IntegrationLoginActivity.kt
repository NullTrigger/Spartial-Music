/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.spotify.SpotifyApi
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Extras this activity reads. */
const val LOGIN_EXTRA_URL = "app.nodes.integration.LOGIN_URL"
const val LOGIN_EXTRA_SERVICE = "app.nodes.integration.LOGIN_SERVICE"

/**
 * The sign-in page in its own activity window, on plain Android views.
 *
 * Every host was tried before this and on some devices each left the page
 * unpainted: a dialog window grey-screened, an overlay inside the activity's
 * composition loaded the page but composited nothing, and a Compose-hosted
 * page in a dedicated activity behaved the same even though the Compose
 * content around it drew fine. This activity therefore has no Compose in it
 * at all - a [android.widget.LinearLayout], a header, a status line and the
 * [WebView], exactly the view hierarchy a classic Android login hosts - so
 * no interop layer stands between the page and the screen.
 *
 * The outcome is reported through the result and the process-global cookie
 * store, not through this activity's state: a `spartial://` callback is fed
 * straight into [IntegrationRedirect] (the shared Integrations view model is
 * still alive on the back stack and consumes it), and a finished Spotify web
 * session leaves its cookie for the caller to capture on return.
 */
@SuppressLint("SetJavaScriptEnabled")
@AndroidEntryPoint
class IntegrationLoginActivity : ComponentActivity() {

    @Inject
    lateinit var redirect: IntegrationRedirect

    /** The page's own view, for back-key history. */
    private var webView: WebView? = null

    /** One line under the header: what the page is doing, always. */
    private lateinit var statusLine: TextView

    /** Temporary: the page's host and whether `sp_dc` is present. */
    private lateinit var diagLine: TextView

    /** The poll that closes on a captured session without any page callback. */
    private var sessionPollJob: Job? = null

    /** Set by the first close, so a later poll cannot turn a cancel into a success. */
    private var closing = false

    /** The host the page is currently on, for the temporary debug line only. */
    private var currentHost: String? = null

    /** Last known cookie presence, so the debug line never reads the store itself. */
    private var sessionPresent = false

    /** The container the page sits in, so a dead renderer can be replaced. */
    private lateinit var pageSlot: LinearLayout

    private var loginUrl: String = ""
    private var isSpotifyLogin: Boolean = false
    private var failedPlayerRedirectCycles = 0
    private var redirectCheckInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(LOGIN_EXTRA_URL)
        if (url == null) {
            finish()
            return
        }
        val isSpotify = intent.getStringExtra(LOGIN_EXTRA_SERVICE) == IntegrationService.SPOTIFY.key
        val titleRes = if (isSpotify) {
            R.string.integrations_spotify_dialog_title
        } else {
            R.string.integrations_lastfm_dialog_title
        }
        loginUrl = url
        isSpotifyLogin = isSpotify

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val cancel = TextView(this).apply {
            text = getString(R.string.integrations_cancel)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(16), dp(12), dp(8), dp(12))
            setOnClickListener { cancelAndFinish() }
        }
        // A sign-in page can leave the user sitting on a "Logged in" screen
        // whose next step never navigates this WebView. Done closes from the
        // cookie store alone, and says so plainly when there is no session yet.
        val done = TextView(this).apply {
            text = getString(R.string.integrations_done)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(8), dp(12), dp(16), dp(12))
            setOnClickListener { onDoneTapped() }
            visibility = if (isSpotify) android.view.View.VISIBLE else android.view.View.GONE
        }
        val title = TextView(this).apply {
            text = getString(titleRes)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            gravity = Gravity.CENTER_VERTICAL
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(28), dp(16), dp(8))
            addView(cancel)
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(done)
        }
        statusLine = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(16), dp(4), dp(16), dp(8))
            // Quiet while everything works: the line only speaks on failure.
            visibility = android.view.View.GONE
        }
        diagLine = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(16), 0, dp(16), dp(6))
            visibility = android.view.View.GONE
        }
        val page = buildWebView(url)
        webView = page

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(header, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            addView(statusLine, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            addView(diagLine, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            addView(page, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
            ))
        }
        pageSlot = root
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = webView
                if (current?.canGoBack() == true) current.goBack() else cancelAndFinish()
            }
        })

        // The session can land in the cookie store without this activity's
        // WebView ever being asked to navigate again - the account page after
        // sign-in is the end of the flow. Watch the store itself for as long
        // as the page is open instead of waiting for a callback.
        if (isSpotify) startSessionPoll()
    }

    /**
     * Builds the configured sign-in page. Kept in one place so a renderer
     * that died can be replaced by an identical fresh one.
     */
    private fun buildWebView(url: String): WebView = WebView(this).apply {
        val web = this
        setBackgroundColor(Color.WHITE)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.userAgentString = USER_AGENT
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        // Without a chrome client the page's JS dialogs and chrome callbacks
        // have no host, and some OEM WebView builds mis-render the page - the
        // dark surface seen on affected devices. The protected-media grant is
        // what a DRM capability check asks for: approved here so a page that
        // does reach the web player never sticks on its "Playback disabled"
        // screen.
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val wanted = request.resources ?: emptyArray()
                if (wanted.contains(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) {
                    request.grant(wanted)
                } else {
                    request.deny()
                }
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == IntegrationRedirect.SCHEME) {
                    redirect.accept(uri)
                    closing = true
                    stopSessionPoll()
                    setResult(RESULT_OK)
                    finish()
                    return true
                }
                if (isSpotifyLogin && uri.host.equals(SPOTIFY_PLAYER_HOST, ignoreCase = true)) {
                    val hasSession = SpotifyApi.hasWebSessionCookie()
                    Log.d(TAG, "Spotify player redirect; sp_dc present=$hasSession")
                    if (finishIfSessionCaptured()) return true
                    retryCaptureBeforeBlocking(view)
                    return true
                }
                // Only the service's https pages load here; every other scheme is blocked.
                return uri.scheme != "https"
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                statusLine.visibility = android.view.View.GONE
                statusLine.setOnClickListener(null)
                rememberHost(url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                rememberHost(url)
                if (url.isSpotifyHost()) finishIfSessionCaptured()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                rememberHost(url)
                if (url.isSpotifyHost()) finishIfSessionCaptured()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                statusLine.text = error?.description?.toString()
                    ?.let { getString(R.string.integrations_page_failed) + " ($it)" }
                    ?: getString(R.string.integrations_page_failed)
                statusLine.visibility = android.view.View.VISIBLE
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceResponse?,
            ) {
                val code = error?.statusCode ?: 0
                if (request?.isForMainFrame != true || code < 400) return
                statusLine.text = getString(R.string.integrations_page_failed) + " (HTTP $code)"
                statusLine.visibility = android.view.View.VISIBLE
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // A dead renderer leaves a dark surface forever if nothing
                // reacts. Replace the page with a fresh one and reload.
                webView = null
                view?.let { gone ->
                    pageSlot.removeView(gone)
                    runCatching { gone.destroy() }
                }
                val fresh = buildWebView(loginUrl)
                webView = fresh
                pageSlot.addView(
                    fresh,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                statusLine.visibility = android.view.View.GONE
                return true
            }
        }
        loadUrl(url)
    }

    /**
     * Closes the page the moment the `sp_dc` session cookie is in the
     * process-global cookie store. The caller captures the value on return;
     * closing before the web player loads is what keeps its "Playback
     * disabled" DRM screen from ever being seen.
     */
    private fun finishIfSessionCaptured(): Boolean {
        if (!canFinishOnSession()) return false
        if (!SpotifyApi.hasWebSessionCookie()) return false
        return finishCaptured()
    }

    /** True while a captured session may still close this page. */
    private fun canFinishOnSession(): Boolean = isSpotifyLogin && !closing

    /**
     * Closes with RESULT_OK for a session already known to be present. Only
     * reached once per page: `closing` keeps a later cancel from being turned
     * into a success.
     */
    private fun finishCaptured(): Boolean {
        if (!canFinishOnSession()) return false
        // Persist the cookie before the caller reads it: right after a Google
        // verification flow the value can otherwise still be in-memory only.
        runCatching { CookieManager.getInstance().flush() }
        sessionPresent = true
        closing = true
        stopSessionPoll()
        setResult(RESULT_OK)
        finish()
        return true
    }

    /** Leaves with no result, so the caller saves nothing. */
    private fun cancelAndFinish() {
        if (closing) return
        closing = true
        stopSessionPoll()
        setResult(RESULT_CANCELED)
        finish()
    }

    /**
     * Watches the cookie store until the session appears or the page closes.
     * The WebView is often done navigating well before the session is written
     * - and after an account-page sign-in it may never navigate again - so this
     * cannot hang off a navigation callback.
     */
    private fun startSessionPoll() {
        if (!isSpotifyLogin || sessionPollJob?.isActive == true) return
        sessionPollJob = lifecycleScope.launch {
            while (isActive && !isFinishing && !isDestroyed) {
                // On the main thread, as every other CookieManager call here is.
                // One read per tick, shared by the debug line and the close.
                sessionPresent = SpotifyApi.hasWebSessionCookie()
                updateDiagLine()
                if (sessionPresent && finishCaptured()) return@launch
                delay(SESSION_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopSessionPoll() {
        sessionPollJob?.cancel()
        sessionPollJob = null
    }

    private fun onDoneTapped() {
        if (finishIfSessionCaptured()) return
        statusLine.text = getString(R.string.integrations_spotify_no_session)
        statusLine.visibility = android.view.View.VISIBLE
        statusLine.setOnClickListener(null)
    }

    /** Remembers the page's host for the debug line. Never keeps a URL. */
    private fun rememberHost(url: String?) {
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
        currentHost = host?.takeIf { it.isNotBlank() }
        updateDiagLine()
    }

    /**
     * Temporary: the current host and whether `sp_dc` is present. Deliberately
     * no cookie value, no query string and no token - only presence, and only
     * from the value the poll last read.
     */
    private fun updateDiagLine() {
        if (!isSpotifyLogin || closing) return
        val presence = if (sessionPresent) "yes" else "no"
        diagLine.text = "${currentHost ?: "-"}  sp_dc: $presence"
        diagLine.visibility = android.view.View.VISIBLE
    }

    /** The sign-in hosts whose pages may finish the flow. */
    private fun String?.isSpotifyHost(): Boolean {
        val host = this?.let { runCatching { Uri.parse(it).host }.getOrNull() } ?: return false
        return host.equals(SPOTIFY_HOST, ignoreCase = true) || host.endsWith("." + SPOTIFY_HOST)
    }

    /**
     * The login page may redirect to the player before its cookie becomes
     * visible to CookieManager. Keep that player navigation blocked while
     * checking three times total, 300 ms apart, then reload the login page once. A
     * second failed redirect cycle stops automatic reloads and offers a
     * tappable manual retry instead.
     */
    private fun retryCaptureBeforeBlocking(view: WebView) {
        if (redirectCheckInProgress) return
        redirectCheckInProgress = true
        lifecycleScope.launch {
            // The immediate check ran in shouldOverrideUrlLoading, so two
            // delayed checks make three attempts total.
            repeat(COOKIE_RETRY_ATTEMPTS - 1) {
                delay(COOKIE_RETRY_DELAY_MS)
                if (finishIfSessionCaptured()) {
                    redirectCheckInProgress = false
                    return@launch
                }
            }
            redirectCheckInProgress = false
            failedPlayerRedirectCycles++
            if (failedPlayerRedirectCycles < MAX_FAILED_REDIRECT_CYCLES) {
                view.loadUrl(SpotifyApi.WEB_LOGIN)
            } else {
                showSessionRetryMessage()
            }
        }
    }

    private fun showSessionRetryMessage() {
        statusLine.text = getString(R.string.integrations_spotify_session_retry)
        statusLine.visibility = android.view.View.VISIBLE
        statusLine.setOnClickListener {
            failedPlayerRedirectCycles = 0
            statusLine.visibility = android.view.View.GONE
            statusLine.setOnClickListener(null)
            webView?.loadUrl(SpotifyApi.WEB_LOGIN)
        }
    }

    override fun onDestroy() {
        stopSessionPoll()
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    /**
     * A plain Chrome identity, the same string the YouTube sign-in uses. The
     * WebView's own user agent carries "; wv", and the sign-in hosts treat
     * that as a lesser browser and answer with a page that never paints.
     */
    private companion object {
        const val TAG = "IntegrationLogin"
        const val SPOTIFY_HOST = "spotify.com"
        const val SPOTIFY_PLAYER_HOST = "open.spotify.com"
        const val SESSION_POLL_INTERVAL_MS = 500L
        const val COOKIE_RETRY_ATTEMPTS = 3
        const val COOKIE_RETRY_DELAY_MS = 300L
        const val MAX_FAILED_REDIRECT_CYCLES = 2
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}