/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim

/** The two families of URL the consent sheet stops at before it loads them. */
private val AUTH_REDIRECTS = listOf(
    IntegrationRedirects.SCHEME + "://oauth/",
    IntegrationRedirects.LASTFM_REDIRECT,
)

/**
 * The three integrations, on one page.
 *
 * One page rather than four: they share the same shape (connect, a couple of
 * switches, disconnect) and splitting them would mean three more routes for
 * two rows each. Spotify hands its consent page to a browser; Discord and
 * Last.fm open the same page in [BrowserLoginDialog] and catch the redirect
 * there, and the Last.fm password flow stays as the fallback. The Canvas cookie
 * is read from a WebView the listener signs into themselves.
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

    LaunchedEffect(state.authUrl, state.authInsideApp) {
        val url = state.authUrl ?: return@LaunchedEffect
        // Discord and Last.fm are caught inside the sheet; only Spotify still
        // goes to the browser, where its consent page is happiest.
        if (state.authInsideApp) return@LaunchedEffect
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (opened) viewModel.onAuthUrlOpened()
    }

    Box(Modifier.fillMaxSize()) {
        SettingsScaffold(
            title = stringResource(R.string.settings_integrations),
            subtitle = stringResource(R.string.settings_integrations_hint),
            onBack = onBack,
        ) {
            item(key = "lastfm") {
                SettingsGroup(stringResource(R.string.integrations_group_lastfm)) {
                    when {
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
                        else -> {
                            SettingsValueRow(
                                title = stringResource(R.string.integrations_lastfm_connect),
                                subtitle = stringResource(R.string.integrations_lastfm_web_hint),
                                icon = Icons.Rounded.GraphicEq,
                                onClick = viewModel::connectLastFm,
                            )
                            SettingsDivider()
                            SettingsValueRow(
                                title = stringResource(R.string.integrations_lastfm_use_password),
                                onClick = { lastFmDialog = true },
                            )
                        }
                    }
                }
            }

            item(key = "spotify") {
                SettingsGroup(stringResource(R.string.integrations_group_spotify)) {
                    when {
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

        val consentUrl = state.authUrl
        if (consentUrl != null && state.authInsideApp) {
            val lastFmPage = consentUrl.startsWith("https://www.last.fm")
            // Last.fm's callback is not a deep link, so its only way out of a page
            // that will not render is the password row; Discord's redirect still
            // reaches the app's own intent filter from any browser.
            val openInBrowser: (() -> Unit)? = if (lastFmPage) {
                null
            } else {
                {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(consentUrl)))
                    }
                    viewModel.onAuthUrlOpened()
                }
            }
            BrowserLoginDialog(
                url = consentUrl,
                redirectPrefixes = AUTH_REDIRECTS,
                title = stringResource(
                    if (lastFmPage) {
                        R.string.integrations_lastfm_dialog_title
                    } else {
                        R.string.integrations_discord_sign_in_title
                    },
                ),
                onOpenInBrowser = openInBrowser,
                onDismiss = viewModel::cancelAuth,
                onRedirect = viewModel::onAuthRedirect,
            )
        }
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