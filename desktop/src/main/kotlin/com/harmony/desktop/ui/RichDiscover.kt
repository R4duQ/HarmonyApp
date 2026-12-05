package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A birthday or a release anniversary this week. */
private data class Anniversary(val kind: String, val name: String, val date: LocalDate, val years: Int, val album: AlbumEntry?, val artist: String)

/** How long ago, in months or years: "14 months", "2 years". */
internal fun monthsAgo(at: Long, now: Long = System.currentTimeMillis()): String {
    val months = ((now - at) / (30.4 * 86_400_000)).toInt()
    return if (months >= 24) "${months / 12} years" else "$months months"
}

/** "Added 3 days ago", "Added 2 weeks ago", "Added last month". */
internal fun addedAgo(at: Long, now: Long = System.currentTimeMillis()): String {
    val days = ((now - at) / 86_400_000).toInt()
    return "Added " + when {
        days <= 0 -> "today"
        days == 1 -> "yesterday"
        days < 7 -> "$days days ago"
        days < 14 -> "1 week ago"
        days < 31 -> "${days / 7} weeks ago"
        days < 62 -> "last month"
        days < 365 -> "${days / 30} months ago"
        days < 730 -> "a year ago"
        else -> "${days / 365} years ago"
    }
}

/**
 * Discover (Figma "Discover"): your library from new angles: this week's
 * birthdays and anniversaries, the artists who share songs, albums you've
 * stopped playing, new ones never played, deep cuts and a random handful.
 */
