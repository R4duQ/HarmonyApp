package com.harmony.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.ListeningDay
import com.harmony.desktop.library.LocalTrack
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The artist's photo from Wikipedia, once fetched (null offline or unknown). */
@Composable
fun rememberArtistImage(app: DesktopApp, name: String): String? {
    val initial = remember(app.online, name) { app.online?.cachedArtistImage(name) }
    val url by produceState(initial, app.online, name) {
        value = runCatching { app.online?.artistImage(name) }.getOrNull() ?: value
    }
    return url
}

/** Four covers in a square, as the mixes and genres show them. */
@Composable
fun Collage(albums: List<AlbumEntry>, loader: ImageLoader, size: Dp, modifier: Modifier = Modifier, radius: Dp = 6.dp) {
    val c = LocalHarmonyColors.current
    Box(modifier.size(size).clip(RoundedCornerShape(radius)).background(c.soft)) {
        val half = size / 2
        albums.take(4).forEachIndexed { i, a ->
            ArtImage(a.cover.art(), loader, RoundedCornerShape(0.dp), Modifier.offset(half * (i % 2), half * (i / 2)).size(if (albums.size == 1) size else half))
        }
    }
}

/** A daily mix: a few artists that go together, their songs and a colour. */
data class Mix(val name: String, val family: GenreFamily, val artists: List<String>, val tracks: List<LocalTrack>, val albums: List<AlbumEntry>)

/** Up to six mixes, one per genre family, from the artists played most; the same all day. */
fun dailyMixes(index: LibraryIndex, day: LocalDate = LocalDate.now()): List<Mix> {
    val byFamily = index.artists.groupBy { a -> GenreFamily.of(index.albumsBy(a).firstOrNull()?.genre) }
    val rnd = java.util.Random(day.toEpochDay())
    return byFamily.entries
        .map { (f, artists) -> f to artists.sortedByDescending { index.artistPlays(it) * 10 + index.albumsBy(it).size } }
        .sortedByDescending { (_, a) -> a.take(3).sumOf { index.artistPlays(it) } }
        .take(6)
        .mapIndexed { i, (f, artists) ->
            val top = artists.take(3)
            val tracks = artists.take(8).flatMap { index.tracksBy(it) }.shuffled(rnd).take(50)
            Mix("Daily mix ${i + 1}", f, top, tracks, top.flatMap { index.albumsBy(it) }.take(4))
        }
        .filter { it.tracks.isNotEmpty() }
}

private fun greeting(now: java.time.LocalTime = java.time.LocalTime.now()) = when (now.hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

/** "FRIDAY · 5 DECEMBER". */
internal fun todayEyebrow(d: LocalDate = LocalDate.now()) =
    d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH).uppercase() + " · " + d.dayOfMonth + " " + d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH).uppercase()

