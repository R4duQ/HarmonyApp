package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack

enum class Section(val label: String) {
    HOME("Listen"),
    GENRES("Genres"),
    DISCOVER("Discover"),
    ONLINE("Online"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    SONGS("Tracks"),
    COMPOSERS("Composers"),
    WORKS("Works"),
    PLAYLISTS("Playlists"),
    TAGS("Tags"),
    HISTORY("History"),
    FAVORITES("Favourites"),
    /** The linked phone's library. */
    PHONE("Phone library"),
    CONNECT("Connect"),
    FOLDERS("Music folders"),
    SETTINGS("Settings"),
}

/** Where the main area is: a section, or a page opened from one. */
sealed interface Place {
    data class Top(val section: Section) : Place
    data class AlbumPage(val album: String, val artist: String, val tab: Int = 0) : Place
    data class ArtistPage(val artist: String, val tab: Int = 0) : Place
    data class GenrePage(val family: GenreFamily) : Place
    data class TagPage(val tag: String) : Place
    data class Search(val query: String) : Place
    data class PhoneAlbum(val albumId: Long) : Place
    data class PhoneArtist(val artist: String) : Place
    data class NowPlaying(val tab: Int = 0) : Place
    data object Queue : Place
    data object SoundStudio : Place
    data object Peq : Place
    data object DeviceSetup : Place
    data object Pair : Place
}

/** The sidebar item a page belongs to. */
private fun Place.section(): Section? = when (this) {
    is Place.Top -> section
    is Place.AlbumPage -> Section.ALBUMS
    is Place.ArtistPage -> Section.ARTISTS
    is Place.GenrePage -> Section.GENRES
    is Place.TagPage -> Section.TAGS
    is Place.Search -> null
    is Place.PhoneAlbum, is Place.PhoneArtist -> Section.PHONE
    is Place.NowPlaying, Place.Queue -> null
    Place.SoundStudio, Place.Peq, Place.DeviceSetup -> Section.SETTINGS
    Place.Pair -> Section.CONNECT
}

/** Going places: every page opens others through this, and Back and Forward walk the way taken. */
@Stable
class Nav(private val onChange: () -> Unit) {
    /** One stop on the way: its [id] is what its scroll and filter are kept under, so going back finds them, and going there anew starts fresh. */
    data class Visit(val id: Int, val place: Place)

    private var ids = 0
    private val back = mutableStateListOf<Visit>()
    private val forward = mutableStateListOf<Visit>()
    var visit by mutableStateOf(Visit(0, Place.Top(Section.HOME)))
        private set
    val place: Place get() = visit.place

    val canBack: Boolean get() = back.isNotEmpty()
    val canForward: Boolean get() = forward.isNotEmpty()

    fun go(p: Place) {
        if (p == place) return onChange()
        back.add(visit)
        if (back.size > 60) back.removeAt(0)
        forward.clear()
        visit = Visit(++ids, p)
        onChange()
    }

    /** Changes the tab of the page shown, without a step in the history. */
    fun replace(p: Place) {
        visit = visit.copy(place = p)
    }

    fun back() {
        val p = back.removeLastOrNull() ?: return
        forward.add(visit)
        visit = p
        onChange()
    }

    fun forward() {
        val p = forward.removeLastOrNull() ?: return
        back.add(visit)
        visit = p
        onChange()
    }

    fun section(s: Section) = go(Place.Top(s))
    fun album(title: String, artist: String, tab: Int = 0) = go(Place.AlbumPage(title, artist, tab))
    fun album(a: AlbumEntry, tab: Int = 0) = album(a.title, a.artist, tab)
    fun artist(name: String, tab: Int = 0) = go(Place.ArtistPage(name, tab))
    fun genre(f: GenreFamily) = go(Place.GenrePage(f))
    fun nowPlaying(tab: Int = 0) = go(Place.NowPlaying(tab))
}

val LocalNav = staticCompositionLocalOf<Nav> { error("No Nav") }

/** The library as the Rich pages count and group it, made again when the songs or their plays change. */
val LocalIndex = compositionLocalOf { LibraryIndex(emptyList(), emptyMap()) }

/** The index of [tracks], made here the first time and in the background after that: a big library takes a while to group. */
@Composable
internal fun rememberIndex(tracks: List<LocalTrack>, stats: Map<String, com.harmony.desktop.PlayStat>): androidx.compose.runtime.State<LibraryIndex> {
    val index = remember { mutableStateOf(LibraryIndex(tracks, stats)) }
    val made = remember { arrayOf<Any>(tracks, stats) }
    androidx.compose.runtime.LaunchedEffect(tracks, stats) {
        if (made[0] === tracks && made[1] === stats) return@LaunchedEffect
        index.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LibraryIndex(tracks, stats) }
        made[0] = tracks
        made[1] = stats
    }
    return index
}

