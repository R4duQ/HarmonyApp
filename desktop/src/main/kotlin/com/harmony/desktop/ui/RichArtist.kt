package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.online.ArtistInfo
import com.harmony.desktop.player.Art
import java.util.Calendar

/** What Wikipedia and MusicBrainz say of the artist, once fetched. */
@Composable
fun rememberArtistInfo(app: DesktopApp, name: String): ArtistInfo? {
    val initial = remember(app.online, name) { app.online?.cachedArtist(name) }
    val info by produceState(initial, app.online, name) {
        value = runCatching { app.online?.artist(name) }.getOrNull() ?: value
    }
    return info
}

/** Albums by the artist and the albums by others they sing on. */
private fun appearancesOf(artist: String, index: LibraryIndex): List<AlbumEntry> =
    index.albums.filter { a -> !a.artist.equals(artist, true) && a.tracks.any { t -> t.artist.contains(artist, true) || t.title.contains(artist, true) } }

/**
 * The artist page (Figma "Artist"): their photo and story, what you have of
 * them and how much you play them; Discography with categories; Credits (every
 * song of theirs here) and Appearances (albums by others they're on).
 */
@Composable
fun RichArtistPage(app: DesktopApp, loader: ImageLoader, artist: String, tab: Int) {
    val nav = LocalNav.current
    val index = LocalIndex.current
    val albums = index.albumsBy(artist)
    val songs = index.tracksBy(artist)
    if (albums.isEmpty() && songs.isEmpty()) {
        RichPage { RichEmpty(RichIcons.User, "Nothing by $artist here", "None of your music folders has songs by this artist.", action = "Back", onAction = nav::back) }
        return
    }
    val info = rememberArtistInfo(app, artist)
    val appearances = remember(index, artist) { appearancesOf(artist, index) }
    CompositionLocalProvider(LocalImageLoader provides loader) {
        RichPage(tag = "artist_page") {
            if (tab == 0) ArtistHero(app, loader, artist, info, albums, songs) else ArtistCompactHeader(app, loader, artist, albums, songs)
            Column(Modifier.padding(horizontal = RichGutter)) {
                var filter by rememberSaveable { mutableStateOf("") }
                RTabs(
                    listOf("Overview" to null, "Discography" to albums.size.toString(), "Credits" to songs.size.toString(), "Appearances" to appearances.size.toString()), tab,
                    { nav.replace(Place.ArtistPage(artist, it)) },
                ) { if (tab != 0) RFilterField(filter, { filter = it }, "Filter", width = 180.dp) }
                when (tab) {
                    0 -> ArtistOverview(app, loader, artist, info, albums, songs, appearances)
                    1 -> Discography(app, loader, artist, albums, appearances, filter)
                    2 -> ArtistSongs(app, artist, songs.filter { filter.isBlank() || it.title.contains(filter, true) || it.album.contains(filter, true) })
                    else -> Column(Modifier.padding(top = 24.dp, bottom = 44.dp)) {
                        val shown = appearances.filter { filter.isBlank() || it.title.contains(filter, true) || it.artist.contains(filter, true) }
                        if (shown.isEmpty()) RichEmpty(RichIcons.Users, "No appearances here", "Albums by other artists that $artist sings on show up here.")
                        else AlbumGrid(app, loader, shown) { listOfNotNull(it.artist, it.year?.toString()).joinToString(" · ") }
                    }
                }
            }
        }
    }
}

