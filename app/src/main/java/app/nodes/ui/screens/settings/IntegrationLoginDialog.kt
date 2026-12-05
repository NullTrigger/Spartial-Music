/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import app.nodes.ui.theme.SpartialWhite

/** How far the sign-in page has got, so the sheet never says nothing. */
private enum class PageStatus { LOADING, LOADED, NO_WEBVIEW }

/**
 * The service's own sign-in page, shown inside the app so the listener never
 * leaves Spartial Music. For the OAuth services the app only receives the
 * spartial:// callback and never reads the page's fields or the WebView's
 * cookies. For the Spotify web session ([onWebSession]) the app checks only
 * whether the sign-in page has set its `sp_dc` cookie; the value itself is read
 * once by [SpotifyApi.captureWebSession] and kept encrypted, never logged.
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
    val page = remember(url) { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) { onDispose { page.value?.destroy() } }
    BackHandler(onBack = onCancel)

    // Drawn in the app's own window, not in a dialog: on some devices a dialog
    // window never paints an embedded WebView and leaves a grey sheet. The page
    // itself reports what it is doing under the header, so a blocked load can
    // never read as silence, and it paints on white, so "no page" is never
    // confused with "no drawing".
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.integrations_cancel)) }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
            }
            Text(
                text = failure ?: when (status) {
                    PageStatus.LOADING -> stringResource(R.string.integrations_page_loading)
                    PageStatus.LOADED -> stringResource(R.string.integrations_page_loaded)
                    PageStatus.NO_WEBVIEW -> stringResource(R.string.integrations_page_no_webview)
                },
                color = SpartialWhite,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            key(url) {
                AndroidView(
                    factory = { host ->
                        runCatching {
                            WebView(host).apply {
                                setBackgroundColor(android.graphics.Color.WHITE)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.userAgentString = CHROME_USER_AGENT
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webViewClient = object : WebViewClient() {
                                    private var sessionReported = false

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

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        reportSession()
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
                                        status = PageStatus.LOADED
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
                                        if (request?.isForMainFrame != true || (error?.statusCode ?: 0) < 400) return
                                        status = PageStatus.LOADED
                                        failure = "${host.getString(R.string.integrations_page_failed)} " +
                                            "(HTTP ${error.statusCode})"
                                    }

                                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                        // Swallow the crash and say so: a dead renderer leaves a
                                        // silent sheet otherwise, and takes the app down with it.
                                        page.value = null
                                        status = PageStatus.LOADED
                                        failure = host.getString(R.string.integrations_page_failed)
                                        return true
                                    }
                                }
                                page.value = this
                                loadUrl(url)
                            }
                        }.getOrElse {
                            status = PageStatus.NO_WEBVIEW
                            View(host)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * A plain Chrome identity. The WebView's own user agent carries "; wv", and
 * the sign-in hosts treat that as a lesser browser and answer with a page that
 * never paints.
 */
private const val CHROME_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Mobile Safari/537.36"