/**
 * Plays [tracks] from [start]; with "Playing an album: Add to queue" (Queue,
 * When you play) and something already playing, adds them after it instead.
 */
fun DesktopApp.play(tracks: List<LocalTrack>, start: Int = 0) {
    if (tracks.isEmpty()) return
    val adding = user.current.pref("playMode", "Replace queue") == "Add to queue" && player.queue.value.isNotEmpty() && deck.playing.value
    if (adding) player.enqueue(tracks.drop(start), next = false) else player.playLocal(tracks, start)
}

fun DesktopApp.queue(tracks: List<LocalTrack>, fx: PlayerFx, from: Offset? = null, next: Boolean = false) {
    if (tracks.isEmpty()) return
    player.enqueue(tracks, next)
    if (next) fx.toast(if (tracks.size == 1) "Plays next · ${tracks[0].title}" else "${tracks.size} songs play next", RichIcons.Playlist)
    else fx.addedToQueue(tracks[0].art(), from, tracks[0].title, tracks.size)
}

private val BookmarkKeys = listOf(
    Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
)

/**
 * Harmony for Windows, Rich (Figma "Harmony · Rich"): the title bar with
 * back, forward, search and bookmarks; the sidebar; the page; and the player
 * along the bottom of the page column. Popovers, dialogs and the Now
 * Playing screen open over all of it.
 */