/** Play artist, Start radio, Shuffle, the heart, tag, share, more. */
@Composable
private fun RowScope.ArtistButtons(app: DesktopApp, artist: String, songs: List<LocalTrack>, compact: Boolean) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val index = LocalIndex.current
    val user by app.user.data.collectAsState()
    var menu by remember { mutableStateOf<String?>(null) }
    val loved = user.flag("loveArtist:$artist", false)
    val best = songs.sortedByDescending { index.plays(it.path) }
    RButton("Play artist", { app.play(best) }, icon = RichIcons.Play, kind = RKind.Primary, tag = "artist_play")
    RButton("Start radio", {
        val seed = best.first()
        app.play(listOf(seed) + radioPicks(index, seed, setOf(seed.path), 30))
        fx.toast("Radio from $artist", RichIcons.Radio)
    }, icon = RichIcons.Radio, kind = if (compact) RKind.Ghost else RKind.Soft)
    if (!compact) RButton("Shuffle", { app.play(songs.shuffled()) }, icon = RichIcons.Shuffle)
    RIconButton(if (loved) RichIcons.HeartFilled else RichIcons.Heart, if (loved) "Unfollow" else "Love artist", { app.user.setPref("loveArtist:$artist", !loved) }, tint = if (loved) c.accent else c.ink, tag = "artist_love")
    if (!compact) Box { RIconButton(RichIcons.Tag, "Tag", { menu = "tag" }); if (menu == "tag") TagMenu(app, { menu = null }, artist = artist) }
    if (!compact) RIconButton(RichIcons.Phone, "Send to phone", { app.sendToPhone(songs, fx) })
    Box {
        RIconButton(RichIcons.More, "More", { menu = "more" })
        if (menu == "more") RMenu({ menu = null }) {
            RMenuItem("Play next", RichIcons.Right) { app.queue(best, fx, next = true); menu = null }
            RMenuItem("Add to queue", RichIcons.Plus) { app.queue(best, fx); menu = null }
            RMenuItem("Add to playlist", RichIcons.Playlist) { menu = "playlist" }
        }
        if (menu == "playlist") PlaylistMenu(app, songs.map { it.path }, { menu = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistHero(app: DesktopApp, loader: ImageLoader, artist: String, info: ArtistInfo?, albums: List<AlbumEntry>, songs: List<LocalTrack>) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    HeaderWash {
        BoxWithConstraints(Modifier.fillMaxWidth().height(340.dp)) {
            // The photo on the right, fading into the wash.
            val photo = info?.imageUrl
            if (photo != null) Box(Modifier.align(Alignment.TopEnd).width(maxWidth * 0.46f).fillMaxHeight()) {
                ArtImage(
                    Art.Url(photo),
                    loader,
                    RoundedCornerShape(0.dp),
                    Modifier.fillMaxSize(),
                    fallback = albums.firstOrNull()?.cover?.art(),
                )
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to c.headerWash, 0.45f to c.headerWash.copy(alpha = 0.55f), 1f to c.headerWash.copy(alpha = 0f))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to c.background.copy(alpha = 0f), 1f to c.background)))
            } else albums.firstOrNull()?.let { a ->
                Cover(a.cover.art(), loader, 220.dp, Modifier.align(Alignment.CenterEnd).padding(end = RichGutter), radius = 110.dp)
            }
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = RichGutter).padding(bottom = 30.dp).width(maxWidth * 0.62f)) {
                MonoText(listOfNotNull("ARTIST", info?.area?.uppercase()).joinToString(" · "), size = 11.sp, color = c.accent)
                Heading(artist, 58.sp, Modifier.padding(top = 6.dp), maxLines = 2)
                val facts = listOfNotNull(
                    info?.born?.let { "Born $it" },
                    info?.activeSince?.let { "Active since $it" },
                    info?.labels?.take(2)?.takeIf { it.isNotEmpty() }?.joinToString(" / "),
                )
                if (facts.isNotEmpty()) Body(facts.joinToString(" · "), Modifier.padding(top = 8.dp), size = 14.sp)
                val genres = (info?.genres.orEmpty().map { it.replaceFirstChar { ch -> ch.uppercase() } } + albums.mapNotNull { it.genre?.let(LibraryIndex::normalizeGenre) }).distinct().take(4)
                if (genres.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    genres.forEach { g -> RSmallChip(g) { nav.genre(GenreFamily.of(g)) } }
                }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { ArtistButtons(app, artist, songs, compact = false) }
            }
        }
    }
    // Your numbers.
    val year = Calendar.getInstance().get(Calendar.YEAR)
    val thisYear = Calendar.getInstance().apply { set(year, 0, 1, 0, 0, 0) }.timeInMillis
    val minutes = songs.filter { index.lastPlayed(it.path) >= thisYear }.sumOf { index.plays(it.path) * it.durationMs } / 60_000
    val rank = remember(index) { index.artists.sortedByDescending { index.artistPlays(it) } }.indexOfFirst { it.equals(artist, true) } + 1
    Row(Modifier.padding(horizontal = RichGutter).padding(top = 6.dp, bottom = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        StatCard("ALBUMS IN YOUR LIBRARY", albums.size.toString(), Modifier.weight(1f))
        StatCard("TRACKS", songs.size.toString(), Modifier.weight(1f))
        StatCard("PLAYED THIS YEAR", if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min", Modifier.weight(1f))
        StatCard("YOUR TOP ARTISTS", if (index.artistPlays(artist) > 0 && rank > 0) "#$rank" else "—", Modifier.weight(1f))
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    RCard(modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            MonoText(label, size = 9.sp)
            Heading(value, 24.sp, Modifier.padding(top = 4.dp), color = c.ink)
        }
    }
}

@Composable
private fun ArtistCompactHeader(app: DesktopApp, loader: ImageLoader, artist: String, albums: List<AlbumEntry>, songs: List<LocalTrack>) {
    val c = LocalHarmonyColors.current
    HeaderWash {
        Row(Modifier.fillMaxWidth().padding(horizontal = RichGutter).padding(top = 28.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(app, artist, 96.dp, albums.firstOrNull()?.cover?.art())
            Column(Modifier.padding(start = 22.dp).weight(1f)) {
                MonoText("ARTIST", size = 11.sp, color = c.accent)
                Heading(artist, 38.sp, Modifier.padding(top = 4.dp))
                Body("${albums.size} album${if (albums.size == 1) "" else "s"} · ${songs.size} tracks · ${longDuration(songs.sumOf { it.durationMs })}", Modifier.padding(top = 4.dp), size = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { ArtistButtons(app, artist, songs, compact = true) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistOverview(app: DesktopApp, loader: ImageLoader, artist: String, info: ArtistInfo?, albums: List<AlbumEntry>, songs: List<LocalTrack>, appearances: List<AlbumEntry>) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val np by app.deck.nowPlaying.collectAsState()
    var more by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 24.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        Column(Modifier.weight(1f)) {
            RSectionHeader("About", action = if (info?.wikiUrl != null) "Wikipedia" else null, onAction = { info?.wikiUrl?.let { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(it)) } } })
            Body(
                info?.about?.let { if (more && info.aboutMore != null) it + "\n\n" + info.aboutMore else it }
                    ?: if (app.online == null) "Artist stories come from Wikipedia when Harmony is online." else "Looking for $artist on Wikipedia…",
                Modifier.padding(top = 12.dp), size = 14.sp, color = c.ink, maxLines = if (more) 60 else 7, lineHeight = 21.sp,
            )
            if (info?.about != null) RLink(if (more) "Show less" else "Read the full article", { more = !more }, Modifier.padding(top = 10.dp))
            // Popular tracks.
            val popular = songs.sortedWith(compareByDescending<LocalTrack> { index.plays(it.path) }.thenByDescending { it.year ?: 0 }).take(6)
            Column(Modifier.padding(top = 34.dp)) {
                RSectionHeader("Popular tracks", action = "All ${songs.size}", onAction = { nav.replace(Place.ArtistPage(artist, 2)) })
                Column(Modifier.padding(top = 12.dp)) {
                    popular.forEachIndexed { i, t ->
                        val playing = np?.key == t.path
                        HoverRow(Modifier.fillMaxWidth().height(52.dp), selected = playing, onClick = { app.play(popular, i) }) {
                            MonoText((i + 1).toString(), Modifier.padding(start = 10.dp).width(26.dp))
                            Cover(t.art(), loader, 36.dp, radius = 4.dp)
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = if (playing) c.accent else c.ink)
                                Body(t.album, size = 12.sp)
                            }
                            MonoText("${index.plays(t.path)} plays", Modifier.width(70.dp))
                            MonoText(clock(t.durationMs), Modifier.padding(end = 10.dp).width(36.dp))
                        }
                    }
                }
            }
        }
        // The facts card and "in their prime".
        Column(Modifier.width(330.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            RCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    info?.born?.let { FactRow("Born", it) }
                    info?.area?.let { FactRow("From", it) }
                    if (!info?.aliases.isNullOrEmpty()) FactRow("Also known as", info!!.aliases.take(3).joinToString(", "))
                    if (!info?.memberOf.isNullOrEmpty()) FactRow("Member of", info!!.memberOf.take(3).joinToString(", "))
                    if (!info?.labels.isNullOrEmpty()) FactRow("Labels", info!!.labels.take(3).joinToString(", "))
                    FactRow("Sources", if (info == null) "Your files" else "Wikipedia · MusicBrainz · your files")
                }
            }
            val years = albums.mapNotNull { it.year }
            if (years.size >= 2) RCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Heading("In their prime", 19.sp)
                    // The years whose albums you play most.
                    val byYear = albums.filter { it.year != null }.groupBy { it.year!! }.mapValues { (_, list) -> list.sumOf { it.plays } + list.size }
                    val peak = byYear.maxByOrNull { it.value }?.key ?: years.max()
                    val from = years.min()
                    val to = years.max()
                    Body("Your most played years of $artist are around $peak.", Modifier.padding(top = 6.dp), size = 12.sp, maxLines = 2)
                    Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(46.dp)) {
                        val max = byYear.values.max().coerceAtLeast(1)
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                            (from..to).forEach { y ->
                                val v = byYear[y] ?: 0
                                Box(Modifier.weight(1f).fillMaxHeight((0.08f + 0.92f * v / max).coerceAtMost(1f)).clip(RoundedCornerShape(2.dp)).background(if (kotlin.math.abs(y - peak) <= 1) c.accentFill else c.waveRest))
                            }
                        }
                    }
                    Row(Modifier.padding(top = 6.dp).fillMaxWidth()) { MonoText(from.toString(), Modifier.weight(1f)); MonoText(to.toString()) }
                    val prime = albums.filter { (it.year ?: 0) in (peak - 1)..(peak + 1) }.flatMap { it.tracks }
                    RButton("Play the best of these years", { app.play(prime.sortedByDescending { index.plays(it.path) }) }, Modifier.padding(top = 12.dp), icon = RichIcons.Play, height = 34.dp, enabled = prime.isNotEmpty())
                }
            }
        }
    }
    // Albums.
    if (albums.isNotEmpty()) Column(Modifier.padding(top = 40.dp)) {
        RSectionHeader("Albums", count = albums.size.toString(), action = "Discography", onAction = { nav.replace(Place.ArtistPage(artist, 1)) })
        CardRow(albums, Modifier.padding(top = 16.dp)) { a, w -> AlbumCard(a.title, listOfNotNull(a.year?.toString(), releaseKind(a)).joinToString(" · "), a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) }) }
    }
    // Associated: groups and the people they sing with here.
    val associated = (info?.memberOf.orEmpty() + songs.flatMap { index.featured(it) }.filter { !it.equals(artist, true) })
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(12)
    if (associated.isNotEmpty()) Column(Modifier.padding(top = 40.dp)) {
        RSectionHeader("Collaborators in your library", count = associated.size.toString())
        CardRow(associated, Modifier.padding(top = 16.dp), cardWidth = 120.dp, gap = 22.dp) { name, w ->
            val n = songs.count { index.featured(it).any { f -> f.equals(name, true) } }
            PersonCircle(app, name, if (n > 0) "$n track${if (n == 1) "" else "s"} together" else "Member", w - 16.dp, { nav.artist(name) })
        }
    }
    if (appearances.isNotEmpty()) Column(Modifier.padding(top = 40.dp)) {
        RSectionHeader("Appears on", count = appearances.size.toString(), action = "All", onAction = { nav.replace(Place.ArtistPage(artist, 3)) })
        CardRow(appearances, Modifier.padding(top = 16.dp)) { a, w -> AlbumCard(a.title, a.artist, a.cover.art(), loader, { nav.album(a) }, width = w) }
    }
    // Recommended: albums from the same family by others you have.
    val family = GenreFamily.of(albums.firstOrNull()?.genre)
    val recs = index.albums.filter { !it.artist.equals(artist, true) && GenreFamily.of(it.genre) == family && it.genre != null }.sortedByDescending { it.plays }.take(12)
    if (recs.isNotEmpty()) Column(Modifier.padding(top = 40.dp)) {
        RSectionHeader("If you like $artist", subtitle = "More ${family.label.lowercase()} from your library")
        CardRow(recs, Modifier.padding(top = 16.dp)) { a, w -> AlbumCard(a.title, a.artist, a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) }) }
    }
    Spacer(Modifier.height(44.dp))
}