/** "3 h 12 min". */
internal fun hoursMinutes(seconds: Long): String {
    val m = seconds / 60
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/**
 * Listen (Figma "Listen"): the greeting with this week in numbers, what was
 * just played, the daily mixes, more like a recent album, the newest albums,
 * your listening over the year, genres and artists for you, and the way into
 * Discover.
 */
@Composable
fun RichListenPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val days by app.listening.days.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val history by app.history.entries.collectAsState()
    val week = remember(days) { days.filterKeys { it >= LocalDate.now().minusDays(6) }.values }
    val weekSeconds = week.sumOf { it.seconds.toLong() }
    val weekPlays = week.sumOf { it.plays }
    val topFamilies = remember(index) { index.families.sortedByDescending { (_, a) -> a.sumOf { it.plays } * 100 + a.size }.take(2).map { it.first.label } }

    if (index.tracks.isEmpty()) {
        RichPage(tag = "listen_page") {
            ListenHeader(c, "Nothing played yet", emptyList())
            RichEmpty(RichIcons.Folder, "Your library is empty", "Add the folders your music is in, and Harmony will find every album, artist and song.", action = "Add music folders", onAction = { nav.section(Section.FOLDERS) })
        }
        return
    }

    RichPage(tag = "listen_page") {
        ListenHeader(
            c,
            buildString {
                append(hoursMinutes(weekSeconds)).append(" this week · ").append(weekPlays).append(if (weekPlays == 1) " track" else " tracks")
                if (topFamilies.isNotEmpty()) append(" · mostly ").append(topFamilies.joinToString(" and "))
            },
            listOf("ARTISTS" to index.artists.size, "ALBUMS" to index.albums.size, "TRACKS" to index.tracks.size, "GENRES" to index.genres.size),
        )
        Column(Modifier.padding(horizontal = RichGutter).padding(bottom = 44.dp), verticalArrangement = Arrangement.spacedBy(44.dp)) {
            // Recently played: albums by their last play, the one playing first.
            val recent = remember(index, history) {
                val fromHistory = history.mapNotNull { h -> h.path?.let { p -> index.tracks.firstOrNull { it.path == p } } }
                    .map { albumKey(it.album, it.albumArtist ?: it.artist) }.distinct().mapNotNull { index.albumByKey[it] }
                (fromHistory + index.albums.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }).distinctBy { it.key }
                    .ifEmpty { index.albums.sortedByDescending { it.added } }
            }
            Column {
                RSectionHeader("Recently played", action = "History", onAction = { nav.section(Section.HISTORY) })
                CardRow(recent, Modifier.padding(top = 18.dp)) { a, w ->
                    val playing = np?.album == a.title
                    AlbumCard(
                        a.title, a.artist + " · " + (if (playing) "now" else agoLabel(a.lastPlayed).ifEmpty { a.year?.toString() ?: "" }),
                        a.cover.art(), loader, { nav.album(a) }, width = w, badge = if (playing) "Playing" else null, onPlay = { app.play(a.tracks) },
                    )
                }
            }
            // Daily mixes.
            val mixes = remember(index) { dailyMixes(index) }
            if (mixes.isNotEmpty()) Column {
                RSectionHeader("Daily mixes", action = "Made every morning", onAction = {})
                CardRow(mixes, Modifier.padding(top = 18.dp)) { m, w -> MixCard(m, loader, w) { app.play(m.tracks) } }
            }
            // Because you played.
            val seed = remember(index, history) { recent.firstOrNull() }
            if (seed != null) {
                val like = remember(seed, index) {
                    val f = GenreFamily.of(seed.genre)
                    index.albums.filter { it.key != seed.key && (GenreFamily.of(it.genre) == f || it.artist == seed.artist) }.sortedByDescending { it.plays * 3 + (it.year ?: 0) % 7 }
                        .ifEmpty { index.albums.filter { it.key != seed.key } }
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Cover(seed.cover.art(), loader, 32.dp, radius = 4.dp)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            MonoText("BECAUSE YOU PLAYED", size = 10.sp, color = c.accent)
                            Heading(seed.title, 23.sp)
                        }
                        RButton("Play all", { app.play(like.flatMap { it.tracks }.take(200)) }, icon = RichIcons.Play, height = 32.dp)
                        Spacer(Modifier.width(8.dp))
                        RButton("Shuffle", { app.play(like.flatMap { it.tracks }.shuffled().take(200)) }, icon = RichIcons.Shuffle, height = 32.dp)
                    }
                    CardRow(like, Modifier.padding(top = 18.dp)) { a, w ->
                        AlbumCard(a.title, a.artist + (a.year?.let { " · $it" } ?: ""), a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) })
                    }
                }
            }
            // New releases: the newest albums here, marked new if they came in this month.
            val newest = remember(index) { index.albums.sortedWith(compareByDescending<AlbumEntry> { it.year ?: 0 }.thenByDescending { it.added }) }
            Column {
                RSectionHeader("New releases for you", action = "See all", onAction = { nav.section(Section.ALBUMS) })
                CardRow(newest, Modifier.padding(top = 18.dp)) { a, w ->
                    val fresh = System.currentTimeMillis() - a.added < 30L * 86_400_000
                    AlbumCard(a.title, a.artist + " · " + (dateLabel(a.added).ifEmpty { a.year?.toString() ?: "" }), a.cover.art(), loader, { nav.album(a) }, width = w, badge = if (fresh) "New" else "In library", onPlay = { app.play(a.tracks) })
                }
            }
            YourListening(app, loader, days)
            // Genres for you.
            if (index.genres.isNotEmpty()) Column {
                RSectionHeader("Genres for you", action = "All genres", onAction = { nav.section(Section.GENRES) })
                val top = remember(index) { index.genres.entries.sortedByDescending { (_, a) -> a.sumOf { it.plays } * 10 + a.sumOf { it.tracks.size } }.take(6) }
                CardRow(top, Modifier.padding(top = 18.dp), cardWidth = 180.dp, gap = 14.dp) { (g, albums), w -> GenreTile(g, albums, loader, w) { nav.genre(GenreFamily.of(g)) } }
            }
            // Recommended artists: the ones with the most albums here, played least lately.
            val recommended = remember(index) { index.artists.filter { !it.equals("Various artists", true) }.sortedByDescending { index.albumsBy(it).size * 5 - index.artistPlays(it) }.take(12) }
            if (recommended.isNotEmpty()) Column {
                RSectionHeader("Recommended artists", action = "See all", onAction = { nav.section(Section.ARTISTS) })
                CardRow(recommended, Modifier.padding(top = 18.dp), cardWidth = 150.dp) { a, w ->
                    ArtistCircle(a, null, index.albumsBy(a).firstOrNull()?.cover?.art(), loader, { nav.artist(a) }, size = w, imageUrl = rememberArtistImage(app, a))
                }
            }
            // Rediscover.
            val forgotten = remember(index) { index.albums.filter { it.lastPlayed < System.currentTimeMillis() - 365L * 86_400_000 } }
            RCard(Modifier.fillMaxWidth(), fill = c.selected, stroke = c.accent.copy(alpha = 0.18f)) {
                Row(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(c.accentFill), contentAlignment = Alignment.Center) {
                        Icon(RichIcons.Compass, null, tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Heading("Rediscover your library", 19.sp)
                        Body("${forgotten.size} albums you have not played in a year, anniversaries this week and collaborations hiding in your files.", Modifier.padding(top = 3.dp), size = 13.sp, maxLines = 2)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                        forgotten.take(4).forEach { Cover(it.cover.art(), loader, 40.dp, radius = 4.dp) }
                    }
                    RButton("Open Discover", { nav.section(Section.DISCOVER) }, Modifier.padding(start = 22.dp), icon = RichIcons.Arrow, kind = RKind.Primary)
                }
            }
        }
    }
}

