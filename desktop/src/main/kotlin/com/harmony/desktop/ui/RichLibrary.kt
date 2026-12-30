package com.harmony.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.harmony.desktop.Bookmark
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack

/** A page of cards or rows that loads only what's on screen: the header first, then the grid. */
@Composable
fun RichGridPage(minCell: Dp, tag: String, content: LazyGridScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    val state = rememberLazyGridState()
    Box(Modifier.fillMaxSize().background(c.background)) {
        LazyVerticalGrid(
            GridCells.Adaptive(minCell), state = state,
            modifier = Modifier.fillMaxSize().testTag(tag),
            contentPadding = PaddingValues(start = RichGutter, end = RichGutter, bottom = 44.dp),
            horizontalArrangement = Arrangement.spacedBy(26.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
            content = content,
        )
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp))
    }
}

/** The same for a list of rows. */
@Composable
fun RichListPage(tag: String, content: LazyListScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize().background(c.background)) {
        LazyColumn(Modifier.fillMaxSize().testTag(tag), state = state, contentPadding = PaddingValues(start = RichGutter, end = RichGutter, bottom = 44.dp), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp))
    }
}

fun LazyGridScope.fullLine(key: Any? = null, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** A small menu that opens under what was clicked and closes on a click outside. */
@Composable
fun RMenu(onDismiss: () -> Unit, offset: IntOffset = IntOffset(0, 40), width: Dp = 220.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.width(width).richShadow(c, 20.dp, RoundedCornerShape(10.dp), 0.12f).clip(RoundedCornerShape(10.dp))
                .background(c.surface).border(1.dp, c.line, RoundedCornerShape(10.dp)).padding(6.dp),
            content = content,
        )
    }
}

@Composable
fun RMenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, checked: Boolean? = null, danger: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val ink = if (danger) c.clip else c.ink
    HoverRow(Modifier.fillMaxWidth().height(32.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier), onClick = onClick, radius = 6.dp) {
        if (checked != null) RCheck(checked, Modifier.padding(start = 10.dp))
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.padding(start = 10.dp).size(14.dp))
        Body(label, Modifier.padding(start = 10.dp), size = 13.sp, color = ink)
    }
}

/** A one-line field inside a menu: "New tag…", Enter adds it. */
@Composable
fun RMenuField(hint: String, onDone: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    var text by remember { mutableStateOf("") }
    Row(Modifier.padding(4.dp).fillMaxWidth().height(32.dp).clip(RoundedCornerShape(6.dp)).background(c.soft).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(RichIcons.Plus, null, tint = c.muted, modifier = Modifier.size(13.dp))
        Box(Modifier.padding(start = 8.dp).weight(1f)) {
            if (text.isEmpty()) Body(hint, size = 13.sp)
            BasicTextField(
                text, { text = it.replace("\n", "") }, singleLine = true,
                textStyle = TextStyle(fontFamily = Inter, fontSize = 13.sp, color = c.ink), cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().typingField().onEnter { if (text.isNotBlank()) { onDone(text.trim()); text = "" } },
            )
        }
    }
}

private fun Modifier.onEnter(action: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    if (e.key == androidx.compose.ui.input.key.Key.Enter && e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) { action(); true } else false
}

/** The tags menu for albums, songs or an artist: tick to tag, or make a new one. */
@Composable
fun TagMenu(app: DesktopApp, onDismiss: () -> Unit, albums: List<String> = emptyList(), tracks: List<String> = emptyList(), artist: String? = null, offset: IntOffset = IntOffset(0, 40)) {
    val user by app.user.data.collectAsState()
    RMenu(onDismiss, offset) {
        MonoText("TAGS", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 4.dp), size = 9.sp)
        user.tags.forEach { t ->
            val on = (albums.isNotEmpty() && albums.all { it in t.albums }) || (tracks.isNotEmpty() && tracks.all { it in t.tracks }) || (artist != null && artist in t.artists)
            RMenuItem(t.name, checked = on) {
                albums.forEach { app.user.toggleTag(t.name, album = it) }
                tracks.forEach { app.user.toggleTag(t.name, track = it) }
                artist?.let { app.user.toggleTag(t.name, artist = it) }
            }
        }
        RMenuField("New tag") { name ->
            app.user.addTag(name)
            albums.forEach { app.user.toggleTag(name, album = it) }
            tracks.forEach { app.user.toggleTag(name, track = it) }
            artist?.let { app.user.toggleTag(name, artist = it) }
        }
    }
}

