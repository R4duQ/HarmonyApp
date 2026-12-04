package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

// ---- The library, grouped ----

/** Opens Windows' folder picker; null if cancelled. */
fun chooseFolder(): File? = runCatching {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser(File(System.getProperty("user.home"))).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "Choose a music folder"
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}.getOrNull()

internal fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

internal fun albumKey(t: LocalTrack) = t.album + "|" + (t.albumArtist ?: t.artist)

internal fun albumCovers(tracks: List<LocalTrack>): Map<String, LocalTrack> =
    tracks.groupBy { albumKey(it) }.mapValues { (_, t) -> t.firstOrNull { it.hasCover } ?: t.first() }

internal data class AlbumEntry(val album: String, val artist: String, val tracks: List<LocalTrack>, val cover: LocalTrack)

internal fun albums(tracks: List<LocalTrack>): List<AlbumEntry> = tracks
    .groupBy { albumKey(it) }
    .map { (_, t) -> AlbumEntry(t.first().album, t.first().albumArtist ?: t.first().artist, t, t.firstOrNull { it.hasCover } ?: t.first()) }
    .sortedBy { it.album.lowercase() }

internal data class ArtistEntry(val name: String, val tracks: List<LocalTrack>, val cover: LocalTrack)

internal fun artists(tracks: List<LocalTrack>): List<ArtistEntry> = tracks
    .groupBy { it.albumArtist ?: it.artist }
    .map { (name, t) -> ArtistEntry(name, t, t.firstOrNull { it.hasCover } ?: t.first()) }
    .sortedBy { it.name.lowercase() }

internal fun ofArtist(all: List<LocalTrack>, artist: String) = all.filter { it.artist == artist || it.albumArtist == artist }

/** Shuffle on, then play [tracks] from a random one. */
internal fun DesktopApp.shufflePlay(tracks: List<LocalTrack>) {
    if (tracks.isEmpty()) return
    if (!player.shuffle.value) player.toggleShuffle()
    player.playLocal(tracks, tracks.indices.random())
}

// ---- Page frame ----

/** A page that scrolls as a list: the gutters, and room at the bottom. */
@Composable
fun ListPage(modifier: Modifier = Modifier, tag: String? = null, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier.fillMaxSize().then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentPadding = PaddingValues(start = PageGutter, end = PageGutter, bottom = 44.dp),
        content = content,
    )
}

/** A page with a fixed layout that scrolls when the window is short. */
@Composable
fun ScrollPage(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = PageGutter, end = PageGutter, bottom = 44.dp), content = content)
}

/** The page title's size: 56, smaller for long album names. */
internal fun titleSize(title: String) = when {
    title.length > 34 -> 38.sp
    title.length > 22 -> 46.sp
    else -> 56.sp
}

// ---- Songs ----

private val AlbumColumn = 0.405f

@Composable
internal fun SongHeader(first: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 13.dp)) {
        val w = maxWidth
        Mono(first, modifier = Modifier.padding(start = 16.dp))
        Mono("Album", modifier = Modifier.padding(start = w * (AlbumColumn + 0.065f) + 0.dp))
        Mono("Time", modifier = Modifier.align(Alignment.TopEnd).padding(end = 95.dp))
    }
}

/**
 * A song row (Figma "Row"): cover 50, title and artist, the album, the time
 * in mono, and "···" with everything else that can be done with the song.
 */
