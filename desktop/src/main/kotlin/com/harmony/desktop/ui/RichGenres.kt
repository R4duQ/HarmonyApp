package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp

/** A family's colour in this theme. */
fun GenreFamily.tone(c: HarmonyColors): Color = Color(if (c.dark) darkColor else color)

/**
 * Genres (Figma "Genres"): a big tile per family with its covers fanned out,
 * then every genre in a card, grouped by family, with how many albums it has.
 */
@Composable
fun GenresPage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    var scope by remember { mutableStateOf(0) }
    var sort by rememberSaveable { mutableStateOf("Most albums") }
    var find by rememberSaveable { mutableStateOf("") }
    val month = System.currentTimeMillis() - 30L * 86_400_000
    val albums = if (scope == 0) index.albums else index.albums.filter { it.lastPlayed >= month }
    val families = GenreFamily.entries.map { f -> f to albums.filter { it.genre != null && GenreFamily.of(it.genre) == f } }.filter { it.second.isNotEmpty() }
        .let { l -> if (sort == "A–Z") l.sortedBy { it.first.label } else l.sortedByDescending { it.second.size } }
    val genres = albums.filter { it.genre != null }.groupBy { LibraryIndex.normalizeGenre(it.genre!!) }
    RichPage(tag = "genres_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle("Genres", "${families.size} families · ${genres.size} genres") {
                RSelect(sort, listOf("Most albums", "A–Z"), { sort = it }, icon = RichIcons.Sort)
            }
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RChip("In your library", scope == 0, { scope = 0 }, tag = "genres_library")
                RChip("Played this month", scope == 1, { scope = 1 }, tag = "genres_month")
            }
            if (families.isEmpty()) {
                RichEmpty(RichIcons.Genres, if (scope == 0) "No genres in your files yet" else "Nothing played this month", "Genres come from the genre tags in your files. Albums without one aren't counted here.")
                return@Column
            }
            BoxWithConstraints(Modifier.padding(top = 22.dp).fillMaxWidth()) {
                val cols = if (maxWidth < 900.dp) 2 else 3
                val gap = 18.dp
                val w = (maxWidth - gap * (cols - 1)) / cols
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    families.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { (f, list) ->
                                val n = list.mapNotNull { it.genre?.let(LibraryIndex::normalizeGenre) }.distinct().size
                                FamilyTile(f, list.sortedByDescending { it.plays }, loader, Modifier.width(w).height(196.dp), "${grouped(list.size)} albums · $n genres") { nav.genre(f) }
                            }
                        }
                    }
                }
            }
            // Every genre, by family.
            RCard(Modifier.padding(top = 26.dp).fillMaxWidth()) {
                Column(Modifier.padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Heading("All genres", 23.sp)
                        MonoText("ALBUMS", Modifier.padding(start = 8.dp).weight(1f), size = 9.sp)
                        RFilterField(find, { find = it }, "Find a genre", width = 200.dp, tag = "genre_find")
                    }
                    BoxWithConstraints(Modifier.padding(top = 18.dp).fillMaxWidth()) {
                        val cols = if (maxWidth < 800.dp) 2 else 4
                        val gap = 34.dp
                        val w = (maxWidth - gap * (cols - 1)) / cols
                        // Fill columns one family at a time, shortest column first.
                        val buckets = List(cols) { mutableListOf<GenreFamily>() }
                        val heights = IntArray(cols)
                        families.forEach { (f, _) ->
                            val k = heights.indices.minBy { heights[it] }
                            buckets[k] += f
                            heights[k] += 2 + genres.keys.count { GenreFamily.of(it) == f }.coerceAtMost(8)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            buckets.forEach { fams ->
                                Column(Modifier.width(w), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                    fams.forEach { f ->
                                        val mine = genres.filterKeys { GenreFamily.of(it) == f && (find.isBlank() || it.contains(find, true)) }.entries.sortedByDescending { it.value.size }
                                        if (mine.isNotEmpty()) Column {
                                            Row(Modifier.fillMaxWidth().press({ nav.genre(f) }, label = f.label), verticalAlignment = Alignment.CenterVertically) {
                                                Body(f.label, Modifier.weight(1f), size = 14.sp, weight = FontWeight.SemiBold, color = c.accent)
                                                Icon(RichIcons.Right, null, tint = c.accent, modifier = Modifier.size(13.dp))
                                            }
                                            val max = mine.first().value.size
                                            mine.take(if (find.isBlank()) 8 else 40).forEach { (g, l) ->
                                                Row(Modifier.padding(top = 7.dp).fillMaxWidth().press({ nav.go(Place.TagPage("genre:$g")) }, label = g), verticalAlignment = Alignment.CenterVertically) {
                                                    Body(g, Modifier.weight(1f), size = 13.sp, color = c.ink)
                                                    MeterBar(l.size.toFloat() / max, Modifier.width(48.dp), height = 3.dp)
                                                    MonoText(l.size.toString(), Modifier.padding(start = 8.dp).width(26.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Body("Genres come from the genre tags in your files, grouped into families. Edit a genre in your tags to fix it everywhere.", Modifier.padding(top = 14.dp), size = 12.sp, maxLines = 2)
        }
    }
}

/** A family's tile: its colour, its name, and covers fanned at the right. */
@Composable
private fun FamilyTile(f: GenreFamily, albums: List<AlbumEntry>, loader: ImageLoader, modifier: Modifier, line: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val col = f.tone(c)
    Box(modifier.clip(RoundedCornerShape(11.dp)).background(col).press(onClick, label = f.label, tag = "family_${f.name}")) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val h = maxHeight
            albums.take(4).forEachIndexed { i, a ->
                val k = 3 - i
                Cover(
                    a.cover.art(), loader, h * 0.72f,
                    Modifier.align(Alignment.CenterEnd).offset(x = -(14.dp + h * 0.17f * k), y = 0.dp)
                        .graphicsLayer { alpha = 1f - 0.12f * k; rotationZ = 0f; shadowElevation = 6f },
                    radius = 4.dp,
                )
            }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to col, 0.38f to col, 0.62f to col.copy(alpha = 0.35f), 1f to col.copy(alpha = 0f))))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                Heading(f.label, 34.sp, color = Color.White)
                MonoText(line.uppercase(), Modifier.padding(top = 2.dp), size = 9.sp, color = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}

/**
 * A genre family (Figma "Genre"): its hero, its story and decades, the genres
 * in it, its artists, the albums you play most and its essentials.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenreFamilyPage(app: DesktopApp, loader: ImageLoader, family: GenreFamily) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val col = family.tone(c)
    val albums = index.albums.filter { it.genre != null && GenreFamily.of(it.genre) == family }
    val genres = albums.groupBy { LibraryIndex.normalizeGenre(it.genre!!) }.entries.sortedByDescending { it.value.size }
    val tracks = albums.flatMap { it.tracks }
    val artists = albums.groupBy { it.artist }.entries.sortedByDescending { (a, l) -> index.artistPlays(a) * 10 + l.size }.map { it.key }
    val about by produceState<String?>(null, family) { value = runCatching { app.online?.genre(family.label.lowercase()) }.getOrNull() }
    RichPage(tag = "genre_page") {
        // The hero.
        BoxWithConstraints(Modifier.fillMaxWidth().height(330.dp).background(col)) {
            val tile = 120.dp
            Box(Modifier.align(Alignment.TopEnd).width(maxWidth * 0.5f).fillMaxHeight().clip(RoundedCornerShape(0.dp))) {
                val picks = albums.sortedByDescending { it.plays }.take(12)
                picks.forEachIndexed { i, a ->
                    val colI = i % 4
                    val rowI = i / 4
                    Cover(a.cover.art(), loader, tile, Modifier.offset(x = (colI * 132).dp + 20.dp, y = (rowI * 132 - (colI % 2) * 46).dp - 10.dp).graphicsLayer { alpha = 0.92f }, radius = 4.dp)
                }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to col, 0.3f to col.copy(alpha = 0.55f), 1f to col.copy(alpha = 0.1f))))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = RichGutter).padding(bottom = 32.dp)) {
                MonoText("GENRE FAMILY · " + count(genres.size, "GENRE", "GENRES"), size = 11.sp, color = Color.White.copy(alpha = 0.8f))
                Heading(family.label, 58.sp, Modifier.padding(top = 6.dp), color = Color.White)
                Body("${count(albums.size, "album")} · ${count(tracks.size, "track")} · ${count(artists.size, "artist")} in your library", Modifier.padding(top = 6.dp), size = 14.sp, color = Color.White.copy(alpha = 0.85f))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroButton("Play genre", RichIcons.Play, solid = true, col = col, tag = "genre_play") { app.play(tracks.sortedByDescending { index.plays(it.path) }.take(300)) }
                    HeroButton("Start radio", RichIcons.Radio, col = col) {
                        val seed = tracks.maxByOrNull { index.plays(it.path) } ?: return@HeroButton
                        app.play(listOf(seed) + radioPicks(index, seed, setOf(seed.path), 30)); fx.toast("${family.label} radio", RichIcons.Radio)
                    }
                    HeroButton("Shuffle", RichIcons.Shuffle, col = col) { app.play(tracks.shuffled().take(300)) }
                    HeroButton("Focus albums", RichIcons.Focus, col = col) {
                        FocusMemory.albums = FocusState(genresIn = genres.map { it.key }.toSet())
                        nav.section(Section.ALBUMS)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 24.dp, bottom = 44.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                var more by remember { mutableStateOf(false) }
                RCard(Modifier.weight(1.6f)) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Heading("About ${family.label.lowercase()}", 17.sp, Modifier.weight(1f))
                            if (about != null) { Icon(RichIcons.Globe, null, tint = c.muted, modifier = Modifier.size(12.dp)); MonoText("WIKIPEDIA · EN", Modifier.padding(start = 5.dp), size = 9.sp) }
                        }
                        Body(about ?: if (app.online == null) "Genre stories come from Wikipedia when Harmony is online." else "Looking for ${family.label.lowercase()} on Wikipedia…", Modifier.padding(top = 10.dp), size = 13.sp, color = c.ink, maxLines = if (more) 40 else 5, lineHeight = 20.sp)
                        if (about != null) RLink(if (more) "Show less" else "Read more", { more = !more }, Modifier.padding(top = 10.dp), chevron = false)
                    }
                }
                RCard(Modifier.weight(1f)) {
                    Column(Modifier.padding(20.dp)) {
                        Heading("Your ${family.label.lowercase()} by decade", 17.sp)
                        val decades = albums.mapNotNull { it.year }.groupingBy { it / 10 * 10 }.eachCount().toSortedMap().entries.toList().takeLast(6)
                        val max = decades.maxOfOrNull { it.value } ?: 1
                        val peak = decades.maxByOrNull { it.value }?.key
                        Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(128.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                            decades.forEach { (d, n) ->
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    MonoText(n.toString(), size = 11.sp, color = c.ink)
                                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height((6 + 74f * n / max).dp).clip(RoundedCornerShape(3.dp)).background(if (d == peak) c.accentFill else c.accent.copy(alpha = 0.35f)))
                                    MonoText("${d % 100}s".padStart(3, '0'), Modifier.padding(top = 6.dp), size = 9.sp)
                                }
                            }
                        }
                        if (decades.isEmpty()) Body("No years in these albums' tags.", size = 12.sp)
                    }
                }
            }
            // The genres in it.
            Row(Modifier.padding(top = 34.dp), verticalAlignment = Alignment.Bottom) { Heading("Genres in ${family.label.lowercase()}", 23.sp); MonoText(genres.size.toString(), Modifier.padding(start = 8.dp, bottom = 4.dp)) }
            FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                genres.forEach { (g, l) ->
                    Row(
                        Modifier.height(32.dp).clip(RoundedCornerShape(7.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(7.dp))
                            .press({ nav.go(Place.TagPage("genre:$g")) }, label = g, tag = "subgenre_$g").padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Body(g, size = 13.sp, weight = FontWeight.Medium, color = c.ink)
                        MonoText(l.size.toString(), Modifier.padding(start = 7.dp), size = 9.sp)
                    }
                }
            }
            // Top artists.
            if (artists.isNotEmpty()) {
                RSectionHeader("Top artists in your library", Modifier.padding(top = 40.dp), action = "All ${artists.size}", onAction = { nav.section(Section.ARTISTS) })
                CardRow(artists, Modifier.padding(top = 16.dp), cardWidth = 150.dp, gap = 26.dp) { a, w ->
                    ArtistCircle(a, null, index.albumsBy(a).firstOrNull()?.cover?.art(), loader, { nav.artist(a) }, size = w, imageUrl = rememberArtistImage(app, a))
                }
            }
            val played = albums.filter { it.plays > 0 }.sortedByDescending { it.plays }
            if (played.isNotEmpty()) {
                RSectionHeader("Most played", Modifier.padding(top = 40.dp))
                CardRow(played, Modifier.padding(top = 16.dp)) { a, w -> AlbumCard(a.title, "${a.artist} · ${a.plays} plays", a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) }) }
            }
            // Essentials: the albums you've kept and loved most, a few per artist.
            val essentials = albums.sortedByDescending { it.plays * 3 + it.tracks.size }.distinctBy { it.artist }.take(12)
            RSectionHeader("Essential albums", Modifier.padding(top = 40.dp), action = "Picked by Harmony", onAction = {})
            CardRow(essentials, Modifier.padding(top = 16.dp)) { a, w ->
                AlbumCard(a.title, listOfNotNull(a.artist, a.year?.toString()).joinToString(" · "), a.cover.art(), loader, { nav.album(a) }, width = w, badge = if (a.plays >= 10) "Pick" else null, onPlay = { app.play(a.tracks) })
            }
            // Related families.
            val related = index.families.filter { it.first != family }.sortedByDescending { it.second.size }.take(4)
            if (related.isNotEmpty()) {
                RSectionHeader("Related genres", Modifier.padding(top = 40.dp))
                Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    related.forEach { (f, l) ->
                        val t = f.tone(c)
                        Row(
                            Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(9.dp)).background(lerpColor(c.surface, t, if (c.dark) 0.25f else 0.14f))
                                .press({ nav.genre(f) }, label = f.label).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Body(f.label, size = 14.sp, weight = FontWeight.SemiBold, color = if (c.dark) lerpColor(t, Color.White, 0.55f) else t)
                                MonoText("${l.size} ALBUMS", size = 9.sp)
                            }
                            Icon(RichIcons.Right, null, tint = if (c.dark) lerpColor(t, Color.White, 0.55f) else t, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Buttons on a coloured hero: white, or white glass. */
@Composable
fun HeroButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, solid: Boolean = false, col: Color, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.height(38.dp).clip(RoundedCornerShape(7.dp)).background(if (solid) Color.White else Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = if (solid) 0f else 0.28f), RoundedCornerShape(7.dp)).press(onClick, label = label, tag = tag).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = if (solid) col else Color.White, modifier = Modifier.size(16.dp))
        Body(label, size = 13.sp, weight = FontWeight.SemiBold, color = if (solid) col else Color.White)
    }
}
