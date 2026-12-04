package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.PlayStat
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What Listen picks from the library: worked out once per change. */
private class ListenPicks(
    val featured: List<AlbumEntry>,
    val top: List<LocalTrack>,
    val topIsMostPlayed: Boolean,
    val mixName: String?,
    val mix: List<LocalTrack>,
    val jumpBackIn: List<AlbumEntry>,
)

private fun pick(all: List<LocalTrack>, stats: Map<String, PlayStat>): ListenPicks {
    val albumList = albums(all)
    val newest = albumList.sortedByDescending { a -> a.tracks.maxOf { it.modified } }
    val played = all.filter { (stats[it.path]?.count ?: 0) > 0 }
        .sortedWith(compareByDescending<LocalTrack> { stats[it.path]!!.count }.thenByDescending { stats[it.path]!!.lastPlayed })
    val top = if (played.isNotEmpty()) played.take(10) else all.sortedByDescending { it.modified }.take(10)
    // The mix: the genre played most (or simply most common), else the artist played most.
    val genreWeight = all.filter { !it.genre.isNullOrBlank() }.groupBy { it.genre!!.trim() }
        .mapValues { (_, t) -> t.sumOf { 1 + 4 * (stats[it.path]?.count ?: 0) } }
    val genre = genreWeight.maxByOrNull { it.value }?.key
    val mix = when {
        genre != null -> genre to all.filter { it.genre?.trim() == genre }
        all.isNotEmpty() -> {
            val artist = (played.firstOrNull() ?: all.first()).let { it.albumArtist ?: it.artist }
            artist to all.filter { (it.albumArtist ?: it.artist) == artist }
        }
        else -> null
    }
    val lastPlayed = albumList
        .map { a -> a to (a.tracks.maxOfOrNull { stats[it.path]?.lastPlayed ?: 0L } ?: 0L) }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
        .map { it.first }
    return ListenPicks(
        featured = newest.take(5),
        top = top,
        topIsMostPlayed = played.isNotEmpty(),
        mixName = mix?.first,
        mix = mix?.second.orEmpty(),
        jumpBackIn = (lastPlayed + newest).distinct().take(4),
    )
}

/**
 * Listen (Figma "Listen"): the newest record on the lavender card, the songs
 * played most beside it, the albums to jump back into, and two ways to start.
 */