/** The playlists menu: add to one, or to a new one. */
@Composable
fun PlaylistMenu(app: DesktopApp, paths: List<String>, onDismiss: () -> Unit, offset: IntOffset = IntOffset(0, 40)) {
    val user by app.user.data.collectAsState()
    val fx = LocalPlayerFx.current
    RMenu(onDismiss, offset) {
        MonoText("ADD TO PLAYLIST", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 4.dp), size = 9.sp)
        user.playlists.forEach { p -> RMenuItem(p.name, icon = RichIcons.Playlist) { app.user.addToPlaylist(p.name, paths); fx.toast("Added to ${p.name}", RichIcons.Playlist); onDismiss() } }
        RMenuField("New playlist") { name -> app.user.addToPlaylist(name, paths); fx.toast("Added to $name", RichIcons.Playlist); onDismiss() }
    }
}

/** Saves the page's Focus under a name the user can open from Bookmarks. */
fun saveBookmark(app: DesktopApp, page: String, state: FocusState, fx: PlayerFx) {
    val chips = state.chips().joinToString(" · ") { it.first }
    val name = chips.ifBlank { page.replaceFirstChar { it.uppercase() } }.take(48)
    app.user.update { d -> d.copy(bookmarks = d.bookmarks.filterNot { it.name == name } + Bookmark(name, page, state.toJson())) }
    fx.toast("Saved to Bookmarks · $name", RichIcons.Bookmark)
}

private val AlbumSorts = listOf("Date added · newest", "Title · A–Z", "Artist · A–Z", "Release year · newest", "Most played")

private fun List<AlbumEntry>.sortedBy(sort: String) = when (sort) {
    "Title · A–Z" -> sortedBy { it.title.lowercase() }
    "Artist · A–Z" -> sortedWith(compareBy({ it.artist.lowercase() }, { it.year ?: 0 }))
    "Release year · newest" -> sortedByDescending { it.year ?: 0 }
    "Most played" -> sortedByDescending { it.plays }
    else -> sortedByDescending { it.added }
}