@Composable
private fun SongRow(
    app: DesktopApp,
    track: LocalTrack,
    cover: LocalTrack,
    loader: ImageLoader,
    index: Int,
    current: Boolean,
    onPlay: () -> Unit,
    onAlbum: () -> Unit,
    onArtist: () -> Unit,
    onSend: () -> Unit,
    /** Picked for sending to a phone; null while not picking. */
    picked: Boolean? = null,
    onPick: () -> Unit = {},
) {
    val c = LocalHarmonyColors.current
    val settings by app.settingsFlow.collectAsState()
    val phone by app.player.phone.collectAsState()
    val favorite = track.path in settings.favorites
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(c.surface)) {
        val w = maxWidth
        Row(
            Modifier
                .fillMaxWidth()
                .height(70.dp)
                .hoverClick(if (picked != null) onPick else onPlay)
                .padding(start = 15.dp)
                .testTag("song_$index"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                ArtImage(Art.Local(cover), loader, RoundedCornerShape(4.dp), Modifier.size(50.dp))
                if (picked != null) {
                    Box(
                        Modifier.size(50.dp).clip(RoundedCornerShape(4.dp)).background(if (picked) c.accent.copy(alpha = 0.75f) else c.ink.copy(alpha = 0.25f)).testTag("pick_$index"),
                        contentAlignment = Alignment.Center,
                    ) { if (picked) Icon(Icons.Rounded.Check, contentDescription = "Picked", tint = c.onPrimary, modifier = Modifier.size(24.dp)) }
                }
            }
            Column(Modifier.width(w * AlbumColumn).padding(start = 17.dp, end = 16.dp)) {
                Text(track.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (current) c.accent else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            Text(
                track.album, fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 16.dp),
            )
            Mono(formatTime(track.durationMs), c.ink, Modifier.width(56.dp))
            Box {
                Text(
                    "···", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.ink,
                    modifier = Modifier
                        .padding(end = 14.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button) { menu = true }
                        .semantics { contentDescription = "More for ${track.title}" }
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .testTag("song_more_$index"),
                )
                DropdownMenu(menu, onDismissRequest = { menu = false }, modifier = Modifier.background(c.surface)) {
                    fun item(label: String, action: () -> Unit) = @Composable {
                        DropdownMenuItem(text = { Text(label, fontSize = 14.sp, color = c.ink) }, onClick = { menu = false; action() })
                    }
                    item("Play", onPlay)()
                    // A phone plays here with the shared queue: songs from here can join it.
                    if (settings.sharedQueue && phone != null) {
                        item("Play next on the phone") { app.player.sharedAdd(track, true) }()
                        item("Add to the phone's queue") { app.player.sharedAdd(track, false) }()
                    }
                    item(if (favorite) "Remove from favourites" else "Add to favourites") { app.toggleFavorite(track.path) }()
                    item("Go to album", onAlbum)()
                    item("Go to artist", onArtist)()
                    item("Send to phone…", onSend)()
                }
            }
        }
        HLine(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp))
    }
}

/** The rows of a song table, for any list of songs. */
private fun LazyListScope.songRows(
    app: DesktopApp,
    loader: ImageLoader,
    tracks: List<LocalTrack>,
    covers: Map<String, LocalTrack>,
    nowKey: String?,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onSend: (List<LocalTrack>) -> Unit,
    picked: Set<String>? = null,
    onPick: (String) -> Unit = {},
) {
    itemsIndexed(tracks, key = { _, t -> t.path }) { i, t ->
        SongRow(
            app, t, covers[albumKey(t)] ?: t, loader, i,
            current = nowKey == t.path,
            onPlay = { app.player.playLocal(tracks, i) },
            onAlbum = { onOpenAlbum(t.album, t.albumArtist ?: t.artist) },
            onArtist = { onOpenArtist(t.albumArtist ?: t.artist) },
            onSend = { onSend(listOf(t)) },
            picked = picked?.let { t.path in it },
            onPick = { onPick(t.path) },
        )
    }
}

