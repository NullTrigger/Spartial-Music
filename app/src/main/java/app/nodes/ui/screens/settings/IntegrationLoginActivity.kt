/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.graphics.Color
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
import kotlinx.coroutines.delay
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
            setOnClickListener { finish() }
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
        }
        statusLine = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(16), dp(4), dp(16), dp(8))
            // Quiet while everything works: the line only speaks on failure.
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
            addView(page, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
            ))
        }
        pageSlot = root
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val current = webView
                if (current?.canGoBack() == true) current.goBack() else finish()
            }
        })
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
                // The session can appear during another authentication
                // navigation too; check before letting the next page load.
                if (isSpotifyLogin && finishIfSessionCaptured()) return true
                // Only the service's https pages load here; every other scheme is blocked.
                return uri.scheme != "https"
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                statusLine.visibility = android.view.View.GONE
                statusLine.setOnClickListener(null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                finishIfSessionCaptured()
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
        if (!isSpotifyLogin || !SpotifyApi.hasWebSessionCookie()) return false
        // Persist the cookie before the caller reads it: right after a Google
        // verification flow the value can otherwise still be in-memory only.
        runCatching { CookieManager.getInstance().flush() }
        setResult(RESULT_OK)
        finish()
        return true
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
        const val SPOTIFY_PLAYER_HOST = "open.spotify.com"
        const val COOKIE_RETRY_ATTEMPTS = 3
        const val COOKIE_RETRY_DELAY_MS = 300L
        const val MAX_FAILED_REDIRECT_CYCLES = 2
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}