/** The page header: the date, the greeting, the week, and four numbers in cards on the right. */
@Composable
private fun ListenHeader(c: HarmonyColors, line: String, stats: List<Pair<String, Int>>) {
    HeaderWash(Modifier.height(165.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = RichGutter).padding(top = 30.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                MonoText(todayEyebrow(), size = 11.sp, color = c.accent)
                Heading(greeting(), 44.sp, Modifier.padding(top = 6.dp))
                Body(line, Modifier.padding(top = 4.dp), size = 14.sp)
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                stats.forEach { (label, n) ->
                    RCard(Modifier.width(98.dp)) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            MonoText(label, size = 9.sp)
                            Heading(grouped(n), 26.sp, Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
        }
    }
}

/** A daily mix's card: the collage with the mix's name on a band of its colour. */
@Composable
private fun MixCard(m: Mix, loader: ImageLoader, width: Dp, onPlay: () -> Unit) {
    val c = LocalHarmonyColors.current
    Column(Modifier.width(width).press(onPlay, label = m.name, tag = "mix_${m.name}"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(width).richShadow(c, 4.dp, RoundedCornerShape(6.dp), 0.05f)) {
            Collage(m.albums, loader, width)
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(34.dp)
                    .clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp))
                    .background(Color(if (c.dark) m.family.darkColor else m.family.color).copy(alpha = 0.92f))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Body(m.name, size = 13.sp, weight = FontWeight.SemiBold, color = Color.White) }
        }
        Body(m.artists.joinToString(", ") + " and more", size = 12.sp, maxLines = 2)
    }
}

