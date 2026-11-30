/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.net.Uri
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** One Spotify playlist as the Library rail shows it. */
data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val artworkUrl: String?,
    val owner: String?,
    val trackCount: Int,
    /** Spotify's own algorithmic playlists (Discover Weekly, Daily Mixes...). */
    val isMadeForYou: Boolean,
) {
    val externalUrl: String get() = "https://open.spotify.com/playlist/$id"
}

/** One Spotify track, before it is matched to a playable YouTube Music result. */
data class SpotifyTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
) {
    val externalUrl: String get() = "https://open.spotify.com/track/$id"
}

/**
 * The read side of Spotify's Web API: the endpoints the app actually uses.
 *
 * Responses are walked by hand through [JsonObject] rather than mapped to
 * serialization types. The payloads are deep and Spotify adds fields often;
 * an extractor that only reads what it needs cannot break on a new key, and it
 * keeps the DTO surface from becoming a second schema to maintain.
 */
@Singleton
class SpotifyApi @Inject constructor(
    private val auth: SpotifyAuth,
    private val client: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun account(): SpotifyAccount? = get("/v1/me")?.let { me ->
        SpotifyAccount(
            id = me.str("id") ?: return@let null,
            displayName = me.str("display_name") ?: me.str("id").orEmpty(),
            imageUrl = me["images"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull,
        )
    }

    suspend fun playlists(limit: Int = 50): List<SpotifyPlaylist> {
        val root = get("/v1/me/playlists", mapOf("limit" to limit.toString())) ?: return emptyList()
        val items = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.str("id") ?: return@mapNotNull null
            val ownerId = item["owner"]?.jsonObject?.str("id")
            SpotifyPlaylist(
                id = id,
                name = item.str("name").orEmpty(),
                artworkUrl = item["images"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull,
                owner = item["owner"]?.jsonObject?.str("display_name"),
                trackCount = item["tracks"]?.jsonObject?.int("total") ?: 0,
                isMadeForYou = ownerId == "spotify",
            )
        }
    }

    suspend fun playlistTracks(playlistId: String, limit: Int = 100): List<SpotifyTrack> {
        val root = get("/v1/playlists/$playlistId/items", mapOf("limit" to limit.toString()))
            ?: return emptyList()
        val entries = root["items"]?.jsonArray ?: return emptyList()
        return entries.mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            // Spotify renamed the wrapper from "track" to "item"; accept both.
            val track = (entry["item"] ?: entry["track"])?.jsonObject ?: return@mapNotNull null
            parseTrack(track)
        }
    }

    suspend fun topTracks(limit: Int = 20): List<SpotifyTrack> {
        val root = get("/v1/me/top/tracks", mapOf("limit" to limit.toString(), "time_range" to "medium_term"))
            ?: return emptyList()
        return root["items"]?.jsonArray?.mapNotNull { it.jsonObject.let(::parseTrack) }.orEmpty()
    }

    suspend fun recentlyPlayed(limit: Int = 20): List<SpotifyTrack> {
        val root = get("/v1/me/player/recently-played", mapOf("limit" to limit.toString()))
            ?: return emptyList()
        val items: JsonArray = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val track = (element as? JsonObject)?.get("track")?.jsonObject ?: return@mapNotNull null
            parseTrack(track)
        }
    }

    /** Text search used to resolve a track id for the Canvas lookup. */
    suspend fun searchTrackId(query: String): String? {
        val root = get("/v1/search", mapOf("q" to query, "type" to "track", "limit" to "10"))
            ?: return null
        return root["tracks"]?.jsonObject?.get("items")?.jsonArray?.firstOrNull()
            ?.jsonObject?.str("id")
    }

    internal suspend fun get(path: String, query: Map<String, String> = emptyMap()): JsonObject? {
        val token = auth.accessToken() ?: return null
        val url = Uri.parse(BASE + path).buildUpon().apply {
            query.forEach { (key, value) -> appendQueryParameter(key, value) }
        }.build().toString()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        return withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
                }
            }.getOrNull()
        }
    }

    private fun parseTrack(track: JsonObject): SpotifyTrack? {
        val id = track.str("id") ?: return null
        val artists = track["artists"]?.jsonArray
            ?.mapNotNull { it.jsonObject.str("name") }
            .orEmpty()
        return SpotifyTrack(
            id = id,
            title = track.str("name").orEmpty(),
            artist = artists.joinToString(", "),
            album = track["album"]?.jsonObject?.str("name"),
            durationMs = track.int("duration_ms")?.toLong() ?: 0L,
        )
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()

    private companion object {
        const val BASE = "https://api.spotify.com"
    }
}
