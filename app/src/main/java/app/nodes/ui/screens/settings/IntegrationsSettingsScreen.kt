/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.core.integrations.IntegrationService
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialGreyDim

@Composable
fun IntegrationsSettingsScreen(
    onBack: () -> Unit,
    viewModel: IntegrationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The error line sits at the bottom of a long list, so a toast makes failures visible wherever the user is.
    LaunchedEffect(state.error) {
        state.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    // The sign-in page is its own activity - the only host left that paints
    // on every device tried. The launcher starts it on each request from the
    // view model and reads the outcome: the callback route was already fed to
    // the redirect while the page was open, a Spotify session is captured from
    // the process-wide cookie store, and a plain back-out cancels the flow.
    var pendingService by remember { mutableStateOf<IntegrationService?>(null) }
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val service = pendingService
        pendingService = null
        when {
            result.resultCode != Activity.RESULT_OK -> viewModel.cancelAuth()
            service == IntegrationService.SPOTIFY -> {
                viewModel.dismissAuth()
                viewModel.onSpotifyWebSession()
            }
            else -> viewModel.dismissAuth()
        }
    }
    LaunchedEffect(Unit) {
        viewModel.authRequests.collect { request ->
            pendingService = request.service
            loginLauncher.launch(
                Intent(context, IntegrationLoginActivity::class.java)
                    .putExtra(LOGIN_EXTRA_URL, request.url)
                    .putExtra(LOGIN_EXTRA_SERVICE, request.service.key),
            )
        }
    }
    var showLastFmPassword by remember { mutableStateOf(false) }
    var showSpotifyPaste by remember { mutableStateOf(false) }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Could not read file")
                viewModel.importPlaylistFile(uri.lastPathSegment?.substringAfterLast('/') ?: "Spotify playlist", content)
            }.onFailure { viewModel.showError("Could not read that playlist file.") }
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.settings_integrations),
        subtitle = stringResource(R.string.settings_integrations_hint),
        onBack = onBack,
    ) {
        item("lastfm") {
            SettingsGroup(stringResource(R.string.integrations_group_lastfm)) {
                if (state.lastFmConnected) {
                    SettingsInfoRow(
                        title = stringResource(R.string.integrations_connected_as, state.settings.lastFmUsername),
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
                    SettingsValueRow(stringResource(R.string.integrations_disconnect), onClick = viewModel::disconnectLastFm)
                } else {
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_lastfm_connect),
                        subtitle = stringResource(R.string.integrations_lastfm_web_hint),
                        icon = Icons.Rounded.GraphicEq,
                        onClick = viewModel::connectLastFm,
                    )
                    SettingsDivider()
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_lastfm_password_connect),
                        subtitle = stringResource(R.string.integrations_lastfm_password_hint),
                        icon = Icons.Rounded.GraphicEq,
                        onClick = { showLastFmPassword = true },
                    )
                }
                SettingsNote(stringResource(R.string.integrations_auth_note))
            }
        }

        item("spotify") {
            SettingsGroup(stringResource(R.string.integrations_group_spotify)) {
                if (state.spotifyConnected) {
                    SettingsInfoRow(
                        title = stringResource(
                            R.string.integrations_connected_as,
                            state.settings.spotifyAccountName.ifBlank { "Spotify" },
                        ),
                        icon = Icons.Rounded.MusicNote,
                    )
                    SettingsDivider()
                    SettingsValueRow(stringResource(R.string.integrations_spotify_load_playlists), onClick = viewModel::loadPlaylists)
                    SettingsDivider()
                    SettingsValueRow(stringResource(R.string.integrations_spotify_import_file), onClick = { importFile.launch(arrayOf("text/*", "application/json")) })
                    SettingsDivider()
                    SettingsValueRow(stringResource(R.string.integrations_disconnect), onClick = viewModel::disconnectSpotify)
                } else {
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_spotify_connect),
                        subtitle = stringResource(R.string.integrations_spotify_hint),
                        icon = Icons.Rounded.MusicNote,
                        onClick = viewModel::connectSpotify,
                    )
                    SettingsDivider()
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_spotify_paste),
                        subtitle = stringResource(R.string.integrations_spotify_paste_hint),
                        onClick = { showSpotifyPaste = true },
                    )
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_spotify_import_file),
                        subtitle = stringResource(R.string.integrations_spotify_import_file_hint),
                        onClick = { importFile.launch(arrayOf("text/*", "application/json")) },
                    )
                }
                if (state.playlists.isNotEmpty()) {
                    SettingsDivider()
                    Text(
                        stringResource(R.string.integrations_spotify_import_heading),
                        style = MaterialTheme.typography.labelLarge,
                        color = SpartialGreyDim,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                    state.playlists.forEach { playlist ->
                        SettingsValueRow(
                            title = playlist.name,
                            subtitle = stringResource(R.string.integrations_spotify_import_action),
                            onClick = { viewModel.importPlaylist(playlist) },
                        )
                    }
                }
                SettingsNote(stringResource(R.string.integrations_spotify_privacy))
            }
        }
        if (state.busy) item("working") {
            Text(stringResource(R.string.integrations_working), style = MaterialTheme.typography.bodySmall,
                color = SpartialGreyDim, modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp))
        }
        state.error?.let { error -> item("error") {
            Text(error, style = MaterialTheme.typography.bodySmall, color = SpartialGrey, modifier = Modifier.padding(20.dp))
        } }
        state.importedCount?.let { count -> item("imported") {
            Text(stringResource(R.string.integrations_spotify_imported, count, state.message.orEmpty()),
                style = MaterialTheme.typography.bodySmall, color = SpartialGreyDim, modifier = Modifier.padding(20.dp))
        } }
    }

    if (showLastFmPassword) LastFmPasswordDialog(
        onDismiss = { showLastFmPassword = false },
        onSignIn = { username, password ->
            showLastFmPassword = false
            viewModel.connectLastFmPassword(username, password)
        },
    )

    if (showSpotifyPaste) SpotifyPasteDialog(
        onDismiss = { showSpotifyPaste = false },
        onConnect = { value ->
            showSpotifyPaste = false
            viewModel.connectSpotifySession(value)
        },
    )
}

/**
 * Last.fm's documented `auth.getMobileSession` route. The values are sent once
 * over HTTPS to Last.fm and exchanged for a session key; nothing is stored here
 * but that key.
 */
@Composable
private fun LastFmPasswordDialog(
    onDismiss: () -> Unit,
    onSignIn: (String, String) -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.integrations_lastfm_password_title)) },
        text = {
            Column {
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
                    label = { Text(stringResource(R.string.integrations_lastfm_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSignIn(username, password) }) {
                Text(stringResource(R.string.integrations_lastfm_password_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.integrations_cancel)) }
        },
    )
}

/**
 * The paste route for the Spotify web session, the fallback Glossy keeps for
 * devices where the sign-in page will not paint. The value is validated by
 * minting a real token with it before the account is marked connected.
 */
@Composable
private fun SpotifyPasteDialog(
    onDismiss: () -> Unit,
    onConnect: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.integrations_spotify_paste_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.integrations_spotify_paste_howto),
                    style = MaterialTheme.typography.bodySmall,
                    color = SpartialGreyDim,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.integrations_spotify_paste_field)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = value.trim().length > 20, onClick = { onConnect(value) }) {
                Text(stringResource(R.string.integrations_spotify_paste_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.integrations_cancel)) }
        },
    )
}