@Composable
fun HarmonyDesktopApp(app: DesktopApp, chrome: WindowChrome? = null) {
    val settings by app.settingsFlow.collectAsState()
    val tracks by app.tracks.collectAsState()
    val stats by app.plays.stats.collectAsState()
    val loader = remember(app) { ImageLoader(app.covers) }
    var popover by remember { mutableStateOf<PlayerPopover?>(null) }
    var bookmarksOpen by remember { mutableStateOf(false) }
    var fileInfo by remember { mutableStateOf<LocalTrack?>(null) }
    val user by app.user.data.collectAsState()
    val radio = user.flag("radio", false)
    val nav = remember { Nav { popover = null; bookmarksOpen = false } }
    val fx = remember { PlayerFx() }
    val index by rememberIndex(tracks, stats)
    val phone by app.player.phone.collectAsState()
    val link by app.connect.link.collectAsState()
    val phoneLibrary by app.remote.library.collectAsState()
    val place = nav.place
    val visit = nav.visit
    // shortcut: what a page remembers (a scroll, a filter) stays for the whole session, a few bytes a visit; drop it with the visit if pages come to keep more.
    val pages = rememberSaveableStateHolder()
    var under by remember { mutableStateOf(visit) }
    var lastNpTab by remember { mutableStateOf(0) }
    SideEffect {
        if (place !is Place.NowPlaying && under != visit) under = visit
        if (place is Place.NowPlaying && lastNpTab != place.tab) lastNpTab = place.tab
    }
    val np by app.deck.nowPlaying.collectAsState()
    val queue by app.player.queue.collectAsState()
    val qIndex by app.player.index.collectAsState()

    // Radio: while it's on, songs like the one playing keep the queue from running out.
    androidx.compose.runtime.LaunchedEffect(radio, qIndex, queue.size) {
        if (radio && queue.isNotEmpty() && queue.size - qIndex - 1 < 3) {
            val seed = queue.getOrNull(qIndex) ?: return@LaunchedEffect
            val today = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val avoid = if (user.flag("radioAvoidToday", false)) index.tracks.filter { index.lastPlayed(it.path) >= today }.map { it.path } else emptyList()
            val banned = user.pref("radioBanned", "").split('\u0001').filter { it.isNotBlank() }
            val more = radioPicks(index, seed, queue.map { it.path }.toSet() + avoid + banned, 10)
            if (more.isNotEmpty()) app.player.enqueue(more, next = false)
        }
    }

    // The volume to start at, when Device setup says so.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (app.user.current.pref("startupVolume", "Last used") == "Set") app.setVolumeLimited(app.user.current.int("startupLevel", 40) / 100f)
    }
    // Ctrl+B for Bookmarks, Ctrl+1…9 to open one, Esc to close what's open.
    androidx.compose.runtime.DisposableEffect(nav) {
        // Held down, a key repeats: Space and next count once, seeking goes on at a pace the player keeps up with.
        var held: Key? = null
        var heldAt = 0L
        var stepAt = 0L
        fun again(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
            val down = e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
            val now = System.currentTimeMillis()
            return (down && e.key == held && now - heldAt < 1_000).also { held = e.key.takeIf { down }; heldAt = now }
        }
        Shortcuts.handler = { e ->
            val bookmarkIdx = if (e.isCtrlPressed) BookmarkKeys.indexOf(e.key) else -1
            // Space is play and pause wherever the last click was: a clicked button keeps the focus, and would take it (Enter still presses it).
            if (e.key == Key.Spacebar && Shortcuts.typing == null && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed) {
                val repeated = again(e)
                if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && !repeated) app.deck.togglePlay()
                true
            } else if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) false
            else if (e.isCtrlPressed && e.key == Key.B) { bookmarksOpen = !bookmarksOpen; popover = null; true }
            else if (bookmarkIdx >= 0) {
                app.user.current.bookmarks.getOrNull(bookmarkIdx)?.let { openBookmark(it, nav); bookmarksOpen = false; true } ?: false
            } else if (e.key == Key.Escape) when {
                fileInfo != null -> { fileInfo = null; true }
                popover != null || bookmarksOpen -> { popover = null; bookmarksOpen = false; true }
                nav.place is Place.NowPlaying -> { nav.back(); true }
                else -> false
            } else false
        }
        Shortcuts.fallback = { e ->
            val down = e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
            val now = System.currentTimeMillis()
            val repeated = again(e)
            fun act(action: () -> Unit): Boolean { if (down && !repeated) action(); return true }
            fun step(action: () -> Unit): Boolean { if (down && (!repeated || now - stepAt >= 150)) { stepAt = now; action() }; return true }
            val typing = Shortcuts.typing != null
            when {
                e.isCtrlPressed && e.key == Key.F -> act { bookmarksOpen = false; popover = null; Shortcuts.filter?.invoke() ?: nav.go(Place.Search("")) }
                e.isAltPressed || e.isMetaPressed || typing -> false
                e.isCtrlPressed -> when (e.key) {
                    Key.DirectionRight -> act { app.deck.next() }
                    Key.DirectionLeft -> act { app.deck.previous() }
                    Key.DirectionUp -> step { app.changeVolume(+0.05f) }
                    Key.DirectionDown -> step { app.changeVolume(-0.05f) }
                    else -> false
                }
                e.key == Key.DirectionRight -> step { app.deck.seekBy(+5_000) }
                e.key == Key.DirectionLeft -> step { app.deck.seekBy(-5_000) }
                // On its way up: pressed, the "/" itself would be typed into the field it opens.
                e.key == Key.Slash && !e.isShiftPressed -> { if (!down) Shortcuts.filter?.invoke() ?: nav.go(Place.Search("")); true }
                else -> false
            }
        }
        onDispose { Shortcuts.handler = null; Shortcuts.fallback = null }
    }
    HarmonyTheme(dark = settings.darkTheme) {
        val c = LocalHarmonyColors.current
        CompositionLocalProvider(LocalWindowChrome provides chrome, LocalNav provides nav, LocalIndex provides index, LocalPlayerFx provides fx, LocalImageLoader provides loader) {
            Box(Modifier.fillMaxSize().background(c.background)) {
                Column(Modifier.fillMaxSize()) {
                    TitleBar(
                        onSearch = { nav.go(Place.Search("")) },
                        canBack = nav.canBack, canForward = nav.canForward,
                        onBack = nav::back, onForward = nav::forward,
                        bookmarksOpen = bookmarksOpen, onBookmarks = { bookmarksOpen = !bookmarksOpen; popover = null },
                        onProfile = { nav.section(Section.SETTINGS) },
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    Row(Modifier.fillMaxSize()) {
                        Sidebar(
                            current = place.section(),
                            connectBadge = when {
                                link is com.harmony.core.remote.PhoneLink.Reconnecting -> c.low
                                phone != null -> c.high
                                else -> null
                            },
                            phoneBadge = phoneLibrary?.let { if (it.linked) c.high else null },
                            phoneLabel = "Phone library",
                            dark = settings.darkTheme,
                            onSelect = { nav.section(it) },
                            onToggleTheme = { app.setDarkTheme(!settings.darkTheme) },
                        )
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                AnimatedContent(
                                    targetState = if (place is Place.NowPlaying) under else visit,
                                    contentKey = { v -> v.id },
                                    transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 60 }).togetherWith(fadeOut(tween(110))) },
                                ) { v -> pages.SaveableStateProvider(v.id) { Page(app, loader, v.place, onFileInfo = { fileInfo = it }) } }
                            }
                            RichPlayer(
                                app, loader,
                                popover = popover, onPopover = { popover = it; bookmarksOpen = false },
                                queueOpen = place == Place.Queue,
                                radio = radio, onRadio = { app.user.setPref("radio", !radio) },
                                onOpenNowPlaying = { if (place is Place.NowPlaying) nav.back() else nav.nowPlaying() },
                                onOpenQueue = { if (place == Place.Queue) nav.back() else nav.go(Place.Queue) },
                                onOpenArtist = { nav.artist(it) },
                            )
                        }
                    }
                    // Now playing comes up over the sidebar, the page and the player.
                    androidx.compose.animation.AnimatedVisibility(
                        place is Place.NowPlaying,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(320, easing = EaseOut)) { it / 8 },
                        exit = fadeOut(tween(160)) + androidx.compose.animation.slideOutVertically(tween(220)) { it / 10 },
                    ) {
                        NowPlayingScreen(app, loader, (place as? Place.NowPlaying)?.tab ?: lastNpTab, onPopover = { popover = it; bookmarksOpen = false }, popover = popover, onFileInfo = { fileInfo = it })
                    }
                    }
                }
                PlayerOverlay(
                    app, loader, popover, onClose = { popover = null },
                    onOpenSoundStudio = { nav.go(Place.SoundStudio) },
                    onOpenDeviceSetup = { nav.go(Place.DeviceSetup) },
                    onOpenConnect = { nav.section(Section.CONNECT) },
                    onOpenAlbum = { a, ar -> nav.album(a, ar) },
                    onOpenArtist = { nav.artist(it) },
                    onFileInfo = { fileInfo = app.currentTrack(np) },
                )
                if (bookmarksOpen) BookmarksMenu(app, onClose = { bookmarksOpen = false })
                fileInfo?.let { t -> FileInfoDialog(app, loader, t, onClose = { fileInfo = null }) }

                val volumeNotice by app.volumeNotice.collectAsState()
                var shownVolumeText by remember { mutableStateOf<String?>(null) }
                androidx.compose.runtime.LaunchedEffect(volumeNotice?.seq) {
                    val notice = volumeNotice ?: return@LaunchedEffect
                    shownVolumeText = notice.text
                    kotlinx.coroutines.delay(2_200L)
                    if (shownVolumeText == notice.text) shownVolumeText = null
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = shownVolumeText != null,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(220)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp),
                ) {
                    shownVolumeText?.let { text ->
                        Row(
                            Modifier
                                .richShadow(c, 16.dp, RoundedCornerShape(50), 0.14f)
                                .clip(RoundedCornerShape(50))
                                .background(c.surface.copy(alpha = 0.96f))
                                .border(1.dp, c.line, RoundedCornerShape(50))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(RichIcons.Volume, null, tint = c.accent, modifier = Modifier.size(15.dp))
                            Body(text, Modifier.padding(start = 8.dp), size = 12.sp, weight = FontWeight.SemiBold, color = c.ink)
                        }
                    }
                }
            }
        }
    }
}

