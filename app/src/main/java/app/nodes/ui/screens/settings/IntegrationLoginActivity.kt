/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.IntegrationService
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.ui.components.PageHeader
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialTheme
import app.nodes.ui.theme.SpartialWhite
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Extras this activity reads. */
const val LOGIN_EXTRA_URL = "app.nodes.integration.LOGIN_URL"
const val LOGIN_EXTRA_SERVICE = "app.nodes.integration.LOGIN_SERVICE"

/**
 * The sign-in page in its own activity window.
 *
 * Every in-window hosting was tried first, and on some devices each left the
 * page unpainted: a dialog window grey-screens, and an overlay inside the
 * activity's composition loads the page but composites nothing. A dedicated
 * activity - the shape the reference players use for their OAuth pages - owns
 * the whole screen, its own window, and has nothing layered over the page.
 *
 * The page's outcome is reported through the result and the process-global
 * cookie store, not through this activity's state: a `spartial://` callback is
 * fed straight into [IntegrationRedirect] (the shared Integrations view model
 * is still alive on the back stack and consumes it), and a finished Spotify
 * web session leaves its cookie for the caller to capture on return.
 */
@SuppressLint("SetJavaScriptEnabled")
@AndroidEntryPoint
class IntegrationLoginActivity : ComponentActivity() {

    @Inject
    lateinit var redirect: IntegrationRedirect

    /** The page's own view, for back-key history and renderer cleanup. */
    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(LOGIN_EXTRA_URL)
        if (url == null) {
            finish()
            return
        }
        val isSpotify = intent.getStringExtra(LOGIN_EXTRA_SERVICE) == IntegrationService.SPOTIFY.key
        val titleRes = if (isSpotify) R.string.integrations_spotify_dialog_title else R.string.integrations_lastfm_dialog_title

        setContent {
            SpartialTheme {
                val title = stringResource(titleRes)
                var failure by remember { mutableStateOf<String?>(null) }
                var loading by remember { mutableStateOf(true) }
                // What the page itself says, once it has loaded: the first
                // characters of its own text. A login form, an access-denied
                // notice and an empty shell each read differently here, so a
                // dark surface can never again be the only symptom.
                var pageText by remember { mutableStateOf<String?>(null) }
                var currentUrl by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(url) {
                    kotlinx.coroutines.delay(20_000L)
                    if (loading) {
                        failure = "[timeout] still loading after 20s: ${currentUrl ?: url}"
                    }
                }
                BackHandler {
                    val page = webView
                    if (page?.canGoBack() == true) page.goBack() else finish()
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(SpartialBlack),
                ) {
                    PageHeader(title = title, back = { finish() })
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { host ->
                                WebView(host).apply {
                                    webView = this
                                    // White, so an undrawn surface is never
                                    // mistaken for a dark page.
                                    setBackgroundColor(android.graphics.Color.WHITE)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.userAgentString = USER_AGENT
                                    val web = this
                                    CookieManager.getInstance().apply {
                                        setAcceptCookie(true)
                                        setAcceptThirdPartyCookies(web, true)
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView,
                                            request: WebResourceRequest,
                                        ): Boolean {
                                            val uri = request.url
                                            if (uri.scheme == IntegrationRedirect.SCHEME) {
                                                redirect.accept(uri)
                                                setResult(RESULT_OK)
                                                finish()
                                                return true
                                            }
                                            // Only the service's https pages load here; every other scheme is blocked.
                                            return uri.scheme != "https"
                                        }

                                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                            super.onPageStarted(view, url, favicon)
                                            currentUrl = url
                                            loading = true
                                        }

                                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                            super.doUpdateVisitedHistory(view, url, isReload)
                                            if (url != null) currentUrl = url
                                        }

                                        override fun onPageFinished(view: WebView, url: String?) {
                                            super.onPageFinished(view, url)
                                            loading = false
                                            view.evaluateJavascript(
                                                "(function(){return document.body ? " +
                                                    "document.body.innerText.slice(0,220) : 'NO BODY';})()",
                                            ) { result ->
                                                pageText = result
                                                    ?.removeSurrounding("\"")
                                                    ?.replace("\\n", " ")
                                                    ?.replace("\\\"", "\"")
                                                    ?.trim()
                                                    ?.takeIf(String::isNotBlank)
                                            }
                                            if (isSpotify && SpotifyApi.hasWebSessionCookie()) {
                                                // The session is in the process-global cookie
                                                // store; the caller captures it on return.
                                                setResult(RESULT_OK)
                                                finish()
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            if (request?.isForMainFrame != true) return
                                            loading = false
                                            failure = error?.description?.toString()
                                                ?.let { "${host.getString(R.string.integrations_page_failed)} ($it)" }
                                                ?: host.getString(R.string.integrations_page_failed)
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceResponse?,
                                        ) {
                                            val code = error?.statusCode ?: 0
                                            if (request?.isForMainFrame != true || code < 400) return
                                            loading = false
                                            failure = "${host.getString(R.string.integrations_page_failed)} (HTTP $code)"
                                        }

                                        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                            webView = null
                                            loading = false
                                            failure = host.getString(R.string.integrations_page_failed)
                                            return true
                                        }
                                    }
                                    loadUrl(url)
                                }
                            },
                            update = {},
                            onRelease = { view ->
                                if (webView === view) webView = null
                                view.destroy()
                            },
                        )
                        if (loading && failure == null) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter),
                            )
                        }
                        failure?.let { message ->
                            Surface(
                                color = SpartialBlack.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter),
                            ) {
                                Text(
                                    text = message,
                                    color = SpartialWhite,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                        if (!loading && failure == null) {
                            Surface(
                                color = SpartialBlack.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter),
                            ) {
                                Text(
                                    text = stringResource(R.string.integrations_page_loaded, pageText.orEmpty()),
                                    color = SpartialWhite,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        } else if (loading && failure == null) {
                            Surface(
                                color = SpartialBlack.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter),
                            ) {
                                Text(
                                    text = "Loading: ${currentUrl ?: url}",
                                    color = SpartialWhite,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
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