package com.harmony.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.UserData
import com.harmony.desktop.library.LocalTrack
import org.json.JSONArray
import org.json.JSONObject

/** The Focus categories (Figma "Focus"); the ones the files can't answer stay greyed. */
enum class FocusKind(val label: String, val icon: ImageVector, val works: Boolean = true) {
    GENRES("Genres", RichIcons.Genres),
    FORMAT("Format", RichIcons.Wave),
    SAMPLE_RATE("Sample rate", RichIcons.Gauge),
    BIT_DEPTH("Bit depth", RichIcons.Eq),
    YEAR("Release year", RichIcons.Calendar),
    TAGS("Tags", RichIcons.Tag),
    PICKS("Picks", RichIcons.Star),
    PERFORMERS("Performers", RichIcons.Users),
    PRODUCERS("Producers", RichIcons.Mic, works = false),
    COMPOSERS("Composers", RichIcons.Feather, works = false),
    LABELS("Labels", RichIcons.Disc, works = false),
    PLAYS("Plays", RichIcons.Headphones),
    ADDED("Date added", RichIcons.Clock),
    STORED("Stored on", RichIcons.Drive),
    EXCLUDE("Exclude", RichIcons.Ban),
}

/** What Focus narrows the albums or the songs to. */
data class FocusState(
    val genresIn: Set<String> = emptySet(),
    val genresOut: Set<String> = emptySet(),
    val matchAll: Boolean = false,
    val formats: Set<FormatFamily> = emptySet(),
    val rates: Set<Int> = emptySet(),
    val depths: Set<Int> = emptySet(),
    val years: IntRange? = null,
    val tags: Set<String> = emptySet(),
    val picks: Boolean = false,
    val performers: Set<String> = emptySet(),
    val minPlays: Int = 0,
    val addedDays: Int = 0,
    val folders: Set<String> = emptySet(),
    val excludeLive: Boolean = false,
    val excludeCompilations: Boolean = false,
) {
    fun count(k: FocusKind): Int = when (k) {
        FocusKind.GENRES -> genresIn.size + genresOut.size
        FocusKind.FORMAT -> formats.size
        FocusKind.SAMPLE_RATE -> rates.size
        FocusKind.BIT_DEPTH -> depths.size
        FocusKind.YEAR -> if (years != null) 1 else 0
        FocusKind.TAGS -> tags.size
        FocusKind.PICKS -> if (picks) 1 else 0
        FocusKind.PERFORMERS -> performers.size
        FocusKind.PLAYS -> if (minPlays > 0) 1 else 0
        FocusKind.ADDED -> if (addedDays > 0) 1 else 0
        FocusKind.STORED -> folders.size
        FocusKind.EXCLUDE -> (if (excludeLive) 1 else 0) + (if (excludeCompilations) 1 else 0) + genresOut.size
        else -> 0
    }

    val total: Int get() = FocusKind.entries.filter { it != FocusKind.EXCLUDE }.sumOf { count(it) } + (if (excludeLive) 1 else 0) + (if (excludeCompilations) 1 else 0)
    val empty: Boolean get() = this == FocusState()

    fun toJson(): String = JSONObject()
        .put("gi", JSONArray(genresIn.toList())).put("go", JSONArray(genresOut.toList())).put("all", matchAll)
        .put("f", JSONArray(formats.map { it.name })).put("r", JSONArray(rates.toList())).put("d", JSONArray(depths.toList()))
        .put("y0", years?.first ?: -1).put("y1", years?.last ?: -1).put("t", JSONArray(tags.toList())).put("p", picks)
        .put("pf", JSONArray(performers.toList())).put("mp", minPlays).put("ad", addedDays).put("fo", JSONArray(folders.toList()))
        .put("xl", excludeLive).put("xc", excludeCompilations).toString()

    companion object {
        private fun JSONArray?.s(): Set<String> = this?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
        private fun JSONArray?.i(): Set<Int> = this?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet()

        fun fromJson(s: String): FocusState = runCatching {
            val o = JSONObject(s)
            FocusState(
                o.optJSONArray("gi").s(), o.optJSONArray("go").s(), o.optBoolean("all"),
                o.optJSONArray("f").s().mapNotNull { n -> FormatFamily.entries.firstOrNull { it.name == n } }.toSet(),
                o.optJSONArray("r").i(), o.optJSONArray("d").i(),
                o.optInt("y0", -1).let { y0 -> if (y0 < 0) null else y0..o.optInt("y1", y0) },
                o.optJSONArray("t").s(), o.optBoolean("p"), o.optJSONArray("pf").s(), o.optInt("mp"), o.optInt("ad"), o.optJSONArray("fo").s(),
                o.optBoolean("xl"), o.optBoolean("xc"),
            )
        }.getOrDefault(FocusState())
    }
}