/** Songs and Favourites (Figma "Songs", "Favourites"): the actions, then the table. */
@Composable
fun SongsPage(
    app: DesktopApp,
    loader: ImageLoader,
    favoritesOnly: Boolean,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenFolders: () -> Unit,
) {
    val c = LocalHarmonyColors.current
    val all by app.tracks.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val scan by app.scan.collectAsState()
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }, onSent = { selecting = false; picked = emptySet() }) }
    val favorites = settings.favorites.toSet()
    val shown = remember(all, favoritesOnly, favorites) { if (favoritesOnly) all.filter { it.path in favorites } else all }
    val covers = remember(all) { albumCovers(all) }
    if (all.isEmpty() && scan == null) return EmptyLibrary(app, if (favoritesOnly) "Favourites" else "Songs")
    ListPage(tag = "songs_list") {
        item { PageTop("Your library", if (favoritesOnly) "Favourites" else "Songs") }
        item {
            Row(Modifier.padding(top = 25.dp), horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    PillButton(if (picked.isEmpty()) "Pick songs to send" else "Send ${count(picked.size, "song")}", { if (picked.isNotEmpty()) sending = shown.filter { it.path in picked } }, enabled = picked.isNotEmpty(), tag = "send_picked")
                    PillButton("Done", { selecting = false; picked = emptySet() }, kind = PillKind.Tonal)
                } else {
                    PillButton(if (favoritesOnly) "Play favourites" else "Shuffle all", { if (favoritesOnly) { if (shown.isNotEmpty()) app.player.playLocal(shown, 0) } else app.shufflePlay(shown) }, modifier = Modifier.widthIn(min = 152.dp), enabled = shown.isNotEmpty(), tag = "songs_play")
                    if (favoritesOnly) PillButton("Shuffle", { app.shufflePlay(shown) }, kind = PillKind.Tonal, enabled = shown.isNotEmpty())
                    else PillButton("Music folders", onOpenFolders, kind = PillKind.Tonal)
                    PillButton("Send to phone", { selecting = true }, kind = PillKind.Tonal, enabled = shown.isNotEmpty(), tag = "send_to_phone")
                }
                Spacer(Modifier.weight(1f))
                Mono(count(shown.size, "song"))
            }
        }
        item { ScanLine(app) }
        if (shown.isEmpty()) {
            item {
                Text(
                    if (favoritesOnly) "No favourites yet. Choose “Add to favourites” in a song's ··· menu, or in Now Playing." else "No songs yet.",
                    fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 40.dp),
                )
            }
        } else {
            item { SongHeader("Track") }
            songRows(
                app, loader, shown, covers, np?.key, onOpenAlbum, onOpenArtist, onSend = { sending = it },
                picked = if (selecting) picked else null,
                onPick = { p -> picked = if (p in picked) picked - p else picked + p },
            )
        }
    }
}

/** Search (Figma "Search"): the big field, then the matching songs. */
@Composable
fun SearchPage(app: DesktopApp, loader: ImageLoader, initialQuery: String, onOpenAlbum: (String, String) -> Unit, onOpenArtist: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    val all by app.tracks.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }) }
    val covers = remember(all) { albumCovers(all) }
    val shown = remember(all, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList() else all.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() || q in (it.albumArtist ?: "").lowercase() }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ListPage(tag = "search_list") {
        item { PageTop("Your library", "Search") }
        item {
            Box(
                Modifier
                    .padding(top = 25.dp)
                    .widthIn(max = 730.dp)
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(c.surface)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("Songs, artists or albums", fontSize = 17.sp, color = c.muted)
                BasicTextField(
                    query, { query = it }, singleLine = true,
                    textStyle = TextStyle(fontFamily = Inter, fontSize = 17.sp, color = c.ink),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("search"),
                )
            }
        }
        if (query.isNotBlank()) {
            if (shown.isEmpty()) {
                item { Text("Nothing matches “${query.trim()}”.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 40.dp)) }
            } else {
                item { SongHeader("Matching songs") }
                songRows(app, loader, shown, covers, np?.key, onOpenAlbum, onOpenArtist, onSend = { sending = it })
            }
        }
    }
}

// ---- Albums and artists ----

/** How many 204-wide cards fit, and the gap between them (74 at most, as designed). */
private fun gridGap(width: Dp): Dp {
    val n = ((width + 24.dp) / 228.dp).toInt().coerceAtLeast(1)
    return if (n <= 1) 24.dp else ((width - 204.dp * n) / (n - 1)).coerceIn(24.dp, 74.dp)
}

@Composable
internal fun CardGrid(tag: String, header: @Composable () -> Unit, content: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = gridGap(maxWidth - PageGutter * 2)
        LazyVerticalGrid(
            GridCells.FixedSize(204.dp),
            Modifier.fillMaxSize().testTag(tag),
            contentPadding = PaddingValues(start = PageGutter, end = PageGutter, bottom = 44.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { header() }
            content()
        }
    }
}

/** A grid card (Figma "Albums", "Artists"): the picture, the name and a line under it. */
@Composable
internal fun GridCard(art: Art?, loader: ImageLoader, title: String, subtitle: String, round: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Column(
        Modifier
            .width(204.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(c.surface)
            .hoverClick(onClick)
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 16.dp)
            .semantics { contentDescription = title }
            .testTag("card_$title"),
    ) {
        ArtImage(art, loader, if (round) CircleShape else RoundedCornerShape(16.dp), Modifier.size(184.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 12.dp))
        Text(subtitle, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 6.dp))
    }
}

