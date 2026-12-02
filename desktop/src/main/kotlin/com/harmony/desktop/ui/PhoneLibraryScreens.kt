package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Smartphone
import com.harmony.core.remote.LibrarySong
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.harmony.desktop.connect.PhoneRemote

/*
 * The phone's library, on the computer (the phone link): its songs, albums
 * and artists, as the phone has them. A click plays on the phone, with the
 * list it's in as its queue; "Play next" and "Add to queue" go into the
 * phone's queue. Covers come from the phone as the rows show.
 */

/** An album of the phone's library: its songs in disc and track order, and the song whose cover stands for it. */
internal class PhoneAlbum(val id: Long, val title: String, val artist: String, val songs: List<LibrarySong>, val cover: LibrarySong?)

internal fun phoneAlbums(songs: List<LibrarySong>): List<PhoneAlbum> = songs
    .groupBy { it.albumId }
    .map { (id, list) ->
        val ordered = list.sortedWith(compareBy({ it.disc ?: 0 }, { it.track ?: 0 }, { it.title.lowercase() }))
        PhoneAlbum(id, ordered.first().album, ordered.first().albumArtist ?: ordered.first().artist, ordered, ordered.firstOrNull { it.hasArt })
    }
    .sortedBy { it.title.lowercase() }

private enum class PhoneTab(val label: String) { SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists") }

/** The phone's song the phone plays now (its id), when the phone is shown in the player. */
@Composable
private fun playingOnPhone(app: DesktopApp): Long? {
    val np by app.deck.nowPlaying.collectAsState()
    val s = np ?: return null
    if (!s.onPhone) return null
    return s.key.substringAfterLast(':').toLongOrNull()
}

@Composable
fun PhoneLibraryPage(app: DesktopApp, loader: ImageLoader, onOpenAlbum: (Long) -> Unit, onOpenArtist: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    val lib by app.remote.library.collectAsState()
    val loading by app.remote.libraryLoading.collectAsState()
    var tab by remember { mutableStateOf(PhoneTab.SONGS) }
    var query by remember { mutableStateOf("") }
    val l = lib
    if (l == null) {
        EmptyState(
            "Your phone's library",
            if (loading) "Getting the list from your phone…"
            else "Play something on your phone with Harmony; while it plays near this computer, its library shows up here.",
        )
        return
    }
    val songs = l.library.songs
    val albums = remember(songs) { phoneAlbums(songs) }
    val q = query.trim().lowercase()
    val shown = remember(songs, q) {
        val sorted = songs.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.disc ?: 0 }, { it.track ?: 0 }))
        if (q.isEmpty()) sorted else sorted.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() }
    }
    Column(Modifier.fillMaxSize().testTag("phone_library")) {
        PageHeader(
            l.phoneName,
            listOf(count(songs.size, "song"), count(albums.size, "album"), if (l.linked) "plays on the phone" else "not linked now").joinToString(" · "),
        ) {
            SearchBox(query) { query = it; if (it.isNotBlank()) tab = PhoneTab.SONGS }
            ActionButton("Shuffle", Icons.Rounded.Shuffle, {
                if (shown.isNotEmpty() && l.linked) {
                    val ids = shown.map { it.id }.shuffled()
                    app.remote.playSongs(ids, 0)
                }
            })
            ActionButton("Play", Icons.Rounded.PlayArrow, { if (shown.isNotEmpty() && l.linked) app.remote.playSongs(shown.map { it.id }, 0) }, primary = true)
        }
        if (!l.linked) {
            Text(
                "Your phone isn't linked right now. Play something on it, near this computer, to play from here again.",
                fontSize = 13.sp, color = Color(0xFFF2B33D), modifier = Modifier.padding(start = 32.dp, bottom = 8.dp),
            )
        }
        Row(Modifier.padding(start = 28.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhoneTab.entries.forEach { t ->
                val on = t == tab
                Text(
                    t.label,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = if (on) Color.White else c.ink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) Accent.Purple else c.ink.copy(alpha = 0.05f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Tab) { tab = t }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .testTag("phone_tab_${t.name.lowercase()}"),
                )
            }
        }
        when (tab) {
            PhoneTab.SONGS -> PhoneSongList(app, loader, l, shown)
            PhoneTab.ALBUMS -> LazyVerticalGrid(
                GridCells.Adaptive(190.dp),
                contentPadding = PaddingValues(start = 28.dp, end = 28.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                items(albums, key = { it.id }) { a ->
                    PhoneAlbumCard(a, l, loader, onOpen = { onOpenAlbum(a.id) }, onPlay = { if (l.linked) app.remote.playSongs(a.songs.map { it.id }, 0) })
                }
            }
            PhoneTab.ARTISTS -> {
                val artists = remember(songs) {
                    songs.groupBy { it.albumArtist ?: it.artist }.map { (name, list) -> Triple(name, list.size, list.firstOrNull { it.hasArt }) }.sortedBy { it.first.lowercase() }
                }
                LazyVerticalGrid(
                    GridCells.Adaptive(170.dp),
                    contentPadding = PaddingValues(start = 28.dp, end = 28.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    items(artists, key = { it.first }) { (name, n, cover) ->
                        Column(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(role = Role.Button) { onOpenArtist(name) }
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ArtImage(cover?.let { s -> l.artUrl(s)?.let { Art.Url(it) } }, loader, CircleShape, Modifier.fillMaxWidth().aspectRatio(1f).border(2.dp, Brush.sweepGradient(Accent.Rim), CircleShape))
                            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                            Text(count(n, "song"), fontSize = 12.sp, color = c.muted)
                        }
                    }
                }
            }
        }
    }
}

/** One artist of the phone's library: their songs, played on the phone. */
@Composable
fun PhoneArtistPage(app: DesktopApp, loader: ImageLoader, artist: String, onBack: () -> Unit) {
    val lib by app.remote.library.collectAsState()
    val l = lib ?: return onBack()
    val songs = remember(l, artist) {
        l.library.songs.filter { (it.albumArtist ?: it.artist) == artist || it.artist == artist }
            .sortedWith(compareBy({ it.album.lowercase() }, { it.disc ?: 0 }, { it.track ?: 0 }))
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader(artist, "${count(songs.size, "song")} · on ${l.phoneName}", onBack = onBack) {
            ActionButton("Play", Icons.Rounded.PlayArrow, { if (l.linked && songs.isNotEmpty()) app.remote.playSongs(songs.map { it.id }, 0) }, primary = true)
        }
        PhoneSongList(app, loader, l, songs)
    }
}

/** One album of the phone's library. */
@Composable
fun PhoneAlbumPage(app: DesktopApp, loader: ImageLoader, albumId: Long, onBack: () -> Unit) {
    val c = LocalHarmonyColors.current
    val lib by app.remote.library.collectAsState()
    val l = lib ?: return onBack()
    val album = remember(l, albumId) { phoneAlbums(l.library.songs).firstOrNull { it.id == albumId } } ?: return onBack()
    val playing = playingOnPhone(app)
    Column(Modifier.fillMaxSize()) {
        PageHeader(album.title, null, onBack = onBack)
        Row(Modifier.fillMaxSize().padding(horizontal = 32.dp)) {
            Column(Modifier.width(300.dp)) {
                ArtImage(album.cover?.let { s -> l.artUrl(s)?.let { Art.Url(it) } }, loader, RoundedCornerShape(22.dp), Modifier.size(300.dp))
                Text(album.artist, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(top = 16.dp))
                Text(
                    listOfNotNull(album.songs.firstOrNull()?.year?.toString(), count(album.songs.size, "song"), formatTime(album.songs.sumOf { it.durationMs }), "on ${l.phoneName}").joinToString(" · "),
                    fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp),
                )
                album.songs.firstOrNull()?.quality?.let { Pill(it, Accent.Cyan, Modifier.padding(top = 10.dp)) }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Play on phone", Icons.Rounded.PlayArrow, { if (l.linked) app.remote.playSongs(album.songs.map { it.id }, 0) }, primary = true)
                    ActionButton("Play next", Icons.Rounded.PlaylistPlay, { if (l.linked) app.remote.playNext(album.songs.map { it.id }) })
                }
            }
            LazyColumn(Modifier.weight(1f).padding(start = 32.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(album.songs, key = { _, s -> s.id }) { i, s ->
                    val current = playing == s.id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (current) Accent.Purple.copy(alpha = 0.16f) else Color.Transparent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Button, enabled = l.linked) { app.remote.playSongs(album.songs.map { it.id }, i) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${s.track ?: i + 1}", fontSize = 13.sp, color = c.muted, modifier = Modifier.width(36.dp))
                        Text(s.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (current) Accent.PurpleLight else c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatTime(s.durationMs), fontSize = 12.sp, color = c.muted)
                    }
                }
            }
        }
    }
}