@Composable
fun ListenPage(app: DesktopApp, loader: ImageLoader, onOpenAlbum: (String, String) -> Unit, onOpenNowPlaying: () -> Unit, onOpenQueue: () -> Unit) {
    val all by app.tracks.collectAsState()
    val stats by app.plays.stats.collectAsState()
    val scan by app.scan.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val picks = remember(all, stats) { pick(all, stats) }
    if (all.isEmpty()) return EmptyLibrary(app, "Listen")
    ScrollPage(Modifier.testTag("listen_page")) {
        PageTop("Your library", "Listen")
        if (scan != null) ScanLine(app)
        Row(Modifier.padding(top = 27.dp).fillMaxWidth().height(330.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Featured(app, loader, picks.featured, playing, onOpenAlbum, Modifier.weight(743f).fillMaxHeight())
            MostPlayed(app, loader, picks, Modifier.weight(373f).fillMaxHeight())
        }
        SectionTitle("Jump back in", Modifier.padding(top = 36.dp))
        Row(Modifier.padding(top = 22.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            picks.jumpBackIn.forEach { a -> JumpCard(a, loader, Modifier.weight(1f)) { onOpenAlbum(a.album, a.artist) } }
            repeat(4 - picks.jumpBackIn.size) { Spacer(Modifier.weight(1f)) }
        }
        Row(Modifier.padding(top = 26.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            PillButton("Shuffle everything", { app.shufflePlay(all); onOpenNowPlaying() }, tag = "shuffle_all")
            PillButton("Your mix", { app.shufflePlay(picks.mix); onOpenQueue() }, kind = PillKind.Tonal, enabled = picks.mix.isNotEmpty(), tag = "your_mix")
            picks.mixName?.let { Mono("${it} · ${count(picks.mix.size, "song")}", modifier = Modifier.align(Alignment.CenterVertically).padding(start = 6.dp)) }
        }
    }
}

/** The newest albums on the lavender card, one at a time, each with its record. */
@Composable
private fun Featured(app: DesktopApp, loader: ImageLoader, featured: List<AlbumEntry>, playing: Boolean, onOpenAlbum: (String, String) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    var index by remember(featured) { mutableIntStateOf(0) }
    LaunchedEffect(featured) {
        while (featured.size > 1) {
            // Wall-clock time, so the turning never keeps a test's clock busy.
            withContext(Dispatchers.Default) { delay(9_000) }
            index = (index + 1) % featured.size
        }
    }
    val np by app.deck.nowPlaying.collectAsState()
    BoxWithConstraints(modifier.clip(RoundedCornerShape(12.dp)).background(c.featured).testTag("featured")) {
        val cover = if (maxWidth < 700.dp) 200.dp else 245.dp
        // The card's text keeps its dark colours in both themes.
        CompositionLocalProvider(LocalHarmonyColors provides LightColors) {
            AnimatedContent(featured.getOrNull(index), transitionSpec = { fadeIn(tween(400)).togetherWith(fadeOut(tween(300))) }) { a ->
                if (a == null) return@AnimatedContent
                Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                    Column(Modifier.weight(1f).padding(start = 26.dp, top = 24.dp, end = 16.dp)) {
                        Mono("New in your library", c.featuredEyebrow)
                        Text(
                            a.album, fontSize = 35.sp, fontWeight = FontWeight.Bold, color = LightColors.ink, lineHeight = 41.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 36.dp),
                        )
                        Text(a.artist, fontSize = 17.sp, color = c.featuredMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp))
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.padding(bottom = 39.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton("Open album", { onOpenAlbum(a.album, a.artist) }, tag = "featured_open")
                            PillButton("Play", { app.player.playLocal(a.tracks.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 })), 0) }, kind = PillKind.Surface, tag = "featured_play")
                        }
                    }
                    Vinyl(
                        Art.Local(a.cover), loader, cover, spinning = playing && a.tracks.any { it.path == np?.key },
                        modifier = Modifier.align(Alignment.CenterVertically).padding(end = 34.dp).semantics { contentDescription = "${a.album} by ${a.artist}" },
                    )
                }
            }
        }
        if (featured.size > 1) Mono("${index + 1} / ${featured.size}", c.featuredEyebrow, Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 26.dp))
    }
}

/** The three songs played most (or the newest, before anything was played). */
@Composable
private fun MostPlayed(app: DesktopApp, loader: ImageLoader, picks: ListenPicks, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    SurfaceCard(modifier.testTag("most_played"), padding = PaddingValues(start = 22.dp, end = 25.dp, top = 23.dp)) {
        Mono(if (picks.topIsMostPlayed) "Most played" else "Recently added", c.accent)
        Spacer(Modifier.height(14.dp))
        picks.top.take(3).forEachIndexed { i, t ->
            if (i > 0) HLine()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).hoverClick({ app.player.playLocal(picks.top, i) }).padding(vertical = 13.dp).testTag("top_$i"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtImage(Art.Local(t), loader, RoundedCornerShape(4.dp), Modifier.size(55.dp))
                Column(Modifier.padding(start = 15.dp)) {
                    Text(t.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (np?.key == t.path) c.accent else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

/** A "Jump back in" card: cover 104, the album over two lines, the artist. */
@Composable
private fun JumpCard(a: AlbumEntry, loader: ImageLoader, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(
        modifier.height(133.dp).clip(RoundedCornerShape(10.dp)).background(c.surface).hoverClick(onClick).padding(start = 14.dp, top = 15.dp, end = 12.dp, bottom = 14.dp)
            .semantics { contentDescription = a.album },
    ) {
        ArtImage(Art.Local(a.cover), loader, RoundedCornerShape(4.dp), Modifier.size(104.dp))
        Column(Modifier.padding(start = 11.dp, top = 15.dp).fillMaxHeight()) {
            Text(a.album, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text(a.artist, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 21.dp))
        }
    }
}