/** A genre's tile: three covers, the name in its family's colour and the count (Figma "Genres for you"). */
@Composable
fun GenreTile(genre: String, albums: List<AlbumEntry>, loader: ImageLoader, width: Dp, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val f = GenreFamily.of(genre)
    val col = Color(if (c.dark) f.darkColor else f.color)
    Column(
        Modifier.width(width).height(78.dp).clip(RoundedCornerShape(9.dp)).background(lerpColor(c.surface, col, if (c.dark) 0.22f else 0.12f))
            .press(onClick, label = genre, tag = "genre_$genre").padding(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { albums.take(3).forEach { Cover(it.cover.art(), loader, 22.dp, radius = 3.dp) } }
        Spacer(Modifier.weight(1f))
        Body(genre, size = 13.sp, weight = FontWeight.SemiBold, color = if (c.dark) lerpColor(col, Color.White, 0.55f) else col)
        MonoText("${grouped(albums.sumOf { it.tracks.size })} TRACKS", size = 9.sp)
    }
}

/** "Your listening": the year's heatmap and its three numbers, then top artists, albums and genres. */
@Composable
private fun YourListening(app: DesktopApp, loader: ImageLoader, days: Map<LocalDate, ListeningDay>) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    var period by remember { mutableIntStateOf(0) }
    val periods = listOf("Weeks", "Months", "Years", "All time")
    val since = when (period) { 0 -> 7L; 1 -> 30L; 2 -> 365L; else -> 100_000L }
    val cutoff = System.currentTimeMillis() - since * 86_400_000
    // Days with plays: the log, and each song's last play for the time before it.
    val heat = remember(days, index) {
        val m = HashMap<LocalDate, Int>()
        index.tracks.forEach { t -> val at = index.lastPlayed(t.path); if (at > 0) { val d = java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate(); m[d] = (m[d] ?: 0) + 1 } }
        days.forEach { (d, v) -> m[d] = maxOf(m[d] ?: 0, v.plays) + v.seconds / 600 }
        m
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("Your listening", 23.sp, Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { periods.forEachIndexed { i, p -> RChip(p, i == period, { period = i }, tag = "period_$p") } }
        }
        RCard(Modifier.padding(top = 18.dp).fillMaxWidth()) {
            Row(Modifier.padding(22.dp)) {
                Heatmap(heat, Modifier.weight(1f).height(110.dp))
                val year = days.filterKeys { it.year == LocalDate.now().year }
                val hours = year.values.sumOf { it.seconds.toLong() } / 3600
                val streak = longestStreak(heat.keys)
                val byDay = heat.entries.groupBy { it.key.dayOfWeek }.mapValues { (_, v) -> v.sumOf { it.value } }
                val best = byDay.maxByOrNull { it.value }?.key
                Column(Modifier.padding(start = 28.dp).width(150.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        MonoText("THIS YEAR", size = 9.sp)
                        Heading("${grouped(hours.toInt())} h", 21.sp)
                        Body("${grouped(year.values.sumOf { it.plays })} tracks played", size = 11.sp)
                    }
                    Column {
                        MonoText("LONGEST STREAK", size = 9.sp)
                        Heading("${streak.first} ${if (streak.first == 1) "day" else "days"}", 21.sp)
                        if (streak.second != null) Body(streak.second!!, size = 11.sp)
                    }
                    Column {
                        MonoText("MOST PLAYED DAY", size = 9.sp)
                        Heading(best?.getDisplayName(TextStyle.FULL, Locale.ENGLISH) ?: "—", 21.sp)
                    }
                }
            }
        }
        // Top artists, albums, genres.
        val played = index.tracks.filter { index.lastPlayed(it.path) >= cutoff && index.plays(it.path) > 0 }
        val label = when (period) { 0 -> "THIS WEEK"; 1 -> "THIS MONTH"; 2 -> "THIS YEAR"; else -> "ALL TIME" }
        Row(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            val artists = played.groupBy { it.albumArtist ?: it.artist }.mapValues { (_, t) -> t.sumOf { index.plays(it.path) } }.entries.sortedByDescending { it.value }.take(5)
            TopCard("Top artists", label, Modifier.weight(1f)) {
                artists.forEachIndexed { i, (a, n) ->
                    TopRow(i + 1, a, "$n plays", n.toFloat() / (artists.firstOrNull()?.value ?: 1), { nav.artist(a) }) {
                        val artistUrl = rememberArtistImage(app, a)
                        val fallbackArt = index.albumsBy(a).firstOrNull()?.cover?.art()
                        Box(Modifier.size(28.dp).clip(CircleShape).background(c.soft)) {
                            ArtImage(
                                artistUrl?.let { com.harmony.desktop.player.Art.Url(it) } ?: fallbackArt,
                                loader,
                                CircleShape,
                                Modifier.fillMaxSize(),
                                fallback = if (artistUrl != null) fallbackArt else null,
                            )
                        }
                    }
                }
                if (artists.isEmpty()) Body("Nothing played in this time.", size = 12.sp)
            }
            val albums = played.groupBy { albumKey(it.album, it.albumArtist ?: it.artist) }.mapValues { (_, t) -> t.sumOf { index.plays(it.path) } }.entries.sortedByDescending { it.value }.take(5)
            TopCard("Top albums", label, Modifier.weight(1f)) {
                albums.forEachIndexed { i, (k, n) ->
                    val a = index.albumByKey[k] ?: return@forEachIndexed
                    TopRow(i + 1, a.title, "${a.artist} · $n plays", n.toFloat() / (albums.firstOrNull()?.value ?: 1), { nav.album(a) }) { Cover(a.cover.art(), loader, 28.dp, radius = 3.dp) }
                }
                if (albums.isEmpty()) Body("Nothing played in this time.", size = 12.sp)
            }
            val genres = played.filter { it.genre != null }.groupBy { LibraryIndex.normalizeGenre(it.genre!!) }.mapValues { (_, t) -> t.sumOf { index.plays(it.path) } }
            val total = genres.values.sum().coerceAtLeast(1)
            TopCard("Top genres", label, Modifier.weight(1f)) {
                genres.entries.sortedByDescending { it.value }.take(5).forEach { (g, n) ->
                    Column(Modifier.fillMaxWidth().press({ nav.genre(GenreFamily.of(g)) }, label = g).padding(vertical = 4.dp)) {
                        Row {
                            Body(g, Modifier.weight(1f), size = 12.sp, weight = FontWeight.Medium, color = c.ink)
                            MonoText("${n * 100 / total}%")
                        }
                        MeterBar(n.toFloat() / total, Modifier.padding(top = 5.dp).fillMaxWidth())
                    }
                }
                if (genres.isEmpty()) Body("Nothing played in this time.", size = 12.sp)
            }
        }
    }
}

