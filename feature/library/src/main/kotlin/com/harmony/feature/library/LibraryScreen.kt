package com.harmony.feature.library

import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import com.harmony.core.ui.component.crateLetter
import com.harmony.core.ui.component.CrateDivider
import com.harmony.core.ui.component.AgendaIndexBar
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.harmony.core.model.Song
import com.harmony.core.ui.component.ArcSongList
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.component.EditorialCard
import com.harmony.core.ui.component.EditorialCircleButton
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.component.EditorialTab
import com.harmony.core.ui.component.EmptyState
import com.harmony.core.ui.component.GlassCircleButton
import com.harmony.core.ui.component.GlassSearchBar
import com.harmony.core.ui.component.GlassSegmentedTabs
import com.harmony.core.ui.component.GlassSongCard
import com.harmony.core.ui.component.VinylAlbumCover
import com.harmony.core.ui.component.libraryPalette
import com.harmony.core.ui.theme.CyberGlassColors
import com.harmony.core.ui.theme.isCyberGlass
import com.harmony.core.ui.component.LocalFloatingChromeHeight
import com.harmony.core.ui.component.isExpandedWindow
import com.harmony.core.ui.component.isWideWindow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Library home: permission gate, search, then Songs / Albums / Artists tabs.
 *
 * VISUAL: the amber "editorial" treatment — a flat saturated field, near-
 * black ink, every list entry an outlined rounded card with a circled play
 * affordance on the right. Shared construction lives in core:ui
 * (EditorialLook.kt); the Playlists screen uses the same kit in green.
 *
 * BEHAVIOR: all pre-existing logic is untouched — the permission strategy
 * (gate lives here so settings/EQ stay reachable without the permission; on
 * grant the MediaStore observer triggers the scan, no manual refresh path),
 * the FTS search that replaces tab content in place, the paged songs list,
 * and the windowed-queue tap behavior in the ViewModel.
 *
 * One deliberate trade in the redesign: song entries are cards now, and the
 * old swipe-right-to-queue gesture from SongRow doesn't carry over (a swipe
 * sliding an outlined card sideways breaks the printed-poster illusion the
 * outline creates). "Play next" is still one gesture away — it moved into
 * each card's ⋮ menu alongside "Add to playlist".
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onAlbumClick: (Long) -> Unit,
    onArtistClick: (String) -> Unit,
    /**
     * Incremented by the shell when another screen (currently Discover) asks
     * Library to open its search. A counter rather than a boolean because the
     * request has to be distinguishable from the last one; a route argument
     * was avoided because Library is the start destination and changing its
     * route pattern would touch save/restore behaviour for no gain.
     */
    openSearchSignal: Int = 0,
    requestedSearchQuery: String? = null,
    /**
     * Incremented by the shell on an ORDINARY entry into Library — tapping
     * the Library tab, or Discover's "browse library" — as opposed to a
     * search request or popping back from Now Playing. Closes search if it
     * was left open, so it doesn't stay stuck open forever the way it used
     * to when searchActive was itself saveable; see the note on
     * [handledResetSignal].
     */
    resetSearchSignal: Int = 0,
    /** The Playlists segment, provided by the shell (playlists live in their own module). */
    playlists: (@Composable () -> Unit)? = null,
    /** The shell's utilities for the top bar: Activity, Sound, Settings. */
    topActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    // Cyber-Glass: obsidian and cyan in dark theme, pearl and deep cyan in light.
    val palette = libraryPalette()
    val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val needsNotificationPermission = Build.VERSION.SDK_INT >= 33

    fun hasPermission(perm: String) =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    var audioGranted by remember { mutableStateOf(hasPermission(audioPermission)) }
    var notificationsGranted by remember {
        mutableStateOf(
            !needsNotificationPermission || hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        audioGranted = results[audioPermission] ?: audioGranted
        if (needsNotificationPermission) {
            notificationsGranted =
                results[Manifest.permission.POST_NOTIFICATIONS] ?: notificationsGranted
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, audioPermission, needsNotificationPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                audioGranted = hasPermission(audioPermission)
                if (
                    !notificationsGranted &&
                    (!needsNotificationPermission || hasPermission(Manifest.permission.POST_NOTIFICATIONS))
                ) {
                    notificationsGranted = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!audioGranted) {
        PermissionPane(
            palette = palette,
            title = "Your music stays on your device",
            body = "Harmony needs access to your audio files to build your library, and " +
                "permission to show a notification so you can see and control what's " +
                "playing — including in the background. Nothing is ever uploaded — " +
                "all scanning and analysis happens locally.",
            buttonText = "Allow access",
            onButtonClick = {
                val perms = if (needsNotificationPermission) {
                    arrayOf(audioPermission, Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    arrayOf(audioPermission)
                }
                launcher.launch(perms)
            },
        )
        return
    }

    if (!notificationsGranted) {
        PermissionPane(
            palette = palette,
            title = "See what's playing",
            body = "Without notification access, playback keeps working in the background, " +
                "but you won't see a notification or lock-screen controls for it.",
            buttonText = "Allow notifications",
            onButtonClick = { launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
            secondaryText = "Not now",
            onSecondaryClick = { notificationsGranted = true },
        )
        return
    }

    // rememberSaveable, not remember: opening an album or artist tears this
    // screen's composition down, so plain remember would drop you back on
    // Songs (and out of search) every time you came back. Saveable state is
    // held by the nav back stack entry and restored on pop.
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // rememberSaveable so that going Library -> Now Playing -> back keeps
    // whatever search state you left behind — that round trip doesn't pop
    // this screen off the back stack, so its saved state naturally
    // survives.
    //
    // The trade this reintroduces: on its own, rememberSaveable can't tell
    // "returning from Now Playing" apart from "switching tabs away and
    // back" — both restore Library's saved state through the exact same
    // mechanism, so a search left open would come back in EITHER case,
    // which is what caused the original "keyboard reappears every time you
    // enter Library" bug. [resetSearchSignal] below is what breaks that
    // tie: it only fires on an ordinary tab entry, never on a Now Playing
    // return, so search only survives the case you actually want it to.
    var searchActive by rememberSaveable { mutableStateOf(false) }
    // Deliberately NOT saveable, and that is the whole mechanism: it is true
    // only when search was opened by an action in THIS composition. Going to
    // Now Playing and back restores searchActive from the back stack but
    // resets this, so the bar comes back open with the keyboard still down,
    // exactly as it was left.
    var raiseKeyboard by remember { mutableStateOf(false) }
    // Saveable, so navigating away and back doesn't replay an old request:
    // the signal only counts if it is newer than the one already handled.
    var handledSearchSignal by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(openSearchSignal) {
        if (openSearchSignal > handledSearchSignal) {
            handledSearchSignal = openSearchSignal
            requestedSearchQuery?.let(viewModel::onSearchQueryChange)
            searchActive = true
            raiseKeyboard = true
        }
    }
    // Same replay-guard pattern as handledSearchSignal above, for the
    // reset signal.
    var handledResetSignal by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(resetSearchSignal) {
        if (resetSearchSignal > handledResetSignal) {
            handledResetSignal = resetSearchSignal
            searchActive = false
            viewModel.onSearchQueryChange("")
        }
    }
    // Songs can be browsed as a plain list or as the arc wheel. Both exist
    // because they're good at different things: the wheel is for drifting
    // through the library, the list is the only one of the two you can
    // actually find a specific song in among 1200+.
    var arcMode by rememberSaveable { mutableStateOf(false) }
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    // Collected once at screen level so switching tabs keeps Paging warm.
    val pagedSongItems = viewModel.songsPagedWithHeaders.collectAsLazyPagingItems()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val dolbyCount by viewModel.dolbyVersionCount.collectAsStateWithLifecycle()
    var showDolbyLibrary by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .then(
                if (palette.isCyberGlass) Modifier.background(CyberGlassColors.Page)
                else Modifier.background(palette.field),
            ),
    ) {
        com.harmony.core.ui.room.RoomTopBar(
            androidx.compose.ui.res.stringResource(R.string.library_title),
            actions = topActions,
        )
        // ---- Header: the search field, with the wheel toggle trailing it
        // on the Songs tab ----
        LibraryHeaderSection(
            palette = palette,
            searchActive = searchActive,
            raiseKeyboard = raiseKeyboard,
            searchQuery = searchQuery,
            onSearchQueryChange = viewModel::onSearchQueryChange,
            onActivateSearch = { searchActive = true; raiseKeyboard = true },
            onClear = {
                if (searchQuery.isEmpty()) {
                    searchActive = false
                } else {
                    viewModel.onSearchQueryChange("")
                }
            },
            showViewToggle = !searchActive && selectedTab == 0 && !showDolbyLibrary,
            arcMode = arcMode,
            onToggleArcMode = { arcMode = !arcMode },
        )

        // ---- Search results OR the normal tabbed browser ----
        AnimatedContent(
            targetState = searchActive && searchQuery.isNotBlank(),
            transitionSpec = { fadeIn().togetherWith(fadeOut()) },
            label = "library-search-toggle",
        ) { showingSearch ->
            if (showingSearch) {
                SearchResultsContent(viewModel, palette, onAlbumClick, onArtistClick)
            } else {
                Column(Modifier.fillMaxSize()) {
                    com.harmony.core.ui.room.RoomSegmented(
                        options = listOfNotNull(
                            androidx.compose.ui.res.stringResource(R.string.library_songs),
                            androidx.compose.ui.res.stringResource(R.string.library_albums),
                            androidx.compose.ui.res.stringResource(R.string.library_artists),
                            if (playlists != null) androidx.compose.ui.res.stringResource(R.string.library_playlists) else null,
                        ),
                        selected = selectedTab,
                        onSelect = {
                            selectedTab = it
                            showDolbyLibrary = false
                        },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val atmosLabel = androidx.compose.ui.res.stringResource(R.string.library_dolby_atmos)
                        val chipText = if (dolbyCount > 0) "$atmosLabel ($dolbyCount)" else atmosLabel
                        com.harmony.core.ui.room.RoomChip(
                            text = chipText,
                            selected = showDolbyLibrary,
                            onClick = { showDolbyLibrary = !showDolbyLibrary },
                            icon = Icons.Rounded.SurroundSound,
                        )
                    }
                    // Tab content slides in the direction of travel, so
                    // switching tabs reads as horizontal movement between
                    // panes rather than a repaint.
                    AnimatedContent(
                        targetState = if (showDolbyLibrary) -1 else selectedTab,
                        transitionSpec = {
                            val forward = targetState > initialState
                            val enter = androidx.compose.animation.slideInHorizontally(
                                androidx.compose.animation.core.tween(280)
                            ) { full -> if (forward) full / 3 else -full / 3 } +
                                fadeIn(androidx.compose.animation.core.tween(280))
                            val exit = androidx.compose.animation.slideOutHorizontally(
                                androidx.compose.animation.core.tween(200)
                            ) { full -> if (forward) -full / 3 else full / 3 } +
                                fadeOut(androidx.compose.animation.core.tween(200))
                            enter.togetherWith(exit)
                        },
                        label = "library-tabs",
                    ) { tab ->
                        when (tab) {
                            -1 -> DolbyAtmosTab(viewModel, palette)
                            0 -> SongsTab(viewModel, pagedSongItems, palette, arcMode)
                            1 -> AlbumsTab(albums, palette, onAlbumClick)
                            2 -> ArtistsTab(artists, palette, onArtistClick)
                            3 -> playlists?.invoke()
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------

/**
 * The library's header: the search pill with, on the Songs tab, the circular
 * list/wheel toggle trailing it. The Songs / Albums / Artists pills sit just
 * below it in the screen. Both restyle themselves in Cyber-Glass (see
 * GlassSearchBar and GlassCircleButton) from [palette].
 */
@Composable
private fun LibraryHeaderSection(
    palette: EditorialPalette,
    searchActive: Boolean,
    raiseKeyboard: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onActivateSearch: () -> Unit,
    onClear: () -> Unit,
    showViewToggle: Boolean,
    arcMode: Boolean,
    onToggleArcMode: () -> Unit,
) {
    GlassSearchBar(
        active = searchActive,
        autoFocus = raiseKeyboard,
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        onFieldClick = onActivateSearch,
        onClear = onClear,
        palette = palette,
        // The pill sat 10dp under the status bar with the tab row right
        // beneath it and the list starting immediately after — three
        // bands stacked with no air between them, which is what made the
        // top read as cut off rather than as a header.
        modifier = Modifier.padding(top = 10.dp),
        trailing = if (showViewToggle) {
            {
                GlassCircleButton(
                    onClick = onToggleArcMode,
                    contentDescription = if (arcMode) "Switch to list view" else "Switch to wheel view",
                    palette = palette,
                    filled = arcMode,
                ) {
                    Icon(
                        if (arcMode) Icons.Rounded.ViewList else Icons.Rounded.Album,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        } else null,
    )
}

@Composable
private fun PermissionPane(
    palette: EditorialPalette,
    title: String,
    body: String,
    buttonText: String,
    onButtonClick: () -> Unit,
    secondaryText: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.field)
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            title,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        Button(
            onClick = onButtonClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
            ),
        ) { Text(buttonText) }
        if (secondaryText != null && onSecondaryClick != null) {
            TextButton(onClick = onSecondaryClick) {
                Text(secondaryText, color = palette.ink)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Tabs
// ---------------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DolbyAtmosTab(
    viewModel: LibraryViewModel,
    palette: EditorialPalette,
) {
    val dolbySongs by viewModel.dolbySongs.collectAsStateWithLifecycle()
    var addToPlaylistSongId by remember { mutableStateOf<Long?>(null) }
    if (dolbySongs.isEmpty()) {
        EmptyState(
            title = androidx.compose.ui.res.stringResource(R.string.library_dolby_empty_title),
            subtitle = androidx.compose.ui.res.stringResource(R.string.library_dolby_empty_body),
        )
        return
    }
    val deleteLabel = androidx.compose.ui.res.stringResource(R.string.library_delete_from_phone)
    val songsList = remember(dolbySongs) { dolbySongs.map { it.song } }
    val badgesByKey = remember(dolbySongs) {
        dolbySongs.associate { entry ->
            com.harmony.domain.library.dolby.DolbyKeys.song(entry.song.uri) to buildString {
                append(if (entry.version.codec.isAtmos) "ATMOS" else "DOLBY")
                entry.version.channels?.takeIf { it > 0 }?.let { append(" · ${it}CH") }
            }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        com.harmony.core.ui.component.LocalSongBadge provides { song ->
            badgesByKey[com.harmony.domain.library.dolby.DolbyKeys.song(song.uri)]
        },
    ) {
        if (isExpandedWindow()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = LocalFloatingChromeHeight.current),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    count = dolbySongs.size,
                    key = { index -> dolbySongs[index].song.id },
                ) { index ->
                    val item = dolbySongs[index]
                    GlassSongCard(
                        song = item.song,
                        palette = palette,
                        onClick = { viewModel.onSongClick(songsList, index) },
                        onPlayNext = { viewModel.addToQueue(item.song) },
                        onAddToPlaylist = { addToPlaylistSongId = item.song.id },
                        onRemove = { viewModel.deleteSong(item.song) },
                        removeLabel = deleteLabel,
                        onSwipeToQueue = { viewModel.addToQueue(item.song) },
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = LocalFloatingChromeHeight.current),
            ) {
                itemsIndexed(
                    items = dolbySongs,
                    key = { _, item -> item.song.id },
                ) { index, item ->
                    GlassSongCard(
                        song = item.song,
                        palette = palette,
                        onClick = { viewModel.onSongClick(songsList, index) },
                        onPlayNext = { viewModel.addToQueue(item.song) },
                        onAddToPlaylist = { addToPlaylistSongId = item.song.id },
                        onRemove = { viewModel.deleteSong(item.song) },
                        removeLabel = deleteLabel,
                        onSwipeToQueue = { viewModel.addToQueue(item.song) },
                    )
                }
            }
        }
    }
    addToPlaylistSongId?.let { id ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { addToPlaylistSongId = null }) {
            AddToPlaylistSheet(songId = id, onDismiss = { addToPlaylistSongId = null })
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SongsTab(
    viewModel: LibraryViewModel,
    songs: LazyPagingItems<SongListItem>,
    palette: EditorialPalette,
    arcMode: Boolean,
) {
    val dolbyPlayable by viewModel.dolbyPlayable.collectAsStateWithLifecycle()
    androidx.compose.runtime.CompositionLocalProvider(
        com.harmony.core.ui.component.LocalSongBadge provides { song ->
            dolbyPlayable[com.harmony.domain.library.dolby.DolbyKeys.song(song.uri)]
                ?.let { if (it.codec.isAtmos) "ATMOS" else "DOLBY" }
        },
    ) { SongsTabContent(viewModel, songs, palette, arcMode) }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SongsTabContent(
    viewModel: LibraryViewModel,
    songs: LazyPagingItems<SongListItem>,
    palette: EditorialPalette,
    arcMode: Boolean,
) {
    var addToPlaylistSongId by remember { mutableStateOf<Long?>(null) }
    val deleteLabel = androidx.compose.ui.res.stringResource(R.string.library_delete_from_phone)
    if (arcMode) {
        val rawSongs = viewModel.songsPaged.collectAsLazyPagingItems()
        if (rawSongs.itemCount == 0) {
            EmptyState(
                title = "No music yet",
                subtitle = "Songs appear here automatically as your device is scanned.",
            )
            return
        }
        ArcSongList(
            itemCount = rawSongs.itemCount,
            // get(), not peek(): get() tells Paging the index is being
            // displayed, which is what triggers the next page to load. peek()
            // only reads what's already there, so everything past page one
            // stayed null forever and rendered as a blank gap.
            songAt = { index -> rawSongs[index] },
            palette = palette,
            onPlay = { index ->
                rawSongs.peek(index)?.let { song ->
                    val window = buildSongPagedWindow(rawSongs, index, song)
                    if (window != null) viewModel.onPagedSongClick(song, window)
                    else viewModel.onPagedSongClick(song)
                }
            },
            onDelete = viewModel::deleteSong,
        )
        return
    }
    if (songs.itemCount == 0) {
        EmptyState(
            title = "No music yet",
            subtitle = "Songs appear here automatically as your device is scanned.",
        )
        return
    }
    // The list is sorted by title, so each letter section also connects to the
    // top agenda strip (#, A–Z) with live highlight and instant Paging jumps.
    val songLetterIndex by viewModel.songLetterIndex.collectAsStateWithLifecycle()
    var pendingScrollLetter by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val expanded = isExpandedWindow()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    fun findLoadedSongHeaderIndex(letter: String): Int {
        for (i in 0 until songs.itemCount) {
            val header = songs.peek(i) as? SongListItem.Header
            if (header != null && header.letter == letter) return i
        }
        return -1
    }

    suspend fun scrollSongListTo(index: Int) {
        if (expanded) gridState.scrollToItem(index) else listState.scrollToItem(index)
    }

    LaunchedEffect(pendingScrollLetter, songs.itemSnapshotList.items.size, expanded) {
        val targetLetter = pendingScrollLetter ?: return@LaunchedEffect
        val loadedIdx = findLoadedSongHeaderIndex(targetLetter)
        if (loadedIdx >= 0) {
            scrollSongListTo(loadedIdx)
            pendingScrollLetter = null
        } else {
            delay(800)
            if (pendingScrollLetter == targetLetter) {
                pendingScrollLetter = null
            }
        }
    }

    val activeLetter by remember(songs, songLetterIndex, expanded) {
        derivedStateOf {
            pendingScrollLetter ?: run {
                val firstVisible = if (expanded) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
                when (val first = songs.peek(firstVisible)) {
                    is SongListItem.Header -> first.letter
                    is SongListItem.Entry -> crateLetter(first.song.title)
                    null -> songLetterIndex.letters.firstOrNull() ?: "#"
                }
            }
        }
    }

    val onSelectAgendaLetter: (String) -> Unit = { letter ->
        val loadedIdx = findLoadedSongHeaderIndex(letter)
        if (loadedIdx >= 0) {
            pendingScrollLetter = null
            scope.launch { scrollSongListTo(loadedIdx) }
        } else {
            val rawSongIdx = songLetterIndex.firstItemIndexByLetter[letter]
            if (rawSongIdx != null) {
                val headersBefore = songLetterIndex.headerCountBeforeLetter[letter] ?: 0
                val approxIdx = (rawSongIdx + headersBefore).coerceIn(0, (songs.itemCount - 1).coerceAtLeast(0))
                pendingScrollLetter = letter
                scope.launch { scrollSongListTo(approxIdx) }
            }
        }
    }

    val keyForIndex: (Int) -> Any = { index ->
        when (val item = songs.peek(index)) {
            is SongListItem.Header -> "header-${item.letter}-${item.firstSongId}"
            is SongListItem.Entry -> "song-${item.song.id}"
            null -> "placeholder-$index"
        }
    }
    val contentTypeForIndex: (Int) -> String = { index ->
        when (songs.peek(index)) {
            is SongListItem.Header -> "header"
            is SongListItem.Entry -> "song"
            null -> "placeholder"
        }
    }
    val renderItem: @Composable (Int, Modifier) -> Unit = { index, itemModifier ->
        when (val item = songs[index]) {
            is SongListItem.Header -> {
                CrateDivider(
                    item.letter,
                    itemModifier.padding(top = if (index == 0) 0.dp else 12.dp, bottom = 4.dp),
                )
            }
            is SongListItem.Entry -> {
                val song = item.song
                Box(itemModifier) {
                    GlassSongCard(
                        song = song,
                        palette = palette,
                        onClick = {
                            val window = buildPagedWindow(songs, index, song)
                            if (window != null) viewModel.onPagedSongClick(song, window)
                            else viewModel.onPagedSongClick(song)
                        },
                        onPlayNext = { viewModel.addToQueue(song) },
                        onAddToPlaylist = { addToPlaylistSongId = song.id },
                        onRemove = { viewModel.deleteSong(song) },
                        removeLabel = deleteLabel,
                        onSwipeToQueue = { viewModel.addToQueue(song) },
                    )
                }
            }
            null -> Unit
        }
    }
    Column(Modifier.fillMaxSize()) {
        AgendaIndexBar(
            activeLetter = activeLetter,
            availableLetters = songLetterIndex.letters,
            onSelectLetter = onSelectAgendaLetter,
        )
        if (expanded) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = gridState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = LocalFloatingChromeHeight.current),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    count = songs.itemCount,
                    key = keyForIndex,
                    span = { index ->
                        if (songs.peek(index) is SongListItem.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1)
                    },
                    contentType = contentTypeForIndex,
                ) { index ->
                    renderItem(index, Modifier.animateItem())
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(top = 6.dp, bottom = LocalFloatingChromeHeight.current),
            ) {
                items(
                    count = songs.itemCount,
                    key = keyForIndex,
                    contentType = contentTypeForIndex,
                ) { index ->
                    renderItem(index, Modifier.animateItem())
                }
            }
        }
    }
    addToPlaylistSongId?.let { id ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { addToPlaylistSongId = null }) {
            AddToPlaylistSheet(songId = id, onDismiss = { addToPlaylistSongId = null })
        }
    }
}

private fun buildPagedWindow(
    items: LazyPagingItems<SongListItem>,
    startIndex: Int,
    clickedSong: Song,
    maxCount: Int = 500,
): List<Song>? {
    val count = items.itemCount
    val window = ArrayList<Song>(minOf(maxCount, (count - startIndex).coerceAtLeast(1)))
    var hitGap = false
    for (i in startIndex until count) {
        if (window.size >= maxCount) break
        when (val entry = items.peek(i)) {
            is SongListItem.Entry -> window.add(entry.song)
            is SongListItem.Header -> Unit
            null -> {
                hitGap = true
                break
            }
        }
    }
    if (window.isEmpty() || window.first().id != clickedSong.id) return null
    if (window.size <= 1 && hitGap) return null
    return window
}

private fun buildSongPagedWindow(
    songs: LazyPagingItems<Song>,
    startIndex: Int,
    clickedSong: Song,
    maxCount: Int = 500,
): List<Song>? {
    val count = songs.itemCount
    val window = ArrayList<Song>(minOf(maxCount, (count - startIndex).coerceAtLeast(1)))
    var hitGap = false
    for (i in startIndex until count) {
        if (window.size >= maxCount) break
        val entry = songs.peek(i)
        if (entry == null) {
            hitGap = true
            break
        }
        window.add(entry)
    }
    if (window.isEmpty() || window.first().id != clickedSong.id) return null
    if (window.size <= 1 && hitGap) return null
    return window
}

private sealed class AlbumGridRow(val letter: String) {
    class Header(letter: String, val key: String) : AlbumGridRow(letter)
    class Entry(letter: String, val album: com.harmony.core.model.Album) : AlbumGridRow(letter)
}

@Composable
private fun AlbumsTab(
    albums: List<com.harmony.core.model.Album>,
    palette: EditorialPalette,
    onAlbumClick: (Long) -> Unit,
) {
    if (albums.isEmpty()) {
        EmptyState("No albums yet", "Albums appear as your library is scanned.")
        return
    }
    val (rows, letterToIndex) = remember(albums) {
        val list = ArrayList<AlbumGridRow>(albums.size + 28)
        val map = LinkedHashMap<String, Int>(28)
        var prevLetter: String? = null
        albums.forEachIndexed { index, album ->
            val letter = crateLetter(album.name)
            if (letter != prevLetter) {
                map.putIfAbsent(letter, list.size)
                list.add(AlbumGridRow.Header(letter, "letter-$letter-$index"))
                prevLetter = letter
            }
            list.add(AlbumGridRow.Entry(letter, album))
        }
        list to map
    }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val activeLetter by remember(rows) {
        derivedStateOf {
            rows.getOrNull(gridState.firstVisibleItemIndex)?.letter ?: rows.firstOrNull()?.letter ?: "#"
        }
    }
    val wide = isWideWindow()
    Column(Modifier.fillMaxSize()) {
        AgendaIndexBar(
            activeLetter = activeLetter,
            availableLetters = letterToIndex.keys,
            onSelectLetter = { letter ->
                letterToIndex[letter]?.let { idx -> scope.launch { gridState.scrollToItem(idx) } }
            },
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (wide) 176.dp else 160.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = gridState,
            contentPadding = PaddingValues(
                start = if (wide) 20.dp else 14.dp,
                end = if (wide) 20.dp else 14.dp,
                top = 14.dp,
                bottom = LocalFloatingChromeHeight.current,
            ),
        ) {
            rows.forEachIndexed { index, row ->
                when (row) {
                    is AlbumGridRow.Header -> {
                        item(key = row.key, span = { GridItemSpan(maxLineSpan) }, contentType = "divider") {
                            CrateDivider(row.letter, Modifier.padding(top = if (index == 0) 0.dp else 10.dp, bottom = 2.dp), gutter = 6.dp)
                        }
                    }
                    is AlbumGridRow.Entry -> {
                        val album = row.album
                        item(key = album.id, contentType = "album") {
                            EditorialCard(
                                palette = palette,
                                onClick = { onAlbumClick(album.id) },
                                modifier = Modifier
                                    .padding(6.dp)
                                    .fillMaxWidth()
                                    .animateItem(),
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    VinylAlbumCover(
                                        artworkUri = album.artworkUri,
                                        albumName = album.name,
                                        palette = palette,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f / 0.76f),
                                    )
                                    Text(
                                        text = album.name,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 10.dp),
                                    )
                                    Text(
                                        text = album.albumArtist ?: "${album.songCount} songs",
                                        fontSize = 12.sp,
                                        color = palette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed class ArtistRow(val letter: String) {
    class Header(letter: String, val key: String) : ArtistRow(letter)
    class Entry(letter: String, val artist: com.harmony.core.model.Artist) : ArtistRow(letter)
}

@Composable
private fun ArtistsTab(
    artists: List<com.harmony.core.model.Artist>,
    palette: EditorialPalette,
    onArtistClick: (String) -> Unit,
) {
    if (artists.isEmpty()) {
        EmptyState("No artists yet", "Artists appear as your library is scanned.")
        return
    }
    val (rows, letterToIndex) = remember(artists) {
        val list = ArrayList<ArtistRow>(artists.size + 28)
        val map = LinkedHashMap<String, Int>(28)
        var prevLetter: String? = null
        artists.forEachIndexed { index, artist ->
            val letter = crateLetter(artist.name)
            if (letter != prevLetter) {
                map.putIfAbsent(letter, list.size)
                list.add(ArtistRow.Header(letter, "letter-$letter-$index"))
                prevLetter = letter
            }
            list.add(ArtistRow.Entry(letter, artist))
        }
        list to map
    }
    val wide = isWideWindow()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val activeLetter by remember(rows, wide) {
        derivedStateOf {
            val firstIdx = if (wide) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
            rows.getOrNull(firstIdx)?.letter ?: rows.firstOrNull()?.letter ?: "#"
        }
    }
    Column(Modifier.fillMaxSize()) {
        AgendaIndexBar(
            activeLetter = activeLetter,
            availableLetters = letterToIndex.keys,
            onSelectLetter = { letter ->
                letterToIndex[letter]?.let { idx ->
                    scope.launch {
                        if (wide) gridState.scrollToItem(idx) else listState.scrollToItem(idx)
                    }
                }
            },
        )
        if (wide) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 280.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = gridState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalFloatingChromeHeight.current),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rows.forEachIndexed { index, row ->
                    when (row) {
                        is ArtistRow.Header -> {
                            item(key = row.key, span = { GridItemSpan(maxLineSpan) }, contentType = "divider") {
                                CrateDivider(row.letter, Modifier.padding(top = if (index == 0) 0.dp else 10.dp, bottom = 2.dp), gutter = 4.dp)
                            }
                        }
                        is ArtistRow.Entry -> {
                            val artist = row.artist
                            item(key = artist.name, contentType = "artist") {
                                ArtistCard(
                                    artist = artist,
                                    palette = palette,
                                    modifier = Modifier.fillMaxWidth().animateItem(),
                                    onArtistClick = onArtistClick,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(top = 6.dp, bottom = LocalFloatingChromeHeight.current),
            ) {
                rows.forEachIndexed { index, row ->
                    when (row) {
                        is ArtistRow.Header -> {
                            item(key = row.key, contentType = "divider") {
                                CrateDivider(row.letter, Modifier.padding(top = if (index == 0) 0.dp else 10.dp, bottom = 2.dp))
                            }
                        }
                        is ArtistRow.Entry -> {
                            val artist = row.artist
                            item(key = artist.name, contentType = "artist") {
                                ArtistCard(
                                    artist = artist,
                                    palette = palette,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 6.dp)
                                        .animateItem(),
                                    onArtistClick = onArtistClick,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistCard(
    artist: com.harmony.core.model.Artist,
    palette: EditorialPalette,
    modifier: Modifier,
    onArtistClick: (String) -> Unit,
) {
    EditorialCard(
        palette = palette,
        onClick = { onArtistClick(artist.name) },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    artist.name,
                    style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                    color = palette.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    artistCounts(artist.albumCount, artist.songCount),
                    fontSize = 12.sp,
                    color = palette.muted,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            EditorialCircleButton(
                onClick = { onArtistClick(artist.name) },
                contentDescription = "Open ${artist.name}",
                palette = palette,
                size = 40.dp,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Search results
// ---------------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SearchResultsContent(
    viewModel: LibraryViewModel,
    palette: EditorialPalette,
    onAlbumClick: (Long) -> Unit,
    onArtistClick: (String) -> Unit,
) {
    val results by viewModel.searchResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    var addToPlaylistSongId by remember { mutableStateOf<Long?>(null) }
    val empty = results.songs.isEmpty() && results.albums.isEmpty() && results.artists.isEmpty()

    @Composable
    fun sectionHeader(title: String) {
        Text(
            title.uppercase(Locale.getDefault()),
            fontSize = 11.sp,
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.muted,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
        )
    }

    val deleteLabel = androidx.compose.ui.res.stringResource(R.string.library_delete_from_phone)
    val songsHeader = androidx.compose.ui.res.stringResource(R.string.library_songs)
    val albumsHeader = androidx.compose.ui.res.stringResource(R.string.library_albums)
    val artistsHeader = androidx.compose.ui.res.stringResource(R.string.library_artists)

    Column(Modifier.fillMaxSize()) {
        if (isSearching) {
            // A hairline, not a spinner over the list: the hits from the
            // previous keystroke stay readable and tappable while the next
            // pass runs, so the list narrows instead of blanking.
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = palette.ink,
                trackColor = palette.line,
            )
        }
        // "No matches" is a claim about a query that has actually been run.
        // On the first keystroke there is nothing to keep on screen and the
        // search is still in flight, so the bar above is the only honest
        // feedback — saying the word failed here would be wrong twice over,
        // because the hits usually land a moment later.
        if (empty) {
            if (!isSearching) {
                EmptyState("No matches", "Try a different spelling or a shorter search.")
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingChromeHeight.current)) {
                if (results.songs.isNotEmpty()) {
                    item(key = "header-songs") { sectionHeader(songsHeader) }
                    itemsIndexed(results.songs, key = { _, song -> "song-${song.id}" }) { index, song ->
                        GlassSongCard(
                            song = song,
                            palette = palette,
                            onClick = { viewModel.onSongClick(results.songs, index) },
                            onPlayNext = { viewModel.addToQueue(song) },
                            onAddToPlaylist = { addToPlaylistSongId = song.id },
                            onRemove = { viewModel.deleteSong(song) },
                            removeLabel = deleteLabel,
                            onSwipeToQueue = { viewModel.addToQueue(song) },
                        )
                    }
                }
                if (results.albums.isNotEmpty()) {
                    item(key = "header-albums") { sectionHeader(albumsHeader) }
                    items(results.albums, key = { "album-${it.id}" }) { album ->
                        EditorialCard(
                            palette = palette,
                            onClick = { onAlbumClick(album.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Artwork(album.artworkUri, album.name, Modifier.size(48.dp), cornerRadius = 10.dp)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(
                                        album.name,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        album.albumArtist ?: "${album.songCount} songs",
                                        fontSize = 12.sp,
                                        color = palette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (results.artists.isNotEmpty()) {
                    item(key = "header-artists") { sectionHeader(artistsHeader) }
                    items(results.artists, key = { "artist-${it.name}" }) { artist ->
                        EditorialCard(
                            palette = palette,
                            onClick = { onArtistClick(artist.name) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text(
                                    artist.name,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.ink,
                                )
                                Text(
                                    artistCounts(artist.albumCount, artist.songCount),
                                    fontSize = 12.sp,
                                    color = palette.muted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    addToPlaylistSongId?.let { id ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { addToPlaylistSongId = null }) {
            AddToPlaylistSheet(songId = id, onDismiss = { addToPlaylistSongId = null })
        }
    }
}

/** "1 album  •  12 songs": singular when there is one. */
internal fun artistCounts(albums: Int, songs: Int): String =
    "${if (albums == 1) "1 album" else "$albums albums"}  •  ${if (songs == 1) "1 song" else "$songs songs"}"
