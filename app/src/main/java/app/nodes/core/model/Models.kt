/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.model

import kotlinx.serialization.Serializable

/**
 * Identifies the provider a piece of content came from. Every provider
 * implements [app.nodes.core.source.MusicSource] and is registered in
 * `SourceRegistry`; nothing else in the app is allowed to talk to a provider
 * directly.
 */
enum class SourceId(val key: String) {
    LOCAL("local"),
    YOUTUBE("youtube"),

    /** Unofficial InnerTube source; off unless the user enables it in Settings. */
    YOUTUBE_MUSIC("youtube_music"),
    ;

    companion object {
        fun fromKey(key: String): SourceId =
            entries.firstOrNull { it.key == key } ?: LOCAL
    }
}

/**
 * A playable (or at least browsable) track. `mediaUri` is a direct audio URL
 * only for sources that legally expose one (local files, Creative Commons
 * audio). YouTube tracks never carry a stream URL: they are played through the
 * official embedded player, see [PlaybackHandle].
 */
@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    /**
     * The provider's own id for the album this track is on, when it names one:
     * the YouTube Music browse id ("MPRE…"). "View album" uses it to open the
     * real album page; without it the UI can only fall back to the name.
     */
    val albumId: String? = null,
    val artworkUri: String? = null,
    val mediaUri: String? = null,
    val durationMs: Long = 0L,
    val sourceId: SourceId = SourceId.LOCAL,
    /** YouTube video id, used only by the embedded IFrame player. */
    val videoId: String? = null,
    /**
     * Set when this row is an album or playlist card rather than a song: the
     * YouTube Music browse id to open. Tapping it loads that collection
     * instead of trying to play a track that has no video id.
     */
    val collectionId: String? = null,
    /** Human readable page for attribution (a YouTube watch page, for example). */
    val externalUrl: String? = null,
    /** Licence line for openly licensed content, e.g. "CC BY 4.0 · <source>". */
    val licenseNote: String? = null,
    val isExplicit: Boolean = false,
    /**
     * The audio format shown on the player's badge, when the source knows it:
     * a lossless or otherwise named format. Null means "nothing to say", and
     * the badge is hidden then.
     */
    val audioFormat: String? = null,
) {
    val isYoutube: Boolean get() = sourceId == SourceId.YOUTUBE
}

/**
 * One page of a provider radio, and the token that asks for the next one.
 *
 * A radio is a playlist, not a fixed list: YouTube Music answers the first
 * page with 25 tracks and a continuation, and only the continuation keeps a
 * queue growing. Without it every later request returns the same first page,
 * the queue runs out of new tracks, and whatever fallback exists takes over.
 */
data class RadioPage(
    val tracks: List<Track>,
    /** Null when the radio has been exhausted. */
    val continuation: String?,
)

/** A slide in the hero carousel. */
data class HeroSlide(
    val track: Track,
    val kicker: String = "NOW PLAYING",
)

/** One timed word inside a line, when the provider supplies word timings. */
data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * One lyric line.
 *
 * Lyrics come from a local `.lrc` sidecar the user supplies or from one of the
 * lyrics providers in `core/lyrics/providers` (NetEase, LRCLIB, SimpMusic,
 * Lyrics.ovh), whichever the user has enabled and ordered in Settings. See
 * docs/LYRICS.md for each provider's terms.
 *
 * [endMs] is filled in from the next line's start so a highlight can have a
 * duration, and [words] is empty for plain and line-timed lyrics.
 */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long = 0L,
    val words: List<LyricWord> = emptyList(),
)

/** A horizontal rail on Home. */
data class HomeSection(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val tracks: List<Track> = emptyList(),
    val playlistId: String? = null,
)

data class HomeFeed(
    val hero: List<HeroSlide> = emptyList(),
    val continuePlaying: List<Track> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
)

@Serializable
data class Playlist(
    val id: String,
    val title: String,
    val description: String? = null,
    val artworkUri: String? = null,
    val trackCount: Int = 0,
    val sourceId: SourceId = SourceId.LOCAL,
    /** True when the provider card is an album page, which takes no added tracks. */
    val isAlbum: Boolean = false,
    val ownerName: String? = null,
    val externalUrl: String? = null,
    /** Local playlists carry their creation time; provider collections may not. */
    val createdAt: Long? = null,
    /** Pinned to the library's Pins row. Remote pins live in their own table. */
    val isPinned: Boolean = false,
) {
    val isLocal: Boolean get() = sourceId == SourceId.LOCAL
}

@Serializable
data class PlaylistDetail(
    val playlist: Playlist,
    val tracks: List<Track>,
)

/** Artist shelves supplied by a provider's artist page, in provider order. */
data class ArtistPage(
    val popularSongs: List<Track> = emptyList(),
    val topAlbums: List<Track> = emptyList(),
    val newReleases: List<Track> = emptyList(),
)

/** The outcome of adding a track to a local playlist. */
sealed interface AddToPlaylistResult {
    data object Added : AddToPlaylistResult
    data object AlreadyExists : AddToPlaylistResult
    data class Error(val reason: Throwable? = null) : AddToPlaylistResult
}

/** What the playback layer should do with a track. */
sealed interface PlaybackHandle {
    /** Stream or play a URL through Media3/ExoPlayer. */
    data class Stream(
        val url: String,
        val userAgent: String? = null,
        /** Selected audio format metadata, when the source provides it. */
        val audioMimeType: String? = null,
        val audioBitrate: Int = 0,
    ) : PlaybackHandle

    /**
     * Play through the official YouTube IFrame player. No stream URL is
     * extracted, nothing is downloaded, and audio stops when the player leaves
     * the screen - that is a requirement of the YouTube API Services Terms.
     */
    data class EmbeddedVideo(val videoId: String) : PlaybackHandle

    data class Unavailable(val reason: String) : PlaybackHandle
}

enum class SourceStatus {
    READY,
    NEEDS_API_KEY,
    NEEDS_CLIENT_ID,
    NEEDS_PERMISSION,
    DISABLED,
    ERROR,
}

data class SourceAvailability(
    val sourceId: SourceId,
    val status: SourceStatus,
    val message: String? = null,
) {
    val isReady: Boolean get() = status == SourceStatus.READY
}

enum class SourceErrorType {
    NO_CONFIGURATION,
    QUOTA_EXCEEDED,
    NETWORK,
    UNAUTHORIZED,
    NOT_FOUND,
    PARSE,
    UNKNOWN,
}

sealed interface SourceResult<out T> {
    data class Success<T>(val data: T, val fromCache: Boolean = false) : SourceResult<T>
    data class Failure(val type: SourceErrorType, val message: String? = null) : SourceResult<Nothing>

    // Not `inline`: interface members are open, so the compiler cannot inline
    // them ("'inline' modifier on virtual members is prohibited").
    fun <R> map(transform: (T) -> R): SourceResult<R> = when (this) {
        is Success -> Success(transform(data), fromCache)
        is Failure -> this
    }

    fun getOrNull(): T? = (this as? Success)?.data
}