@Composable
fun DiscoverPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    var seed by remember { mutableIntStateOf(LocalDate.now().toEpochDay().toInt()) }
    val now = System.currentTimeMillis()
    RichPage(tag = "discover_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle("Discover", eyebrow = "Your library, from new angles") {
                RButton("New picks", { seed++ }, icon = RichIcons.Shuffle, tag = "discover_new")
            }
            if (index.albums.isEmpty()) {
                RichEmpty(RichIcons.Compass, "Nothing to discover yet", "Add a music folder and Discover finds anniversaries, forgotten albums and deep cuts in it.", action = "Music folders", onAction = { nav.section(Section.FOLDERS) })
                return@Column
            }
            // This week: birthdays and release anniversaries from MusicBrainz.
            val week by produceState<List<Anniversary>>(emptyList(), index) {
                val online = app.online ?: return@produceState
                val today = LocalDate.now()
                fun near(d: LocalDate): Int? {
                    val thisYear = runCatching { d.withYear(today.year) }.getOrNull() ?: return null
                    val diff = java.time.temporal.ChronoUnit.DAYS.between(thisYear, today)
                    return if (diff in -3..3) (today.year - d.year) else null
                }
                val found = mutableListOf<Anniversary>()
                index.artists.sortedByDescending { index.artistPlays(it) }.take(16).forEach { a ->
                    val born = runCatching { online.artist(a) }.getOrNull()?.born?.substringBefore(',')
                    val d = born?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    if (d != null) near(d)?.let { y -> found += Anniversary("BORN", a, d, y, index.albumsBy(a).firstOrNull(), a) }
                }
                index.albums.sortedByDescending { it.plays }.take(16).forEach { al ->
                    val date = runCatching { online.release(al.artist, al.title) }.getOrNull()?.date
                    val d = date?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    if (d != null) near(d)?.let { y -> if (y > 0) found += Anniversary("RELEASED", al.title, d, y, al, al.artist) }
                }
                value = found.sortedBy { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it.date.withYear(today.year), today)) }.take(2)
            }
            if (week.isNotEmpty()) {
                DiscoverHeader(RichIcons.Calendar, "This week in your library", "Birthdays and anniversaries from MusicBrainz dates", Modifier.padding(top = 30.dp))
                Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    week.forEach { w -> AnniversaryCard(app, loader, w, Modifier.weight(1f)) }
                    if (week.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            // Collaborations: artists who share songs.
            val pairs = remember(index) {
                index.tracks.flatMap { t -> val main = t.albumArtist ?: t.artist.split(Regex(""",|&| x | feat\.? """, RegexOption.IGNORE_CASE)).first().trim(); index.featured(t).map { f -> Triple(main, f, t) } }
                    .filter { !it.first.equals(it.second, true) }
                    .groupBy { listOf(it.first, it.second).sortedBy { s -> s.lowercase() }.joinToString("\u0000") }
                    .values.sortedByDescending { it.size }
            }
            if (pairs.isNotEmpty()) {
                DiscoverHeader(RichIcons.Users, "Collaborations in your library", "Artists who share tracks, from your credits", Modifier.padding(top = 38.dp), action = "Play all ${pairs.size}") {
                    app.play(pairs.flatMap { p -> p.map { it.third } }.distinctBy { it.path })
                }
                CardRow(pairs, Modifier.padding(top = 16.dp), cardWidth = 190.dp, gap = 14.dp) { p, w ->
                    val (a, b, first) = p.first()
                    val album = p.groupingBy { it.third.album }.eachCount().maxByOrNull { it.value }?.key ?: first.album
                    RCard(Modifier.width(w).press({ app.play(p.map { it.third }) }, label = "$a and $b")) {
                        Column(Modifier.padding(14.dp)) {
                            Box(Modifier.height(44.dp).width(80.dp)) {
                                PersonAvatar(app, a, 44.dp, index.albumsBy(a).firstOrNull()?.cover?.art())
                                Box(Modifier.offset(x = 32.dp).size(46.dp).clip(CircleShape).background(c.surface).padding(1.dp)) { PersonAvatar(app, b, 44.dp, index.albumsBy(b).firstOrNull()?.cover?.art()) }
                            }
                            Body(a, Modifier.padding(top = 10.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                            Body("& $b", size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                            Body("${p.size} track${if (p.size == 1) "" else "s"} · $album", Modifier.padding(top = 2.dp), size = 11.sp)
                        }
                    }
                }
            }
            // Not played in over a year.
            val yearAgo = now - 365L * 86_400_000
            val forgotten = index.albums.filter { it.lastPlayed in 1 until yearAgo }.sortedByDescending { it.plays }
            if (forgotten.isNotEmpty()) {
                DiscoverHeader(RichIcons.Clock, "Not played in over a year", "${forgotten.size} albums · sorted by how much you used to play them", Modifier.padding(top = 38.dp))
                CardRow(forgotten, Modifier.padding(top = 16.dp)) { a, w -> AlbumCard(a.title, "${a.artist} · ${monthsAgo(a.lastPlayed)}", a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) }) }
            }
            // Added but never played.
            val fresh = index.albums.filter { it.plays == 0 }.sortedByDescending { it.added }
            if (fresh.isNotEmpty()) {
                DiscoverHeader(RichIcons.Sparkles, "Added but never played", "Recent additions waiting for a first listen", Modifier.padding(top = 38.dp))
                CardRow(fresh, Modifier.padding(top = 16.dp)) { a, w ->
                    AlbumCard(a.title, addedAgo(a.added), a.cover.art(), loader, { nav.album(a) }, width = w, badge = if (now - a.added < 7L * 86_400_000) "New" else null, onPlay = { app.play(a.tracks) })
                }
            }
            // Deep cuts: songs by the artists you play most that you've hardly played.
            val loved = index.artists.sortedByDescending { index.artistPlays(it) }.filter { index.artistPlays(it) > 0 }.take(8)
            val cuts = remember(index, seed) {
                val rnd = java.util.Random(seed.toLong())
                loved.flatMap { a -> index.tracksBy(a).filter { index.plays(it.path) <= 1 }.shuffled(rnd).take(2) }.distinctBy { it.path }.take(6)
            }
            if (cuts.isNotEmpty()) {
                DiscoverHeader(RichIcons.Star, "Deep cuts from artists you love", "Tracks from your top artists you have played once or never", Modifier.padding(top = 38.dp), action = "Play all") { app.play(cuts) }
                Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    cuts.chunked(3).take(2).forEach { col ->
                        RCard(Modifier.weight(1f)) {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                col.forEach { t -> DeepCutRow(app, loader, t, cuts, index.plays(t.path)) }
                            }
                        }
                    }
                    if (cuts.size <= 3) Spacer(Modifier.weight(1f))
                }
            }
            // A random handful.
            val random = remember(index, seed) { index.albums.shuffled(java.util.Random(seed * 31L + 7)).take(12) }
            DiscoverHeader(RichIcons.Shuffle, "Random albums", "A fresh handful each time you open this page", Modifier.padding(top = 38.dp), action = "Shuffle again", button = true) { seed++ }
            CardRow(random, Modifier.padding(top = 16.dp)) { a, w ->
                AlbumCard(a.title, listOfNotNull(a.artist, a.year?.toString() ?: if (a.compilation) "compilation" else null).joinToString(" · "), a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) })
            }
        }
    }
}

