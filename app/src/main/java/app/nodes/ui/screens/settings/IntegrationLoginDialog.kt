/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirect
import app.nodes.core.integrations.spotify.SpotifyApi
import app.nodes.ui.theme.SpartialGreyDim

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
    val context = LocalContext.current
    val currentCallback by rememberUpdatedState(onCallback)
    val currentSession by rememberUpdatedState(onWebSession)
    var failed by remember(url) { mutableStateOf(false) }
    // The sign-in hosts answer an embedded WebView's own identity with a page
    // that never renders - a grey sheet. The page is therefore offered a normal
    // Chrome user agent, third-party cookies and an uncached load. Creation can
    // also fail outright where no WebView package is present, so the whole
    // block degrades to the failure message instead of the sheet.
    val webView = remember(url) {
        runCatching {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.userAgentString = CHROME_USER_AGENT
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    private var sessionReported = false

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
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
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        reportSession()
                    }

                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        if (request?.isForMainFrame == true) failed = true
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceResponse?,
                    ) {
                        // A blocked sign-in page answers 4xx with an empty
                        // body; without this the sheet stays grey and silent.
                        if (request?.isForMainFrame == true && (error?.statusCode ?: 0) >= 400) failed = true
                    }
                }
                loadUrl(url)
            }
        }.getOrNull()
    }
    DisposableEffect(webView) { onDispose { webView?.destroy() } }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.integrations_cancel)) }
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
                }
                if (failed || webView == null) Text(
                    stringResource(R.string.integrations_page_failed),
                    color = SpartialGreyDim,
                    modifier = Modifier.padding(16.dp),
                )
                webView?.let { page ->
                    AndroidView(factory = { page }, modifier = Modifier.weight(1f).fillMaxWidth())
                }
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