@Composable
private fun GridHeader(title: String, crumb: String, app: DesktopApp, actions: @Composable () -> Unit = {}) {
    Column {
        PageTop("Your library", title) { actions() }
        ScanLine(app)
        Mono(crumb, modifier = Modifier.padding(top = 38.dp, bottom = 16.dp))
    }
}

@Composable
fun AlbumsPage(app: DesktopApp, loader: ImageLoader, onOpen: (String, String) -> Unit) {
    val all by app.tracks.collectAsState()
    val scan by app.scan.collectAsState()
    val list = remember(all) { albums(all) }
    if (all.isEmpty() && scan == null) return EmptyLibrary(app, "Albums")
    CardGrid("albums_grid", { GridHeader("Albums", "Albums  /  A–Z", app) }) {
        items(list, key = { it.album + "|" + it.artist }) { a ->
            GridCard(Art.Local(a.cover), loader, a.album, a.artist, round = false) { onOpen(a.album, a.artist) }
        }
    }
}

@Composable
fun ArtistsPage(app: DesktopApp, loader: ImageLoader, onOpen: (String) -> Unit) {
    val all by app.tracks.collectAsState()
    val scan by app.scan.collectAsState()
    val list = remember(all) { artists(all) }
    if (all.isEmpty() && scan == null) return EmptyLibrary(app, "Artists")
    CardGrid("artists_grid", { GridHeader("Artists", "Artists  /  A–Z", app) }) {
        items(list, key = { it.name }) { a ->
            GridCard(Art.Local(a.cover), loader, a.name, "Artist", round = true) { onOpen(a.name) }
        }
    }
}

/**
 * The head of an album or artist page (Figma "Album", "Artist"): the cover,
 * where it is, the name, a line under it and the buttons.
 */
@Composable
internal fun RecordHead(art: Art?, loader: ImageLoader, round: Boolean, name: String, detail: String, eyebrow: String = "This computer", buttons: @Composable () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.padding(top = 46.dp), verticalAlignment = Alignment.CenterVertically) {
        ArtImage(art, loader, if (round) CircleShape else RoundedCornerShape(4.dp), Modifier.size(184.dp))
        Column(Modifier.padding(start = 32.dp)) {
            Mono(eyebrow, c.accent)
            Text(name, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 22.dp))
            Text(detail, fontSize = 17.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = 17.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        }
    }
}

@Composable
fun AlbumPage(app: DesktopApp, loader: ImageLoader, album: String, artist: String, onOpenAlbum: (String, String) -> Unit, onOpenArtist: (String) -> Unit) {
    val all by app.tracks.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }) }
    val tracks = remember(all, album, artist) {
        all.filter { it.album == album && (it.albumArtist ?: it.artist) == artist }
            .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 }, { it.title }))
    }
    val cover = tracks.firstOrNull { it.hasCover } ?: tracks.firstOrNull()
    val covers = remember(all) { albumCovers(all) }
    ListPage(tag = "album_page") {
        item { PageTopSized("Your library", album) }
        item {
            val year = tracks.firstNotNullOfOrNull { it.year }
            RecordHead(cover?.let { Art.Local(it) }, loader, round = false, name = artist, detail = listOfNotNull(album, year?.toString()).joinToString(" · ")) {
                PillButton("Play", { if (tracks.isNotEmpty()) app.player.playLocal(tracks, 0) }, enabled = tracks.isNotEmpty(), tag = "album_play")
                PillButton("View artist", { onOpenArtist(artist) }, kind = PillKind.Tonal)
                PillButton("Shuffle", { app.shufflePlay(tracks) }, kind = PillKind.Tonal, enabled = tracks.isNotEmpty())
                PillButton("Send to phone", { sending = tracks }, kind = PillKind.Tonal, enabled = tracks.isNotEmpty())
            }
        }
        item { SectionTitle("Tracks in your library", Modifier.padding(top = 50.dp, bottom = 22.dp)) }
        songRows(app, loader, tracks, covers, np?.key, onOpenAlbum, onOpenArtist, onSend = { sending = it })
    }
}

