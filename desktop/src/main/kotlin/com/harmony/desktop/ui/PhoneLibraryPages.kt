package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.remote.LibrarySong
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.connect.PhoneRemote
import com.harmony.desktop.player.Art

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

private fun PhoneRemote.Library.art(s: LibrarySong?): Art? = s?.let { artUrl(it) }?.let { Art.Url(it) }

/** Not linked now: said plainly, in amber, under the head. */
@Composable
private fun NotLinked(l: PhoneRemote.Library) {
    if (!l.linked) Text(
        "${l.phoneName} isn't linked right now. Play something on it, near this computer, to play from here again.",
        fontSize = 14.sp, color = Accent.Amber, modifier = Modifier.padding(top = 18.dp),
    )
}

/** Phone library (Figma "Phone library", "Phone albums", "Phone artists"). */
@Composable
fun PhoneLibraryPage(app: DesktopApp, loader: ImageLoader, onOpenAlbum: (Long) -> Unit, onOpenArtist: (String) -> Unit, onOpenConnect: () -> Unit) {
    val c = LocalHarmonyColors.current
    val lib by app.remote.library.collectAsState()
    val loading by app.remote.libraryLoading.collectAsState()
    var tab by remember { mutableStateOf(PhoneTab.SONGS) }
    var query by rememberSaveable { mutableStateOf("") }
    val l = lib
    if (l == null) {
        ScrollPage {
            PageTop("Devices", "Phone library")
            SurfaceCard(Modifier.padding(top = 26.dp), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 43.dp, vertical = 64.dp)) {
                Text("Your phone's music, here", fontSize = 35.sp, color = c.ink, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    if (loading) "Getting the list from your phone…"
                    else "Pair your phone in Connect, then play something on it with Harmony: while it plays near this computer, its library shows up here.",
                    fontSize = 17.sp, color = c.muted, modifier = Modifier.padding(top = 18.dp),
                )
                PillButton("Open Connect", onOpenConnect, modifier = Modifier.padding(top = 36.dp))
            }
        }
        return
    }
    val songs = l.library.songs
    val albums = remember(songs) { phoneAlbums(songs) }
    val all = remember(songs) { songs.sortedWith(compareBy({ it.artist.lowercase() }, { it.album.lowercase() }, { it.disc ?: 0 }, { it.track ?: 0 })) }
    val q = query.trim().lowercase()
    val sorted = remember(all, q) { if (q.isEmpty()) all else all.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() } }
    val playing = playingOnPhone(app)
    val head: @Composable () -> Unit = {
        PageTop("${l.phoneName}  /  Phone library", "Phone library")
        NotLinked(l)
        Row(Modifier.padding(top = 27.dp), verticalAlignment = Alignment.CenterVertically) {
            Segments(PhoneTab.entries, tab, { it.label }, { "phone_tab_${it.name.lowercase()}" }, { tab = it })
            Spacer(Modifier.weight(1f))
            PhoneSearch(query) { query = it; if (it.isNotBlank()) tab = PhoneTab.SONGS }
            Spacer(Modifier.width(12.dp))
            PillButton("Shuffle", { if (l.linked && sorted.isNotEmpty()) app.remote.playSongs(sorted.map { it.id }.shuffled(), 0) }, kind = PillKind.Tonal, enabled = l.linked && sorted.isNotEmpty(), height = 40.dp)
        }
    }
    when (tab) {
        PhoneTab.SONGS -> ListPage(tag = "phone_library") {
            item { head() }
            item { SongHeader("Playback on ${l.phoneName}") }
            if (sorted.isEmpty() && q.isNotEmpty()) item { Text("Nothing on ${l.phoneName} matches “${query.trim()}”.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 24.dp)) }
            itemsIndexed(sorted, key = { _, s -> s.id }) { i, s -> PhoneRow(app, loader, l, sorted, i, s, playing == s.id) }
        }
        PhoneTab.ALBUMS -> CardGrid("phone_library", { Row(Modifier.padding(bottom = 30.dp)) { androidx.compose.foundation.layout.Column { head() } } }) {
            items(albums, key = { it.id }) { a -> GridCard(l.art(a.cover), loader, a.title, a.artist, round = false) { onOpenAlbum(a.id) } }
        }
        PhoneTab.ARTISTS -> {
            val artists = remember(songs) {
                songs.groupBy { it.albumArtist ?: it.artist }.map { (name, list) -> Triple(name, list.size, list.firstOrNull { it.hasArt }) }.sortedBy { it.first.lowercase() }
            }
            CardGrid("phone_library", { Row(Modifier.padding(bottom = 30.dp)) { androidx.compose.foundation.layout.Column { head() } } }) {
                items(artists, key = { it.first }) { (name, n, cover) -> GridCard(l.art(cover), loader, name, count(n, "song"), round = true) { onOpenArtist(name) } }
            }
        }
    }
}

/** A phone song: a click plays it on the phone, with [list] as its queue. */
@Composable
private fun PhoneRow(app: DesktopApp, loader: ImageLoader, l: PhoneRemote.Library, list: List<LibrarySong>, i: Int, s: LibrarySong, current: Boolean) {
    TrackRow(
        loader, l.art(s), s.title, s.artist, s.album, s.durationMs.takeIf { it > 0 }, current,
        onClick = if (l.linked) { { app.remote.playSongs(list.map { it.id }, i) } } else null,
        menu = if (!l.linked) emptyList() else listOf(
            "Play on ${l.phoneName}" to { app.remote.playSongs(list.map { it.id }, i) },
            "Play next on the phone" to { app.remote.playNext(listOf(s.id)) },
            "Add to the phone's queue" to { app.remote.addToQueue(listOf(s.id)) },
        ),
        tag = "phone_song_$i",
    )
}

/** One album of the phone's library (Figma "Phone album"). */
@Composable
fun PhoneAlbumPage(app: DesktopApp, loader: ImageLoader, albumId: Long, onBack: () -> Unit) {
    val lib by app.remote.library.collectAsState()
    val latestOnBack by rememberUpdatedState(onBack)
    val l = lib
    val album = remember(l, albumId) { l?.let { phoneAlbums(it.library.songs).firstOrNull { a -> a.id == albumId } } }
    if (l == null || album == null) {
        LaunchedEffect(Unit) { latestOnBack() }
        return
    }
    val playing = playingOnPhone(app)
    ListPage(tag = "phone_album") {
        item { PageTopSized("${l.phoneName}  /  Phone library", album.title) }
        item { NotLinked(l) }
        item {
            val year = album.songs.firstNotNullOfOrNull { it.year }
            RecordHead(l.art(album.cover), loader, round = false, name = album.artist, detail = listOfNotNull(album.title, year?.toString()).joinToString(" · "), eyebrow = l.phoneName) {
                PillButton("Play on phone", { app.remote.playSongs(album.songs.map { it.id }, 0) }, enabled = l.linked)
                PillButton("Play next", { app.remote.playNext(album.songs.map { it.id }) }, kind = PillKind.Tonal, enabled = l.linked)
                PillButton("Back to phone library", onBack, kind = PillKind.Tonal)
            }
        }
        item { SectionTitle("Tracks on ${l.phoneName}", Modifier.padding(top = 50.dp, bottom = 22.dp)) }
        itemsIndexed(album.songs, key = { _, s -> s.id }) { i, s -> PhoneRow(app, loader, l, album.songs, i, s, playing == s.id) }
    }
}

/** One artist of the phone's library (Figma "Phone artist"). */
@Composable
fun PhoneArtistPage(app: DesktopApp, loader: ImageLoader, artist: String, onBack: () -> Unit) {
    val lib by app.remote.library.collectAsState()
    val latestOnBack by rememberUpdatedState(onBack)
    val l = lib
    if (l == null) {
        LaunchedEffect(Unit) { latestOnBack() }
        return
    }
    val songs = remember(l, artist) {
        l.library.songs.filter { (it.albumArtist ?: it.artist) == artist || it.artist == artist }
            .sortedWith(compareBy({ it.album.lowercase() }, { it.disc ?: 0 }, { it.track ?: 0 }))
    }
    val playing = playingOnPhone(app)
    ListPage(tag = "phone_artist") {
        item { PageTopSized("${l.phoneName}  /  Phone library", artist) }
        item { NotLinked(l) }
        item {
            RecordHead(l.art(songs.firstOrNull { it.hasArt }), loader, round = true, name = "On ${l.phoneName}", detail = count(songs.size, "song"), eyebrow = l.phoneName) {
                PillButton("Play on phone", { app.remote.playSongs(songs.map { it.id }, 0) }, enabled = l.linked && songs.isNotEmpty())
                PillButton("Back to phone library", onBack, kind = PillKind.Tonal)
            }
        }
        item { SectionTitle("Tracks on ${l.phoneName}", Modifier.padding(top = 50.dp, bottom = 22.dp)) }
        itemsIndexed(songs, key = { _, s -> s.id }) { i, s -> PhoneRow(app, loader, l, songs, i, s, playing == s.id) }
    }
}


/** Search the phone's songs: a small pill field in the head row. */
@Composable
private fun PhoneSearch(query: String, onChange: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    androidx.compose.foundation.layout.Box(
        Modifier
            .width(260.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(c.surface)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (query.isEmpty()) Text("Search the phone", fontSize = 14.sp, color = c.muted)
        BasicTextField(
            query, onChange, singleLine = true,
            textStyle = TextStyle(fontFamily = Inter, fontSize = 14.sp, color = c.ink),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.fillMaxWidth().typingField().testTag("phone_search"),
        )
    }
}