/** Where each page's Focus lives while the app runs (a bookmark sets it). */
object FocusMemory {
    var albums by mutableStateOf(FocusState())
    var tracks by mutableStateOf(FocusState())
}

private val LIVE = Regex("""\b(live|live at|live from|in concert|unplugged)\b""", RegexOption.IGNORE_CASE)

/** Whether the song passes Focus. */
fun FocusState.accepts(t: LocalTrack, index: LibraryIndex, user: UserData, favorites: Set<String>, folders: List<String>): Boolean {
    val trackGenres = LibraryIndex.normalizeGenres(t.genre)
    if (genresIn.isNotEmpty()) {
        if (matchAll) {
            if (!genresIn.all { it in trackGenres }) return false
        } else {
            if (trackGenres.none { it in genresIn }) return false
        }
    }
    if (genresOut.isNotEmpty() && trackGenres.any { it in genresOut }) return false
    if (formats.isNotEmpty() && formatFamily(t) !in formats) return false
    if (rates.isNotEmpty() && t.sampleRate !in rates) return false
    if (depths.isNotEmpty() && t.bitDepth !in depths) return false
    years?.let { r -> if ((t.year ?: return false) !in r) return false }
    if (tags.isNotEmpty()) {
        val key = albumKey(t.album, t.albumArtist ?: t.artist)
        if (user.tags.none { it.name in tags && (t.path in it.tracks || key in it.albums || (t.albumArtist ?: t.artist) in it.artists) }) return false
    }
    if (picks && t.path !in favorites) return false
    if (performers.isNotEmpty() && performers.none { LibraryIndex.hasArtist(t, it) }) return false
    if (minPlays > 0 && index.plays(t.path) < minPlays) return false
    if (addedDays > 0 && t.modified < System.currentTimeMillis() - addedDays * 86_400_000L) return false
    if (this.folders.isNotEmpty() && this.folders.none { t.path.startsWith(it) }) return false
    if (excludeLive && (LIVE.containsMatchIn(t.title) || LIVE.containsMatchIn(t.album))) return false
    if (excludeCompilations && (t.albumArtist ?: "").equals("Various artists", true)) return false
    return true
}

/** "Hip hop or Trap", "Not Christmas", "2008 – 2025", "Lossless": the applied filters as chips. */
fun FocusState.chips(): List<Pair<String, (FocusState) -> FocusState>> = buildList {
    if (genresIn.isNotEmpty()) add(genresIn.joinToString(if (matchAll) " and " else " or ") to { s: FocusState -> s.copy(genresIn = emptySet()) })
    genresOut.forEach { g -> add("Not $g" to { s: FocusState -> s.copy(genresOut = s.genresOut - g) }) }
    years?.let { add("${it.first} – ${it.last}" to { s: FocusState -> s.copy(years = null) }) }
    if (formats.isNotEmpty()) add(formats.joinToString(" or ") { it.label.substringAfter(" · ").replaceFirstChar { c -> c.uppercase() } } to { s: FocusState -> s.copy(formats = emptySet()) })
    if (rates.isNotEmpty()) add(rates.sorted().joinToString(" or ") { sampleRateLabel(it) } to { s: FocusState -> s.copy(rates = emptySet()) })
    if (depths.isNotEmpty()) add(depths.sorted().joinToString(" or ") { "$it-bit" } to { s: FocusState -> s.copy(depths = emptySet()) })
    tags.forEach { t -> add("Tag · $t" to { s: FocusState -> s.copy(tags = s.tags - t) }) }
    if (picks) add("Picks" to { s: FocusState -> s.copy(picks = false) })
    performers.forEach { p -> add("Performer · $p" to { s: FocusState -> s.copy(performers = s.performers - p) }) }
    if (minPlays > 0) add("Plays ≥ $minPlays" to { s: FocusState -> s.copy(minPlays = 0) })
    if (addedDays > 0) add("Added in ${addedDays} days" to { s: FocusState -> s.copy(addedDays = 0) })
    folders.forEach { f -> add("In ${java.io.File(f).name.ifBlank { f }}" to { s: FocusState -> s.copy(folders = s.folders - f) }) }
    if (excludeLive) add("Not live recordings" to { s: FocusState -> s.copy(excludeLive = false) })
    if (excludeCompilations) add("Not compilations" to { s: FocusState -> s.copy(excludeCompilations = false) })
}

