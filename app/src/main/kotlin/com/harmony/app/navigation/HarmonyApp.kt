package com.harmony.app.navigation

import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.res.stringResource
import com.harmony.app.R
import com.harmony.core.ui.room.ActivityPill
import com.harmony.core.ui.room.RoomIconButton
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomMotion
import com.harmony.feature.downloads.ActivitySheet
import com.harmony.feature.downloads.AddActions
import com.harmony.feature.downloads.AddScreen
import com.harmony.feature.downloads.rememberActivityCounts
import com.harmony.feature.player.PlayerViewModel
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.harmony.feature.discover.navigation.DiscoverRoute
import com.harmony.feature.discover.ui.DiscoverScreen
import com.harmony.feature.equalizer.EqualizerScreen
import com.harmony.feature.home.HomeScreen
import com.harmony.feature.home.OnlineScreen
import com.harmony.feature.downloads.DownloadsScreen
import com.harmony.feature.downloads.album.AlbumPageArgs
import com.harmony.feature.downloads.album.AlbumPageRoute
import com.harmony.feature.downloads.album.AlbumPageScreen
import com.harmony.feature.library.LibraryActionsHost
import com.harmony.feature.library.LibraryActionsViewModel
import com.harmony.feature.discover.provider.ShflAlbumCatalog
import androidx.hilt.navigation.compose.hiltViewModel
import com.harmony.feature.downloads.SpotifyPlaylistTransferScreen
import com.harmony.feature.library.AlbumDetailScreen
import com.harmony.feature.library.LibraryScreen
import com.harmony.feature.player.MiniPlayer
import com.harmony.core.ui.component.catalogPalette
import com.harmony.feature.player.NowPlayingScreen
import com.harmony.feature.playlists.PlaylistDetailScreen
import com.harmony.feature.playlists.PlaylistsScreen
import com.harmony.feature.settings.FlacCheckScreen
import com.harmony.feature.settings.SettingsScreen
import com.harmony.feature.settings.TagEditorScreen
import com.harmony.core.ui.component.FloatingChromeClearance
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import com.harmony.core.ui.component.LocalFloatingChromeHeight
import com.harmony.core.ui.component.ReadableContentMaxWidth
import com.harmony.core.ui.component.ReadableWidth
import com.harmony.core.ui.component.TabletMiniPlayerMaxWidth
import com.harmony.core.ui.component.TabletPageMaxWidth
import com.harmony.core.ui.component.isWideWindow
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder

object Routes {
    const val LIBRARY = "library"
    const val PLAYLISTS = "playlists"
    const val EQUALIZER = "equalizer"
    const val HOME = "home"
    const val ONLINE = "online"
    /** Owned by :feature:discover so the route string lives with the screen. */
    const val DISCOVER = DiscoverRoute.ROUTE
    /** The download sources page (checks, Soulseek); a `downloads?q=…` search goes to Add. */
    const val DOWNLOADS = "downloads"
    const val DOWNLOADS_PATTERN = "downloads?q={q}"
    /** Every way music comes in: one search and four doors. */
    const val ADD = "add"
    /** Everything being fetched, in full (the Activity sheet's "See all downloads"). */
    const val ACTIVITY = "downloads_activity"
    const val ALBUM_DOWNLOAD = AlbumPageRoute.PATTERN
    const val SPOTIFY_TRANSFER = "spotify_playlist_transfer"
    const val SETTINGS = "settings"
    const val SOULSEEK_ACCOUNT = "settings/soulseek"
    const val NOW_PLAYING = "now_playing"
    /** Now Playing with the Play on sheet open (Add › From your computer). */
    const val NOW_PLAYING_PLAY_ON = "now_playing?playOn=true"
    const val NOW_PLAYING_PATTERN = "now_playing?playOn={playOn}"
    const val ALBUM = "album/{albumId}"
    const val PLAYLIST = "playlist/{playlistId}"
    const val SMART_PLAYLIST = "smart_playlist/{smartType}"
    const val FLAC_CHECK = "flac_check"
    const val TAG_EDITOR = "tag_editor"
    const val RECOGNIZE = "recognize"
}

/**
 * Pops [entry] only if it is still the top of the back stack.
 *
 * The playlist page can ask to leave from its Back button and from its
 * swipe-down gesture, and the system back gesture can race either of them.
 * A bare popBackStack() from a page that is already on its way out pops the
 * page UNDER it too — the user lands two screens back. Checking the entry
 * makes every request after the first a no-op, and popping (rather than
 * navigating somewhere) is what returns to the real previous page with its
 * tab, scroll position and state as they were left.
 */
