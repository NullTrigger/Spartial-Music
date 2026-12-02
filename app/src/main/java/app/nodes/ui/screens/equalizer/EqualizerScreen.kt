/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.screens.equalizer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nodes.R
import app.nodes.playback.EqualizerBand
import app.nodes.core.model.EqualizerPresets
import app.nodes.ui.components.MessageBanner
import app.nodes.ui.screens.player.PlayerViewModel
import app.nodes.ui.screens.settings.SettingsDivider
import app.nodes.ui.screens.settings.SettingsGroup
import app.nodes.ui.screens.settings.SettingsScaffold
import app.nodes.ui.screens.settings.SettingsSwitchRow
import app.nodes.ui.screens.settings.SettingsValueRow
import app.nodes.ui.theme.GlassBorder
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialGrey
import app.nodes.ui.theme.SpartialSurface
import app.nodes.ui.theme.SpartialWhite
import kotlin.math.roundToInt

/**
 * The equalizer screen: preset curves, per-band sliders derived from the
 * device's own equalizer, bass boost and virtualizer where the platform
 * supports them, and a way out to the system equalizer when that exists.
 *
 * Everything is disabled - with the reason spelled out - while a
 * YouTube-embedded track plays: the official player keeps its audio out of
 * the app's audio session, so no effect can reach it. That is a property of
 * the embedded player, not a bug; streamed and local tracks are affected
 * normally.
 */
