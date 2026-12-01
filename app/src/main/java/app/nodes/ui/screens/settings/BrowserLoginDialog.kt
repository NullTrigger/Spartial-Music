/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nodes.R
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialWhite

/**
 * An OAuth consent page, inside the app.
 *
 * Discord and Last.fm both finish by redirecting to a URL that only carries the
 * grant - `spartial://oauth/discord?code=...` and the Last.fm callback with its
 * token. This sheet watches for that URL, stops the navigation before it is
 * fetched, and hands the URI to the caller, so the listener never leaves the
 * app and no deep link has to travel through another browser.
 *
 * The page is given a Chrome user agent and third-party cookies, because the
 * same sites serve a degraded or blank page to a bare WebView. If the page
 * still will not render, [onOpenInBrowser] is the documented way out: the deep
 * link filter still catches the redirect there.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BrowserLoginDialog(
    url: String,
    redirectPrefixes: List<String>,
    title: String,
    /** Null when the flow has no browser fallback, as Last.fm's does not. */
    onOpenInBrowser: (() -> Unit)?,
    onDismiss: () -> Unit,
    onRedirect: (Uri) -> Unit,
) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    val built = remember(redirectPrefixes) {
        runCatching {
            buildWebView(
                context = context,
                url = url,
                redirectPrefixes = redirectPrefixes,
                onStarted = {
                    loading = true
                    failed = false
                },
                onFinished = { loading = false },
                onFailed = {
                    loading = false
                    failed = true
                },
                onRedirect = onRedirect,
            )
        }
    }
    val webView = built.getOrNull()

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    // Drawn in the activity window rather than a Dialog: a WebView in a dialog
    // window is its own surface and can come up as an unpainted grey rectangle.
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = SpartialBlack,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SpartialWhite,
                        modifier = Modifier.weight(1f),
                    )
                    if (onOpenInBrowser != null) {
                        TextButton(onClick = onOpenInBrowser) {
                            Text(stringResource(R.string.integrations_open_in_browser))
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.integrations_cancel),
                            tint = SpartialWhite,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                ) {
                    if (loading) {
                        LinearProgressIndicator(Modifier.fillMaxSize())
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    if (webView != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = {
                                // A WebView that survived a tab switch may still be
                                // attached; Compose cannot adopt it twice.
                                webView.also { (it.parent as? ViewGroup)?.removeView(it) }
                            },
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val broken = failed || webView == null
                    Text(
                        text = stringResource(
                            when {
                                broken && onOpenInBrowser != null -> R.string.integrations_page_failed
                                broken -> R.string.integrations_page_failed_password
                                else -> R.string.integrations_auth_note
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed || webView == null) SpartialGrey else SpartialGreyDim,
                    )
                    if (failed && webView != null) {
                        // Retry is safe in both modes: the page is the same one.
                        TextButton(onClick = {
                            failed = false
                            loading = true
                            webView.loadUrl(url)
                        }) {
                            Text(stringResource(R.string.integrations_canvas_retry))
                        }
                    }
                }
            }
        }
    }
}

/** One WebView, configured once, whose only navigation rule is the redirect. */
@SuppressLint("SetJavaScriptEnabled")
private fun buildWebView(
    context: Context,
    url: String,
    redirectPrefixes: List<String>,
    onStarted: () -> Unit,
    onFinished: () -> Unit,
    onFailed: () -> Unit,
    onRedirect: (Uri) -> Unit,
): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.userAgentString = CHROME_MOBILE_UA
    webViewClient = object : WebViewClient() {
        private var handedOver = false

        private fun intercept(uri: Uri?): Boolean {
            val target = uri ?: return false
            val text = target.toString()
            if (redirectPrefixes.none { text.startsWith(it, ignoreCase = true) }) return false
            if (!handedOver) {
                handedOver = true
                onRedirect(target)
            }
            return true
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
            intercept(request?.url)

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            // A page that redirects with script never reaches
            // shouldOverrideUrlLoading, so the URL is checked here too.
            if (intercept(url?.let(Uri::parse))) view?.stopLoading() else onStarted()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            onFinished()
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            if (request?.isForMainFrame == true) onFailed()
        }
    }
    val cookies = CookieManager.getInstance()
    cookies.setAcceptCookie(true)
    cookies.setAcceptThirdPartyCookies(this, true)
    loadUrl(url)
}

private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"