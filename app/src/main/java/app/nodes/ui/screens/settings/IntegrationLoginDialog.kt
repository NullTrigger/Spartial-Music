/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.ui.components.PageHeader
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialWhite

/** How far the sign-in page has got, so the sheet never says nothing. */
private enum class PageStatus { LOADING, LOADED, NO_WEBVIEW }

/**
 * The service's own sign-in page, shown inside the app so the listener never
 * leaves Spartial Music. It is hosted exactly like the YouTube sign-in in
 * [app.nodes.ui.screens.login.MusicLoginScreen] - the same Chrome user agent,
 * the same cookie handling and the same weighted box - because that is the one
 * setup proven to paint on every device this app reaches. For the OAuth
 * services the app only receives the spartial:// callback and never reads the
 * page's fields or the WebView's cookies. For the Spotify web session
 * ([onWebSession]) the app checks only whether the sign-in page has set its
 * `sp_dc` cookie; the value itself is read once by
 * [SpotifyApi.captureWebSession] and kept encrypted, never logged.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun IntegrationLoginDialog(
    title: String,
    url: String,
    onCallback: (Uri) -> Unit,
    onCancel: () -> Unit,
    onWebSession: (() -> Unit)? = null,
) {
    val currentCallback by rememberUpdatedState(onCallback)
    val currentSession by rememberUpdatedState(onWebSession)
    var status by remember(url) { mutableStateOf(PageStatus.LOADING) }
    var failure by remember(url) { mutableStateOf<String?>(null) }
    var loadedUrl by remember(url) { mutableStateOf<String?>(null) }
    var pageTitle by remember(url) { mutableStateOf<String?>(null) }
    var webView by remember(url) { mutableStateOf<WebView?>(null) }

    BackHandler {
        val current = webView
        if (current?.canGoBack() == true) current.goBack() else onCancel()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(SpartialBlack),
    ) {
        PageHeader(title = title, back = onCancel)

        // The page below sits in one weighted box: the WebView keeps a
        // constant height for the whole session, and progress or errors are
        // overlaid instead of laid out above it, so nothing ever resizes the
        // page being signed into.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            key(url) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { host ->
                        WebView(host).apply {
                            webView = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString = CHROME_USER_AGENT
                            val web = this
                            CookieManager.getInstance().apply {
                                setAcceptCookie(true)
                                setAcceptThirdPartyCookies(web, true)
                            }
                            webViewClient = object : WebViewClient() {
                                private var sessionReported = false

                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    status = PageStatus.LOADING
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val uri = request?.url ?: return true
                                    if (uri.scheme == IntegrationRedirect.SCHEME) {
                                        currentCallback(uri)
                                        return true
                                    }
                                    // Only the service's https pages load here; every other scheme is blocked.
                                    return uri.scheme != "https"
                                }

                                private fun reportSession() {
                                    if (sessionReported) return
                                    if (currentSession == null || !SpotifyApi.hasWebSessionCookie()) return
                                    sessionReported = true
                                    currentSession?.invoke()
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    super.onPageFinished(view, url)
                                    reportSession()
                                    loadedUrl = url
                                    pageTitle = view.title
                                    status = PageStatus.LOADED
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    reportSession()
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame != true) return
                                    failure = error?.description?.toString()
                                        ?.let { "${host.getString(R.string.integrations_page_failed)} ($it)" }
                                        ?: host.getString(R.string.integrations_page_failed)
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceResponse?,
                                ) {
                                    // A blocked sign-in page answers 4xx with an empty body.
                                    val code = error?.statusCode ?: 0
                                    if (request?.isForMainFrame != true || code < 400) return
                                    failure = "${host.getString(R.string.integrations_page_failed)} (HTTP $code)"
                                }

                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                    // Swallow the crash and say so: a dead renderer takes the
                                    // app down with it otherwise, leaving only a silent sheet.
                                    webView = null
                                    failure = host.getString(R.string.integrations_page_failed)
                                    return true
                                }
                            }
                            loadUrl(url)
                        }
                    },
                    // Nothing to push into the view: all state is read inside the
                    // factory, so unrelated recompositions leave the page alone.
                    update = {},
                    onRelease = { view -> view.destroy() },
                )
            }

            val banner = failure ?: when (status) {
                PageStatus.LOADING -> stringResource(R.string.integrations_page_loading)
                PageStatus.LOADED -> stringResource(
                    R.string.integrations_page_loaded,
                    pageTitle?.takeIf(String::isNotBlank) ?: loadedUrl.orEmpty().ifBlank { url },
                )
                PageStatus.NO_WEBVIEW -> stringResource(R.string.integrations_page_no_webview)
            }
            if (banner != null) {
                Surface(
                    color = SpartialBlack.copy(alpha = 0.85f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                ) {
                    Text(
                        text = banner,
                        color = SpartialWhite,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/**
 * The same plain Chrome identity the YouTube sign-in uses. The WebView's own
 * user agent carries "; wv", and the sign-in hosts treat that as a lesser
 * browser and answer with a page that never paints.
 */
private const val CHROME_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"