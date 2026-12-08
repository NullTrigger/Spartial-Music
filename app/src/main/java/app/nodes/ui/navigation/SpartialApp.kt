/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.nodes.R
import app.nodes.core.crash.AppSnapshot
import app.nodes.ui.components.AddToPlaylistBus
import app.nodes.ui.components.AddToStoryBus
import app.nodes.ui.components.FloatingTabBar
import app.nodes.ui.components.MessageBanner
import app.nodes.ui.components.MiniPlayer
import app.nodes.ui.components.SpartialNavItems
import app.nodes.ui.theme.rememberArtworkPalette
import app.nodes.ui.components.ScrollTopBus
import dev.chrisbanes.haze.hazeSource
import app.nodes.ui.screens.collection.CollectionScreen
import app.nodes.ui.screens.circle.CircleEvent
import app.nodes.ui.screens.circle.CircleProfileSetupScreen
import app.nodes.ui.screens.circle.CircleScreen
import app.nodes.ui.screens.circle.CircleViewModel
import app.nodes.ui.screens.diagnostics.DiagnosticsScreen
import app.nodes.ui.screens.home.HomeScreen
import app.nodes.ui.screens.library.LibraryScreen
import app.nodes.ui.screens.login.MusicLoginScreen
import app.nodes.ui.screens.newreleases.NewReleasesScreen
import app.nodes.ui.screens.onboarding.OnboardingAllSetScreen
import app.nodes.ui.screens.onboarding.OnboardingProfileScreen
import app.nodes.ui.screens.onboarding.OnboardingWelcomeScreen
import app.nodes.ui.screens.onboarding.ProfileEditScreen
import app.nodes.ui.components.EmptyState
import app.nodes.ui.screens.equalizer.EqualizerScreen
import app.nodes.ui.screens.player.NowPlayingScreen
import app.nodes.ui.screens.playlist.PlaylistNotice
import app.nodes.ui.screens.playlist.PlaylistPickerDialog
import app.nodes.ui.screens.playlist.PlaylistPickerViewModel
import app.nodes.ui.screens.player.PlayerViewModel
import app.nodes.ui.screens.playlist.PlaylistDetailScreen
import app.nodes.ui.screens.reel.ReelScreen
import app.nodes.ui.screens.search.SearchScreen
import app.nodes.ui.screens.sessions.SessionsScreen
import app.nodes.ui.screens.settings.AboutSettingsScreen
import app.nodes.ui.screens.settings.AppearanceSettingsScreen
import app.nodes.ui.screens.settings.ContentSettingsScreen
import app.nodes.ui.screens.settings.DataSettingsScreen
import app.nodes.ui.screens.settings.IntegrationsSettingsScreen
import app.nodes.ui.screens.settings.LyricsSettingsScreen
import app.nodes.ui.screens.settings.PlaybackSettingsScreen
import app.nodes.ui.screens.settings.SettingsScreen
import app.nodes.ui.screens.songs.SongsScreen
import app.nodes.ui.screens.stats.StatsScreen
import app.nodes.ui.screens.suggestions.SuggestionsScreen
import app.nodes.ui.screens.trending.TrendingScreen
import app.nodes.ui.theme.SpartialBlack
import kotlinx.coroutines.delay

