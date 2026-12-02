/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.equalizer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.R
import app.nodes.core.model.EqualizerExchangeResult
import app.nodes.playback.EqualizerController
import app.nodes.playback.EqualizerUiState
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Thin adapter over [EqualizerController]: the controller owns the effects
 * and the persistence, the screen only renders state and forwards edits.
 *
 * The one thing here that is not forwarding is the file exchange - export and
 * import - which is why this holds a context: writing and reading a
 * [android.content.ContentResolver] stream is the screen's business end, and
 * the controller stays free of the Storage Access Framework.
 */
@HiltViewModel
class EqualizerViewModel @Inject constructor(
    private val controller: EqualizerController,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    val state: StateFlow<EqualizerUiState> = controller.state

    private val _message = MutableStateFlow<String?>(null)

    /** The last thing export or import did, for the banner above the cards. */
    val message: StateFlow<String?> = _message.asStateFlow()

    fun setEnabled(enabled: Boolean) = controller.setEnabled(enabled)

    fun setPreset(presetId: String) = controller.setPreset(presetId)

    /** Moves one band by [deltaDb] relative to wherever it currently is. */
    fun adjustBandLevel(index: Int, deltaDb: Float) {
        val current = state.value.bandLevelsDb.getOrElse(index) { 0f }
        controller.setBandLevel(index, current + deltaDb)
    }

    fun setBassBoost(strength: Int) = controller.setBassBoost(strength)

    fun setVirtualizer(strength: Int) = controller.setVirtualizer(strength)

    fun reset() = controller.reset()

    /** Null when the device ships without a system audio-effect panel. */
    fun systemEqualizerIntent(): Intent? = controller.systemEqualizerIntent()

    /**
     * A name for the export. The preset rides in it because a folder of
     * `spartial-eq.json`, `spartial-eq (1).json`, `spartial-eq (2).json` says
     * nothing about which curve is which.
     */
    fun suggestedFileName(): String {
        val preset = controller.currentPresetId().replace('_', '-')
        return "spartial-eq-$preset.json"
    }

    /**
     * Write the settings to the file the user picked. No storage permission is
     * involved: the picker handed over a URI this app may write once.
     */
    fun exportTo(uri: Uri?) {
        if (uri == null) return
        val body = controller.exportFile()
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(body.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not open the file for writing.")
                }
            }.onSuccess {
                _message.value = context.getString(R.string.eq_export_done)
            }.onFailure { error ->
                _message.value = context.getString(
                    R.string.eq_export_failed,
                    error.message ?: "unknown error",
                )
            }
        }
    }

    /**
     * Read a file and apply it when it is ours. The bands are asked of the
     * controller at the moment of reading, not at the moment the picker was
     * opened, because they may have arrived in between - the probe runs at
     * startup and a slow device answers late.
     */
    fun importFrom(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val raw = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().decodeToString()
                    } ?: error("Could not open the file.")
                }
            }
            _message.value = if (raw.isFailure) {
                context.getString(R.string.eq_import_failed)
            } else {
                when (controller.importFile(raw.getOrThrow())) {
                    is EqualizerExchangeResult.Applied ->
                        context.getString(R.string.eq_import_done)

                    EqualizerExchangeResult.Unrecognised ->
                        context.getString(R.string.eq_import_not_eq)

                    EqualizerExchangeResult.NewerVersion ->
                        context.getString(R.string.eq_import_newer)
                }
            }
        }
    }

    fun dismissMessage() {
        _message.value = null
    }
}