@Composable
fun EqualizerScreen(
    onBack: () -> Unit,
    viewModel: EqualizerViewModel = hiltViewModel(),
    playerViewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val playerState by playerViewModel.state.collectAsStateWithLifecycle()
    val embedded = playerState.embeddedVideoId != null
    val controlsEnabled = state.enabled && !embedded
    val context = LocalContext.current
    val systemIntent = viewModel.systemEqualizerIntent()
    val message by viewModel.message.collectAsStateWithLifecycle()

    // One versioned JSON file out, one in. Neither needs a storage
    // permission: the picker hands over a URI this app may read or write.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> viewModel.exportTo(uri) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> viewModel.importFrom(uri) }

    SettingsScaffold(
        title = stringResource(R.string.eq_title),
        onBack = onBack,
    ) {
        val banner = message
        if (banner != null) {
            item(key = "message") {
                MessageBanner(
                    message = banner,
                    onDismiss = viewModel::dismissMessage,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        item(key = "enable") {
            SettingsGroup(stringResource(R.string.eq_title)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.eq_enable),
                    subtitle = stringResource(R.string.eq_enable_summary),
                    checked = state.enabled,
                    onCheckedChange = { if (!embedded) viewModel.setEnabled(it) },
                )
                if (embedded) {
                    SettingsDivider()
                    Text(
                        text = stringResource(R.string.eq_embedded_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = SpartialGrey,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }
            }
        }

        item(key = "presets") {
            SettingsGroup(stringResource(R.string.eq_presets)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqualizerPresets.PRESET_IDS.forEach { presetId ->
                        PresetChip(
                            label = presetLabel(presetId),
                            selected = state.presetId == presetId,
                            enabled = controlsEnabled,
                            onClick = { viewModel.setPreset(presetId) },
                        )
                    }
                }
            }
        }

        item(key = "bands") {
            SettingsGroup(stringResource(R.string.eq_bands)) {
                when {
                    state.effectsUnavailable -> ExplainerText(R.string.eq_unavailable)
                    state.bands.isEmpty() -> ExplainerText(R.string.eq_wait_session)
                    else -> BandGraph(
                        bands = state.bands,
                        levelsDb = state.bandLevelsDb,
                        enabled = controlsEnabled,
                        onBandDelta = { index, delta ->
                            viewModel.adjustBandLevel(index, delta)
                        },
                    )
                }
            }
        }

        item(key = "effects") {
            SettingsGroup(stringResource(R.string.eq_effects)) {
                // Both sliders are always here. They used to appear only when
                // the platform said yes, which meant they were missing until
                // the first track played and silently absent forever on a
                // device without them - indistinguishable from a bug. Now the
                // unsupported one sits at rest with the reason under it.
                StrengthRow(
                    title = stringResource(R.string.eq_bass_boost),
                    strength = state.bassBoostStrength,
                    enabled = controlsEnabled && state.bassBoostSupported,
                    onStrength = viewModel::setBassBoost,
                )
                if (!state.bassBoostSupported) {
                    SettingsDivider()
                    ExplainerText(R.string.eq_bass_boost_unsupported)
                }
                SettingsDivider()
                StrengthRow(
                    title = stringResource(R.string.eq_virtualizer),
                    strength = state.virtualizerStrength,
                    enabled = controlsEnabled && state.virtualizerSupported,
                    onStrength = viewModel::setVirtualizer,
                )
                if (!state.virtualizerSupported) {
                    SettingsDivider()
                    ExplainerText(R.string.eq_virtualizer_unsupported)
                }
            }
        }

        item(key = "exchange") {
            SettingsGroup(stringResource(R.string.eq_exchange)) {
                SettingsValueRow(
                    title = stringResource(R.string.eq_export),
                    subtitle = stringResource(R.string.eq_export_hint),
                    onClick = { exportLauncher.launch(viewModel.suggestedFileName()) },
                )
                SettingsDivider()
                SettingsValueRow(
                    title = stringResource(R.string.eq_import),
                    subtitle = stringResource(R.string.eq_import_hint),
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                )
            }
        }

        item(key = "fallback") {
            SettingsGroup(stringResource(R.string.eq_advanced)) {
                SettingsValueRow(
                    title = stringResource(R.string.eq_reset),
                    onClick = { viewModel.reset() },
                )
                if (systemIntent != null) {
                    SettingsDivider()
                    SettingsValueRow(
                        title = stringResource(R.string.eq_open_system),
                        onClick = { runCatching { context.startActivity(systemIntent) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun presetLabel(presetId: String): String = stringResource(
    when (presetId) {
        EqualizerPresets.BASS_BOOST -> R.string.eq_preset_bass_boost
        EqualizerPresets.VOCAL -> R.string.eq_preset_vocal
        EqualizerPresets.TREBLE -> R.string.eq_preset_treble
        EqualizerPresets.ROCK -> R.string.eq_preset_rock
        EqualizerPresets.CLASSICAL -> R.string.eq_preset_classical
        EqualizerPresets.CUSTOM -> R.string.eq_preset_custom
        else -> R.string.eq_preset_flat
    },
)

@Composable
private fun ExplainerText(labelRes: Int) {
    Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.bodySmall,
        color = SpartialGrey,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) SpartialWhite else SpartialSurface)
            .border(1.dp, if (selected) SpartialWhite else GlassBorder, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                selected -> SpartialBlack
                enabled -> SpartialWhite
                else -> SpartialWhite.copy(alpha = 0.5f)
            },
        )
    }
}

/* ------------------------------------------------------------------ graph */

/** The curve's drawing height. The row of sliders it replaces was 150dp. */
private val GraphHeight = 188.dp

/** The handle radius, which is also the inset that keeps a handle whole. */
private val GraphThumb = 9.dp

/**
 * The bands as one response curve instead of a row of sliders.
 *
 * The device's bands are the points on a graph: the curve runs smoothly
 * through all of them, the area between the curve and the 0 dB line is washed,
 * and a hairline grid marks the platform's own limits with 0 dB brighter than
 * the rest. A touch picks the nearest band and the drag moves that one, so the
 * frequency labels under the axis name exactly the cells you are grabbing.
 *
 * Drags report deltas, exactly as the sliders did: the curve never jumps to the
 * finger on touch-down, you take hold of it where it is and pull. The
 * controller still clamps every value to its own band's limits, so a device
 * whose bands differ still draws and behaves per band.
 */
@Composable
private fun BandGraph(
    bands: List<EqualizerBand>,
    levelsDb: List<Float>,
    enabled: Boolean,
    onBandDelta: (Int, Float) -> Unit,
) {
    var active by remember { mutableStateOf(-1) }
    // The vertical span is the widest limits any band reports. Devices answer
    // with one range for all of them in practice, so this is the same number
    // either way.
    val floor = bands.minOfOrNull { it.minLevelDb } ?: 0f
    val ceiling = bands.maxOfOrNull { it.maxLevelDb } ?: 0f
    val span = (ceiling - floor).coerceAtLeast(1f)
    // labelSmall's tracking is meant for section headers; on a frequency like
    // "14.0 kHz" it invites a wrap, and a wrapped label moves the axis.
    val numberStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    val held = bands.getOrNull(active)
    val readout = if (held != null) {
        stringResource(
            R.string.eq_graph_value,
            bandFrequencyLabel(held.centerFreqMilliHz),
            levelsDb.getOrElse(active) { 0f },
        )
    } else {
        stringResource(R.string.eq_graph_hint)
    }
    // One description for the whole curve, reading the bands in order the way
    // the separate sliders each announced themselves. map is the shape that
    // works here: joinToString's transform is a *nullable* lambda, which the
    // Compose compiler will not treat as a composable context, so the strings
    // are read in a map and joined afterwards.
    val talkback = bands.map { band ->
        stringResource(
            R.string.eq_band_talkback,
            bandFrequencyLabel(band.centerFreqMilliHz),
            levelsDb.getOrElse(band.index) { 0f },
        )
    }.joinToString(", ")

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = readout,
            style = numberStyle,
            color = if (held != null) SpartialWhite else SpartialGrey,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(GraphHeight)
                .semantics { contentDescription = talkback }
                .pointerInput(bands, enabled) {
                    val thumbPx = GraphThumb.toPx()
                    val usable = size.height.toFloat() - 2f * thumbPx
                    detectDragGestures(
                        onDragStart = { where ->
                            active = nearestBand(where.x, size.width.toFloat(), bands.size)
                        },
                        onDragEnd = { active = -1 },
                        onDragCancel = { active = -1 },
                        onDrag = { change, drag ->
                            change.consume()
                            val index = active
                            if (!enabled || index !in bands.indices || usable <= 0f) {
                                return@detectDragGestures
                            }
                            val band = bands[index]
                            val range = band.maxLevelDb - band.minLevelDb
                            if (range > 0f) onBandDelta(index, -drag.y / usable * range)
                        },
                    )
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                if (bands.isEmpty()) return@Canvas
                val thumbPx = GraphThumb.toPx()
                val usableH = (size.height - 2f * thumbPx).coerceAtLeast(1f)

                // Band i sits at the centre of cell i, which is exactly where
                // its label sits in the row below.
                fun xOf(i: Int): Float = size.width * (i + 0.5f) / bands.size
                fun yOf(db: Float): Float {
                    val fraction = ((db - floor) / span).coerceIn(0f, 1f)
                    return thumbPx + usableH * (1f - fraction)
                }

                val points = List(bands.size) { i ->
                    Offset(xOf(i), yOf(levelsDb.getOrElse(i) { 0f }))
                }
                val zeroY = yOf(0f)

                listOf(yOf(ceiling), yOf(floor)).forEach { y ->
                    drawLine(
                        color = Color.White.copy(alpha = 0.09f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                }
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(0f, zeroY),
                    end = Offset(size.width, zeroY),
                    strokeWidth = 1.dp.toPx(),
                )
                points.forEach { point ->
                    drawLine(
                        color = Color.White.copy(alpha = 0.05f),
                        start = Offset(point.x, thumbPx),
                        end = Offset(point.x, size.height - thumbPx),
                        strokeWidth = 1f,
                    )
                }

                // The curve, with flat tails to the edges so it reads as a
                // response that carries on past the first and last band.
                val curve = Path().apply {
                    moveTo(0f, points.first().y)
                    lineTo(points.first().x, points.first().y)
                    curveThrough(points)
                    lineTo(size.width, points.last().y)
                }
                drawPath(
                    path = Path().apply {
                        addPath(curve)
                        lineTo(size.width, zeroY)
                        lineTo(0f, zeroY)
                        close()
                    },
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            SpartialWhite.copy(alpha = 0.18f),
                            Color.Transparent,
                        ),
                        startY = thumbPx,
                        endY = size.height,
                    ),
                )
                drawPath(
                    path = curve,
                    color = SpartialWhite,
                    style = Stroke(width = 2.dp.toPx()),
                )

                points.forEachIndexed { i, point ->
                    val grabbed = active == i
                    val radius = if (grabbed) thumbPx * 1.2f else thumbPx
                    if (grabbed) {
                        drawCircle(
                            color = SpartialWhite.copy(alpha = 0.13f),
                            radius = radius * 2.1f,
                            center = point,
                        )
                    }
                    // Hollow until held, so the curve stays the loudest thing
                    // on the card. A dark core keeps a lifted handle readable
                    // wherever the wash runs behind it.
                    drawCircle(color = SpartialBlack, radius = radius, center = point)
                    drawCircle(
                        color = SpartialWhite,
                        radius = radius,
                        center = point,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    if (grabbed) {
                        drawCircle(color = SpartialWhite, radius = radius * 0.4f, center = point)
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            bands.forEach { band ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = bandFrequencyLabel(band.centerFreqMilliHz),
                        style = numberStyle,
                        color = if (active == band.index) SpartialWhite else SpartialGrey,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** The band whose cell contains [x] - the same even split the labels use, so
 *  what you touch is what moves and what is named underneath it. */
private fun nearestBand(x: Float, width: Float, count: Int): Int =
    if (count <= 0 || width <= 0f) {
        -1
    } else {
        ((x / width) * count).toInt().coerceIn(0, count - 1)
    }

/**
 * A smooth line through every point, assuming the path already sits on the
 * first one. Each segment's control points come from its neighbours - the
 * Catmull-Rom to cubic conversion - which keeps the curve passing exactly
 * through the bands without the overshoot a plain quadratic gives between
 * widely separated levels.
 */
private fun Path.curveThrough(points: List<Offset>) {
    for (i in 0 until points.lastIndex) {
        val before = points.getOrElse(i - 1) { points[i] }
        val from = points[i]
        val to = points[i + 1]
        val after = points.getOrElse(i + 2) { points[i + 1] }
        cubicTo(
            from.x + (to.x - before.x) / 6f,
            from.y + (to.y - before.y) / 6f,
            to.x - (after.x - from.x) / 6f,
            to.y - (after.y - from.y) / 6f,
            to.x,
            to.y,
        )
    }
}

@Composable
private fun StrengthRow(
    title: String,
    strength: Int,
    enabled: Boolean,
    onStrength: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = SpartialWhite,
            modifier = Modifier.width(96.dp),
        )
        Slider(
            value = strength / 1000f,
            onValueChange = { onStrength((it * 1000).roundToInt()) },
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.eq_strength_value, strength / 10),
            style = MaterialTheme.typography.labelSmall,
            color = SpartialGrey,
            modifier = Modifier.width(40.dp),
        )
    }
}

/** 60000 mHz → "60 Hz"; 14000000 mHz → "14.0 kHz". Formatted by the string
 *  resources themselves, so the locale stays observable to composition. */
@Composable
private fun bandFrequencyLabel(centerFreqMilliHz: Int): String {
    val hz = centerFreqMilliHz / 1000f
    return if (hz >= 1000f) {
        stringResource(R.string.eq_band_khz, hz / 1000f)
    } else {
        stringResource(R.string.eq_band_hz, hz)
    }
}
