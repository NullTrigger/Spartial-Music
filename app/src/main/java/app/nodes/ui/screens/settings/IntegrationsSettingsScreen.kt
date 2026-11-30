/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim
import app.nodes.ui.theme.SpartialSurface
import app.nodes.ui.theme.SpartialWhite

/**
 * The three integrations, on one page.
 *
 * One page rather than four: they share the same shape (connect, a couple of
 * switches, disconnect) and splitting them would mean three more routes for
 * two rows each. The Last.fm password never leaves the dialog, and the Canvas
 * cookie is read from a WebView the listener signs into themselves.
 */
@Composable
fun IntegrationsSettingsScreen(
    onBack: () -> Unit,
    viewModel: IntegrationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var lastFmDialog by remember { mutableStateOf(false) }
    var canvasDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.authUrl) {
        val url = state.authUrl ?: return@LaunchedEffect
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (opened) viewModel.onAuthUrlOpened()
    }

    SettingsScaffold(
        title = stringResource(R.string.settings_integrations),
        subtitle = stringResource(R.string.settings_integrations_hint),
        onBack = onBack,
    ) {
        item(key = "lastfm") {
            SettingsGroup(stringResource(R.string.integrations_group_lastfm)) {
                when {
                    !state.lastFmConfigured -> SettingsInfoRow(
                        title = stringResource(R.string.integrations_group_lastfm),
                        subtitle = stringResource(R.string.integrations_not_configured),
                        icon = Icons.Rounded.GraphicEq,
                    )
                    state.lastFmConnected -> {
                        SettingsInfoRow(
                            title = stringResource(
                                R.string.integrations_connected_as,
                                state.settings.lastFmUsername,
                            ),
                            icon = Icons.Rounded.GraphicEq,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.integrations_scrobbling),
                            subtitle = stringResource(R.string.integrations_scrobbling_hint),
                            checked = state.settings.lastFmScrobbling,
                            onCheckedChange = viewModel::setScrobbling,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.integrations_now_playing),
                            subtitle = stringResource(R.string.integrations_now_playing_hint),
                            checked = state.settings.lastFmNowPlaying,
                            onCheckedChange = viewModel::setNowPlaying,
                        )
                        SettingsDivider()
                        SettingsValueRow(
                            title = stringResource(R.string.integrations_disconnect),
                            onClick = viewModel::logoutLastFm,
                        )
                    }
                    else -> SettingsValueRow(
                        title = stringResource(R.string.integrations_lastfm_connect),
                        subtitle = stringResource(R.string.integrations_scrobbling_hint),
                        icon = Icons.Rounded.GraphicEq,
                        onClick = { lastFmDialog = true },
                    )
                }
            }
        }

        item(key = "spotify") {
            SettingsGroup(stringResource(R.string.integrations_group_spotify)) {
                when {
                    !state.spotifyConfigured -> SettingsInfoRow(
                        title = stringResource(R.string.integrations_group_spotify),
                        subtitle = stringResource(R.string.integrations_not_configured),
                        icon = Icons.Rounded.MusicNote,
                    )
                    state.spotifyConnected -> {
                        SettingsInfoRow(
                            title = state.spotifyName?.let {
                                stringResource(R.string.integrations_connected_as, it)
                            } ?: stringResource(R.string.integrations_connected),
                            icon = Icons.Rounded.MusicNote,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.integrations_spotify_library),
                            checked = state.settings.spotifyPlaylistsInLibrary,
                            onCheckedChange = viewModel::setSpotifyLibrary,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.integrations_spotify_home),
                            checked = state.settings.spotifyRecommendationsOnHome,
                            onCheckedChange = viewModel::setSpotifyHome,
                        )
                        SettingsDivider()
                        SettingsValueRow(
                            title = stringResource(R.string.integrations_disconnect),
                            onClick = viewModel::logoutSpotify,
                        )
                    }
                    else -> SettingsValueRow(
                        title = stringResource(R.string.integrations_spotify_connect),
                        subtitle = stringResource(R.string.integrations_spotify_hint),
                        icon = Icons.Rounded.MusicNote,
                        onClick = viewModel::connectSpotify,
                    )
                }
                SettingsDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.integrations_canvas),
                    subtitle = stringResource(R.string.integrations_canvas_hint),
                    icon = Icons.Rounded.Movie,
                    checked = state.settings.spotifyCanvas,
                    onCheckedChange = viewModel::setCanvasEnabled,
                )
                SettingsDivider()
                if (state.canvasConnected) {
                    SettingsInfoRow(title = stringResource(R.string.integrations_canvas_connected))
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_canvas_forget),
                        onClick = viewModel::forgetCanvasCookie,
                    )
                } else {
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_canvas_connect),
                        onClick = { canvasDialog = true },
                    )
                }
                SettingsNote(stringResource(R.string.settings_integrations_note))
            }
        }

        item(key = "discord") {
            SettingsGroup(stringResource(R.string.integrations_group_discord)) {
                when {
                    !state.discordConfigured -> SettingsInfoRow(
                        title = stringResource(R.string.integrations_group_discord),
                        subtitle = stringResource(R.string.integrations_not_configured),
                        icon = Icons.Rounded.Forum,
                    )
                    state.discordConnected -> {
                        SettingsInfoRow(
                            title = stringResource(R.string.integrations_connected),
                            icon = Icons.Rounded.Forum,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = stringResource(R.string.integrations_discord_presence),
                            subtitle = stringResource(R.string.integrations_discord_hint),
                            checked = state.settings.discordPresence,
                            onCheckedChange = viewModel::setDiscordPresence,
                        )
                        SettingsDivider()
                        SettingsValueRow(
                            title = stringResource(R.string.integrations_disconnect),
                            onClick = viewModel::logoutDiscord,
                        )
                    }
                    else -> SettingsValueRow(
                        title = stringResource(R.string.integrations_discord_connect),
                        subtitle = stringResource(R.string.integrations_discord_hint),
                        icon = Icons.Rounded.Forum,
                        onClick = viewModel::connectDiscord,
                    )
                }
                SettingsNote(stringResource(R.string.integrations_discord_templates_note))
            }
        }

        item(key = "credits") {
            Text(
                text = stringResource(R.string.integrations_credits),
                style = MaterialTheme.typography.labelSmall,
                color = SpartialGreyDim,
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 18.dp),
            )
        }

        state.error?.let { message ->
            item(key = "error") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGrey,
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp),
                )
            }
        }
    }

    if (lastFmDialog) {
        LastFmDialog(
            onDismiss = { lastFmDialog = false },
            onSubmit = { username, password ->
                viewModel.loginLastFm(username, password)
                lastFmDialog = false
            },
        )
    }

    if (canvasDialog) {
        CanvasSessionDialog(
            onDismiss = { canvasDialog = false },
            onSave = { cookie ->
                viewModel.saveCanvasCookie(cookie)
                canvasDialog = false
            },
        )
    }
}

