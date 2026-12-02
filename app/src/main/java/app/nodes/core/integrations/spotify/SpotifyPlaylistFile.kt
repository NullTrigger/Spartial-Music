/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Plain Spotify playlist exports: CSV with Track Name and Artist Name(s) columns. */
object SpotifyPlaylistFile {
    data class Entry(val title: String, val artist: String, val album: String? = null, val durationMs: Long? = null)
    data class Parsed(val name: String?, val tracks: List<Entry>)

    fun parse(text: String): Parsed {
        require(text.length <= MAX_CHARS) { "file_too_large" }
        val clean = text.removePrefix("\uFEFF").trimStart()
        if (clean.startsWith("{") || clean.startsWith("[")) {
            val root = kotlinx.serialization.json.Json.parseToJsonElement(clean)
            val tracks = root.jsonObject["tracks"]?.jsonArray?.mapNotNull { raw ->
                val entry = raw.jsonObject
                val title = entry["trackName"]?.jsonPrimitive?.contentOrNull
                    ?: entry["track_name"]?.jsonPrimitive?.contentOrNull
                    ?: entry["name"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val artists = entry["artistName"]?.jsonPrimitive?.contentOrNull
                    ?: entry["artist_name"]?.jsonPrimitive?.contentOrNull
                    ?: entry["artist"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                Entry(title, artists, entry["albumName"]?.jsonPrimitive?.contentOrNull)
            }.orEmpty()
            require(tracks.isNotEmpty()) { "no_tracks" }
            return Parsed(root.jsonObject["playlistName"]?.jsonPrimitive?.contentOrNull, tracks)
        }
        val rows = parseCsv(clean)
        require(rows.isNotEmpty()) { "invalid_file" }
        val header = rows.first().map { it.trim().lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() }
        val titleIndex = header.indexOfFirst { it in setOf("track name", "trackname", "name", "title") }
        val artistIndex = header.indexOfFirst { it in setOf("artist name s", "artist names", "artist", "artists", "artistname") }
        require(titleIndex >= 0 && artistIndex >= 0) { "invalid_file" }
        val albumIndex = header.indexOfFirst { it in setOf("album name", "album", "albumname") }
        val durationIndex = header.indexOfFirst { it in setOf("duration ms", "duration", "duration ms ") }
        val tracks = rows.drop(1).mapNotNull { row ->
            val title = row.getOrNull(titleIndex)?.trim().orEmpty()
            val artist = row.getOrNull(artistIndex)?.trim().orEmpty()
            if (title.isBlank() || artist.isBlank()) return@mapNotNull null
            Entry(
                title = title,
                artist = artist,
                album = row.getOrNull(albumIndex)?.trim()?.takeIf(String::isNotBlank),
                durationMs = row.getOrNull(durationIndex)?.trim()?.toLongOrNull(),
            )
        }
        require(tracks.isNotEmpty()) { "no_tracks" }
        return Parsed(name = null, tracks = tracks)
    }

    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                quoted && char == '"' && text.getOrNull(index + 1) == '"' -> { cell.append('"'); index++ }
                char == '"' -> quoted = !quoted
                !quoted && char == ',' -> { row += cell.toString(); cell.setLength(0) }
                !quoted && (char == '\n' || char == '\r') -> {
                    if (char == '\r' && text.getOrNull(index + 1) == '\n') index++
                    row += cell.toString(); cell.setLength(0)
                    if (row.any(String::isNotBlank)) rows += row.toList()
                    row.clear()
                }
                else -> cell.append(char)
            }
            index++
        }
        require(!quoted) { "invalid_file" }
        row += cell.toString()
        if (row.any(String::isNotBlank)) rows += row.toList()
        return rows
    }

    private const val MAX_CHARS = 2 * 1024 * 1024
}
