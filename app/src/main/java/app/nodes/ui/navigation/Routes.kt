/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.navigation

import android.net.Uri

object Routes {
    const val HOME = "home"
    const val TRENDING = "trending"
    const val NEW_RELEASES = "new-releases"
    const val REEL = "reel"
    const val CIRCLE = "circle"
    const val CIRCLE_PROFILE = "circle/profile"
    const val SUGGESTIONS = "suggestions"
    const val SESSIONS = "sessions"
    const val LIBRARY = "library"
    const val SONGS = "songs"
    const val STATS = "stats"
    const val SEARCH = "search"
    const val PLAYER = "player"
    const val SETTINGS = "settings"
    const val SETTINGS_PLAYBACK = "settings/playback"
    const val SETTINGS_EQUALIZER = "settings/equalizer"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_CONTENT = "settings/content"
    const val SETTINGS_LYRICS = "settings/lyrics"
    const val SETTINGS_DATA = "settings/data"
    const val SETTINGS_ABOUT = "settings/about"
    const val SETTINGS_INTEGRATIONS = "settings/integrations"
    const val DIAGNOSTICS = "diagnostics"
    const val LOGIN = "login"

    /**
     * First-run flow. Screen 1 is the start destination while
     * `onboarding_done` is false; the other two are pushed on top of it, so
     * system back walks 3 -> 2 -> 1 and exits the app from 1.
     */
    const val ONBOARDING = "onboarding/welcome"
    const val ONBOARDING_LOGIN = "onboarding/login"
    const val ONBOARDING_PROFILE = "onboarding/profile"
    const val ONBOARDING_ALL_SET = "onboarding/all-set"

    /** The same avatar and username editor, reopened from Settings. */
    const val SETTINGS_PROFILE = "settings/profile"

    /** Routes that hide the floating bar and the mini player while they are up. */
    val ONBOARDING_ROUTES = setOf(
        ONBOARDING,
        ONBOARDING_LOGIN,
        ONBOARDING_PROFILE,
        ONBOARDING_ALL_SET,
    )

    const val PLAYLIST_ARG = "playlistId"
    const val PLAYLIST_PATTERN = "playlist/{$PLAYLIST_ARG}"

    /** Routes.collection kind values, matching app.nodes.ui.screens.collection.CollectionKind. */
    const val COLLECTION_ARTIST = "artist"
    const val COLLECTION_ALBUM = "album"
    const val COLLECTION_ARG_KIND = "kind"
    const val COLLECTION_ARG_NAME = "name"
    const val COLLECTION_PATTERN =
        "collection/{$COLLECTION_ARG_KIND}/{$COLLECTION_ARG_NAME}"

    /**
     * [name] is URI-encoded so artist and album names containing a slash
     * ("AC/DC") stay one path segment.
     */
    fun collection(kind: String, name: String): String =
        "collection/$kind/${Uri.encode(name)}"

    fun playlist(id: String): String = "playlist/$id"

    /**
     * An album page. With the provider's own album id the real album loads
     * through the collection route; without one, the name-keyed cache page is
     * the best the app can do.
     */
    fun album(name: String, albumId: String?): String =
        albumId?.let { playlist(it) } ?: collection(COLLECTION_ALBUM, name)
}
