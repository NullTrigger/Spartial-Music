/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.components

import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.view.TextureView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.nodes.core.cover.AnimatedCover
import app.nodes.core.crash.AppLogger
import java.io.File
import kotlin.math.sqrt

/**
 * A muted, video-only ExoPlayer layer shared by Now Playing and Reel covers.
 * Remote media uses Media3's plain data-source stack: it is streamed, not
 * downloaded or cached. The player is released with this composable.
 */
@Composable
fun AnimatedCoverVideoLayer(
    cover: AnimatedCover,
    pageVisible: Boolean,
    modifier: Modifier = Modifier,
    onCoverFailure: () -> Unit = {},
) {
    val context = LocalContext.current
    val reduceMotion = remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    if (reduceMotion) return

    var failed by remember(cover.url) { mutableStateOf(false) }
    var firstFrame by remember(cover.url) { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnCoverFailure by rememberUpdatedState(onCoverFailure)
    var foreground by remember(lifecycleOwner, cover.url) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    if (failed) return

    BoxWithConstraints(modifier.fillMaxSize()) {
        val maxPixels = (constraints.maxWidth * constraints.maxHeight).coerceAtLeast(0)
        val player = remember(cover.url) {
            AnimatedCoverVideoPlayer.create(
                context = context,
                maxPixels = maxPixels,
                onFirstFrame = { firstFrame = true },
                onError = {
                    failed = true
                    currentOnCoverFailure()
                },
            )
        }

        DisposableEffect(lifecycleOwner, cover.url) {
            player.load(cover)
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) foreground = false
                if (event == Lifecycle.Event.ON_START) foreground = true
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                player.release()
            }
        }
        LaunchedEffect(player, pageVisible, foreground) {
            player.setPlaying(pageVisible && foreground)
        }

        val alpha by animateFloatAsState(
            targetValue = if (firstFrame) 1f else 0f,
            animationSpec = tween(240, easing = LinearEasing),
            label = "animatedCoverFade",
        )
        AndroidView(
            factory = { viewContext -> TextureView(viewContext).also(player::attach) },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha },
        )
    }
}

/** Owns one video-only ExoPlayer. The screen releases it when its cover leaves. */
class AnimatedCoverVideoPlayer private constructor(
    private val player: ExoPlayer,
) {
    private var onFirstFrame: (() -> Unit)? = null
    private var onError: (() -> Unit)? = null

    companion object {
        private const val TAG = "CoverPlayer"

        /** @param maxPixels caps the decoder's output size; 0 leaves it uncapped. */
        fun create(
            context: Context,
            maxPixels: Int,
            onFirstFrame: () -> Unit,
            onError: () -> Unit,
        ): AnimatedCoverVideoPlayer {
            val side = if (maxPixels > 0) sqrt(maxPixels.toDouble()).toInt() else 0
            val player = ExoPlayer.Builder(context).build().apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    // A cover must never interrupt or duck the audio player.
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .apply { if (side > 0) setMaxVideoSize(side, side) }
                    .build()
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_UNKNOWN).build(),
                    /* handleAudioFocus = */ false,
                )
            }
            return AnimatedCoverVideoPlayer(player).also {
                it.onFirstFrame = onFirstFrame
                it.onError = onError
                it.attachListeners()
            }
        }
    }

    private fun attachListeners() {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                onFirstFrame?.invoke()
            }

            override fun onPlayerError(error: PlaybackException) {
                AppLogger.w(TAG, "Cover video failed: ${error.errorCodeName}")
                onError?.invoke()
            }
        })
    }

    fun load(cover: AnimatedCover) {
        val uri = if (cover.isLocalFile) Uri.fromFile(File(cover.url)) else Uri.parse(cover.url)
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
    }

    fun setPlaying(playing: Boolean) {
        player.playWhenReady = playing
    }

    fun attach(view: TextureView) {
        player.setVideoTextureView(view)
    }

    fun release() {
        runCatching { player.release() }
            .onFailure { AppLogger.w("CoverPlayer", "Cover release failed", it) }
    }
}