@Composable
fun SpartialApp(startOnboarding: Boolean = false) {
    val navController = rememberNavController()
    val playerViewModel: PlayerViewModel = hiltViewModel()
    val playerState by playerViewModel.state.collectAsStateWithLifecycle()
    // The bar does not change shape while you scroll any more: the scroll is
    // the thing being read, and a bar rearranging itself underneath it
    // competes with it. The screens still report movement through
    // BarCollapseBus, so passing `collapsed` to FloatingTabBar below is all it
    // would take to bring the two-state bar back.
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val inOnboarding = route in Routes.ONBOARDING_ROUTES
    // The bar is persistent: every screen except the full-screen player, the
    // pre-auth login flow and the first-run wizard keeps it docked, nested
    // screens included.
    val showBar = route != null && route != Routes.PLAYER && route != Routes.LOGIN &&
        route != Routes.CIRCLE_PROFILE && !inOnboarding
    // The full player owns the screen; every other destination keeps playback
    // one tap away in the mini player. The Reel is the other exception: it is
    // the player, full-bleed, so a capsule over it would only cover the art.
    // The wizard has nothing playing yet, so it stays clear too. Circle's
    // profile editor is a form, so it clears the chrome as well.
    val showMiniPlayer =
        route != null && route != Routes.PLAYER && route != Routes.REEL &&
            route != Routes.CIRCLE_PROFILE && !inOnboarding
    val message = playerState.message

    // The bar's hue is the record's. This is the player's own palette sampler:
    // it crossfades over EDGE_FADE_MS and holds the previous colours until the
    // new ones are extracted, so the bar shifts hue as the music changes instead
    // of flashing neutral between two songs, and a track with no artwork still
    // gets the seeded fallback rather than grey. With nothing loaded the bar
    // stays the monochrome glass it always was.
    val nowPlaying = playerState.current
    val navPalette = rememberArtworkPalette(
        trackId = nowPlaying?.id,
        artworkUri = nowPlaying?.artworkUri,
    )

    LaunchedEffect(message) {
        if (message != null) {
            delay(5_000)
            playerViewModel.clearMessage()
        }
    }

    // Every "add to playlist" surface requests through the bus; the picker and
    // the notice it leaves behind live here so they outlive the requesting screen.
    val pickerViewModel: PlaylistPickerViewModel = hiltViewModel()
    val addRequest by AddToPlaylistBus.track.collectAsStateWithLifecycle()
    val playlistNotice by pickerViewModel.notice.collectAsStateWithLifecycle()
    val notice = playlistNotice
    if (notice != null) {
        LaunchedEffect(notice) {
            delay(5_000)
            pickerViewModel.clearNotice()
        }
    }

    // The crash handler cannot ask the nav controller anything, so the current
    // route is copied somewhere a dying process can still read it.
    LaunchedEffect(route) { AppSnapshot.route = route }

    // Circle's "add to story" is requested from the player menu and from the
    // Circle header. This app-scoped view model owns the post so it survives the
    // requesting screen: it posts when a profile exists, and detours through
    // profile setup first when there is none.
    val circleViewModel: CircleViewModel = hiltViewModel()
    val circleState by circleViewModel.state.collectAsStateWithLifecycle()
    val storyRequest by AddToStoryBus.track.collectAsStateWithLifecycle()
    var circleMessageRes by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(circleViewModel) {
        circleViewModel.events.collect { event ->
            if (event is CircleEvent.Message) circleMessageRes = event.messageRes
        }
    }
    LaunchedEffect(circleMessageRes) {
        if (circleMessageRes != null) {
            delay(4_000)
            circleMessageRes = null
        }
    }
    LaunchedEffect(storyRequest, circleState.profile) {
        val track = storyRequest ?: return@LaunchedEffect
        if (circleState.profile != null) {
            circleViewModel.postStory(track)
            AddToStoryBus.clear()
        } else if (route != Routes.CIRCLE_PROFILE) {
            navController.navigate(Routes.CIRCLE_PROFILE) { launchSingleTop = true }
        }
    }

    // The mini player blurs whatever scrolls behind it, and the NavHost content
    // is that backdrop. The floating bar is flat and no longer samples it.
    val hazeState = remember { dev.chrisbanes.haze.HazeState() }

    Box(
        Modifier
            .fillMaxSize()
            .background(SpartialBlack),
    ) {
        NavHost(
            navController = navController,
            startDestination = if (startOnboarding) Routes.ONBOARDING else Routes.HOME,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState),
            // Every page change cross-fades with a few dp of rise, on the same
            // springs the player sheet uses. Without these, NavHost swapped
            // destinations on a single frame while the bar and the capsule
            // around it animated, which is what made the app feel half
            // smoothed. Routes that define their own transition (the player)
            // still override these.
            enterTransition = {
                fadeIn(tween(durationMillis = 180, delayMillis = 40)) +
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Up,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 460f),
                        initialOffset = { full -> full / 24 },
                    )
            },
            exitTransition = {
                fadeOut(tween(durationMillis = 140))
            },
            popEnterTransition = {
                // The page underneath grows to meet what is leaving it: the
                // outgoing sheet shrinks while this one expands, which is the
                // one move that makes a close read as depth rather than as two
                // rectangles passing each other.
                fadeIn(tween(durationMillis = 190, delayMillis = 20)) +
                    scaleIn(
                        initialScale = 0.985f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                    ) +
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Down,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                        initialOffset = { full -> full / 34 },
                    )
            },
            popExitTransition = {
                fadeOut(tween(durationMillis = 150))
            },
        ) {
            composable(Routes.ONBOARDING) {
                OnboardingWelcomeScreen(
                    onContinue = { navController.navigate(Routes.ONBOARDING_PROFILE) },
                    onOpenWebViewLogin = { navController.navigate(Routes.ONBOARDING_LOGIN) },
                )
            }

            composable(Routes.ONBOARDING_LOGIN) {
                MusicLoginScreen(
                    onBack = { navController.popBackStack() },
                    onSignedIn = {
                        navController.navigate(Routes.ONBOARDING_PROFILE) {
                            popUpTo(Routes.ONBOARDING_LOGIN) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(Routes.ONBOARDING_PROFILE) {
                OnboardingProfileScreen(
                    onBack = { navController.popBackStack() },
                    onContinue = { navController.navigate(Routes.ONBOARDING_ALL_SET) },
                )
            }

            composable(Routes.ONBOARDING_ALL_SET) {
                OnboardingAllSetScreen(
                    onDone = {
                        navController.navigate(Routes.HOME) {
                            // The wizard is finished: drop it (and its start
                            // destination) so back from Home leaves the app.
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(Routes.SETTINGS_PROFILE) {
                ProfileEditScreen(onDone = { navController.popBackStack() })
            }

            composable(Routes.HOME) {
                HomeScreen(
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                    onOpenSuggestions = { navController.navigate(Routes.SUGGESTIONS) },
                    onOpenTrending = { navController.navigate(Routes.TRENDING) },
                    onOpenNewReleases = { navController.navigate(Routes.NEW_RELEASES) },
                    onOpenCollection = { collectionId ->
                        navController.navigate(Routes.playlist(collectionId))
                    },
                    onOpenSection = { section ->
                        // A shelf can be a grid of albums and playlists rather
                        // than songs; then the only sensible "see all" is the
                        // first collection it names.
                        val firstPlayable = section.tracks.firstOrNull {
                            it.videoId != null || it.mediaUri != null
                        }
                        val firstCollection = section.tracks
                            .firstNotNullOfOrNull { it.collectionId }
                        when {
                            firstPlayable != null -> {
                                // The queue must be playable rows only, or the
                                // cards that follow it would fail on their turn.
                                playerViewModel.play(
                                    firstPlayable,
                                    section.tracks.filter {
                                        it.videoId != null || it.mediaUri != null
                                    },
                                )
                                navController.navigate(Routes.PLAYER)
                            }

                            firstCollection != null ->
                                navController.navigate(Routes.playlist(firstCollection))
                        }
                    },
                    onOpenStats = { navController.navigate(Routes.STATS) },
                )
            }

            composable(Routes.TRENDING) {
                TrendingScreen(
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                    onOpenAlbum = { name, albumId ->
                        navController.navigate(Routes.album(name, albumId))
                    },
                )
            }

            composable(Routes.NEW_RELEASES) {
                NewReleasesScreen(
                    onBack = { navController.popBackStack() },
                    onOpenRelease = { releaseId ->
                        navController.navigate(Routes.playlist(releaseId))
                    },
                )
            }

            composable(Routes.SUGGESTIONS) {
                SuggestionsScreen(
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                )
            }

            composable(Routes.SESSIONS) { SessionsScreen() }

            composable(Routes.CIRCLE) {
                CircleScreen(
                    onNeedProfile = {
                        navController.navigate(Routes.CIRCLE_PROFILE) { launchSingleTop = true }
                    },
                )
            }

            composable(Routes.CIRCLE_PROFILE) {
                CircleProfileSetupScreen(
                    onDone = { navController.popBackStack() },
                    onBack = {
                        // Leaving the editor cancels a pending "add to story"
                        // rather than posting it later out of nowhere.
                        AddToStoryBus.clear()
                        navController.popBackStack()
                    },
                )
            }

            composable(Routes.STATS) {
                StatsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onOpenPlaylist = { playlistId ->
                        navController.navigate(Routes.playlist(playlistId))
                    },
                    onOpenSongs = { navController.navigate(Routes.SONGS) },
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                )
            }

            composable(Routes.SONGS) {
                SongsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                )
            }

            composable(Routes.SEARCH) {
                SearchScreen(
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                    onOpenAlbum = { name, albumId ->
                        navController.navigate(Routes.album(name, albumId))
                    },
                    onOpenTrending = { navController.navigate(Routes.TRENDING) },
                )
            }

            composable(Routes.REEL) {
                ReelScreen(
                    onOpenSearch = { navController.navigate(Routes.SEARCH) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                )
            }

            composable(
                Routes.PLAYER,
                // The player is a sheet, not another page: it grows out of the
                // bottom edge when the mini player is tapped or dragged up, and
                // collapses back into it when it is popped - including when the
                // player finishes its own swipe-down gesture and calls onBack.
                //
                // A short travel (a fifth of the height) reads as the capsule
                // expanding, where the old full-height linear slide read as a
                // page being pushed. The curve is a spring, so the motion keeps
                // its energy at the end instead of stopping dead. There is no
                // scale on the ride: scaling the sheet re-renders its blur
                // layers every frame, which is what made the open hitch.
                enterTransition = {
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Up,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                        initialOffset = { full -> full / 5 },
                    ) + fadeIn(tween(140))
                },
                popExitTransition = {
                    // The swipe-down gesture leaves the sheet somewhere between
                    // here and the bottom edge, and reports how far in
                    // PlayerDismiss. The exit then covers only the distance
                    // that is left, so closing continues the drag at the speed
                    // of the finger instead of snapping the sheet back up to
                    // slide a token quarter-screen and fade out under it.
                    val dragged = PlayerDismiss.fraction.coerceIn(0f, 1f)
                    if (dragged > 0.02f) {
                        // The gesture ends with the sheet already moving at the
                        // finger's speed, and a navigation transition cannot
                        // inherit that speed, so it starts from rest: a slack
                        // spring would visibly hesitate at the hand-over. This
                        // one is stiff enough to look like the drag carried on,
                        // and critically damped so nothing bounces back up from
                        // the bottom edge.
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.Down,
                            animationSpec = spring(dampingRatio = 0.9f, stiffness = 500f),
                            targetOffset = { full -> (full * (1f - dragged)).toInt() },
                        ) +
                            // The sheet keeps its body until it is nearly gone,
                            // then fades in the last instants: a card leaving,
                            // not a light switching off.
                            fadeOut(tween(durationMillis = 150, delayMillis = 110))
                    } else {
                        // Closed from the chevron or the back gesture: there is
                        // no travel behind it, so the sheet slides toward the
                        // bottom edge - the same direction the capsule sits in -
                        // and fades a little after it moves, so the mini player
                        // underneath is revealed rather than covered by a
                        // sliding panel. No shrink on the way out: scaling the
                        // sheet re-renders its blur layers per frame.
                        slideOutOfContainer(
                            AnimatedContentTransitionScope.SlideDirection.Down,
                            animationSpec = spring(dampingRatio = 0.92f, stiffness = 420f),
                            targetOffset = { full -> full / 3 },
                        ) + fadeOut(tween(durationMillis = 190, delayMillis = 50))
                    }
                },
            ) {
                NowPlayingScreen(
                    onBack = { navController.popBackStack() },
                    onOpenArtist = { name ->
                        navController.navigate(Routes.collection(Routes.COLLECTION_ARTIST, name))
                    },
                    onOpenAlbum = { name, albumId ->
                        navController.navigate(Routes.album(name, albumId))
                    },
                    onOpenEqualizer = { navController.navigate(Routes.SETTINGS_EQUALIZER) },
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenEqualizer = { navController.navigate(Routes.SETTINGS_EQUALIZER) },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                    onOpenPlayback = { navController.navigate(Routes.SETTINGS_PLAYBACK) },
                    onOpenAppearance = { navController.navigate(Routes.SETTINGS_APPEARANCE) },
                    onOpenContent = { navController.navigate(Routes.SETTINGS_CONTENT) },
                    onOpenLyrics = { navController.navigate(Routes.SETTINGS_LYRICS) },
                    onOpenData = { navController.navigate(Routes.SETTINGS_DATA) },
                    onOpenAbout = { navController.navigate(Routes.SETTINGS_ABOUT) },
                    onOpenProfile = { navController.navigate(Routes.SETTINGS_PROFILE) },
                    onOpenCircleProfile = { navController.navigate(Routes.CIRCLE_PROFILE) },
                    onOpenIntegrations = { navController.navigate(Routes.SETTINGS_INTEGRATIONS) },
                )
            }

            composable(Routes.SETTINGS_PLAYBACK) {
                PlaybackSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS_EQUALIZER) {
                EqualizerScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_APPEARANCE) {
                AppearanceSettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_CONTENT) {
                ContentSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                )
            }

            composable(Routes.SETTINGS_LYRICS) {
                LyricsSettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_DATA) {
                DataSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                )
            }

            composable(Routes.SETTINGS_ABOUT) {
                AboutSettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_INTEGRATIONS) {
                IntegrationsSettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.DIAGNOSTICS) {
                DiagnosticsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.LOGIN) {
                MusicLoginScreen(
                    onBack = { navController.popBackStack() },
                    onSignedIn = { navController.popBackStack() },
                )
            }

            composable(Routes.PLAYLIST_PATTERN) { entry ->
                val playlistId = entry.arguments?.getString(Routes.PLAYLIST_ARG)
                if (playlistId.isNullOrBlank()) {
                    // Nothing to open: say so instead of showing the wrong page.
                    EmptyState(
                        title = stringResource(R.string.playlist_missing_title),
                        description = stringResource(R.string.playlist_missing_body),
                        actionLabel = stringResource(R.string.cd_back),
                        onAction = { navController.popBackStack() },
                    )
                } else {
                    PlaylistDetailScreen(
                        playlistId = playlistId,
                        onBack = { navController.popBackStack() },
                        onOpenArtist = { artist ->
                            navController.navigate(
                                Routes.collection(Routes.COLLECTION_ARTIST, artist),
                            )
                        },
                        onOpenAlbum = { album, albumId ->
                            navController.navigate(Routes.album(album, albumId))
                        },
                    )
                }
            }

            composable(Routes.COLLECTION_PATTERN) { entry ->
                val name = entry.arguments?.getString(Routes.COLLECTION_ARG_NAME)
                if (name.isNullOrBlank()) {
                    navController.popBackStack()
                } else {
                    CollectionScreen(
                        onBack = { navController.popBackStack() },
                        onOpenArtist = { artist ->
                            navController.navigate(
                                Routes.collection(Routes.COLLECTION_ARTIST, artist),
                            )
                        },
                        onOpenAlbum = { album, albumId ->
                            navController.navigate(Routes.album(album, albumId))
                        },
                    )
                }
            }
        }

        // The bar and the mini player arrive and leave with a fade and a short
        // rise. Opening the player covers them within a couple of frames, so
        // their exit is quick; closing by swipe leaves the sheet travelling
        // away for a moment, so the bar waits for that moment before it rises
        // into the space, instead of popping in on top of the sheet.
        val barHandover = PlayerDismiss.handover
        LaunchedEffect(showMiniPlayer) {
            if (showMiniPlayer) PlayerDismiss.handover = false
        }
        AnimatedVisibility(
            visible = showMiniPlayer,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding(),
            // It rises into the space the sheet is vacating, on the close's own
            // spring, so the two motions read as one handover rather than as a
            // bar appearing after a page disappears.
            enter = fadeIn(
                tween(durationMillis = 200, delayMillis = if (barHandover) 150 else 0),
            ) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 400f),
            ) { height -> height / 5 },
            exit = fadeOut(tween(durationMillis = 90)),
        ) {
            Box(Modifier.fillMaxWidth()) {
                if (showBar) {
                    FloatingTabBar(
                        currentRoute = route,
                        items = SpartialNavItems,
                        onSelect = { target ->
                            if (target != route) {
                                navController.navigate(target) {
                                    popUpTo(Routes.HOME) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            } else {
                                // Already here: ask the screen to scroll back
                                // to the top rather than reloading it.
                                ScrollTopBus.request(target)
                            }
                        },
                        // The music's hue, or null while nothing is loaded. It
                        // colours the selected glyph and label only; the bar's
                        // surfaces stay their own flat dark tones.
                        accent = nowPlaying?.let { navPalette.accent },
                        // The mini capsule lives inside the bar in both
                        // states: stacked below the pill when expanded, in
                        // the row between the circles when collapsed.
                        miniPlayer = {
                            playerState.current?.let { track ->
                                MiniPlayer(
                                    track = track,
                                    isPlaying = playerState.isPlaying,
                                    isBuffering = playerState.isBuffering,
                                    onClick = { navController.navigate(Routes.PLAYER) },
                                    onToggle = playerViewModel::togglePlayPause,
                                    onPrevious = playerViewModel::previous,
                                    onNext = playerViewModel::next,
                                    progress = playerState.progress,
                                    hazeState = hazeState,
                                )
                            }
                        },
                    )
                } else {
                    // Full-screen destinations keep the mini player alone.
                    playerState.current?.let { track ->
                        MiniPlayer(
                            track = track,
                            isPlaying = playerState.isPlaying,
                            isBuffering = playerState.isBuffering,
                            onClick = { navController.navigate(Routes.PLAYER) },
                            onToggle = playerViewModel::togglePlayPause,
                            onPrevious = playerViewModel::previous,
                            onNext = playerViewModel::next,
                            progress = playerState.progress,
                            hazeState = hazeState,
                            onPlayNext = { playerViewModel.playNext(track) },
                            onAddToQueue = { playerViewModel.addToQueue(track) },
                            onAddToPlaylist = { AddToPlaylistBus.request(track) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }

        if (message != null) {
            MessageBanner(
                message = message,
                onDismiss = playerViewModel::clearMessage,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
            )
        }

        circleMessageRes?.let { res ->
            MessageBanner(
                message = stringResource(res),
                onDismiss = { circleMessageRes = null },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
            )
        }

        if (notice != null) {
            MessageBanner(
                message = when (notice) {
                    is PlaylistNotice.Added ->
                        stringResource(R.string.playlist_added_to, notice.playlistName)

                    is PlaylistNotice.AlreadyExists ->
                        stringResource(R.string.playlist_already_in, notice.playlistName)

                    PlaylistNotice.NotFound ->
                        stringResource(R.string.playlist_add_not_found)

                    PlaylistNotice.Failed -> stringResource(R.string.playlist_add_failed)
                },
                onDismiss = pickerViewModel::clearNotice,
                actionLabel = if (notice.canUndo) stringResource(R.string.action_undo) else null,
                onAction = (notice as? PlaylistNotice.Added)
                    ?.takeIf { it.canUndo }
                    ?.let { added -> { pickerViewModel.undoAdd(added) } },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
            )
        }

        addRequest?.let { requested ->
            PlaylistPickerDialog(
                track = requested,
                onDismiss = { AddToPlaylistBus.clear() },
                viewModel = pickerViewModel,
            )
        }
    }
}