/** A section title with its icon in a lilac square and a line under it. */
@Composable
private fun DiscoverHeader(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, action: String? = null, button: Boolean = false, onAction: () -> Unit = {}) {
    val c = LocalHarmonyColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(c.selected), contentAlignment = Alignment.Center) { Icon(icon, null, tint = c.accent, modifier = Modifier.size(15.dp)) }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Heading(title, 21.sp)
            Body(subtitle, size = 12.sp)
        }
        if (action != null) if (button) RButton(action, onAction, icon = RichIcons.Shuffle, height = 34.dp) else RLink(action, onAction)
    }
}

@Composable
private fun AnniversaryCard(app: DesktopApp, loader: ImageLoader, w: Anniversary, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val today = LocalDate.now()
    val thisYear = w.date.withYear(today.year)
    val dayDiff = java.time.temporal.ChronoUnit.DAYS.between(thisYear, today).toInt()
    val whenLabel = when (dayDiff) { 0 -> "TODAY"; 1 -> "YESTERDAY"; -1 -> "TOMORROW"; else -> if (dayDiff > 0) "$dayDiff DAYS AGO" else "IN ${-dayDiff} DAYS" }
    val date = w.date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)).uppercase()
    RCard(modifier) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            if (w.kind == "BORN") PersonAvatar(app, w.name, 96.dp, w.album?.cover?.art())
            else Cover(w.album?.cover?.art(), loader, 96.dp, radius = 6.dp)
            Column(Modifier.padding(start = 18.dp).weight(1f)) {
                MonoText("${w.kind} $date · $whenLabel", size = 9.sp, color = c.accent)
                SerifTitle(if (w.kind == "BORN") "${w.name} turns ${w.years}" else "${w.name} turns ${w.years}", 26.sp, Modifier.padding(top = 4.dp), maxLines = 1)
                val detail = if (w.kind == "BORN") {
                    val albums = index.albumsBy(w.artist).size
                    "$albums album${if (albums == 1) "" else "s"} and ${index.tracksBy(w.artist).size} tracks in your library."
                } else {
                    val last = w.album?.lastPlayed ?: 0
                    "${w.artist} · ${w.album?.tracks?.size ?: 0} tracks. " + if (last > 0) "Last played ${agoLabel(last)}." else "You haven't played it here yet."
                }
                Body(detail, Modifier.padding(top = 4.dp), size = 12.sp, maxLines = 2)
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val songs = if (w.kind == "BORN") index.tracksBy(w.artist).sortedByDescending { index.plays(it.path) } else w.album?.tracks.orEmpty()
                    RButton(if (w.kind == "BORN") "Play ${w.artist}" else "Play album", { app.play(songs) }, icon = RichIcons.Play, kind = RKind.Primary, height = 34.dp, enabled = songs.isNotEmpty())
                    RButton("Radio", {
                        val s = songs.firstOrNull() ?: return@RButton
                        app.play(listOf(s) + radioPicks(index, s, setOf(s.path), 30))
                    }, icon = RichIcons.Radio, height = 34.dp)
                    if (w.kind != "BORN" && w.album != null) RLink("Open", { nav.album(w.album) })
                }
            }
        }
    }
}