private fun androidx.navigation.NavController.popIfCurrent(
    entry: androidx.navigation.NavBackStackEntry,
): Boolean = currentBackStackEntry?.id == entry.id && popBackStack()

/**
 * A destination laid out for the window: on a tablet the page sits in a
 * centred column of readable width (see [ReadableWidth]); on a phone it is
 * exactly the plain destination. Now Playing is the one page that doesn't
 * use this, because it lays itself out for the whole screen.
 */
private fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    wideMaxWidth: Dp = ReadableContentMaxWidth,
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route, arguments = arguments) { entry ->
    // Single call site so resizing across the wide-window threshold keeps screen state intact.
    ReadableWidth(maxWidth = if (isWideWindow()) wideMaxWidth else Dp.Unspecified) {
        content(entry)
    }
}

private data class TopLevel(val route: String, val item: NavItem)

/**
 * The shell: four destinations (Listen · Online · Library · Add), the pages they open,
 * and the dock (the mini player above the navigation bar) floating over the
 * page. Now Playing covers everything and hides the dock.
 *
 * Every destination's top bar carries the same utilities, from the shell:
 * the Activity pill (what Harmony is doing in the background), Sound and
 * Settings. On a tablet the bar becomes a rail with Sound and Settings at its
 * foot. One look on every page: the Listening Room, no section colours.
 */