@Composable
fun ArtistPage(app: DesktopApp, loader: ImageLoader, artist: String, onOpenAlbum: (String, String) -> Unit, onOpenArtist: (String) -> Unit, onOpenAlbums: () -> Unit) {
    val all by app.tracks.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }) }
    val tracks = remember(all, artist) { ofArtist(all, artist) }
    val covers = remember(all) { albumCovers(all) }
    val cover = tracks.firstOrNull { it.hasCover } ?: tracks.firstOrNull()
    val albumCount = remember(tracks) { albums(tracks).size }
    ListPage(tag = "artist_page") {
        item { PageTopSized("Your library", artist) }
        item {
            RecordHead(cover?.let { Art.Local(it) }, loader, round = true, name = "Featured in your library", detail = "${count(albumCount, "album")} · ${count(tracks.size, "song")}") {
                PillButton("Play", { if (tracks.isNotEmpty()) app.player.playLocal(tracks, 0) }, enabled = tracks.isNotEmpty(), tag = "artist_play")
                PillButton("View albums", onOpenAlbums, kind = PillKind.Tonal)
                PillButton("Shuffle", { app.shufflePlay(tracks) }, kind = PillKind.Tonal, enabled = tracks.isNotEmpty())
            }
        }
        item { SectionTitle("Tracks in your library", Modifier.padding(top = 50.dp, bottom = 22.dp)) }
        songRows(app, loader, tracks, covers, np?.key, onOpenAlbum, onOpenArtist, onSend = { sending = it })
    }
}

/** [PageTop] with the title sized for long names. */
@Composable
internal fun PageTopSized(eyebrow: String, title: String) {
    val c = LocalHarmonyColors.current
    Column(Modifier.padding(top = 46.dp)) {
        Mono(eyebrow, c.accent)
        Text(title, fontSize = titleSize(title), fontWeight = FontWeight.Bold, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = titleSize(title) * 1.1f, modifier = Modifier.padding(top = 9.dp).testTag("page_title"))
    }
}

// ---- Folders ----

/** "C:\Users\radu\Music" → "THIS PC / MUSIC": the last folders, as the design writes them. */
internal fun folderCrumb(path: String): String {
    val parts = path.replace('\\', '/').split('/').filter { it.isNotBlank() && !it.endsWith(":") }
    return (listOf("This PC") + parts.takeLast(2).let { if (parts.size > 2) it else parts.takeLast(1) }).joinToString("  /  ")
}

