/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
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

/** Spotify's own sign-in page, in the app, because the session cookie has to be
 *  readable afterwards - a Custom Tab's jar belongs to the browser.
 *
 *  A stock Chrome user agent is sent because the auth host answers a raw WebView
 *  differently, and third-party cookies are accepted because the form loads from
 *  accounts.scdn.co. If the page still refuses to render, the second tab takes the
 *  cookie by hand, so a blocked captcha or a broken WebView is not a dead end.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CanvasSessionDialog(
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    val context = LocalContext.current
    var pasteMode by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var cookieFound by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }

    // A device without a usable WebView package throws here rather than showing a
    // blank page, so the failure is caught and the paste tab becomes the only tab.
    val built = remember {
        runCatching {
            createLoginWebView(
                context = context,
                onStarted = {
                    loading = true
                    failed = false
                },
                onFinished = {
                    loading = false
                    cookieFound = readCanvasCookie() != null
                },
                onFailed = {
                    loading = false
                    failed = true
                },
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

    // A WebView inside a Dialog window is a separate surface and some devices
    // never paint it - the sheet came up as a grey rectangle. Drawn in the
    // activity's own window, the page renders the way it does in a browser tab.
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
                        .padding(start = 4.dp, end = 12.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.integrations_cancel),
                            tint = SpartialWhite,
                        )
                    }
                    Text(
                        text = stringResource(R.string.integrations_canvas_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = SpartialWhite,
                        modifier = Modifier.weight(1f),
                    )
                    if (!pasteMode && webView != null) {
                        TextButton(
                            onClick = { onSave(readCanvasCookie()) },
                            enabled = cookieFound,
                        ) {
                            Text(stringResource(R.string.integrations_canvas_save))
                        }
                    }
                }

                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TabLabel(
                        text = stringResource(R.string.integrations_canvas_login_tab),
                        selected = !pasteMode,
                        onClick = { pasteMode = false },
                    )
                    TabLabel(
                        text = stringResource(R.string.integrations_canvas_paste_tab),
                        selected = pasteMode,
                        onClick = { pasteMode = true },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                ) {
                    if (loading && !pasteMode && webView != null) {
                        LinearProgressIndicator(Modifier.fillMaxSize())
                    }
                }

                if (pasteMode || webView == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (webView == null) {
                            Text(
                                text = stringResource(R.string.integrations_canvas_load_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = SpartialGrey,
                            )
                        }
                        Text(
                            text = stringResource(R.string.integrations_canvas_paste_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = SpartialGrey,
                        )
                        OutlinedTextField(
                            value = pasted,
                            onValueChange = { pasted = it },
                            label = { Text(stringResource(R.string.integrations_canvas_paste_label)) },
                            placeholder = { Text("sp_dc=...") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = { onSave(normaliseCanvasCookie(pasted)) },
                            enabled = normaliseCanvasCookie(pasted) != null,
                        ) {
                            Text(stringResource(R.string.integrations_canvas_save))
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    ) {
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

                if (!pasteMode && webView != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (failed) {
                                    R.string.integrations_canvas_load_failed
                                } else {
                                    R.string.integrations_canvas_dialog_body
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) SpartialGrey else SpartialGreyDim,
                        )
                        if (failed) {
                            TextButton(
                                onClick = {
                                    failed = false
                                    loading = true
                                    webView.loadUrl(SPOTIFY_LOGIN_URL)
                                },
                            ) {
                                Text(stringResource(R.string.integrations_canvas_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabLabel(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) SpartialWhite else SpartialGrey,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .background(if (selected) SpartialWhite.copy(alpha = 0.10f) else SpartialWhite.copy(alpha = 0f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

// The reference player loads the same page: the continue parameter is what
// lands the session on open.spotify.com, where the sp_dc cookie is issued.
private const val SPOTIFY_LOGIN_URL =
    "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

/** A WebView is enough: no file access, no window.open, no mixed content. */
@SuppressLint("SetJavaScriptEnabled")
private fun createLoginWebView(
    context: Context,
    onStarted: () -> Unit,
    onFinished: () -> Unit,
    onFailed: () -> Unit,
): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.databaseEnabled = true
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.userAgentString = CHROME_MOBILE_UA
    isVerticalScrollBarEnabled = true
    webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            onStarted()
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
    loadUrl(SPOTIFY_LOGIN_URL)
}

private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/** Reads `sp_dc` back out of the WebView's cookie jar, whichever origin set it. */
private fun readCanvasCookie(): String? {
    val manager = CookieManager.getInstance()
    val header = listOf(
        "https://open.spotify.com",
        "https://accounts.spotify.com",
    ).firstNotNullOfOrNull { origin ->
        manager.getCookie(origin)?.takeIf { it.contains("sp_dc=") }
    } ?: return null
    return normaliseCanvasCookie(header)
}

/** Accepts a whole cookie header, a `sp_dc=...` pair, or the bare value. */
private fun normaliseCanvasCookie(raw: String): String? {
    val flat = raw
        .replace("\n", "")
        .replace("\r", "")
        .replace("\"", "")
        .trim()
    if (flat.isEmpty()) return null
    val value = if (flat.contains("sp_dc=")) {
        flat.substringAfter("sp_dc=").substringBefore(";")
    } else {
        flat.substringBefore(";")
    }.trim()
    return value.takeIf { it.isNotEmpty() && it.none { c -> c.isWhitespace() } }
}