@Composable
fun HarmonyApp(
    verificationReturnSignal: Int = 0,
    playlistVerificationReturnSignal: Int = 0,
    spotifyAuthorizationReturnSignal: Int = 0,
    albumVerificationReturnSignal: Int = 0,
    discoveryVerificationReturnSignal: Int = 0,
) {
    val libraryActions: LibraryActionsViewModel = hiltViewModel()
    val player: PlayerViewModel = hiltViewModel()
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val onNowPlaying = currentRoute == Routes.NOW_PLAYING_PATTERN

    val topLevel = listOf(
        TopLevel(Routes.HOME, NavItem(stringResource(R.string.nav_listen), Icons.Outlined.Headphones, Icons.Rounded.Headphones)),
        TopLevel(Routes.ONLINE, NavItem(stringResource(R.string.nav_online), Icons.Outlined.Language, Icons.Rounded.Language)),
        TopLevel(Routes.LIBRARY, NavItem(stringResource(R.string.nav_library), Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic)),
        TopLevel(Routes.ADD, NavItem(stringResource(R.string.nav_add), Icons.Outlined.AddCircleOutline, Icons.Rounded.AddCircle)),
    )
    val glassTabs = listOf(
        GlassTab(stringResource(R.string.nav_listen), GlassGlyph.Listen),
        GlassTab(stringResource(R.string.nav_online), GlassGlyph.Online),
        GlassTab(stringResource(R.string.nav_library), GlassGlyph.Library),
        GlassTab(stringResource(R.string.nav_add), GlassGlyph.Add),
    )
    // Screens not yet rebuilt still take an EditorialPalette; it resolves from the room.
    val palette = catalogPalette()

    val wide = isWideWindow()
    val showRail = wide && !onNowPlaying
    val railSpace by animateDpAsState(
        targetValue = if (showRail) DetachedRailClearance else 0.dp,
        label = "rail-space",
    )

    // Discover's "Search my library" and Identify's "In your library" hand a
    // search to Library as counters, so Library's route and saved state stay
    // as they were; see LibraryScreen.
    var librarySearchSignal by rememberSaveable { mutableIntStateOf(0) }
    var librarySearchText by rememberSaveable { mutableStateOf<String?>(null) }
    var librarySearchResetSignal by rememberSaveable { mutableIntStateOf(0) }
    // A search handed to Add from elsewhere (`downloads?q=…`), read once by Add.
    var pendingAddQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var showActivity by rememberSaveable { mutableStateOf(false) }

    fun goTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    fun open(route: String) = navController.navigate(route) { launchSingleTop = true }

    val topLevelIndex = topLevel.indexOfFirst { it.route == currentRoute }
    val onSelectTopLevel: (Int) -> Unit = { index ->
        val route = topLevel[index].route
        if (route == Routes.LIBRARY) librarySearchResetSignal++
        goTo(route)
    }

    val counts = rememberActivityCounts()
    // Where the download rows lead. The provider check still opens the sources page, where its verification lives.
    val activityCallbacks = com.harmony.feature.downloads.activity.ActivityCallbacks(
        onCheck = { open(Routes.DOWNLOADS) },
        onConnectSoulseek = { open(Routes.SOULSEEK_ACCOUNT) },
        onOpenPlaylist = { open("playlist/$it") },
        onOpenAlbum = { open(AlbumPageRoute.of(android.net.Uri.encode(it))) },
        onOpenDiscover = { open(Routes.DISCOVER) },
        onChooseFolder = { open(Routes.SETTINGS) },
    )
    val topActions: @Composable RowScope.() -> Unit = {
        ActivityPill(counts.running, counts.needsYou, counts.failed, onClick = { showActivity = true })
        if (!wide) {
            RoomIconButton(Icons.Rounded.Tune, stringResource(R.string.nav_sound), { open(Routes.EQUALIZER) })
            RoomIconButton(Icons.Rounded.Settings, stringResource(R.string.nav_settings), { open(Routes.SETTINGS) })
        }
    }

    LaunchedEffect(verificationReturnSignal) {
        if (verificationReturnSignal > 0 && currentRoute != Routes.DOWNLOADS_PATTERN) open(Routes.DOWNLOADS)
    }
    LaunchedEffect(playlistVerificationReturnSignal) {
        if (playlistVerificationReturnSignal > 0 && currentRoute != Routes.SPOTIFY_TRANSFER) open(Routes.SPOTIFY_TRANSFER)
    }
    LaunchedEffect(spotifyAuthorizationReturnSignal) {
        if (spotifyAuthorizationReturnSignal > 0 && currentRoute != Routes.SPOTIFY_TRANSFER) open(Routes.SPOTIFY_TRANSFER)
    }
    LaunchedEffect(albumVerificationReturnSignal) {
        if (albumVerificationReturnSignal > 0 && currentRoute != Routes.ALBUM_DOWNLOAD) open(Routes.DOWNLOADS)
    }
    LaunchedEffect(discoveryVerificationReturnSignal) {
        if (discoveryVerificationReturnSignal > 0 && currentRoute != Routes.DISCOVER) open(Routes.DISCOVER)
    }

    // Under the status bar: the page's ground, or Now Playing's own as it rises.
    val topStrip by androidx.compose.animation.animateColorAsState(
        targetValue = if (onNowPlaying) com.harmony.feature.player.nowPlayingGround() else Room.ground,
        animationSpec = androidx.compose.animation.core.tween(300, easing = RoomMotion.EmphasizedDecelerate),
        label = "status-strip",
    )
    Scaffold(
        containerColor = topStrip,
        // Only the top inset: the dock below reads the bottom inset itself.
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
    ) { innerPadding ->
        // Measured, not assumed: the dock's height changes with the mini
        // player, whether the bar is on this route, and the gesture inset.
        var chromeHeight by remember { mutableStateOf(FloatingChromeClearance) }
        val density = LocalDensity.current

        CompositionLocalProvider(LocalFloatingChromeHeight provides chromeHeight) {
        Box(Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding(), start = railSpace),
                // Fade-through between pages (docs/redesign/04 §6).
                enterTransition = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, easing = RoomMotion.EmphasizedDecelerate))
                },
                exitTransition = {
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200, easing = RoomMotion.EmphasizedAccelerate))
                },
                popEnterTransition = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, easing = RoomMotion.EmphasizedDecelerate))
                },
                popExitTransition = {
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200, easing = RoomMotion.EmphasizedAccelerate))
                },
            ) {
                page(Routes.HOME, wideMaxWidth = TabletPageMaxWidth) {
                    HomeScreen(
                        onOpenNowPlaying = { open(Routes.NOW_PLAYING) },
                        onOpenAlbum = { navController.navigate("album/$it") },
                        onOpenPlaylist = { navController.navigate("playlist/$it") },
                        onOpenSmart = { navController.navigate("smart_playlist/${it.name}") },
                        onOpenDiscover = { open(Routes.DISCOVER) },
                        onOpenAdd = { goTo(Routes.ADD) },
                        onOpenLibrary = { librarySearchResetSignal++; goTo(Routes.LIBRARY) },
                        // Applied before Listen starts the mix, so the first song fits the mood.
                        onApplyMood = player::onMoodFilterSelected,
                        contentPadding = PaddingValues(bottom = chromeHeight),
                        topActions = topActions,
                    )
                }
                page(Routes.ONLINE, wideMaxWidth = TabletPageMaxWidth) {
                    OnlineScreen(contentPadding = PaddingValues(bottom = chromeHeight), topActions = topActions)
                }
                page(Routes.LIBRARY, wideMaxWidth = TabletPageMaxWidth) {
                    LibraryScreen(
                        onAlbumClick = { navController.navigate("album/$it") },
                        onArtistClick = { if (it.isNotBlank()) navController.navigate("artist/${android.net.Uri.encode(it)}") },
                        openSearchSignal = librarySearchSignal,
                        requestedSearchQuery = librarySearchText,
                        resetSearchSignal = librarySearchResetSignal,
                        playlists = {
                            PlaylistsScreen(
                                onPlaylistClick = { navController.navigate("playlist/$it") },
                                onSmartPlaylistClick = { navController.navigate("smart_playlist/${it.name}") },
                                onSpotifyTransfer = { open(Routes.SPOTIFY_TRANSFER) },
                                embedded = true,
                            )
                        },
                        topActions = topActions,
                    )
                }
                page(Routes.ADD, wideMaxWidth = TabletPageMaxWidth) {
                    AddScreen(
                        actions = AddActions(
                            onIdentify = { open(Routes.RECOGNIZE) },
                            onSpotify = { open(Routes.SPOTIFY_TRANSFER) },
                            onDiscover = { open(Routes.DISCOVER) },
                            onComputer = { open(Routes.NOW_PLAYING_PLAY_ON) },
                            onOpenDownloads = { open(Routes.ACTIVITY) },
                            onOpenImport = { open(Routes.SPOTIFY_TRANSFER) },
                            onChooseSongs = { open(AlbumPageRoute.of(android.net.Uri.encode(it.id), it.choosing, it.choice)) },
                        ),
                        contentPadding = PaddingValues(bottom = chromeHeight),
                        topActions = topActions,
                        activityCallbacks = activityCallbacks,
                        initialQuery = pendingAddQuery,
                    )
                    // Read once: Back and returning to the tab keep the field as the listener left it.
                    LaunchedEffect(pendingAddQuery) { pendingAddQuery = null }
                }
                page(Routes.DISCOVER, wideMaxWidth = TabletPageMaxWidth) {
                    DiscoverScreen(
                        onOpenPlaylists = { librarySearchResetSignal++; goTo(Routes.LIBRARY) },
                        // The playlist Discover just saved opens over Discover; Back returns to the flow.
                        onOpenPlaylist = { navController.navigate("playlist/$it") },
                        downloadPanel = { batch -> com.harmony.feature.downloads.DiscoveryDownloadPanel(batch,
                            onOpenDownloads = { open(Routes.DOWNLOADS) }) },
                    )
                }
                page(
                    Routes.ALBUM,
                    arguments = listOf(navArgument("albumId") { type = NavType.LongType }),
                    wideMaxWidth = TabletPageMaxWidth,
                ) { entry ->
                    AlbumDetailScreen(
                        onBack = { navController.popIfCurrent(entry) },
                        onOpenArtist = { if (it.isNotBlank()) navController.navigate("artist/${android.net.Uri.encode(it)}") },
                        onOpenAlbum = { navController.navigate("album/$it") },
                    )
                }
                page(
                    "artist/{artistName}",
                    arguments = listOf(navArgument("artistName") { type = NavType.StringType }),
                    wideMaxWidth = TabletPageMaxWidth,
                ) { entry ->
                    com.harmony.feature.library.ArtistDetailScreen(
                        onAlbumClick = { navController.navigate("album/$it") },
                        onBack = { navController.popIfCurrent(entry) },
                    )
                }
                page(Routes.PLAYLISTS, wideMaxWidth = TabletPageMaxWidth) {
                    PlaylistsScreen(
                        onPlaylistClick = { navController.navigate("playlist/$it") },
                        onSmartPlaylistClick = { navController.navigate("smart_playlist/${it.name}") },
                        onSpotifyTransfer = { open(Routes.SPOTIFY_TRANSFER) },
                    )
                }
                page(Routes.SPOTIFY_TRANSFER) { entry ->
                    SpotifyPlaylistTransferScreen(
                        onBack = { navController.popIfCurrent(entry) },
                        onOpenDownloads = { open(Routes.DOWNLOADS) },
                        onOpenPlaylist = { playlistId -> navController.navigate("playlist/$playlistId") },
                        verificationReturnSignal = playlistVerificationReturnSignal,
                    )
                }
                page(
                    Routes.PLAYLIST,
                    arguments = listOf(navArgument("playlistId") { type = NavType.LongType }),
                ) { entry ->
                    PlaylistDetailScreen(onBack = { navController.popIfCurrent(entry) })
                }
                page(
                    Routes.SMART_PLAYLIST,
                    arguments = listOf(navArgument("smartType") { type = NavType.StringType }),
                ) { entry ->
                    PlaylistDetailScreen(onBack = { navController.popIfCurrent(entry) })
                }
                page(Routes.EQUALIZER) { entry ->
                    EqualizerScreen(onBack = { navController.popIfCurrent(entry) })
                }
                page(
                    Routes.DOWNLOADS_PATTERN,
                    arguments = listOf(navArgument("q") { type = NavType.StringType; nullable = true; defaultValue = null }),
                    wideMaxWidth = TabletPageMaxWidth,
                ) { entry ->
                    // A search handed here (old links, `downloads?q=`) goes to Add's one search (R5).
                    val handed = entry.arguments?.getString("q")
                    if (!handed.isNullOrBlank()) {
                        LaunchedEffect(handed) {
                            pendingAddQuery = handed
                            navController.popIfCurrent(entry)
                            goTo(Routes.ADD)
                        }
                        return@page
                    }
                    DownloadsScreen(
                        onOpenRecognize = { open(Routes.RECOGNIZE) },
                        onBack = { navController.popIfCurrent(entry) },
                    )
                }
                page(Routes.ACTIVITY, wideMaxWidth = TabletPageMaxWidth) { entry ->
                    com.harmony.feature.downloads.activity.DownloadsActivityScreen(
                        onBack = { navController.popIfCurrent(entry) },
                        onOpenAdd = { goTo(Routes.ADD) },
                        onOpenSources = { open(Routes.DOWNLOADS) },
                        callbacks = activityCallbacks,
                    )
                }
                page(
                    Routes.ALBUM_DOWNLOAD,
                    arguments = listOf(navArgument(AlbumPageRoute.ID) { type = NavType.StringType }) +
                        AlbumPageRoute.OPTIONAL.map { navArgument(it) { type = NavType.StringType; nullable = true; defaultValue = null } },
                    wideMaxWidth = TabletPageMaxWidth,
                ) { entry ->
                    val id = entry.arguments?.getString(AlbumPageRoute.ID).orEmpty()
                    val album = ShflAlbumCatalog.albums.firstOrNull { it.id == id }
                    val args = remember(entry) {
                        AlbumPageArgs(
                            id, album?.title.orEmpty(), album?.artist.orEmpty(), album?.artistAliases.orEmpty(),
                            choosing = AlbumPageRoute.choosing { entry.arguments?.getString(it) },
                            choice = AlbumPageRoute.choice { entry.arguments?.getString(it) },
                        )
                    }
                    AlbumPageScreen(
                        args,
                        onBack = { navController.popIfCurrent(entry) },
                        onOpenSources = { open(Routes.DOWNLOADS) },
                        onOpenSoulseek = { open(Routes.SOULSEEK_ACCOUNT) },
                        onReview = libraryActions::openReview,
                    )
                }
                page(Routes.SETTINGS) { entry ->
                    SettingsScreen(
                        onOpenFlacCheck = { open(Routes.FLAC_CHECK) },
                        onOpenTagEditor = { open(Routes.TAG_EDITOR) },
                        onOpenEqualizer = { open(Routes.EQUALIZER) },
                        onBack = { navController.popIfCurrent(entry) },
                        storageSection = {
                            com.harmony.feature.downloads.settings.AddingMusicSettings(onOpenSoulseekAccount = { open(Routes.SOULSEEK_ACCOUNT) })
                        },
                    )
                }
                page(Routes.SOULSEEK_ACCOUNT) { entry ->
                    com.harmony.feature.downloads.settings.SoulseekAccountScreen(onBack = { navController.popIfCurrent(entry) })
                }
                page(Routes.RECOGNIZE) { entry ->
                    com.harmony.feature.downloads.RecognizeScreen(
                        onBack = { navController.popIfCurrent(entry) },
                        // A recognised song opens the sources page already searching for it.
                        onOpenDownloads = { open(Routes.DOWNLOADS) },
                        onSearchLibrary = { query ->
                            librarySearchText = query
                            librarySearchSignal++
                            goTo(Routes.LIBRARY)
                        },
                    )
                }
                page(Routes.FLAC_CHECK) { FlacCheckScreen() }
                page(Routes.TAG_EDITOR) { TagEditorScreen() }
                composable(
                    Routes.NOW_PLAYING_PATTERN,
                    arguments = listOf(navArgument("playOn") { type = NavType.BoolType; defaultValue = false }),
                    // The player grows up out of the mini player and sinks back into it.
                    enterTransition = {
                        androidx.compose.animation.slideInVertically(
                            androidx.compose.animation.core.tween(RoomMotion.Large, easing = RoomMotion.EmphasizedDecelerate)
                        ) { it / 2 } +
                            androidx.compose.animation.scaleIn(
                                androidx.compose.animation.core.tween(RoomMotion.Large, easing = RoomMotion.EmphasizedDecelerate),
                                initialScale = 0.92f,
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f),
                            ) +
                            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220))
                    },
                    exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) },
                    popExitTransition = {
                        androidx.compose.animation.slideOutVertically(
                            androidx.compose.animation.core.tween(RoomMotion.Medium, easing = RoomMotion.EmphasizedAccelerate)
                        ) { it / 2 } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260, delayMillis = 40))
                    },
                ) { entry ->
                    NowPlayingScreen(
                        onBack = { navController.popIfCurrent(entry) },
                        onOpenEqualizer = { open(Routes.EQUALIZER) },
                        openPlayOn = entry.arguments?.getBoolean("playOn") == true,
                    )
                }
            }

            // The dock, over the page: the mini player above the liquid glass
            // bar, which runs to the bottom of the screen. Pages reserve its
            // measured height, so nothing ever reads through it.
            val showBar = !wide && topLevelIndex >= 0
            val tabletBottomClearance = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }.coerceAtLeast(16.dp)
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = railSpace),
            ) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .then(if (wide) Modifier.widthIn(max = TabletMiniPlayerMaxWidth) else Modifier)
                        .onSizeChanged { with(density) { chromeHeight = it.height.toDp() + 8.dp } }
                        .fillMaxWidth()
                        // The bar's notch shows the page's ground, as the reference shows its black.
                        .then(if (showBar) Modifier.background(Room.ground) else Modifier),
                ) {
                    Spacer(Modifier.height(8.dp))
                    // Always composed, so it can lift into Now Playing and drop back.
                    MiniPlayer(
                        onExpand = {
                            if (navController.currentDestination?.route != Routes.NOW_PLAYING_PATTERN) open(Routes.NOW_PLAYING)
                        },
                        palette = palette,
                        shown = !onNowPlaying,
                    )
                    if (showBar) {
                        Spacer(Modifier.height(6.dp))
                        LiquidGlassNavBar(
                            tabs = glassTabs,
                            selectedIndex = topLevelIndex,
                            onSelect = onSelectTopLevel,
                            notchColor = Room.ground,
                        )
                    } else if (wide) {
                        Spacer(Modifier.height(tabletBottomClearance))
                    } else {
                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                }
            }

            if (showRail) {
                val activeUtility = when (currentRoute) {
                    Routes.EQUALIZER -> GlassRailUtility.Sound
                    Routes.SETTINGS -> GlassRailUtility.Settings
                    else -> null
                }
                val railUtilities = listOf(
                    GlassRailUtilityAction(GlassRailUtility.Sound, stringResource(R.string.nav_sound), Icons.Rounded.Tune) { open(Routes.EQUALIZER) },
                    GlassRailUtilityAction(GlassRailUtility.Settings, stringResource(R.string.nav_settings), Icons.Rounded.Settings) { open(Routes.SETTINGS) },
                )
                LiquidGlassNavRail(
                    tabs = glassTabs,
                    selectedIndex = topLevelIndex,
                    onSelect = onSelectTopLevel,
                    utilities = railUtilities,
                    activeUtility = activeUtility,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)),
                )
            }
        }
        }
    }
    if (showActivity) {
        ActivitySheet(
            onDismiss = { showActivity = false },
            onOpenAll = { open(Routes.ACTIVITY) },
            // Each of these leaves the sheet for its page.
            callbacks = activityCallbacks.let { c ->
                c.copy(
                    onCheck = { showActivity = false; c.onCheck(it) },
                    onConnectSoulseek = { showActivity = false; c.onConnectSoulseek() },
                    onOpenPlaylist = { showActivity = false; c.onOpenPlaylist(it) },
                    onOpenAlbum = { showActivity = false; c.onOpenAlbum(it) },
                    onOpenDiscover = { showActivity = false; c.onOpenDiscover() },
                    onChooseFolder = { showActivity = false; c.onChooseFolder() },
                )
            },
        )
    }
    LibraryActionsHost(libraryActions)
}