/**
 * Albums (Figma "Albums · Focus"): the title with Play and Shuffle; Focus,
 * the sort, quick filters and the filter field; the Focus panel when open;
 * what Focus applies; then the covers, or the list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RichAlbumsPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    var focusOpen by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    val focus = FocusMemory.albums
    val sort = user.pref("albumSort", AlbumSorts[0])
    val quick = user.pref("albumQuick", "All")
    val grid = user.flag("albumGrid", true)
    val favorites = settings.favorites.toSet()
    val shown = remember(index, focus, filter, sort, quick, user, favorites) {
        index.albums.filter { a ->
            (filter.isBlank() || a.title.contains(filter, true) || a.artist.contains(filter, true)) &&
                when (quick) { "Lossless" -> a.lossless; "Hi-res" -> a.hiRes; "Played" -> a.plays > 0; else -> true } &&
                (focus.empty || a.tracks.any { focus.accepts(it, index, user, favorites, settings.folders) })
        }.sortedBy(sort)
    }
    RichGridPage(if (grid) 160.dp else 2000.dp, "albums_page") {
        fullLine("head") {
            Column(Modifier.padding(top = 34.dp)) {
                RichTitle("Albums", "${grouped(index.albums.size)} in library") {
                    RButton("Play", { app.play(shown.flatMap { it.tracks }.take(500)) }, icon = RichIcons.Play, tag = "albums_play")
                    RButton("Shuffle", { app.play(shown.flatMap { it.tracks }.shuffled().take(500)) }, icon = RichIcons.Shuffle)
                }
                Row(Modifier.padding(top = 18.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FocusButton(focus.total, focusOpen) { focusOpen = !focusOpen }
                    RSelect(sort, AlbumSorts, { app.user.setPref("albumSort", it) }, icon = RichIcons.Sort)
                    listOf("All", "Lossless", "Hi-res", "Played").forEach { q -> RChip(q, q == quick, { app.user.setPref("albumQuick", q) }, tag = "albums_quick_$q") }
                    // What's left of the row: the filter narrows in a small window instead of pushing the view buttons out.
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { RFilterField(filter, { filter = it }, "Filter albums", tag = "albums_filter") }
                    RIconButton(RichIcons.Grid, "Grid", { app.user.setPref("albumGrid", true) }, size = 32.dp, iconSize = 15.dp, fill = if (grid) c.selected else Color.Transparent, tint = if (grid) c.accent else c.muted)
                    RIconButton(RichIcons.ListIcon, "List", { app.user.setPref("albumGrid", false) }, size = 32.dp, iconSize = 15.dp, fill = if (!grid) c.selected else Color.Transparent, tint = if (!grid) c.accent else c.muted)
                }
                if (focusOpen) FocusPanel(focus, { FocusMemory.albums = it }, index.tracks, index, user, settings.folders, "albums", Modifier.padding(top = 14.dp))
                FocusSummary(shown.size, index.albums.size, focus, { FocusMemory.albums = it }, { saveBookmark(app, "albums", focus, fx) }, Modifier.padding(top = 16.dp))
                if (shown.isEmpty()) RichEmpty(RichIcons.Disc, if (index.albums.isEmpty()) "No albums yet" else "No albums match", if (index.albums.isEmpty()) "Add your music folders and the albums show up here." else "Take a filter away, or clear Focus.", action = if (focus.empty) null else "Clear Focus", onAction = { FocusMemory.albums = FocusState() })
            }
        }
        if (grid) items(shown, key = { it.key }) { a ->
            androidx.compose.foundation.layout.BoxWithConstraints {
                AlbumCard(
                    a.title, a.artist + (a.year?.let { " · $it" } ?: ""), a.cover.art(), loader, { nav.album(a) }, width = maxWidth,
                    badge = when { a.plays >= 20 -> "Pick"; a.hiRes -> "Hi-res"; else -> null }, onPlay = { app.play(a.tracks) },
                )
            }
        } else items(shown, key = { it.key }) { a -> AlbumListRow(a, loader, app) }
    }
}

@Composable
private fun AlbumListRow(a: AlbumEntry, loader: ImageLoader, app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    HoverRow(Modifier.fillMaxWidth().height(56.dp), onClick = { nav.album(a) }) { hovered ->
        Cover(a.cover.art(), loader, 40.dp, Modifier.padding(start = 8.dp), radius = 4.dp)
        Column(Modifier.padding(start = 14.dp).weight(2f)) {
            Body(a.title, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body(a.artist, size = 12.sp)
        }
        Body(a.genre ?: "", Modifier.weight(1f), size = 12.sp)
        MonoText(a.year?.toString() ?: "", Modifier.width(60.dp))
        MonoText("${a.tracks.size} tracks", Modifier.width(80.dp))
        MonoText(longDuration(a.durationMs), Modifier.width(90.dp))
        MonoText(a.format, Modifier.width(110.dp))
        RIconButton(RichIcons.Play, "Play ${a.title}", { app.play(a.tracks) }, size = 30.dp, iconSize = 14.dp, fill = if (hovered) c.soft else Color.Transparent)
    }
}

/**
 * Artists: round photos from Wikipedia where there's one, with the album
 * count; sorted by name, plays or albums; filtered as you type.
 */