@Composable
private fun FactRow(label: String, value: String) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth()) {
        MonoText(label.uppercase(), Modifier.width(110.dp).padding(top = 2.dp), size = 9.sp)
        Body(value, Modifier.weight(1f), size = 13.sp, color = c.ink, maxLines = 3)
    }
}

/** Discography: category chips, sort, grid or list, and sections with counts. */
@Composable
private fun Discography(app: DesktopApp, loader: ImageLoader, artist: String, albums: List<AlbumEntry>, appearances: List<AlbumEntry>, filter: String) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val user by app.user.data.collectAsState()
    val kinds = listOf("All", "Albums", "Singles & EPs", "Compilations", "Appearances")
    var kind by rememberSaveable { mutableStateOf("All") }
    val sort = user.pref("discoSort", "Newest")
    val grid = user.flag("discoGrid", true)
    fun sorted(l: List<AlbumEntry>) = when (sort) {
        "Oldest" -> l.sortedBy { it.year ?: 0 }
        "Most played" -> l.sortedByDescending { it.plays }
        "A–Z" -> l.sortedBy { it.title.lowercase() }
        else -> l.sortedByDescending { it.year ?: 0 }
    }.filter { filter.isBlank() || it.title.contains(filter, true) }
    val full = albums.filter { releaseKind(it) == "Album" }
    val small = albums.filter { releaseKind(it) == "Single" || releaseKind(it) == "EP" }
    val comps = albums.filter { releaseKind(it) == "Compilation" }
    val counts = mapOf("All" to albums.size + appearances.size, "Albums" to full.size, "Singles & EPs" to small.size, "Compilations" to comps.size, "Appearances" to appearances.size)
    Row(Modifier.padding(top = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            kinds.filter { it == "All" || (counts[it] ?: 0) > 0 }.forEach { k -> RChip(k, kind == k, { kind = k }, count = counts[k].toString(), tag = "disco_$k") }
        }
        RSelect(sort, listOf("Newest", "Oldest", "Most played", "A–Z"), { app.user.setPref("discoSort", it) }, icon = RichIcons.Sort)
        Spacer(Modifier.width(8.dp))
        RSegmentedIcons(grid) { app.user.setPref("discoGrid", it) }
    }
    val sections = listOf("Albums" to full, "Singles & EPs" to small, "Compilations" to comps, "Appearances" to appearances)
        .filter { (k, l) -> l.isNotEmpty() && (kind == "All" || kind == k) }
    sections.forEach { (title, list) ->
        Column(Modifier.padding(top = 28.dp)) {
            Row(verticalAlignment = Alignment.Bottom) { Heading(title, 23.sp); MonoText(list.size.toString(), Modifier.padding(start = 8.dp, bottom = 4.dp)) }
            Spacer(Modifier.height(16.dp))
            val shown = sorted(list)
            if (grid) AlbumGrid(app, loader, shown) { a -> if (title == "Appearances") a.artist else listOfNotNull(a.year?.toString(), "${a.tracks.size} tracks").joinToString(" · ") }
            else Column {
                shown.forEach { a ->
                    HoverRow(Modifier.fillMaxWidth().height(60.dp), onClick = { nav.album(a) }) {
                        Cover(a.cover.art(), loader, 44.dp, Modifier.padding(start = 8.dp), radius = 4.dp)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Body(a.title, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                            Body(if (title == "Appearances") a.artist else releaseKind(a), size = 12.sp)
                        }
                        MonoText(a.year?.toString() ?: "—", Modifier.width(60.dp))
                        MonoText("${a.tracks.size} tracks", Modifier.width(80.dp))
                        MonoText(longDuration(a.durationMs), Modifier.width(80.dp))
                        RBadge(a.format, Modifier.padding(end = 12.dp))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(44.dp))
}

/** Grid and list as two icon buttons side by side. */
@Composable
fun RSegmentedIcons(grid: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.height(34.dp).clip(RoundedCornerShape(7.dp)).background(c.soft).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(true to RichIcons.Grid, false to RichIcons.ListIcon).forEach { (g, icon) ->
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(5.dp)).background(if (grid == g) c.surface else c.soft).press({ onChange(g) }, label = if (g) "Grid" else "List", tag = if (g) "view_grid" else "view_list"),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = if (grid == g) c.ink else c.muted, modifier = Modifier.size(15.dp)) }
        }
    }
}