@Composable
private fun LastFmDialog(
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.integrations_lastfm_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.integrations_lastfm_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGrey,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.integrations_lastfm_username)) },
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.integrations_lastfm_password)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(username, password) },
                enabled = username.isNotBlank() && password.isNotBlank(),
            ) { Text(stringResource(R.string.integrations_lastfm_sign_in)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.integrations_cancel)) }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CanvasSessionDialog(
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }
            webView = null
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(SpartialSurface)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.integrations_canvas_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                color = SpartialWhite,
            )
            Text(
                text = stringResource(R.string.integrations_canvas_dialog_body),
                style = MaterialTheme.typography.bodySmall,
                color = SpartialGrey,
            )
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        CookieManager.getInstance().setAcceptCookie(true)
                        loadUrl("https://accounts.spotify.com/en/login")
                        webView = this
                    }
                },
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.integrations_cancel))
                }
                TextButton(onClick = { onSave(readCanvasCookie()) }) {
                    Text(stringResource(R.string.integrations_canvas_save))
                }
            }
        }
    }
}

/** Reads `sp_dc` back out of the WebView's cookie jar, whichever origin set it. */
private fun readCanvasCookie(): String? {
    val manager = CookieManager.getInstance()
    val header = listOf(
        "https://open.spotify.com",
        "https://accounts.spotify.com",
    ).firstNotNullOfOrNull { origin ->
        manager.getCookie(origin)?.takeIf { it.contains("sp_dc=") }
    } ?: return null
    return header.split(";")
        .map { it.trim() }
        .firstOrNull { it.startsWith("sp_dc=") }
        ?.substringAfter("sp_dc=")
        ?.takeIf { it.isNotBlank() }
}
