/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * The equalizer as a file: what "Export settings" writes and what "Import
 * settings" reads. One versioned JSON document, the same shape as a library
 * backup, and [EqualizerExchange.FORMAT] is what keeps the two from being
 * mistaken for one another.
 *
 * [EqualizerSettings] keeps its levels in *device band order*, which only
 * means something on the phone that wrote them: five numbers say nothing
 * about which five bands they belong to. A file has to survive a phone, so it
 * carries the bands' centre frequencies beside their levels and the importer
 * resamples that curve at whatever bands it has - the same numbers when the
 * devices agree, the same shape when they do not, a 3-band budget handset and
 * a 10-band tablet included.
 *
 * [levelsDb] on its own is the fallback, for a device whose bands are not
 * known yet or a hand-written file with the frequencies left out.
 *
 * Nothing secret is a field here, as in a library backup: no account, no
 * token, no key. An equalizer curve is the whole of it, which is what makes
 * it safe to send to someone else.
 */
@Serializable
data class EqualizerExchange(
    /** Required, so a random JSON file cannot decode into this shape. */
    val format: String,
    val schemaVersion: Int = SCHEMA_VERSION,
    val exportedAt: Long = 0L,
    val enabled: Boolean = true,
    val presetId: String = EqualizerPresets.FLAT,
    val bandFrequenciesMilliHz: List<Int> = emptyList(),
    val levelsDb: List<Float> = emptyList(),
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
) {
    companion object {
        const val FORMAT = "spartial-eq"
        const val SCHEMA_VERSION = 1
    }
}

/**
 * The file's control points in ascending frequency, hertz and decibels. An
 * extension rather than a member, so there is nothing in the serializable
 * class for a reader to have to know the plugin ignores.
 */
private val EqualizerExchange.curve: List<Pair<Double, Double>>
    get() = bandFrequenciesMilliHz.zip(levelsDb)
        .map { (milliHz, db) -> milliHz / 1000.0 to db.toDouble() }
        .sortedBy { (hz, _) -> hz }

/** The platform's own 0..1000 scale for bass boost and the virtualizer. */
private const val MAX_STRENGTH = 1000

private val ExchangeJson = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
    encodeDefaults = true
}

/**
 * The file body. [settings] must carry the levels *resolved for this device*
 * rather than the ones still sitting in preferences: a preset nobody has
 * dragged has no stored levels at all, and an empty curve would be a useless
 * file. The controller passes live state for exactly that reason.
 */
fun encodeEqualizerExchange(
    settings: EqualizerSettings,
    bandFrequenciesMilliHz: List<Int>,
): String = ExchangeJson.encodeToString(
    EqualizerExchange.serializer(),
    EqualizerExchange(
        format = EqualizerExchange.FORMAT,
        schemaVersion = EqualizerExchange.SCHEMA_VERSION,
        exportedAt = System.currentTimeMillis(),
        enabled = settings.enabled,
        presetId = settings.presetId,
        bandFrequenciesMilliHz = bandFrequenciesMilliHz,
        levelsDb = settings.bandLevelsDb,
        bassBoostStrength = settings.bassBoostStrength,
        virtualizerStrength = settings.virtualizerStrength,
    ),
)

/**
 * Read a file against this device's bands. Nothing is applied here; the
 * caller writes what comes back.
 */
fun decodeEqualizerExchange(
    raw: String,
    bandFrequenciesMilliHz: List<Int>,
): EqualizerExchangeResult {
    val file = runCatching {
        ExchangeJson.decodeFromString(EqualizerExchange.serializer(), raw)
    }.getOrNull()
        ?: return EqualizerExchangeResult.Unrecognised
    if (file.format != EqualizerExchange.FORMAT) return EqualizerExchangeResult.Unrecognised
    if (file.schemaVersion > EqualizerExchange.SCHEMA_VERSION) {
        return EqualizerExchangeResult.NewerVersion
    }
    // Two points minimum: one point is a flat line, and the file's own levels
    // say the same thing more directly.
    val levels = if (file.curve.size >= 2 && bandFrequenciesMilliHz.isNotEmpty()) {
        EqualizerPresets.levelsForCurve(file.curve, bandFrequenciesMilliHz)
    } else {
        file.levelsDb
    }
    return EqualizerExchangeResult.Applied(
        EqualizerSettings(
            enabled = file.enabled,
            presetId = presetOrCustom(file.presetId, levels, bandFrequenciesMilliHz),
            bandLevelsDb = levels,
            bassBoostStrength = file.bassBoostStrength.coerceIn(0, MAX_STRENGTH),
            virtualizerStrength = file.virtualizerStrength.coerceIn(0, MAX_STRENGTH),
        ),
    )
}

/** What reading a file produced, so the screen can name the thing that failed. */
sealed interface EqualizerExchangeResult {
    /** [settings] is this device's own version of the file. */
    data class Applied(val settings: EqualizerSettings) : EqualizerExchangeResult

    /** Not a file this app wrote; nothing was changed. */
    data object Unrecognised : EqualizerExchangeResult

    /** Ours, but written by a newer app than this one. */
    data object NewerVersion : EqualizerExchangeResult
}

/**
 * A file exported from a named preset still reads as that preset when the
 * curve agrees with it, so the chip lights up instead of "Custom". The
 * comparison is in decibels and deliberately loose: a curve resampled onto
 * different bands is not bit-identical to the preset it came from.
 */
private fun presetOrCustom(
    presetId: String,
    levels: List<Float>,
    bandFrequenciesMilliHz: List<Int>,
): String {
    if (levels.isEmpty()) return presetId
    if (presetId !in EqualizerPresets.PRESET_IDS) return EqualizerPresets.CUSTOM
    val named = EqualizerPresets.levelsFor(presetId, bandFrequenciesMilliHz)
    return if (named.size == levels.size &&
        named.indices().all { abs(named[it] - levels[it]) < 0.1f }
    ) {
        presetId
    } else {
        EqualizerPresets.CUSTOM
    }
}
