package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.remote.LibrarySong
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.Listened
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import kotlinx.coroutines.delay

/*
 * Search: a big field that grows into place as the page opens, suggestions
 * that change in it, and, before anything is typed, what you listened to
 * lately, on this computer and on your phone. Typing searches this
 * computer's library and the linked phone's.
 */

/** Where a history entry played: everything, this computer, or one phone. */
private sealed interface Where {
    data object Everywhere : Where
    data object Computer : Where
    data class Phone(val name: String) : Where
}

/** "Just now", "12 min ago", "3 h ago", "Yesterday", "4 days ago", then the date. */
internal fun agoText(at: Long, now: Long = System.currentTimeMillis()): String {
    val min = (now - at).coerceAtLeast(0) / 60_000
    return when {
        min < 1 -> "Just now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ago"
        min < 48 * 60 -> "Yesterday"
        min < 7 * 24 * 60 -> "${min / (24 * 60)} days ago"
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).format(java.util.Date(at))
    }
}

/** The history, with this computer's plays from before the history was kept. */
private fun recent(history: List<Listened>, plays: Map<String, com.harmony.desktop.PlayStat>, byPath: Map<String, LocalTrack>): List<Listened> {
    val seen = history.mapTo(HashSet()) { it.identity }
    val older = plays.entries.asSequence()
        .filter { it.key !in seen }
        .mapNotNull { (path, stat) -> byPath[path]?.let { t -> Listened(t.title, t.artist, t.album, t.durationMs, path = path, at = stat.lastPlayed) } }
    return (history + older).sortedByDescending { it.at }.take(60)
}

