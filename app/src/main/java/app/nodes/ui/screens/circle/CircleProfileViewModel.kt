/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.circle

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nodes.R
import app.nodes.core.circle.CircleRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The profile editor's state. */
data class CircleProfileUiState(
    val displayName: String = "",
    val avatarPath: String? = null,
    val saving: Boolean = false,
    @StringRes val errorRes: Int? = null,
) {
    /** 2-24 characters after trimming, per the product spec. */
    val canSave: Boolean
        get() = displayName.trim().length in MIN_NAME..MAX_NAME

    companion object {
        const val MIN_NAME = 2
        const val MAX_NAME = 24
    }
}

/**
 * Creates or edits the local Circle profile.
 *
 * The logo is picked with the photo picker (no storage permission), downscaled
 * to at most 256x256 and stored as a JPEG under `filesDir/circle/`. The profile
 * itself is written through [CircleRepository].
 */
@HiltViewModel
class CircleProfileViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CircleRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CircleProfileUiState())
    val state: StateFlow<CircleProfileUiState> = _state.asStateFlow()

    private val _saved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val saved: SharedFlow<Unit> = _saved.asSharedFlow()

    init {
        // Editing an existing profile starts from what is already stored.
        viewModelScope.launch {
            val existing = repository.profile.first()
            if (existing != null) {
                _state.update {
                    it.copy(displayName = existing.displayName, avatarPath = existing.avatarPath)
                }
            }
        }
    }

    fun onNameChange(value: String) {
        _state.update { it.copy(displayName = value, errorRes = null) }
    }

    fun onAvatarPicked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val savedPath = saveAvatar(uri)
            if (savedPath != null) {
                // The previous picture stays on disk until the profile is saved:
                // backing out of this screen must not delete the avatar the
                // stored profile still points at.
                _state.update { it.copy(avatarPath = savedPath, errorRes = null) }
            } else {
                // The picker returned a URI we cannot read (revoked grant, a
                // cloud item that is not downloaded, or a non-image). Say so
                // instead of leaving the old avatar in place with no feedback.
                _state.update { it.copy(errorRes = R.string.circle_profile_avatar_error) }
            }
        }
    }

    /** Creates the profile. The logo is optional. */
    fun save() {
        val current = _state.value
        val name = current.displayName.trim()
        if (name.length !in CircleProfileUiState.MIN_NAME..CircleProfileUiState.MAX_NAME) {
            _state.update { it.copy(errorRes = R.string.circle_profile_name_error) }
            return
        }
        if (current.saving) return
        _state.update { it.copy(saving = true, errorRes = null) }
        viewModelScope.launch {
            repository.updateProfile(name, current.avatarPath)
            pruneAvatars(keep = current.avatarPath)
            _state.update { it.copy(saving = false) }
            _saved.emit(Unit)
        }
    }

    /** "Skip logo for now": keep the name, drop the picture. */
    fun skipLogo() {
        _state.update { it.copy(avatarPath = null) }
        save()
    }

    private suspend fun saveAvatar(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            // Decoding bounds must not take the decode result: with
            // inJustDecodeBounds set, decodeStream always returns null and only
            // fills the options. Using it as a success check dropped every pick.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri)
                ?: return@runCatching null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (bounds.outWidth / sample > MAX_EDGE || bounds.outHeight / sample > MAX_EDGE) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return@runCatching null

            val longest = maxOf(decoded.width, decoded.height)
            val scaled = if (longest > MAX_EDGE) {
                val ratio = MAX_EDGE.toFloat() / longest
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                decoded
            }

            val dir = File(context.filesDir, AVATAR_DIR).apply { mkdirs() }
            val file = File(dir, "avatar_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (scaled !== decoded) decoded.recycle()
            scaled.recycle()
            file.absolutePath
        }.getOrNull()
    }

    /**
     * Deletes every stored avatar except [keep] once the profile is saved, so
     * pictures abandoned by backing out before saving do not pile up. Only the
     * avatar directory is touched, and only after the profile points elsewhere.
     */
    private suspend fun pruneAvatars(keep: String?) = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, AVATAR_DIR)
        val kept = keep?.let { runCatching { File(it).canonicalFile }.getOrNull() }
        dir.listFiles()?.forEach { file ->
            if (kept == null || runCatching { file.canonicalFile }.getOrNull() != kept) {
                file.delete()
            }
        }
    }

    private companion object {
        const val MAX_EDGE = 256
        const val JPEG_QUALITY = 90
        const val AVATAR_DIR = "circle"
    }
}