@Composable
fun RichArtistsPage(app: DesktopApp, loader: ImageLoader) {
    val nav = LocalNav.current
    val index = LocalIndex.current
    val user by app.user.data.collectAsState()
    var filter by rememberSaveable { mutableStateOf("") }
    val sort = user.pref("artistSort", "Name · A–Z")
    val shown = remember(index, filter, sort) {
        index.artists.filter { filter.isBlank() || it.contains(filter, true) }.let { l ->
            when (sort) { "Most played" -> l.sortedByDescending { index.artistPlays(it) }; "Most albums" -> l.sortedByDescending { index.albumsBy(it).size }; else -> l }
        }
    }
    RichGridPage(150.dp, "artists_page") {
        fullLine("head") {
            Column(Modifier.padding(top = 34.dp)) {
                RichTitle("Artists", "${grouped(index.artists.size)} in library") {
                    RButton("Shuffle", { app.play(index.tracks.shuffled().take(500)) }, icon = RichIcons.Shuffle)
                }
                Row(Modifier.padding(top = 18.dp, bottom = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RSelect(sort, listOf("Name · A–Z", "Most played", "Most albums"), { app.user.setPref("artistSort", it) }, icon = RichIcons.Sort)
                    Spacer(Modifier.weight(1f))
                    RFilterField(filter, { filter = it }, "Filter artists", tag = "artists_filter")
                }
                if (shown.isEmpty()) RichEmpty(RichIcons.User, "No artists", "Add your music folders and the artists show up here.")
            }
        }
        items(shown, key = { it }) { a ->
            val n = index.albumsBy(a).size
            ArtistCircle(a, "$n album${if (n == 1) "" else "s"}", index.albumsBy(a).firstOrNull()?.cover?.art(), loader, { nav.artist(a) }, Modifier.fillMaxWidth(), size = 150.dp, imageUrl = rememberArtistImage(app, a))
        }
    }
}

/** Keep streaming separate from Send to phone, which imports files into the phone's library. */
internal fun DesktopApp.playOnPhone(track: LocalTrack, fx: PlayerFx) {
    val message = when {
        !settingsFlow.value.sharedQueue -> "Turn on Shared queue in Connect to play songs on your phone."
        player.phone.value != null -> "Choose This phone in Play on, then try again."
        remote.phone.value == null -> "On your phone, play a song and enable Show on your computer in Play on."
        !player.playOnPhone(track) -> "Wait for the phone’s queue to appear here, then try again."
        else -> "Sent to phone · ${track.title}"
    }
    fx.toast(message, RichIcons.Phone)
}

/** The track list's columns that can be shown or hidden (Figma "Columns"). */
private val OptionalColumns = listOf("Format", "Plays", "Added", "Sample rate", "Tags")

/**
 * Tracks and Favourites (Figma "Tracks · Focus"): Play and Shuffle; Focus
 * and its chips; the selection bar (play now, play next, queue, playlist,
 * tag, file info); the table, sortable by its headers; the columns to show.
 */
@Composable
fun RichTracksPage(app: DesktopApp, loader: ImageLoader, favoritesOnly: Boolean, onFileInfo: (LocalTrack) -> Unit) = BoxWithConstraints {
    TracksPage(app, loader, favoritesOnly, maxWidth - RichGutter * 2, onFileInfo)
}

private val ColumnWidths = listOf("Format" to 112.dp, "Plays" to 96.dp, "Added" to 84.dp, "Sample rate" to 70.dp, "Tags" to 90.dp)

/** The columns of [chosen] with room in a table [width] wide: title, artist and album keep enough to be read. */
internal fun fittingColumns(chosen: Set<String>, width: Dp): Set<String> {
    var left = width - 580.dp // Title, artist, album, and what every row has.
    return ColumnWidths.filter { (name, w) -> name in chosen && (left - w >= 0.dp).also { if (it) left -= w } }.map { it.first }.toSet()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TracksPage(app: DesktopApp, loader: ImageLoader, favoritesOnly: Boolean, width: Dp, onFileInfo: (LocalTrack) -> Unit) {
    val devices by app.connect.state.collectAsState()
    val c = LocalHarmonyColors.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    var focusOpen by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf<String?>(null) }
    var barAnchor by remember { mutableStateOf<Offset?>(null) }
    val focus = FocusMemory.tracks
    val sort = user.pref("trackSort", "Plays")
    val desc = user.flag("trackSortDesc", true)
    val chosen = user.pref("trackCols", "Format,Plays,Added").split(',').filter { it.isNotBlank() }.toSet()
    val cols = fittingColumns(chosen, width)
    val favorites = settings.favorites.toSet()
    val base = if (favoritesOnly) index.tracks.filter { it.path in favorites } else index.tracks
    val shown = remember(base, focus, filter, sort, desc, user, favorites) {
        val l = base.filter { t ->
            (filter.isBlank() || t.title.contains(filter, true) || t.artist.contains(filter, true) || t.album.contains(filter, true)) &&
                (focus.empty || focus.accepts(t, index, user, favorites, settings.folders))
        }
        val cmp: Comparator<LocalTrack> = when (sort) {
            "Title" -> compareBy { it.title.lowercase() }
            "Artist" -> compareBy { it.artist.lowercase() }
            "Album" -> compareBy({ it.album.lowercase() }, { it.discNumber ?: 0 }, { it.trackNumber ?: 0 })
            "Added" -> compareBy { it.modified }
            "Time" -> compareBy { it.durationMs }
            "Format" -> compareBy { it.quality }
            else -> compareBy { index.plays(it.path) }
        }
        if (desc) l.sortedWith(cmp.reversed()) else l.sortedWith(cmp)
    }
    val maxPlays = (shown.maxOfOrNull { index.plays(it.path) } ?: 1).coerceAtLeast(1)
    val title = if (favoritesOnly) "Favourites" else "Tracks"
    RichListPage(if (favoritesOnly) "favourites_page" else "tracks_page") {
        item("head") {
            Column(Modifier.padding(top = 34.dp)) {
                RichTitle(title, "${grouped(base.size)} ${if (favoritesOnly) "loved" else "in library"}") {
                    RButton("Play ${grouped(shown.size)}", { app.play(shown) }, icon = RichIcons.Play, kind = RKind.Primary, enabled = shown.isNotEmpty(), tag = "tracks_play")
                    RButton("Shuffle", { app.play(shown.shuffled()) }, icon = RichIcons.Shuffle, enabled = shown.isNotEmpty())
                }
                FlowRow(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FocusButton(focus.total, focusOpen) { focusOpen = !focusOpen }
                    focus.chips().forEach { (label, remove) -> RFilterChip(label, { FocusMemory.tracks = remove(focus) }, negative = label.startsWith("Not ")) }
                    if (!focus.empty) RButton("Save", { saveBookmark(app, if (favoritesOnly) "favourites" else "tracks", focus, fx) }, icon = RichIcons.Bookmark, height = 29.dp)
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                        MonoText("${grouped(shown.size)} of ${grouped(base.size)}", Modifier.padding(end = 10.dp), size = 11.sp)
                        RFilterField(filter, { filter = it }, "Filter tracks", tag = "tracks_filter")
                    }
                }
                if (focusOpen) FocusPanel(focus, { FocusMemory.tracks = it }, base, index, user, settings.folders, "tracks", Modifier.padding(top = 14.dp))
                // The selection bar.
                if (selected.isNotEmpty()) {
                    val sel = shown.filter { it.path in selected }
                    Row(
                        Modifier.padding(top = 14.dp).fillMaxWidth().height(42.dp).clip(RoundedCornerShape(9.dp)).background(c.inkFill).padding(horizontal = 12.dp)
                            .trackAnchor { barAnchor = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RCheck(true, Modifier.press({ selected = emptySet() }, label = "Clear selection"))
                        Body("${sel.size} selected", Modifier.padding(start = 10.dp).weight(1f), size = 13.sp, weight = FontWeight.SemiBold, color = c.onInkFill)
                        @Composable fun act(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tag: String, onClick: () -> Unit) {
                            Row(
                                Modifier.padding(start = 4.dp).height(28.dp).clip(RoundedCornerShape(6.dp)).background(c.onInkFill.copy(alpha = 0.10f)).press(onClick, label = label, tag = tag).padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(icon, null, tint = c.onInkFill, modifier = Modifier.size(13.dp))
                                Body(label, Modifier.padding(start = 6.dp), size = 12.sp, weight = FontWeight.Medium, color = c.onInkFill)
                            }
                        }
                        act(RichIcons.Play, "Play now", "sel_play") { app.play(sel) }
                        act(RichIcons.Right, "Play next", "sel_next") { app.queue(sel, fx, next = true) }
                        act(RichIcons.Plus, "Add to queue", "sel_queue") { app.queue(sel, fx, barAnchor) }
                        Box { act(RichIcons.Playlist, "Add to playlist", "sel_playlist") { menu = "playlist" }; if (menu == "playlist") PlaylistMenu(app, sel.map { it.path }, { menu = null }) }
                        Box { act(RichIcons.Tag, "Tag", "sel_tag") { menu = "tag" }; if (menu == "tag") TagMenu(app, { menu = null }, tracks = sel.map { it.path }) }
                        act(RichIcons.File, "File info", "sel_info") { sel.firstOrNull()?.let(onFileInfo) }
                        Box(Modifier.padding(start = 6.dp).size(26.dp).press({ selected = emptySet() }, label = "Clear selection"), contentAlignment = Alignment.Center) {
                            Icon(RichIcons.X, null, tint = c.onInkFill, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                // The table's header.
                RCard(Modifier.padding(top = 14.dp).fillMaxWidth(), radius = 11.dp) {
                    Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        RCheck(selected.isNotEmpty() && selected.size == shown.size, Modifier.press({ selected = if (selected.size == shown.size) emptySet() else shown.map { it.path }.toSet() }, label = "Select all"))
                        HeaderCell("#", Modifier.padding(start = 14.dp).width(30.dp), null, sort, desc, app)
                        HeaderCell("Title", Modifier.weight(2.2f), "Title", sort, desc, app)
                        HeaderCell("Artist", Modifier.weight(1.4f), "Artist", sort, desc, app)
                        HeaderCell("Album", Modifier.weight(1.4f), "Album", sort, desc, app)
                        if ("Format" in cols) HeaderCell("Format", Modifier.width(112.dp), "Format", sort, desc, app)
                        if ("Sample rate" in cols) HeaderCell("Rate", Modifier.width(70.dp), null, sort, desc, app)
                        if ("Tags" in cols) HeaderCell("Tags", Modifier.width(90.dp), null, sort, desc, app)
                        if ("Plays" in cols) HeaderCell("Plays", Modifier.width(96.dp), "Plays", sort, desc, app)
                        if ("Added" in cols) HeaderCell("Added", Modifier.width(84.dp), "Added", sort, desc, app)
                        HeaderCell("Time", Modifier.width(44.dp), "Time", sort, desc, app)
                        Spacer(Modifier.width(if (devices.phones.isNotEmpty()) 60.dp else 30.dp)) // The rows' buttons, so each name is over its column.
                    }
                }
            }
        }
        itemsIndexed(shown, key = { _, t -> t.path }) { i, t ->
            val sel = t.path in selected
            val playing = np?.key == t.path
            var anchor by remember { mutableStateOf<Offset?>(null) }
            Column(Modifier.fillMaxWidth().background(c.surface).border(androidx.compose.foundation.BorderStroke(1.dp, c.line), androidx.compose.ui.graphics.RectangleShape)) {
                HoverRow(Modifier.fillMaxWidth().height(46.dp).trackAnchor { anchor = it }, selected = sel, onClick = { app.play(shown, i) }, radius = 0.dp) { hovered ->
                    Row(Modifier.padding(horizontal = 14.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        RCheck(sel, Modifier.press({ selected = if (sel) selected - t.path else selected + t.path }, label = "Select ${t.title}", tag = "select_$i"))
                        MonoText(if (playing) "▶" else (i + 1).toString(), Modifier.padding(start = 14.dp).width(30.dp), color = if (playing) c.accent else c.mono)
                        Row(Modifier.weight(2.2f), verticalAlignment = Alignment.CenterVertically) {
                            Cover(t.art(), loader, 28.dp, radius = 3.dp)
                            Body(t.title, Modifier.padding(start = 10.dp, end = 8.dp), size = 13.sp, weight = FontWeight.SemiBold, color = if (playing) c.accent else c.ink)
                            if (index.plays(t.path) >= 20) RBadge("Pick")
                        }
                        Body(t.artist, Modifier.weight(1.4f).padding(end = 10.dp), size = 12.sp)
                        Body(t.album, Modifier.weight(1.4f).padding(end = 10.dp), size = 12.sp)
                        if ("Format" in cols) Row(Modifier.width(112.dp), verticalAlignment = Alignment.CenterVertically) {
                            val q = signalQuality(t, null, com.harmony.desktop.engine.EqConfig())
                            Box(Modifier.size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(q.color(c)))
                            Body(t.quality.replace("/", " · "), Modifier.padding(start = 6.dp), size = 12.sp, color = c.ink)
                        }
                        if ("Sample rate" in cols) MonoText(sampleRateLabel(t.sampleRate), Modifier.width(70.dp))
                        if ("Tags" in cols) Body(user.tags.filter { t.path in it.tracks }.joinToString { it.name }, Modifier.width(90.dp), size = 11.sp)
                        if ("Plays" in cols) Row(Modifier.width(96.dp), verticalAlignment = Alignment.CenterVertically) {
                            val n = index.plays(t.path)
                            MeterBar(n.toFloat() / maxPlays, Modifier.width(48.dp))
                            MonoText(n.toString(), Modifier.padding(start = 8.dp), color = c.ink)
                        }
                        if ("Added" in cols) MonoText(dateLabel(t.modified, "d MMM yyyy"), Modifier.width(84.dp))
                        MonoText(clock(t.durationMs), Modifier.width(44.dp))
                        if (devices.phones.isNotEmpty()) {
                            RIconButton(
                                RichIcons.Phone, "Play on phone", { app.playOnPhone(t, fx) },
                                size = 30.dp, iconSize = 15.dp, tag = "play_on_phone_$i",
                            )
                        }
                        val fav = t.path in favorites
                        Box(Modifier.size(30.dp).press({ app.toggleFavorite(t.path) }, label = if (fav) "Remove from favourites" else "Add to favourites"), contentAlignment = Alignment.Center) {
                            Icon(if (fav) RichIcons.HeartFilled else RichIcons.Heart, null, tint = if (fav) c.accent else if (hovered) c.ink else c.muted, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
        item("foot") {
            Row(Modifier.padding(top = 16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Body("Showing ${grouped(shown.size)} of ${grouped(base.size)}", Modifier.weight(1f), size = 12.sp)
                Body("Columns", Modifier.padding(end = 10.dp), size = 12.sp)
                OptionalColumns.forEach { col ->
                    RChip(col, col in chosen, {
                        val next = if (col in chosen) chosen - col else chosen + col
                        app.user.setPref("trackCols", OptionalColumns.filter { it in next }.joinToString(","))
                    }, Modifier.padding(start = 6.dp), tag = "col_$col")
                }
            }
            if (shown.isEmpty()) RichEmpty(if (favoritesOnly) RichIcons.Heart else RichIcons.Tracks, if (favoritesOnly) "No favourites yet" else "No tracks match", if (favoritesOnly) "Tap the heart on a song and it's kept here." else "Take a filter away, or clear Focus.")
        }
    }
}

@Composable
private fun HeaderCell(label: String, modifier: Modifier, key: String?, sort: String, desc: Boolean, app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val on = key != null && key == sort
    Row(
        modifier.then(if (key != null) Modifier.press({ if (on) app.user.setPref("trackSortDesc", !desc) else { app.user.setPref("trackSort", key); app.user.setPref("trackSortDesc", key == "Plays" || key == "Added") } }, label = "Sort by $label") else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MonoText(label.uppercase(), size = 9.sp, color = if (on) c.accent else c.mono)
        if (on) Icon(if (desc) RichIcons.Down else RichIcons.Up, null, tint = c.accent, modifier = Modifier.padding(start = 2.dp).size(11.dp))
    }
}

/** Composers: from the files' composer tags, which this library doesn't read yet; the page says so plainly. */
@Composable
fun ComposersPage(app: DesktopApp, loader: ImageLoader) {
    val nav = LocalNav.current
    RichPage(tag = "composers_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp)) {
            RichTitle("Composers", "0 in library")
            RichEmpty(RichIcons.Feather, "No composers in your files yet", "Composers come from the composer tags in your files. Album pages list the writers of each song from MusicBrainz in their Credits tab.", action = "Open albums", onAction = { nav.section(Section.ALBUMS) })
        }
    }
}

/** Works: compositions and their recordings, from MusicBrainz once the files say what they are. */
@Composable
fun WorksPage(app: DesktopApp, loader: ImageLoader) {
    val nav = LocalNav.current
    RichPage(tag = "works_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp)) {
            RichTitle("Works", "0 in library")
            RichEmpty(RichIcons.Scroll, "No works yet", "A work is a piece with every recording of it. Harmony groups them once your files carry work or composer tags.", action = "Open tracks", onAction = { nav.section(Section.SONGS) })
        }
    }
}

/** Playlists: yours, made from Tracks or album pages, played or opened. */
@Composable
fun PlaylistsPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val user by app.user.data.collectAsState()
    var open by remember { mutableStateOf<String?>(null) }
    val byPath = remember(index) { index.tracks.associateBy { it.path } }
    RichPage(tag = "playlists_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle("Playlists", "${user.playlists.size} made by you")
            if (user.playlists.isEmpty()) {
                RichEmpty(RichIcons.Playlist, "No playlists yet", "Select songs in Tracks, then Add to playlist. They're kept on this computer.", action = "Open tracks", onAction = { nav.section(Section.SONGS) })
                RMenuFieldCard { name -> app.user.addToPlaylist(name, emptyList()) }
            } else {
                Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                    Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        user.playlists.forEach { p ->
                            val songs = p.tracks.mapNotNull { byPath[it] }
                            HoverRow(Modifier.fillMaxWidth().height(58.dp), selected = open == p.name, onClick = { open = p.name }) {
                                Collage(songs.mapNotNull { s -> index.albumByKey[albumKey(s.album, s.albumArtist ?: s.artist)] }.distinctBy { it.key }, loader, 42.dp, Modifier.padding(start = 8.dp), radius = 4.dp)
                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                    Body(p.name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                    Body("${songs.size} songs · ${longDuration(songs.sumOf { it.durationMs })}", size = 12.sp)
                                }
                            }
                        }
                        RMenuFieldCard { name -> app.user.addToPlaylist(name, emptyList()); open = name }
                    }
                    val p = user.playlists.firstOrNull { it.name == open } ?: user.playlists.first()
                    val songs = p.tracks.mapNotNull { byPath[it] }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Heading(p.name, 23.sp, Modifier.weight(1f))
                            RButton("Play", { app.play(songs) }, icon = RichIcons.Play, kind = RKind.Primary, enabled = songs.isNotEmpty())
                            Spacer(Modifier.width(8.dp))
                            RButton("Delete", { app.user.update { d -> d.copy(playlists = d.playlists - p) }; open = null }, icon = RichIcons.X)
                        }
                        Column(Modifier.padding(top = 12.dp)) {
                            songs.forEachIndexed { i, t ->
                                HoverRow(Modifier.fillMaxWidth().height(44.dp), onClick = { app.play(songs, i) }) {
                                    MonoText((i + 1).toString(), Modifier.padding(start = 10.dp).width(28.dp))
                                    Cover(t.art(), loader, 28.dp, radius = 3.dp)
                                    Body(t.title, Modifier.padding(start = 10.dp).weight(1f), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                    Body(t.artist, Modifier.weight(1f), size = 12.sp)
                                    MonoText(clock(t.durationMs), Modifier.padding(end = 6.dp))
                                    SmallRound(RichIcons.X, "Remove", { app.user.update { d -> d.copy(playlists = d.playlists.map { if (it.name == p.name) it.copy(tracks = it.tracks - t.path) else it }) } }, 26.dp)
                                }
                            }
                            if (songs.isEmpty()) Body("Empty. Add songs from Tracks with Add to playlist.", Modifier.padding(top = 10.dp), size = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/** A field in a card: "New playlist", Enter makes it. */
@Composable
private fun RMenuFieldCard(onDone: (String) -> Unit) {
    RCard(Modifier.padding(top = 10.dp).width(300.dp)) { RMenuField("New playlist", onDone) }
}