/** Music folders (Figma "Music folders"): the watched folders, with a way to add, remove and look again. */
@Composable
fun MusicFoldersPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val settings by app.settingsFlow.collectAsState()
    val all by app.tracks.collectAsState()
    ScrollPage {
        PageTop("Devices", "Music folders")
        SurfaceCard(Modifier.padding(top = 26.dp).fillMaxWidth().testTag("folders_card"), padding = PaddingValues(start = 28.dp, end = 28.dp, top = 30.dp, bottom = 21.dp)) {
            Mono("Local library", c.accent)
            Text("Watched folders", fontSize = 35.sp, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.padding(top = 22.dp))
            Text(
                "Harmony reads the music and artwork in these folders. ${count(all.size, "song")} found.",
                fontSize = 17.sp, color = c.muted, modifier = Modifier.padding(top = 18.dp),
            )
            HLine(Modifier.padding(top = 36.dp))
            ScanLine(app)
            settings.folders.forEach { f ->
                Row(Modifier.padding(top = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(File(f).name.ifBlank { f }, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Mono(folderCrumb(f), modifier = Modifier.padding(top = 13.dp))
                    }
                    PillButton("Remove", { app.removeFolder(f) }, kind = PillKind.Tonal, height = 36.dp)
                }
            }
            if (settings.folders.isEmpty()) Text("No folders yet.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 30.dp))
            Row(Modifier.padding(top = 36.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Choose a folder", { chooseFolder()?.let(app::addFolder) }, tag = "add_folder")
                PillButton("Look again", app::rescan, kind = PillKind.Tonal, enabled = settings.folders.isNotEmpty())
            }
        }
    }
}

/** No music yet (Figma "Empty library"): one big card and one button. */
@Composable
fun EmptyLibrary(app: DesktopApp, title: String) {
    val c = LocalHarmonyColors.current
    ScrollPage {
        Column(Modifier.padding(top = 9.dp)) { PageTop("Local library", title) }
        ScanLine(app)
        SurfaceCard(Modifier.padding(top = 26.dp).fillMaxWidth().heightIn(min = 300.dp).testTag("empty_library"), padding = PaddingValues(horizontal = 43.dp, vertical = 96.dp)) {
            Text("Add your music", fontSize = 56.sp, fontWeight = FontWeight.Bold, color = c.ink)
            Text("Choose a folder to find its songs, covers and albums.", fontSize = 20.sp, color = c.muted, modifier = Modifier.padding(top = 30.dp))
            PillButton("Choose a folder", { chooseFolder()?.let(app::addFolder) }, modifier = Modifier.padding(top = 60.dp), tag = "add_folder")
        }
    }
}

/** While the folders are being read: how far, as a thin accent line. */
@Composable
fun ScanLine(app: DesktopApp) {
    val scan by app.scan.collectAsState()
    val s = scan ?: return
    val c = LocalHarmonyColors.current
    Column(Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Mono("Reading your music · ${s.done} of ${s.total}")
        LinearProgressIndicator(
            progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = c.accent,
            trackColor = c.line,
            drawStopIndicator = {},
        )
    }
}

/**
 * A row in the song table's columns for songs that aren't in this computer's
 * library (the queue, the phone's library): the same look, with a "···" menu.
 */
@Composable
internal fun TrackRow(
    loader: ImageLoader,
    art: Art?,
    title: String,
    artist: String,
    album: String?,
    durationMs: Long?,
    current: Boolean,
    onClick: (() -> Unit)?,
    menu: List<Pair<String, () -> Unit>> = emptyList(),
    tag: String? = null,
) {
    val c = LocalHarmonyColors.current
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(c.surface)) {
        val w = maxWidth
        Row(
            Modifier.fillMaxWidth().height(70.dp).then(if (onClick != null) Modifier.hoverClick(onClick) else Modifier).padding(start = 15.dp)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtImage(art, loader, RoundedCornerShape(4.dp), Modifier.size(50.dp))
            Column(Modifier.width(w * AlbumColumn).padding(start = 17.dp, end = 16.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (current) c.accent else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            Text(album.orEmpty(), fontSize = 14.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp))
            Mono(durationMs?.let(::formatTime) ?: "", c.ink, Modifier.width(56.dp))
            Box(Modifier.width(60.dp)) {
                if (menu.isNotEmpty()) {
                    Text(
                        "···", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.ink,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Button) { open = true }
                            .semantics { contentDescription = "More for $title" }
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                    DropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.background(c.surface)) {
                        menu.forEach { (label, action) ->
                            DropdownMenuItem(
                                text = { Text(label, fontSize = 14.sp, color = c.ink) }, onClick = { open = false; action() },
                                modifier = Modifier.testTag("queue_action_" + label.lowercase().replace(' ', '_').replace("'", "")),
                            )
                        }
                    }
                }
            }
        }
        HLine(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp))
    }
}

/** Segmented choices (Figma "Phone library"): the chosen one dark, the others on the surface. */
@Composable
internal fun <T> Segments(options: List<T>, chosen: T, label: (T) -> String, tag: (T) -> String, onChoose: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val on = o == chosen
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (on) c.primary else c.surface)
                    .then(if (on) Modifier else Modifier.hoverClick({ onChoose(o) }, role = Role.Tab))
                    .padding(horizontal = 22.dp)
                    .testTag(tag(o)),
                contentAlignment = Alignment.Center,
            ) { Text(label(o), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on) c.onPrimary else c.ink) }
        }
    }
}