/** The Focus button: "Focus 4 ⌄", in the accent, with the number of filters. */
@Composable
fun FocusButton(count: Int, open: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(
        Modifier.height(34.dp).clip(RoundedCornerShape(7.dp)).background(c.accentFill).press(onClick, label = "Focus", tag = "focus_button").padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RichIcons.Focus, null, tint = Color.White, modifier = Modifier.size(15.dp))
        Body("Focus", Modifier.padding(start = 8.dp), size = 13.sp, weight = FontWeight.SemiBold, color = Color.White)
        if (count > 0) Box(Modifier.padding(start = 8.dp).height(17.dp).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.22f)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            MonoText(count.toString(), color = Color.White)
        }
        Icon(if (open) RichIcons.Up else RichIcons.Down, null, tint = Color.White, modifier = Modifier.padding(start = 6.dp).size(14.dp))
    }
}

/**
 * The Focus panel: the categories on the left; the chosen one's choices in
 * the middle (genres to include with a click, exclude with a right click);
 * the release years and the formats, with how much of the library each holds,
 * on the right.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun FocusPanel(state: FocusState, onChange: (FocusState) -> Unit, tracks: List<LocalTrack>, index: LibraryIndex, user: UserData, folders: List<String>, unit: String, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    var kind by remember { mutableStateOf(FocusKind.GENRES) }
    var find by remember { mutableStateOf("") }
    RCard(modifier.fillMaxWidth().richShadow(c, 10.dp, RoundedCornerShape(11.dp), 0.04f)) {
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min).heightIn(min = 300.dp)) {
            // Categories.
            Column(Modifier.width(196.dp).padding(8.dp)) {
                FocusKind.entries.forEach { k ->
                    val n = state.count(k)
                    HoverRow(Modifier.fillMaxWidth().height(30.dp), selected = k == kind, onClick = if (k.works) ({ kind = k }) else null, radius = 6.dp) {
                        Icon(k.icon, null, tint = if (k.works) (if (k == kind) c.accent else c.muted) else c.muted.copy(alpha = 0.4f), modifier = Modifier.padding(start = 10.dp).size(14.dp))
                        Body(k.label, Modifier.padding(start = 10.dp).weight(1f), size = 12.sp, weight = if (k == kind) FontWeight.SemiBold else FontWeight.Medium, color = if (k.works) (if (k == kind) c.accent else c.ink) else c.muted.copy(alpha = 0.5f))
                        if (n > 0) Box(
                            Modifier.padding(end = 8.dp).size(16.dp).clip(CircleShape).background(if (k == FocusKind.EXCLUDE) c.clip else c.accentFill),
                            contentAlignment = Alignment.Center,
                        ) { Body(n.toString(), size = 9.sp, weight = FontWeight.SemiBold, color = Color.White) }
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
            // The chosen category.
            Column(Modifier.weight(1f).padding(18.dp)) {
                when (kind) {
                    FocusKind.GENRES -> {
                        val counts = remember(tracks) {
                            tracks.flatMap { LibraryIndex.normalizeGenres(it.genre) }
                                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Heading("Genres", 19.sp)
                            MonoText("${counts.size} IN THESE $unit".uppercase(), Modifier.padding(start = 8.dp).weight(1f))
                            RFilterField(find, { find = it }, "Find a genre", width = 180.dp)
                        }
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(6.dp).clip(CircleShape).background(c.accentFill)); Body("Click to include", Modifier.padding(start = 6.dp), size = 11.sp) }
                            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(6.dp).clip(CircleShape).background(c.clip)); Body("Right-click to exclude", Modifier.padding(start = 6.dp), size = 11.sp) }
                        }
                        FlowRow(Modifier.padding(top = 12.dp).heightIn(max = 200.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            counts.filter { find.isBlank() || it.key.contains(find, true) }.take(60).forEach { (g, n) ->
                                val inc = g in state.genresIn
                                val exc = g in state.genresOut
                                Row(
                                    Modifier.height(27.dp).clip(RoundedCornerShape(14.dp))
                                        .background(if (inc) c.accentFill else if (exc) c.clip.copy(alpha = 0.12f) else c.surface)
                                        .border(1.dp, if (inc) c.accentFill else if (exc) c.clip.copy(alpha = 0.5f) else c.line, RoundedCornerShape(14.dp))
                                        .onPointerEvent(PointerEventType.Press) { e ->
                                            if (e.button == PointerButton.Secondary) onChange(state.copy(genresOut = if (exc) state.genresOut - g else state.genresOut + g, genresIn = state.genresIn - g))
                                        }
                                        .press({ onChange(state.copy(genresIn = if (inc) state.genresIn - g else state.genresIn + g, genresOut = state.genresOut - g)) }, label = g, tag = "focus_genre_$g")
                                        .padding(horizontal = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (exc) Body("− ", size = 12.sp, color = c.clip)
                                    Body(g, size = 12.sp, weight = FontWeight.Medium, color = if (inc) Color.White else if (exc) c.clip else c.ink)
                                    MonoText(grouped(n), Modifier.padding(start = 6.dp), color = if (inc) Color.White.copy(alpha = 0.8f) else c.mono)
                                    if (inc || exc) Icon(RichIcons.X, null, tint = if (inc) Color.White else c.clip, modifier = Modifier.padding(start = 5.dp).size(11.dp))
                                }
                            }
                        }
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Body("Match", Modifier.padding(end = 10.dp), size = 12.sp)
                            RSegmented(listOf("Any genre", "All genres"), if (state.matchAll) 1 else 0, { onChange(state.copy(matchAll = it == 1)) })
                        }
                    }
                    FocusKind.FORMAT -> Choices("Format", FormatFamily.entries.map { f -> f.label to (f in state.formats) }) { i -> val f = FormatFamily.entries[i]; onChange(state.copy(formats = if (f in state.formats) state.formats - f else state.formats + f)) }
                    FocusKind.SAMPLE_RATE -> {
                        val rates = remember(tracks) { tracks.mapNotNull { it.sampleRate }.distinct().sorted() }
                        Choices("Sample rate", rates.map { sampleRateLabel(it) to (it in state.rates) }) { i -> val r = rates[i]; onChange(state.copy(rates = if (r in state.rates) state.rates - r else state.rates + r)) }
                    }
                    FocusKind.BIT_DEPTH -> {
                        val depths = remember(tracks) { tracks.mapNotNull { it.bitDepth }.distinct().sorted() }
                        Choices("Bit depth", depths.map { "$it-bit" to (it in state.depths) }) { i -> val d = depths[i]; onChange(state.copy(depths = if (d in state.depths) state.depths - d else state.depths + d)) }
                    }
                    FocusKind.YEAR -> Body("Drag the ends of the range under the years on the right.", size = 13.sp, maxLines = 2)
                    FocusKind.TAGS -> if (user.tags.isEmpty()) Body("No tags yet. Tag albums and songs from their pages, then narrow to them here.", size = 13.sp, maxLines = 3)
                        else Choices("Tags", user.tags.map { it.name to (it.name in state.tags) }) { i -> val t = user.tags[i].name; onChange(state.copy(tags = if (t in state.tags) state.tags - t else state.tags + t)) }
                    FocusKind.PICKS -> Choices("Picks", listOf("Favourites only" to state.picks)) { onChange(state.copy(picks = !state.picks)) }
                    FocusKind.PERFORMERS -> {
                        val people = remember(tracks) { tracks.flatMap { t -> listOf(t.albumArtist ?: t.artist) + index.featured(t) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(40) }
                        Choices("Performers", people.map { it to (it in state.performers) }) { i -> val p = people[i]; onChange(state.copy(performers = if (p in state.performers) state.performers - p else state.performers + p)) }
                    }
                    FocusKind.PLAYS -> Choices("Played at least", listOf(1, 5, 10, 25, 50).map { "$it times" to (state.minPlays == it) }) { i -> val n = listOf(1, 5, 10, 25, 50)[i]; onChange(state.copy(minPlays = if (state.minPlays == n) 0 else n)) }
                    FocusKind.ADDED -> Choices("Added in the last", listOf(7, 30, 90, 365).map { (if (it == 365) "year" else "$it days") to (state.addedDays == it) }) { i -> val n = listOf(7, 30, 90, 365)[i]; onChange(state.copy(addedDays = if (state.addedDays == n) 0 else n)) }
                    FocusKind.STORED -> Choices("Stored on", folders.map { it to (it in state.folders) }) { i -> val f = folders[i]; onChange(state.copy(folders = if (f in state.folders) state.folders - f else state.folders + f)) }
                    FocusKind.EXCLUDE -> Choices("Exclude", listOf("Live recordings" to state.excludeLive, "Compilations" to state.excludeCompilations)) { i ->
                        onChange(if (i == 0) state.copy(excludeLive = !state.excludeLive) else state.copy(excludeCompilations = !state.excludeCompilations))
                    }
                    else -> Body("Your files don't name these. Album pages show them from MusicBrainz.", size = 13.sp, maxLines = 2)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
            // Years and formats.
            Column(Modifier.width(268.dp).padding(18.dp)) {
                val years = remember(tracks) { tracks.mapNotNull { it.year }.filter { it in 1900..2100 } }
                val lo = years.minOrNull() ?: 1990
                val hi = years.maxOrNull() ?: java.time.Year.now().value
                val r = state.years ?: lo..hi
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading("Release year", 15.sp, Modifier.weight(1f))
                    Body("${r.first} – ${r.last}", size = 12.sp, weight = FontWeight.SemiBold, color = c.accent)
                }
                YearHistogram(years, lo, hi, r, { onChange(state.copy(years = if (it.first == lo && it.last == hi) null else it)) }, Modifier.padding(top = 12.dp).fillMaxWidth().height(80.dp))
                Row(Modifier.padding(top = 4.dp).fillMaxWidth()) {
                    MonoText(lo.toString(), size = 9.sp); Spacer(Modifier.weight(1f)); MonoText(hi.toString(), size = 9.sp)
                }
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Heading("Format", 15.sp, Modifier.weight(1f))
                    RLink("Lossless only", { onChange(state.copy(formats = setOf(FormatFamily.CD, FormatFamily.HIRES))) }, size = 12.sp, chevron = false)
                }
                val shares = remember(tracks) { tracks.groupingBy { formatFamily(it) }.eachCount() }
                val total = tracks.size.coerceAtLeast(1)
                FormatFamily.entries.filter { (shares[it] ?: 0) > 0 }.forEach { f ->
                    val on = f in state.formats
                    Column(Modifier.padding(top = 10.dp).fillMaxWidth().press({ onChange(state.copy(formats = if (on) state.formats - f else state.formats + f)) }, label = f.label)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RCheck(on)
                            Body(f.label, Modifier.padding(start = 8.dp).weight(1f), size = 12.sp, color = c.ink)
                            MonoText("${(shares[f] ?: 0) * 100 / total}%")
                        }
                        MeterBar((shares[f] ?: 0).toFloat() / total, Modifier.padding(top = 5.dp).fillMaxWidth(), color = if (on) c.accentFill else c.accent.copy(alpha = 0.35f), height = 3.dp)
                    }
                }
            }
        }
    }
}

/** A Figma check box: 14, accent filled with a tick when on. */
@Composable
fun RCheck(on: Boolean, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    Box(
        modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(if (on) c.accentFill else c.surface).border(1.dp, if (on) c.accentFill else c.line, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(RichIcons.Check, null, tint = Color.White, modifier = Modifier.size(10.dp)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(title: String, items: List<Pair<String, Boolean>>, onToggle: (Int) -> Unit) {
    Heading(title, 19.sp)
    if (items.isEmpty()) Body("Nothing to choose from in these files.", Modifier.padding(top = 10.dp), size = 13.sp)
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, (label, on) -> RChip(label, on, { onToggle(i) }) }
    }
}

/** The years as bars, with a two-ended range under them (Figma "Release year"). */
@Composable
private fun YearHistogram(years: List<Int>, lo: Int, hi: Int, range: IntRange, onRange: (IntRange) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val counts = remember(years) { years.groupingBy { it }.eachCount() }
    val max = (counts.values.maxOrNull() ?: 1).coerceAtLeast(1)
    val latestRange by rememberUpdatedState(range)
    val latestOnRange by rememberUpdatedState(onRange)
    var dragEnd by remember { mutableStateOf(0) }
    Canvas(
        modifier.pointerInput(lo, hi) {
            detectHorizontalDragGestures(
                onDragStart = { o ->
                    if (size.width <= 0) return@detectHorizontalDragGestures
                    val span = (hi - lo).coerceAtLeast(1)
                    val y = (lo + ((o.x / size.width) * span).toInt()).coerceIn(lo, hi)
                    val r = latestRange
                    dragEnd = if (kotlin.math.abs(y - r.first) <= kotlin.math.abs(y - r.last)) 0 else 1
                },
                onHorizontalDrag = { ch, _ ->
                    ch.consume()
                    if (size.width <= 0) return@detectHorizontalDragGestures
                    val span = (hi - lo).coerceAtLeast(1)
                    val y = (lo + ((ch.position.x / size.width) * span).toInt()).coerceIn(lo, hi)
                    val r = latestRange
                    latestOnRange(if (dragEnd == 0) minOf(y, r.last)..r.last else r.first..maxOf(y, r.first))
                },
            )
        },
    ) {
        val span = (hi - lo + 1).coerceAtLeast(1)
        val bw = size.width / span
        val base = size.height - 14.dp.toPx()
        for (y in lo..hi) {
            val n = counts[y] ?: 0
            if (n == 0) continue
            val h = (base - 4.dp.toPx()) * n / max
            val inRange = y in range
            drawRoundRect(if (inRange) c.accentFill else c.waveRest, Offset((y - lo) * bw + bw * 0.15f, base - h), Size(bw * 0.7f, h), CornerRadius(1.dp.toPx()))
        }
        val trackY = size.height - 5.dp.toPx()
        drawRoundRect(c.soft, Offset(0f, trackY - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
        val x0 = (range.first - lo) * bw + bw / 2
        val x1 = (range.last - lo) * bw + bw / 2
        drawRect(c.accentFill, Offset(x0, trackY - 1.5.dp.toPx()), Size(x1 - x0, 3.dp.toPx()))
        listOf(x0, x1).forEach { x ->
            drawCircle(Color.White, 6.dp.toPx(), Offset(x, trackY))
            drawCircle(c.accentFill, 6.dp.toPx(), Offset(x, trackY), style = Stroke(2.dp.toPx()))
        }
    }
}

/** "Showing 214 of 1,284", the filters as chips, then "Save as bookmark" and "Clear all". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusSummary(shown: Int, total: Int, state: FocusState, onChange: (FocusState) -> Unit, onSave: () -> Unit, modifier: Modifier = Modifier) {
    if (state.empty) return
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.height(29.dp), verticalAlignment = Alignment.CenterVertically) {
            Body("Showing ", size = 12.sp)
            Body("${grouped(shown)} of ${grouped(total)}", size = 12.sp, weight = FontWeight.SemiBold, color = LocalHarmonyColors.current.ink)
        }
        state.chips().forEach { (label, remove) -> RFilterChip(label, { onChange(remove(state)) }, negative = label.startsWith("Not ")) }
        Spacer(Modifier.width(12.dp))
        RButton("Save as bookmark", onSave, icon = RichIcons.Bookmark, kind = RKind.Soft, height = 29.dp, tag = "focus_save")
        RButton("Clear all", { onChange(FocusState()) }, icon = RichIcons.X, kind = RKind.Soft, height = 29.dp, tag = "focus_clear")
    }
}