/** Album cards wrapped to the width. */
@Composable
fun AlbumGrid(app: DesktopApp, loader: ImageLoader, albums: List<AlbumEntry>, line: (AlbumEntry) -> String) {
    val nav = LocalNav.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 26.dp
        val cols = ((maxWidth + gap) / (168.dp + gap)).toInt().coerceAtLeast(2)
        val w = (maxWidth - gap * (cols - 1)) / cols
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            albums.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { a -> AlbumCard(a.title, line(a), a.cover.art(), loader, { nav.album(a) }, width = w, onPlay = { app.play(a.tracks) }) }
                }
            }
        }
    }
}

/** Every song by the artist here, by album. */
@Composable
private fun ArtistSongs(app: DesktopApp, artist: String, songs: List<LocalTrack>) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val np by app.deck.nowPlaying.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    Column(Modifier.padding(top = 20.dp, bottom = 44.dp)) {
        Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            MonoText("TITLE", Modifier.weight(1.3f), size = 9.sp)
            MonoText("ALBUM", Modifier.weight(1f), size = 9.sp)
            MonoText("ROLE", Modifier.width(110.dp), size = 9.sp)
            MonoText("PLAYS", Modifier.width(60.dp), size = 9.sp)
            MonoText("TIME", Modifier.width(44.dp), size = 9.sp)
        }
        HLine()
        songs.forEachIndexed { i, t ->
            val playing = np?.key == t.path
            HoverRow(Modifier.fillMaxWidth().height(44.dp), selected = playing, onClick = { app.play(songs, i) }) {
                Row(Modifier.padding(start = 10.dp).weight(1.3f), verticalAlignment = Alignment.CenterVertically) {
                    if (t.path in settings.favorites) Icon(RichIcons.HeartFilled, null, tint = c.accent, modifier = Modifier.padding(end = 6.dp).size(12.dp))
                    Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = if (playing) c.accent else c.ink)
                }
                Body(t.album, Modifier.weight(1f).press({ nav.album(t.album, t.albumArtist ?: t.artist) }, label = t.album), size = 12.sp)
                Body(if ((t.albumArtist ?: t.artist).equals(artist, true) && !t.artist.contains(" feat", true)) "Main artist" else "Featured", Modifier.width(110.dp), size = 12.sp)
                MonoText(index.plays(t.path).toString(), Modifier.width(60.dp))
                MonoText(clock(t.durationMs), Modifier.padding(end = 10.dp).width(34.dp))
            }
        }
    }
}
