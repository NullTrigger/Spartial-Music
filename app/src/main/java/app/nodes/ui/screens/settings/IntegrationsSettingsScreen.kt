/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
    var clientId by remember(state.settings.spotifyClientId) { mutableStateOf(state.settings.spotifyClientId) }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Could not read file")
                viewModel.importPlaylistFile(uri.lastPathSegment?.substringAfterLast('/') ?: "Spotify playlist", content)
            }.onFailure { viewModel.showError("Could not read that playlist file.") }
        }
    }

    state.authUrl?.let { url ->
        IntegrationLoginDialog(
            title = stringResource(
                if (state.authService == IntegrationService.SPOTIFY) R.string.integrations_spotify_dialog_title
                else R.string.integrations_lastfm_dialog_title,
            ),
            url = url,
            onCallback = viewModel::onBrowserRedirect,
            onCancel = viewModel::cancelAuth,
        )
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
                } else SettingsValueRow(
                    title = stringResource(R.string.integrations_lastfm_connect),
                    subtitle = stringResource(R.string.integrations_lastfm_web_hint),
                    icon = Icons.Rounded.GraphicEq,
                    onClick = viewModel::connectLastFm,
                )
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
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { value -> clientId = value; viewModel.setSpotifyClientId(value) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        singleLine = true,
                        label = { Text(stringResource(R.string.integrations_spotify_client_id)) },
                        supportingText = { Text(stringResource(R.string.integrations_spotify_client_id_hint)) },
                    )
                    SettingsValueRow(
                        title = stringResource(R.string.integrations_spotify_connect),
                        subtitle = stringResource(R.string.integrations_spotify_hint),
                        icon = Icons.Rounded.MusicNote,
                        onClick = viewModel::connectSpotify,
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
}
