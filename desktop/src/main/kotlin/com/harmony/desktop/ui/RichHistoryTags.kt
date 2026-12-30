package com.harmony.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.Listened
import com.harmony.desktop.TagDef
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HISTORY_DAY_FMT = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
private val HISTORY_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/**
 * History (Figma "History"): every song listened to, by day, on this computer
 * and on linked phones, with the day's numbers and where you listened.
 */
@Composable
fun HistoryPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val entries by app.history.entries.collectAsState()
    val user by app.user.data.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val days by app.listening.days.collectAsState()
    val phones = app.pairedPhones()
    var period by rememberSaveable { mutableStateOf("Last 7 days") }
    var device by remember { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val byPath = index.trackByPath
    val since = when (period) { "Today" -> today; "Last 7 days" -> today.minusDays(6); "Last 30 days" -> today.minusDays(29); else -> LocalDate.MIN }
    fun dayOf(e: Listened) = Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
    fun deviceOf(e: Listened) = e.phone?.let { phones[it] ?: "Phone" } ?: "This computer"
    val devices = remember(entries, phones) { entries.map(::deviceOf).distinct() }
    val shown = remember(entries, since, device, filter, phones) {
        entries.filter {
            dayOf(it) >= since &&
                (device == null || deviceOf(it) == device) &&
                (filter.isBlank() || it.title.contains(filter, true) || it.artist.contains(filter, true) || it.album.contains(filter, true))
        }
    }
    val groupedDays = remember(shown) { shown.groupBy(::dayOf).entries.toList() }
    val todays = remember(entries, today) { entries.filter { dayOf(it) == today } }
    val split = remember(shown, phones) {
        shown.groupBy(::deviceOf).mapValues { (_, l) -> l.sumOf { it.durationMs } }.entries.sortedByDescending { it.value }
    }
    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize().background(c.background).testTag("history_page")) {
        Column(Modifier.fillMaxSize().padding(horizontal = RichGutter).padding(top = 34.dp)) {
            val first = remember(entries) { entries.minOfOrNull { it.at } }
            RichTitle("History", "${grouped(entries.size)} songs" + (first?.let { " since ${dateLabel(it, "MMM yyyy")}" } ?: "")) {
                Body("Save new plays", size = 12.sp, color = c.ink)
                RToggle(user.flag("saveHistory", true), { app.user.setPref("saveHistory", it) }, tag = "history_save")
                RButton("Export", { exportHistory(app, entries, fx) }, icon = RichIcons.Download, kind = RKind.Outline, enabled = entries.isNotEmpty(), tag = "history_export")
            }
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RSelect(period, listOf("Today", "Last 7 days", "Last 30 days", "All time"), { period = it }, icon = RichIcons.Calendar)
                Spacer(Modifier.width(4.dp))
                RChip("All devices", device == null, { device = null }, tag = "history_all")
                devices.forEach { d -> RChip(d, device == d, { device = if (device == d) null else d }) }
                Spacer(Modifier.weight(1f))
                RFilterField(filter, { filter = it }, "Filter history", width = 200.dp, tag = "history_filter")
            }
            if (entries.isEmpty()) {
                RichEmpty(RichIcons.History, "Nothing listened to yet", "Songs show up here once they've played for 30 seconds or half their length, on this computer or a linked phone.")
                return@Column
            }
            Row(Modifier.padding(top = 20.dp).weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 44.dp)) {
                        if (shown.isEmpty()) {
                            item(key = "empty") { RichEmpty(RichIcons.Search, "No songs match", "Try another period, device or filter.") }
                        }
                        groupedDays.forEach { (day, list) ->
                            item(key = "day_$day") {
                                val label = when (day) { today -> "Today · "; today.minusDays(1) -> "Yesterday · "; else -> "" } + day.format(HISTORY_DAY_FMT)
                                Row(Modifier.padding(top = 6.dp, bottom = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Heading(label, 17.sp, Modifier.weight(1f))
                                    MonoText("${list.size} ${if (list.size == 1) "PLAY" else "PLAYS"} · ${longDuration(list.sumOf { it.durationMs }).uppercase()}", size = 9.sp)
                                }
                            }
                            itemsIndexed(list, key = { idx, e -> "h_${day}_${e.at}_${e.path ?: e.title}_$idx" }) { idx, e ->
                                val isFirst = idx == 0
                                val isLast = idx == list.lastIndex
                                val shape = RoundedCornerShape(
                                    topStart = if (isFirst) 11.dp else 0.dp,
                                    topEnd = if (isFirst) 11.dp else 0.dp,
                                    bottomStart = if (isLast) 11.dp else 0.dp,
                                    bottomEnd = if (isLast) 11.dp else 0.dp,
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = if (isLast) 18.dp else 0.dp)
                                        .clip(shape)
                                        .background(c.surface)
                                        .border(1.dp, c.line, shape)
                                        .padding(top = if (isFirst) 4.dp else 0.dp, bottom = if (isLast) 4.dp else 0.dp),
                                ) {
                                    HistoryRow(app, loader, e, e.path?.let { byPath[it] }, deviceOf(e), idx == 0 && day == today && np?.title == e.title && np?.artist == e.artist)
                                }
                            }
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
                }
                // The day's numbers and where you listened.
                Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 44.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val log = days[today]
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Heading("Today", 17.sp)
                            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                Stat("PLAYS", (log?.plays ?: todays.size).toString())
                                val secs = log?.seconds?.toLong() ?: (todays.sumOf { it.durationMs } / 1000)
                                Stat("LISTENED", hoursMinutesShort(secs))
                            }
                            val byHour = remember(todays) { IntArray(24).also { h -> todays.forEach { e -> h[Instant.ofEpochMilli(e.at).atZone(zone).hour]++ } } }
                            val max = byHour.max().coerceAtLeast(1)
                            Row(Modifier.padding(top = 16.dp).fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                                byHour.forEach { n -> Box(Modifier.weight(1f).fillMaxHeight(if (n == 0) 0.03f else 0.15f + 0.85f * n / max).clip(RoundedCornerShape(1.dp)).background(if (n == 0) c.line else c.accentFill)) }
                            }
                            Row(Modifier.padding(top = 4.dp).fillMaxWidth()) { listOf("00", "06", "12", "18").forEach { MonoText(it, Modifier.weight(1f), size = 9.sp) } }
                        }
                    }
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Heading("Where you listened", 17.sp)
                            val total = split.sumOf { it.value }.coerceAtLeast(1)
                            split.forEach { (d, ms) ->
                                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (d == "This computer") RichIcons.Monitor else RichIcons.Phone, null, tint = c.ink, modifier = Modifier.size(14.dp))
                                    Body(d, Modifier.padding(start = 8.dp).weight(1f), size = 13.sp, color = c.ink)
                                    Body(longDuration(ms), size = 12.sp)
                                }
                                MeterBar(ms.toFloat() / total, Modifier.padding(top = 6.dp).fillMaxWidth(), height = 3.dp)
                            }
                        }
                    }
                    RCard(Modifier.fillMaxWidth(), fill = c.selected, stroke = c.selected) {
                        Column(Modifier.padding(18.dp)) {
                            Body("What counts as a play", size = 13.sp, weight = FontWeight.SemiBold, color = c.accent)
                            Body("A song counts after 30 seconds or half its length. Playing it again moves it to the top. Phone plays sync here when the phone is linked.", Modifier.padding(top = 6.dp), size = 12.sp, color = c.ink, maxLines = 5, lineHeight = 18.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun hoursMinutesShort(seconds: Long): String {
    val m = seconds / 60
    return if (m >= 60) "${m / 60} h ${m % 60}" else "$m min"
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        MonoText(label, size = 9.sp)
        Heading(value, 26.sp)
    }
}

@Composable
private fun HistoryRow(app: DesktopApp, loader: ImageLoader, e: Listened, track: LocalTrack?, device: String, playing: Boolean) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val fx = LocalPlayerFx.current
    var menu by remember { mutableStateOf<String?>(null) }
    val time = Instant.ofEpochMilli(e.at).atZone(ZoneId.systemDefault()).toLocalTime().format(HISTORY_TIME_FMT)
    HoverRow(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp), selected = menu != null, onClick = { track?.let { app.play(listOf(it)) } }) {
        MonoText(time, Modifier.padding(start = 10.dp).width(44.dp))
        Cover(track?.art() ?: e.artUrl?.let { Art.Url(it) }, loader, 34.dp, radius = 4.dp)
        Column(Modifier.padding(start = 12.dp).weight(1.3f)) {
            Body(plainTitle(e.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body(e.artist, size = 12.sp)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (e.phone == null) RichIcons.Monitor else RichIcons.Phone, null, tint = c.muted, modifier = Modifier.size(13.dp))
            Body(device, Modifier.padding(start = 6.dp), size = 12.sp)
        }
        MeterBar(1f, Modifier.width(56.dp), height = 3.dp)
        Box(Modifier.width(78.dp).padding(start = 10.dp)) { if (playing) RBadge("Playing", accent = true) }
        Box {
            Box(Modifier.padding(end = 8.dp).size(30.dp).clip(RoundedCornerShape(7.dp)).background(c.soft).press({ menu = "more" }, label = "More for ${e.title}"), contentAlignment = Alignment.Center) {
                Icon(RichIcons.More, null, tint = c.ink, modifier = Modifier.size(15.dp))
            }
            if (menu == "more") RMenu({ menu = null }, IntOffset(-190, 34)) {
                if (track != null) {
                    RMenuItem("Play now", RichIcons.Play) { app.play(listOf(track)); menu = null }
                    RMenuItem("Add to queue", RichIcons.Plus) { app.queue(listOf(track), fx); menu = null }
                    RMenuItem("Add to playlist", RichIcons.Playlist) { menu = "playlist" }
                    RMenuItem("Go to album", RichIcons.Disc) { menu = null; nav.album(track.album, track.albumArtist ?: track.artist) }
                }
                RMenuItem("Go to artist", RichIcons.User) { menu = null; nav.artist(e.artist.split(Regex(""",|&| feat""")).first().trim()) }
                RMenuItem("Remove from history", RichIcons.Ban, danger = true) { app.history.remove(e); menu = null }
            }
            if (menu == "playlist" && track != null) PlaylistMenu(app, listOf(track.path), { menu = null }, IntOffset(-190, 34))
        }
    }
}

/** Writes the history to a CSV file the person picks. */
private fun exportHistory(app: DesktopApp, entries: List<Listened>, fx: PlayerFx) {
    val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Export history", java.awt.FileDialog.SAVE).apply { file = "harmony-history.csv"; isVisible = true }
    val name = dialog.file ?: return
    val out = java.io.File(dialog.directory, if (name.endsWith(".csv")) name else "$name.csv")
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    runCatching {
        out.writeText("played_at,title,artist,album,seconds,device\n" + entries.joinToString("\n") { e ->
            listOf(Instant.ofEpochMilli(e.at).toString(), q(e.title), q(e.artist), q(e.album), (e.durationMs / 1000).toString(), q(e.phone?.let { app.pairedPhones()[it] ?: "Phone" } ?: "This computer")).joinToString(",")
        })
    }.onSuccess { fx.toast("Saved ${entries.size} songs to ${out.name}", RichIcons.Download) }
        .onFailure { fx.toast("Couldn't save the file", RichIcons.X) }
}

/** The eight tag colours, in order of creation. */
fun tagTone(i: Int, c: HarmonyColors): Color = listOf(
    Color(0xFF6B3FA0), Color(0xFFC0392B), Color(0xFFC0702A), Color(0xFF2E8B57),
    Color(0xFF34495E), Color(0xFFA03D6B), Color(0xFFC8962E), Color(0xFF2F7F8F),
)[((i % 8) + 8) % 8].let { if (c.dark) lerpColor(it, Color.White, 0.25f) else it }

/**
 * Tags (Figma "Tags"): your tags on the left; the one picked on the right with
 * its albums, tracks and artists. A "genre:" place shows that genre the same way.
 */
@Composable
fun TagsPage(app: DesktopApp, loader: ImageLoader, initial: String? = null) {
    val c = LocalHarmonyColors.current
    val user by app.user.data.collectAsState()
    if (initial?.startsWith("genre:") == true) {
        GenreView(app, loader, initial.removePrefix("genre:"))
        return
    }
    var picked by remember(initial) { mutableStateOf(initial ?: user.tags.firstOrNull()?.name) }
    var adding by remember { mutableStateOf(false) }
    val tag = user.tags.firstOrNull { it.name == picked } ?: user.tags.firstOrNull()
    RichPage(tag = "tags_page") {
        Row(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            Column(Modifier.width(250.dp)) {
                Row(verticalAlignment = Alignment.Bottom) { Heading("Tags", 36.sp); MonoText(user.tags.size.toString(), Modifier.padding(start = 8.dp, bottom = 8.dp), size = 11.sp) }
                Box(Modifier.padding(top = 14.dp)) {
                    RButton("New tag", { adding = true }, Modifier.fillMaxWidth(), icon = RichIcons.Plus, tag = "tag_new")
                    if (adding) RMenu({ adding = false }) { RMenuField("Name the tag") { n -> if (app.user.addTag(n)) picked = n.trim(); adding = false } }
                }
                if (user.tags.isNotEmpty()) RCard(Modifier.padding(top = 14.dp).fillMaxWidth()) {
                    Column(Modifier.padding(6.dp)) {
                        user.tags.forEach { t ->
                            HoverRow(Modifier.fillMaxWidth().height(52.dp), selected = t == tag, onClick = { picked = t.name }) {
                                Box(Modifier.padding(start = 10.dp).size(8.dp).clip(CircleShape).background(tagTone(t.color, c)))
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Body(t.name, size = 13.sp, weight = FontWeight.SemiBold, color = if (t == tag) c.accent else c.ink)
                                    Body(listOfNotNull(t.albums.size.takeIf { it > 0 }?.let { "$it albums" }, t.tracks.size.takeIf { it > 0 }?.let { "$it tracks" }, t.artists.size.takeIf { it > 0 }?.let { "$it artists" }).joinToString(" · ").ifBlank { "Empty" }, size = 11.sp)
                                }
                            }
                        }
                    }
                }
                Body("Tags work across albums, tracks and artists. Use them in Focus on any page.", Modifier.padding(top = 12.dp), size = 12.sp, maxLines = 3)
            }
            Spacer(Modifier.width(26.dp))
            Column(Modifier.weight(1f)) {
                if (tag == null) RichEmpty(RichIcons.Tag, "No tags yet", "Make a tag, then add albums, tracks or artists to it from their menus. Tags show up in Focus everywhere.", action = "New tag", onAction = { adding = true })
                else TagDetail(app, loader, tag) { picked = it }
            }
        }
    }
}