private fun longestStreak(days: Set<LocalDate>): Pair<Int, String?> {
    var best = 0; var bestEnd: LocalDate? = null
    val sorted = days.sorted()
    var run = 0; var prev: LocalDate? = null
    for (d in sorted) {
        run = if (prev != null && d == prev.plusDays(1)) run + 1 else 1
        if (run > best) { best = run; bestEnd = d }
        prev = d
    }
    val f = java.time.format.DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    return best to bestEnd?.let { "${it.minusDays(best - 1L).format(f)} – ${it.format(f)}" }
}

/** The year as weeks across and days down, each square as dark as the day's listening. */
@Composable
private fun Heatmap(heat: Map<LocalDate, Int>, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val today = LocalDate.now()
    val start = today.minusWeeks(51).with(DayOfWeek.MONDAY)
    val max = (heat.values.maxOrNull() ?: 1).coerceAtLeast(1)
    Column(modifier) {
        Row(Modifier.padding(start = 30.dp).fillMaxWidth()) {
            (0 until 12).forEach { m ->
                val month = today.minusMonths(11L - m).month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()
                MonoText(month, Modifier.weight(1f), size = 8.sp)
            }
        }
        Row(Modifier.padding(top = 6.dp).weight(1f)) {
            Column(Modifier.width(30.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
                listOf("Mon", "", "Wed", "", "Fri", "", "").forEach { MonoText(it, size = 8.sp) }
            }
            Canvas(Modifier.weight(1f).fillMaxSize()) {
                val weeks = 52
                val cell = minOf(size.width / weeks, size.height / 7)
                val gap = cell * 0.18f
                for (w in 0 until weeks) for (d in 0 until 7) {
                    val date = start.plusDays(w * 7L + d)
                    if (date.isAfter(today)) continue
                    val v = heat[date] ?: 0
                    val t = if (v == 0) 0f else 0.25f + 0.75f * (v.toFloat() / max).coerceIn(0f, 1f)
                    val col = if (v == 0) c.soft else lerpColor(c.selected, c.accentFill, t)
                    drawRoundRect(col, Offset(w * (size.width / weeks), d * cell), Size(cell - gap, cell - gap), CornerRadius(2.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun TopCard(title: String, label: String, modifier: Modifier, content: @Composable () -> Unit) {
    RCard(modifier) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading(title, 16.sp, Modifier.weight(1f))
                MonoText(label, size = 9.sp)
            }
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        }
    }
}

@Composable
private fun TopRow(n: Int, title: String, detail: String, share: Float, onClick: () -> Unit, image: @Composable () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth().press(onClick, label = title), verticalAlignment = Alignment.CenterVertically) {
        MonoText(n.toString(), Modifier.width(16.dp))
        image()
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Body(title, size = 12.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body(detail, size = 11.sp)
        }
        MeterBar(share, Modifier.width(56.dp))
    }
}

/** Where a song row is on screen, for the cover that flies to the queue. */
internal fun Modifier.trackAnchor(onBounds: (Offset) -> Unit): Modifier = onGloballyPositioned { onBounds(it.boundsInRoot().center) }