/** The phone's songs as rows: a click plays on the phone from there; hover for Play next and Add to queue. */
@Composable
private fun PhoneSongList(app: DesktopApp, loader: ImageLoader, l: PhoneRemote.Library, songs: List<LibrarySong>) {
    val c = LocalHarmonyColors.current
    val playing = playingOnPhone(app)
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("#" to 44.dp, "TITLE" to null, "ALBUM" to null, "QUALITY" to 120.dp, "TIME" to 56.dp).forEachIndexed { i, (t, w) ->
            Text(
                t, fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, color = c.muted,
                modifier = if (w != null) Modifier.width(w) else Modifier.weight(if (i == 1) 3f else 2f),
            )
        }
    }
    if (songs.isEmpty()) {
        Text("No songs match.", fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(start = 32.dp, top = 8.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("phone_songs"), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
        itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
            PhoneSongRow(i, s, l, loader, current = playing == s.id,
                onPlay = { app.remote.playSongs(songs.map { it.id }, i) },
                onNext = { app.remote.playNext(listOf(s.id)) },
                onAdd = { app.remote.addToQueue(listOf(s.id)) },
            )
        }
    }
}

@Composable
private fun PhoneSongRow(
    index: Int,
    song: LibrarySong,
    l: PhoneRemote.Library,
    loader: ImageLoader,
    current: Boolean,
    onPlay: () -> Unit,
    onNext: () -> Unit,
    onAdd: () -> Unit,
) {
    val c = LocalHarmonyColors.current
    val accent = if (c.dark) Accent.PurpleLight else Accent.Purple
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    current -> Accent.Purple.copy(alpha = if (c.dark) 0.14f else 0.09f)
                    hovered -> c.ink.copy(alpha = 0.045f)
                    else -> Color.Transparent
                },
            )
            .hoverable(hover)
            .pointerHoverIcon(if (l.linked) PointerIcon.Hand else PointerIcon.Default)
            .clickable(role = Role.Button, enabled = l.linked, onClickLabel = "Play on ${l.phoneName}", onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("phone_song_$index"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(44.dp)) {
            when {
                current -> Icon(Icons.Rounded.GraphicEq, contentDescription = "Playing on the phone", tint = accent, modifier = Modifier.size(18.dp))
                hovered && l.linked -> Icon(Icons.Rounded.PlayArrow, contentDescription = "Play on the phone", tint = c.ink, modifier = Modifier.size(18.dp))
                else -> Text("${index + 1}", fontSize = 13.sp, color = c.muted)
            }
        }
        Row(Modifier.weight(3f), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(l.artUrl(song)?.let { Art.Url(it) }, loader, RoundedCornerShape(8.dp), Modifier.size(42.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 12.dp)) {
                Text(song.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (current) accent else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, fontSize = 12.5.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            if (hovered && l.linked) {
                PhoneRowAction(Icons.Rounded.PlaylistPlay, "Play next on the phone", onNext)
                PhoneRowAction(Icons.Rounded.PlaylistAdd, "Add to the phone's queue", onAdd)
            }
        }
        Text(song.album, fontSize = 13.sp, color = c.ink.copy(alpha = if (hovered) 0.9f else 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(2f).padding(end = 12.dp))
        Box(Modifier.width(120.dp)) {
            song.quality?.let { Text(it, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = c.muted) }
        }
        Text(formatTime(song.durationMs), fontSize = 13.sp, color = c.muted, modifier = Modifier.width(56.dp))
    }
}

@Composable
private fun PhoneRowAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = c.ink.copy(alpha = 0.8f), modifier = Modifier.size(19.dp)) }
}

@Composable
private fun PhoneAlbumCard(a: PhoneAlbum, l: PhoneRemote.Library, loader: ImageLoader, onOpen: () -> Unit, onPlay: () -> Unit) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val lift by animateFloatAsState(if (hovered) 1f else 0f, tween(160))
    Column(
        Modifier
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Button, onClick = onOpen)
            .padding(4.dp),
    ) {
        Box(Modifier.graphicsLayer { translationY = -4.dp.toPx() * lift }) {
            ArtImage(a.cover?.let { s -> l.artUrl(s)?.let { Art.Url(it) } }, loader, RoundedCornerShape(14.dp), Modifier.fillMaxWidth().aspectRatio(1f))
            if (lift > 0.01f && l.linked) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .graphicsLayer { alpha = lift; translationY = 8.dp.toPx() * (1 - lift) }
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF9B78FF), Accent.PurpleDeep)))
                        .clickable(role = Role.Button, onClickLabel = "Play ${a.title} on the phone", onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp)) }
            }
        }
        Text(a.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
        Text("${a.artist} · ${count(a.songs.size, "song")}", fontSize = 12.5.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}