/** Songs like [seed], for the radio: its artist's and its genre family's, not already queued, mixed. */
fun radioPicks(index: LibraryIndex, seed: LocalTrack, skip: Set<String>, n: Int): List<LocalTrack> {
    val family = GenreFamily.of(seed.genre)
    val sameArtist = index.tracksBy(seed.albumArtist ?: seed.artist).filter { it.path !in skip }.shuffled().take(n / 3)
    val sameFamily = index.tracks.filter { it.path !in skip && it.genre != null && GenreFamily.of(it.genre) == family && family != GenreFamily.OTHER }.shuffled()
    val rest = index.tracks.filter { it.path !in skip }.shuffled()
    return (sameArtist + sameFamily + rest).distinctBy { it.path }.take(n)
}

@Composable
private fun Page(app: DesktopApp, loader: ImageLoader, p: Place, onFileInfo: (LocalTrack) -> Unit) {
    val nav = LocalNav.current
    when (p) {
        is Place.Top -> when (p.section) {
            Section.HOME -> RichListenPage(app, loader)
            Section.GENRES -> GenresPage(app, loader)
            Section.DISCOVER -> DiscoverPage(app, loader)
            Section.ONLINE -> OnlinePage(app, loader)
            Section.ALBUMS -> RichAlbumsPage(app, loader)
            Section.ARTISTS -> RichArtistsPage(app, loader)
            Section.SONGS -> RichTracksPage(app, loader, favoritesOnly = false, onFileInfo = onFileInfo)
            Section.COMPOSERS -> ComposersPage(app, loader)
            Section.WORKS -> WorksPage(app, loader)
            Section.PLAYLISTS -> PlaylistsPage(app, loader)
            Section.TAGS -> TagsPage(app, loader)
            Section.HISTORY -> HistoryPage(app, loader)
            Section.FAVORITES -> RichTracksPage(app, loader, favoritesOnly = true, onFileInfo = onFileInfo)
            Section.CONNECT -> ConnectPage(app, onOpenPhoneLibrary = { nav.section(Section.PHONE) }, onPair = { nav.go(Place.Pair) })
            Section.PHONE -> PhoneLibraryPage(app, loader, onOpenAlbum = { nav.go(Place.PhoneAlbum(it)) }, onOpenArtist = { nav.go(Place.PhoneArtist(it)) }, onOpenConnect = { nav.section(Section.CONNECT) })
            Section.FOLDERS -> MusicFoldersPage(app)
            Section.SETTINGS -> SettingsPage(app)
        }
        is Place.PhoneAlbum -> PhoneAlbumPage(app, loader, p.albumId, onBack = nav::back)
        is Place.PhoneArtist -> PhoneArtistPage(app, loader, p.artist, onBack = nav::back)
        is Place.AlbumPage -> RichAlbumPage(app, loader, p.album, p.artist, p.tab, onFileInfo = onFileInfo)
        is Place.ArtistPage -> RichArtistPage(app, loader, p.artist, p.tab)
        is Place.GenrePage -> GenreFamilyPage(app, loader, p.family)
        is Place.TagPage -> TagsPage(app, loader, initial = p.tag)
        is Place.Search -> SearchPage(app, loader, p.query, onOpenAlbum = { a, ar -> nav.album(a, ar) }, onOpenArtist = { nav.artist(it) })
        is Place.NowPlaying -> Unit
        Place.Queue -> RichQueuePage(app, loader)
        Place.SoundStudio -> SoundStudioPage(app)
        Place.Peq -> PeqPage(app)
        Place.DeviceSetup -> DeviceSetupPage(app)
        Place.Pair -> PairPage(app, onBack = nav::back, onOpenPhoneLibrary = { nav.section(Section.PHONE) })
    }
}