@Composable
private fun TagDetail(app: DesktopApp, loader: ImageLoader, tag: TagDef, onRenamed: (String?) -> Unit) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val user by app.user.data.collectAsState()
    var show by remember(tag.name) { mutableStateOf(0) }
    var menu by remember { mutableStateOf<String?>(null) }
    val albums = remember(tag.albums, index) { tag.albums.mapNotNull { index.albumByKey[it] } }
    val tracks = remember(tag.tracks, index) { tag.tracks.mapNotNull { index.trackByPath[it] } }
    val artists = remember(tag.artists) { tag.artists.toList() }
    val all = remember(albums, tracks, artists, index) {
        (albums.flatMap { it.tracks } + tracks + artists.flatMap { index.tracksBy(it) }).distinctBy { it.path }
    }
    val allPaths = remember(all) { all.mapTo(HashSet(all.size)) { it.path } }
    val playlists = remember(user.playlists, allPaths) { user.playlists.count { p -> p.tracks.any { it in allPaths } } }
    RCard(Modifier.fillMaxWidth(), fill = c.headerWash) {
        Row(Modifier.padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Collage(albums.ifEmpty { all.mapNotNull { t -> index.albumByKey[albumKey(t.album, t.albumArtist ?: t.artist)] }.distinct() }, loader, 104.dp)
            Column(Modifier.padding(start = 22.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(tagTone(tag.color, c)))
                    MonoText("TAG", Modifier.padding(start = 6.dp), size = 10.sp, color = c.accent)
                }
                Heading(tag.name, 36.sp, Modifier.padding(top = 2.dp))
                Body("${albums.size} albums · ${all.size} tracks · ${artists.size} artists · $playlists playlists · ${longDuration(all.sumOf { it.durationMs })}", Modifier.padding(top = 2.dp), size = 13.sp)
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RButton("Play", { app.play(all) }, icon = RichIcons.Play, kind = RKind.Primary, enabled = all.isNotEmpty(), tag = "tag_play")
                    RButton("Shuffle", { app.play(all.shuffled()) }, icon = RichIcons.Shuffle, enabled = all.isNotEmpty())
                    RButton("Start radio", {
                        val s = all.firstOrNull() ?: return@RButton
                        app.play(listOf(s) + radioPicks(index, s, all.map { it.path }.toSet(), 30)); fx.toast("Radio from ${tag.name}", RichIcons.Radio)
                    }, icon = RichIcons.Radio, enabled = all.isNotEmpty())
                    Box {
                        RButton("Edit tag", { menu = "edit" }, icon = RichIcons.Edit)
                        if (menu == "edit") RMenu({ menu = null }) {
                            RMenuField("Rename “${tag.name}”") { n ->
                                val name = n.trim()
                                if (name.isNotBlank() && user.tags.none { it.name.equals(name, true) }) {
                                    app.user.update { d -> d.copy(tags = d.tags.map { if (it.name == tag.name) it.copy(name = name) else it }) }
                                    onRenamed(name)
                                }
                                menu = null
                            }
                            RMenuItem("Next colour", RichIcons.Sparkles) { app.user.update { d -> d.copy(tags = d.tags.map { if (it.name == tag.name) it.copy(color = it.color + 1) else it }) } }
                        }
                    }
                    Box {
                        RIconButton(RichIcons.More, "More", { menu = "more" })
                        if (menu == "more") RMenu({ menu = null }) {
                            RMenuItem("Add to queue", RichIcons.Plus) { app.queue(all, fx); menu = null }
                            RMenuItem("Focus albums with this tag", RichIcons.Focus) { FocusMemory.albums = FocusState(tags = setOf(tag.name)); nav.section(Section.ALBUMS); menu = null }
                            RMenuItem("Delete tag", RichIcons.Ban, danger = true) {
                                app.user.update { d -> d.copy(tags = d.tags.filter { it.name != tag.name }) }
                                onRenamed(null); menu = null
                            }
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.padding(top = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RChip("Albums", show == 0, { show = 0 }, count = albums.size.toString(), tag = "tagtab_albums")
        RChip("Tracks", show == 1, { show = 1 }, count = tracks.size.toString(), tag = "tagtab_tracks")
        RChip("Artists", show == 2, { show = 2 }, count = artists.size.toString(), tag = "tagtab_artists")
        Spacer(Modifier.weight(1f))
        Body("Tagged recently first", size = 12.sp)
    }
    Box(Modifier.padding(top = 18.dp)) {
        when (show) {
            0 -> if (albums.isEmpty()) RichEmpty(RichIcons.Disc, "No albums with this tag", "Tag an album from its page or its menu.") else AlbumGrid(app, loader, albums.reversed()) { it.artist }
            1 -> if (tracks.isEmpty()) RichEmpty(RichIcons.Music, "No tracks with this tag", "Tag a song from its menu on an album page or in Tracks.") else Column {
                val reversedTracks = remember(tracks) { tracks.reversed() }
                reversedTracks.forEachIndexed { i, t ->
                    HoverRow(Modifier.fillMaxWidth().height(50.dp), onClick = { app.play(reversedTracks, i) }) {
                        Cover(t.art(), loader, 34.dp, Modifier.padding(start = 8.dp), radius = 4.dp)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                            Body("${t.artist} · ${t.album}", size = 12.sp)
                        }
                        MonoText(clock(t.durationMs), Modifier.padding(end = 12.dp))
                    }
                }
            }
            else -> if (artists.isEmpty()) RichEmpty(RichIcons.User, "No artists with this tag", "Tag an artist from the tag button on their page.") else
                CardRow(artists, cardWidth = 150.dp) { a, w -> ArtistCircle(a, "${index.albumsBy(a).size} albums", index.albumsBy(a).firstOrNull()?.cover?.art(), loader, { nav.artist(a) }, size = w, imageUrl = rememberArtistImage(app, a)) }
        }
    }
}

/** One genre: its albums, from the Genres page. */
@Composable
private fun GenreView(app: DesktopApp, loader: ImageLoader, genre: String) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val albums = index.albums.filter { it.genre?.let(LibraryIndex::normalizeGenre).equals(genre, true) }
    val family = GenreFamily.of(genre)
    RichPage(tag = "genre_view") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle(genre, "${albums.size} albums", eyebrow = "Genre · ${family.label}") {
                RButton("Play", { app.play(albums.flatMap { it.tracks }) }, icon = RichIcons.Play, kind = RKind.Primary, enabled = albums.isNotEmpty())
                RButton("Shuffle", { app.play(albums.flatMap { it.tracks }.shuffled()) }, icon = RichIcons.Shuffle, enabled = albums.isNotEmpty())
                RButton(family.label, { nav.genre(family) }, icon = RichIcons.Genres)
            }
            Spacer(Modifier.height(22.dp))
            if (albums.isEmpty()) RichEmpty(RichIcons.Genres, "No albums in $genre", "Albums show up here when their genre tag says $genre.")
            else AlbumGrid(app, loader, albums.sortedByDescending { it.plays }) { listOfNotNull(it.artist, it.year?.toString()).joinToString(" · ") }
        }
    }
}
