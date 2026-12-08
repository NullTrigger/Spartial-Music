/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.lyrics

import app.nodes.core.model.LyricLine
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * On-demand lyrics translation, isolated from lyrics lookup so its provider can
 * be replaced without changing playback or the lyrics sources. Google’s
 * lightweight web endpoint is unofficial, keyless and may change without
 * notice. Lyrics are sent only after the listener explicitly requests a
 * translation.
 */
@Singleton
class LyricsTranslation @Inject constructor(
    private val http: OkHttpClient,
) {
    private val lock = Any()
    private val cache = LinkedHashMap<String, Map<Int, String>>(CACHE_SIZE, 0.75f, true)
    private val client = http.newBuilder()
        .callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /**
     * Translates visible line text while retaining line timestamps and order.
     * Lines are batched into one request joined by newlines; a response that
     * cannot be matched back to the input line-by-line falls back to per-line
     * retries so lyrics never shift against the wrong timestamps.
     */
    suspend fun translate(lines: List<LyricLine>, targetLanguage: String): List<LyricLine> {
        if (lines.isEmpty()) return emptyList()
        val target = normalizeLanguage(targetLanguage)
        val cacheKey = cacheKey(lines, target)
        synchronized(lock) { cache[cacheKey]?.let { return applyTranslations(lines, it) } }

        val translatedByIndex = mutableMapOf<Int, String>()
        val batches = buildBatches(lines)
        for (batch in batches) {
            val response = requestWithRetry(batch.text, target)
            val chunks = splitTranslationChunks(response, batch.indices.size)
            if (chunks.isNotEmpty()) {
                batch.indices.forEachIndexed { index, lineIndex ->
                    translatedByIndex[lineIndex] = chunks[index].trim()
                }
            } else {
                // The endpoint sometimes merges or drops a line. Retry the
                // affected lines individually rather than risk shifting lyrics
                // against the wrong playback timestamps.
                batch.indices.forEach { lineIndex ->
                    translatedByIndex[lineIndex] =
                        requestWithRetry(lines[lineIndex].text.trim(), target).trim()
                }
            }
        }

        val result = applyTranslations(lines, translatedByIndex)
        synchronized(lock) {
            cache[cacheKey] = translatedByIndex.toMap()
            while (cache.size > CACHE_SIZE) cache.entries.iterator().run { next(); remove() }
        }
        return result
    }

    /**
     * The unofficial gtx endpoint answers the first call and then often 429s
     * or drops the connection for a short window. A couple of spaced retries
     * turn that into a success instead of a user-visible "check your network".
     */
    private suspend fun requestWithRetry(text: String, targetLanguage: String): String {
        var lastError: Exception? = null
        for (attempt in 0 until REQUEST_ATTEMPTS) {
            try {
                return request(text, targetLanguage)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                if (attempt < REQUEST_ATTEMPTS - 1) {
                    delay(RETRY_DELAY_MS * (attempt + 1))
                }
            }
        }
        throw lastError ?: IOException("Translation request failed")
    }

    private suspend fun request(text: String, targetLanguage: String): String =
        suspendCancellableCoroutine { continuation ->
            val url = TRANSLATE_URL.toHttpUrl().newBuilder()
                .addQueryParameter("client", "gtx")
                .addQueryParameter("sl", "auto")
                .addQueryParameter("tl", targetLanguage)
                .addQueryParameter("dt", "t")
                .addQueryParameter("q", text)
                .build()
            val call = client.newCall(
                Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .build(),
            )
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val result = runCatching {
                            if (!it.isSuccessful) throw IOException("Translation service returned HTTP ${it.code}")
                            val payload = it.body?.string().orEmpty()
                            val root = Json.parseToJsonElement(payload).jsonArray
                            val segments = root.getOrNull(0)?.jsonArray
                                ?: throw IOException("Translation response is missing text")
                            segments.joinToString(separator = "") { segment ->
                                segment.jsonArray.getOrNull(0)?.jsonPrimitive?.contentOrNull.orEmpty()
                            }.takeIf(String::isNotBlank)
                                ?: throw IOException("Translation response is empty")
                        }
                        if (continuation.isActive) continuation.resumeWith(result)
                    }
                }
            })
        }

    private fun buildBatches(lines: List<LyricLine>): List<Batch> {
        val batches = mutableListOf<Batch>()
        var indices = mutableListOf<Int>()
        var parts = mutableListOf<String>()
        var size = 0

        fun flush() {
            if (parts.isNotEmpty()) {
                batches += Batch(indices.toList(), parts.joinToString(LINE_DELIMITER))
                indices = mutableListOf()
                parts = mutableListOf()
                size = 0
            }
        }

        lines.forEachIndexed { index, line ->
            val text = line.text.trim()
            if (text.isEmpty()) return@forEachIndexed
            val encodedSize = encodedQuerySize(text)
            if (encodedSize > MAX_QUERY_CHARS) {
                throw IOException("A lyric line is too long to translate safely")
            }
            val delimiterSize = if (parts.isEmpty()) 0 else encodedQuerySize(LINE_DELIMITER)
            if (size + encodedSize + delimiterSize > MAX_QUERY_CHARS) flush()
            val actualDelimiterSize = if (parts.isEmpty()) 0 else encodedQuerySize(LINE_DELIMITER)
            indices += index
            parts += text
            size += encodedSize + actualDelimiterSize
        }
        flush()
        return batches
    }

    /** A conservative encoded-size estimate keeps the GET URL below common proxy limits. */
    private fun encodedQuerySize(text: String): Int = text.toByteArray(Charsets.UTF_8).sumOf { byte ->
        val value = byte.toInt() and 0xff
        if (value in 'a'.code..'z'.code || value in 'A'.code..'Z'.code ||
            value in '0'.code..'9'.code || value == '-'.code || value == '_'.code ||
            value == '.'.code || value == '~'.code
        ) 1 else 3
    }

    private fun cacheKey(lines: List<LyricLine>, target: String): String {
        val content = buildString {
            append(target)
            lines.forEach { line ->
                append('\u0000')
                append(line.text)
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun normalizeLanguage(value: String): String {
        val language = value.trim().replace('_', '-').substringBefore('-').lowercase(Locale.ROOT)
        require(language.matches(Regex("[a-z]{2,3}"))) { "Unsupported target language" }
        return when (language) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> language
        }
    }

    private data class Batch(val indices: List<Int>, val text: String)

    companion object {
        private const val TRANSLATE_URL = "https://translate.googleapis.com/translate_a/single"
        private const val MAX_QUERY_CHARS = 1_800
        private const val REQUEST_TIMEOUT_SECONDS = 12L
        private const val REQUEST_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 750L
        private const val CACHE_SIZE = 32
        /**
         * Batches join lines with plain newlines because the gtx endpoint splits
         * its translation segments on newlines itself. A private-use delimiter
         * instead comes back as one merged segment, forcing every batch into
         * the slow per-line retry path.
         */
        private const val LINE_DELIMITER = "\n"
        private const val USER_AGENT = "Spartial Music/1.0 (Android)"
    }
}

/** Applies translations without changing playback timing; word timing is source-language-specific. */
internal fun applyTranslations(
    original: List<LyricLine>,
    translatedByIndex: Map<Int, String>,
): List<LyricLine> = original.mapIndexed { index, line ->
    val translated = translatedByIndex[index]
    if (translated == null) line else line.copy(text = translated, words = emptyList())
}

/**
 * The gtx endpoint answers one request with one translation segment per input
 * newline, and a segment may itself carry the trailing newline. Anything that
 * cannot be matched one-to-one to the input lines yields an empty list so the
 * caller falls back to per-line retries.
 */
internal fun splitTranslationChunks(response: String, expectedCount: Int): List<String> {
    var chunks = response.split('\n')
    if (chunks.last().isEmpty()) chunks = chunks.dropLast(1)
    if (chunks.size != expectedCount || chunks.any(String::isBlank)) return emptyList()
    return chunks
}