@Composable
private fun DeepCutRow(app: DesktopApp, loader: ImageLoader, t: LocalTrack, all: List<LocalTrack>, plays: Int) {
    val c = LocalHarmonyColors.current
    HoverRow(Modifier.fillMaxWidth().height(54.dp), radius = 0.dp, onClick = { app.play(all, all.indexOf(t)) }) {
        Cover(t.art(), loader, 34.dp, Modifier.padding(start = 14.dp), radius = 4.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body("${t.artist} · ${t.album}", size = 12.sp)
        }
        MonoText("$plays PLAY${if (plays == 1) "" else "S"}", size = 9.sp)
        Box(
            Modifier.padding(start = 12.dp, end = 14.dp).size(30.dp).clip(RoundedCornerShape(7.dp)).border(1.dp, c.line, RoundedCornerShape(7.dp)).press({ app.play(listOf(t)) }, label = "Play ${t.title}"),
            contentAlignment = Alignment.Center,
        ) { Icon(RichIcons.Play, null, tint = c.ink, modifier = Modifier.size(13.dp)) }
    }
}

/**
 * Online: where Harmony's facts come from (Wikipedia, MusicBrainz, LRCLIB,
 * Cover Art Archive), what each gives, and whether lookups are on.
 */
@Composable
fun OnlinePage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val user by app.user.data.collectAsState()
    val on = user.flag("onlineLookups", true)
    val cacheDir = java.io.File(com.harmony.desktop.AppDirs.root, "online")
    var cacheBytes by remember { mutableIntStateOf(0) }
    val size by produceState(0L, cacheBytes) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } } }
    val sources = listOf(
        Triple("Wikipedia", "Artist and album stories, genre histories and artist photos.", RichIcons.Globe),
        Triple("MusicBrainz", "Release dates, labels, credits, other releases and birthdays.", RichIcons.Disc),
        Triple("LRCLIB", "Lyrics, synced to the song when they're timed.", RichIcons.Quote),
        Triple("Cover Art Archive", "Covers for albums whose files carry none.", RichIcons.Image),
    )
    RichPage(tag = "online_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle("Online", "${sources.size} sources", eyebrow = "Free, open music data") {
                Body(if (on) "Lookups on" else "Lookups off", Modifier.padding(end = 4.dp), size = 12.sp)
                RToggle(on, { app.user.setPref("onlineLookups", it) }, tag = "online_toggle")
            }
            Body("Harmony looks up what your files don't say in open databases. Only the artist, album and song names are sent; nothing about you or your listening.", Modifier.padding(top = 10.dp).fillMaxWidth(0.7f), size = 13.sp, maxLines = 3)
            Row(Modifier.padding(top = 24.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                sources.forEach { (name, what, icon) ->
                    RCard(Modifier.weight(1f)) {
                        Column(Modifier.padding(18.dp)) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.selected), contentAlignment = Alignment.Center) { Icon(icon, null, tint = c.accent, modifier = Modifier.size(17.dp)) }
                            Heading(name, 17.sp, Modifier.padding(top = 12.dp))
                            Body(what, Modifier.padding(top = 4.dp), size = 12.sp, maxLines = 3)
                            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(if (on && app.online != null) c.lossless else c.muted))
                                Body(if (on && app.online != null) "In use" else "Off", Modifier.padding(start = 6.dp), size = 12.sp, color = c.ink)
                            }
                        }
                    }
                }
            }
            RCard(Modifier.padding(top = 18.dp).fillMaxWidth()) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Heading("Saved lookups", 17.sp)
                        Body("Answers are kept on this computer so pages open fast and work offline: ${size / 1024} KB for ${index.artists.size} artists and ${index.albums.size} albums.", Modifier.padding(top = 4.dp), size = 12.sp, maxLines = 2)
                    }
                    RButton("Clear", {
                        cacheDir.listFiles()?.forEach { it.delete() }
                        cacheBytes++
                    }, icon = RichIcons.X, kind = RKind.Outline, height = 34.dp)
                }
            }
            RSectionHeader("Where to look next", Modifier.padding(top = 36.dp))
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RButton("Discover", { nav.section(Section.DISCOVER) }, icon = RichIcons.Compass)
                RButton("Genres", { nav.section(Section.GENRES) }, icon = RichIcons.Genres)
                RButton("Now playing · Lyrics", { nav.nowPlaying(1) }, icon = RichIcons.Mic)
            }
        }
    }
}