@Composable
fun SearchPage(app: DesktopApp, loader: ImageLoader, initialQuery: String, onOpenAlbum: (String, String) -> Unit, onOpenArtist: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    val all by app.tracks.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val history by app.history.entries.collectAsState()
    val plays by app.plays.stats.collectAsState()
    val lib by app.remote.library.collectAsState()
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var where by remember { mutableStateOf<Where>(Where.Everywhere) }
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }) }
    val covers = remember(all) { albumCovers(all) }
    val byPath = remember(all) { all.associateBy { it.path } }
    val q = query.trim().lowercase()
    val shown = remember(all, q) {
        if (q.isEmpty()) emptyList() else all.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() || q in (it.albumArtist ?: "").lowercase() }
    }
    val phoneShown = remember(lib, q) {
        val songs = lib?.library?.songs.orEmpty()
        if (q.isEmpty()) emptyList() else songs.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() }.take(50)
    }
    val recent = remember(history, plays, byPath) { recent(history, plays, byPath) }
    val phones = remember(recent) { recent.mapNotNull { it.phone }.distinct() }
    val filtered = remember(recent, where) {
        when (val w = where) {
            Where.Everywhere -> recent
            Where.Computer -> recent.filter { it.phone == null }
            is Where.Phone -> recent.filter { it.phone == w.name }
        }
    }

    // The page opens: the words rise in, the field grows to its width, the history follows.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
    fun stage(from: Float) = ((enter.value - from) / (1f - from)).coerceIn(0f, 1f)

    ListPage(tag = "search_list") {
        item {
            Column(Modifier.padding(top = 46.dp).graphicsLayer { alpha = stage(0f); translationY = (1f - stage(0f)) * 28.dp.toPx() }) {
                Mono("Search", c.accent)
                Text(
                    "What's stuck in your head?", fontSize = 56.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1,
                    modifier = Modifier.padding(top = 9.dp).testTag("page_title"),
                )
                Text(
                    "Search your favourite music: songs, albums and artists, on this computer and on your phone.",
                    fontSize = 17.sp, color = c.muted, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        item {
            val suggestions = remember(recent, all) {
                (recent.map { it.artist } + recent.map { it.title } + all.take(40).map { it.artist }).filter { it.isNotBlank() }.distinct().take(8)
            }
            BigSearchField(query, { query = it }, suggestions, Modifier.graphicsLayer {
                val p = stage(0.15f)
                alpha = p
                translationY = (1f - p) * 18.dp.toPx()
                scaleX = 0.86f + 0.14f * p
                scaleY = 0.92f + 0.08f * p
            })
        }
        if (q.isEmpty()) {
            item {
                Row(Modifier.padding(top = 50.dp, bottom = 18.dp).graphicsLayer { alpha = stage(0.35f) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionTitle("Recently played")
                        Text("Here and on your phone, newest first.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (recent.isNotEmpty()) {
                        val options = listOf<Where>(Where.Everywhere, Where.Computer) + phones.map { Where.Phone(it) }
                        Segments(
                            options, where,
                            { when (it) { Where.Everywhere -> "Everywhere"; Where.Computer -> "This computer"; is Where.Phone -> it.name } },
                            { when (it) { Where.Everywhere -> "history_all"; Where.Computer -> "history_pc"; is Where.Phone -> "history_phone" } },
                            { where = it },
                        )
                        if (history.isNotEmpty()) {
                            Spacer(Modifier.size(12.dp))
                            PillButton("Clear", { app.history.clear(); where = Where.Everywhere }, kind = PillKind.Surface, height = 36.dp, tag = "history_clear")
                        }
                    }
                }
            }
            if (filtered.isEmpty()) {
                item {
                    SurfaceCard(Modifier.fillMaxWidth().graphicsLayer { alpha = stage(0.35f) }.testTag("history_empty"), padding = PaddingValues(horizontal = 32.dp, vertical = 40.dp)) {
                        Text("Nothing played yet", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                        Text(
                            "Songs you play on this computer or on your phone (linked, or through Connect) show up here.",
                            fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            } else {
                item { HistoryHeader() }
                itemsIndexed(filtered, key = { _, e -> e.identity + e.at }) { i, e ->
                    // Each row follows the one before it in.
                    val p = stage((0.4f + i * 0.05f).coerceAtMost(0.9f))
                    Box(Modifier.graphicsLayer { alpha = p; translationY = (1f - p) * 14.dp.toPx() }) {
                        HistoryRow(app, loader, e, i, byPath, covers, lib, np?.key, onOpenAlbum, onOpenArtist)
                    }
                }
            }
        } else {
            if (shown.isEmpty() && phoneShown.isEmpty()) {
                item { Text("Nothing matches “${query.trim()}”.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 40.dp).testTag("search_nothing")) }
            }
            if (shown.isNotEmpty()) {
                item { SongHeader("On this computer") }
                songRows(app, loader, shown, covers, np?.key, onOpenAlbum, onOpenArtist, onSend = { sending = it })
            }
            val l = lib
            if (l != null && phoneShown.isNotEmpty()) {
                item { SongHeader("On ${l.phoneName}") }
                itemsIndexed(phoneShown, key = { _, s -> "phone:${s.id}" }) { i, s ->
                    TrackRow(
                        loader, l.artUrl(s)?.let { Art.Url(it) }, s.title, s.artist, s.album, s.durationMs.takeIf { it > 0 }, false,
                        onClick = if (l.linked) { { app.remote.playSongs(phoneShown.map { it.id }, i) } } else null,
                        menu = if (!l.linked) emptyList() else listOf(
                            "Play on ${l.phoneName}" to { app.remote.playSongs(phoneShown.map { it.id }, i) },
                            "Play next on the phone" to { app.remote.playNext(listOf(s.id)) },
                            "Add to the phone's queue" to { app.remote.addToQueue(listOf(s.id)) },
                        ),
                        tag = "search_phone_$i",
                    )
                }
            }
        }
    }
}

/**
 * The search field: tall, rounded, the accent ring when focused, and a
 * suggestion in it ("Try “Daft Punk”") that changes every few seconds.
 */
@Composable
private fun BigSearchField(query: String, onChange: (String) -> Unit, suggestions: List<String>, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    var hint by remember { mutableIntStateOf(0) }
    LaunchedEffect(suggestions) {
        if (suggestions.size < 2) return@LaunchedEffect
        while (true) {
            delay(2_800)
            hint = (hint + 1) % suggestions.size
        }
    }
    val ring by animateColorAsState(if (focused) c.accent else c.line, tween(180))
    Row(
        modifier
            .padding(top = 30.dp)
            .widthIn(max = 820.dp)
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(c.surface)
            .border(if (focused) 2.dp else 1.dp, ring, RoundedCornerShape(32.dp))
            .padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyphs.Search, contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
        Box(Modifier.weight(1f).padding(start = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                AnimatedContent(
                    if (suggestions.isEmpty()) "Search your favourite music" else "Try “${suggestions[hint % suggestions.size]}”",
                    transitionSpec = {
                        (slideInVertically(tween(320)) { it / 2 } + fadeIn(tween(320))) togetherWith
                            (slideOutVertically(tween(240)) { -it / 2 } + fadeOut(tween(200)))
                    },
                    label = "hint",
                ) { Text(it, fontSize = 20.sp, color = c.muted, maxLines = 1) }
            }
            BasicTextField(
                query, onChange, singleLine = true,
                textStyle = TextStyle(fontFamily = Inter, fontSize = 20.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).typingField().onFocusChanged { focused = it.isFocused }.testTag("search"),
            )
        }
        if (query.isNotEmpty()) PillButton("Clear", { onChange("") }, kind = PillKind.Tonal, height = 40.dp, tag = "search_clear")
    }
}

@Composable
private fun HistoryHeader() {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 13.dp)) {
        val w = maxWidth
        Mono("Song", modifier = Modifier.padding(start = 16.dp))
        Mono("Played on", modifier = Modifier.padding(start = w * (AlbumColumn + 0.065f)))
        Mono("When", modifier = Modifier.align(Alignment.TopEnd).padding(end = 135.dp))
    }
}

/** A song from the history: played again where it can be (this computer, or the linked phone). */
@Composable
private fun HistoryRow(
    app: DesktopApp,
    loader: ImageLoader,
    e: Listened,
    i: Int,
    byPath: Map<String, LocalTrack>,
    covers: Map<String, LocalTrack>,
    lib: com.harmony.desktop.connect.PhoneRemote.Library?,
    nowKey: String?,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val local = e.path?.let(byPath::get)
        ?: if (e.phone != null) byPath.values.firstOrNull { it.title.equals(e.title, true) && it.artist.equals(e.artist, true) } else null
    // The phone's own song, while that phone's library is here and linked.
    val phoneSong: LibrarySong? = lib?.takeIf { it.linked && it.phoneName == e.phone }?.library?.songs?.let { songs ->
        songs.firstOrNull { it.id == e.phoneSongId && it.title == e.title } ?: songs.firstOrNull { it.title.equals(e.title, true) && it.artist.equals(e.artist, true) }
    }
    val art: Art? = when {
        e.phone == null && local != null -> Art.Local(covers[albumKey(local)] ?: local)
        phoneSong != null -> lib.artUrl(phoneSong)?.let { Art.Url(it) }
        e.artUrl != null -> Art.Url(e.artUrl)
        local != null -> Art.Local(covers[albumKey(local)] ?: local)
        else -> null
    }
    val playLocal: (() -> Unit)? = local?.let { t -> { app.player.playLocal(listOf(t), 0) } }
    val playPhone: (() -> Unit)? = phoneSong?.let { s -> { app.remote.playSongs(listOf(s.id), 0) } }
    val menu = buildList<Pair<String, () -> Unit>> {
        if (playPhone != null && phoneSong != null) {
            add("Play on ${e.phone}" to playPhone)
            add("Play next on the phone" to { app.remote.playNext(listOf(phoneSong.id)); Unit })
            add("Add to the phone's queue" to { app.remote.addToQueue(listOf(phoneSong.id)); Unit })
        }
        if (local != null && playLocal != null) {
            add("Play on this computer" to playLocal)
            add("Go to album" to { onOpenAlbum(local.album, local.albumArtist ?: local.artist) })
            add("Go to artist" to { onOpenArtist(local.albumArtist ?: local.artist) })
        }
    }
    TrackRow(
        loader, art, e.title, e.artist,
        (e.phone ?: "This computer") + (if (e.album.isNotBlank()) " · ${e.album}" else ""),
        null,
        current = nowKey != null && (nowKey == e.path),
        onClick = if (e.phone != null) playPhone ?: playLocal else playLocal,
        menu = menu,
        tag = "history_$i",
        timeText = agoText(e.at),
    )
}
