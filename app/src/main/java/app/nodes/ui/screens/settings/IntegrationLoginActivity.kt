/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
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
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.spotify.SpotifyApi
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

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
            text = getString(R.string.integrations_page_loading)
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
                // The session can appear the moment the login form is
                // submitted, before any page finishes: check on every
                // navigation, and close before the web player can load.
                if (isSpotifyLogin) finishIfSessionCaptured()
                // Only the service's https pages load here; every other scheme is blocked.
                return uri.scheme != "https"
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                statusLine.text = getString(R.string.integrations_page_loading) + " " + (url ?: "")
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(
                    "(function(){return document.body ? " +
                        "document.body.innerText.slice(0,220) : 'NO BODY';})()",
                ) { result ->
                    val text = result
                        ?.removeSurrounding("\"")
                        ?.replace("\\n", " ")
                        ?.replace("\\\"", "\"")
                        ?.trim()
                        .orEmpty()
                    statusLine.text = getString(R.string.integrations_page_loaded, text)
                }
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
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceResponse?,
            ) {
                val code = error?.statusCode ?: 0
                if (request?.isForMainFrame != true || code < 400) return
                statusLine.text = getString(R.string.integrations_page_failed) + " (HTTP $code)"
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
                statusLine.text = getString(R.string.integrations_page_loading)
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
    private fun finishIfSessionCaptured() {
        if (isSpotifyLogin && SpotifyApi.hasWebSessionCookie()) {
            setResult(RESULT_OK)
            finish()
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
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}