package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.NowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sin

/** Nothing playing: one card and a way to start. */
@Composable
private fun NothingPlaying(app: DesktopApp, title: String) {
    val c = LocalHarmonyColors.current
    val all by app.tracks.collectAsState()
    ScrollPage {
        PageTop("Playback", title)
        SurfaceCard(Modifier.padding(top = 26.dp).fillMaxWidth().testTag("nothing_playing"), padding = PaddingValues(horizontal = 43.dp, vertical = 64.dp)) {
            Text("Nothing is playing", fontSize = 35.sp, fontWeight = FontWeight.Bold, color = c.ink)
            Text(
                "Pick something from your library, or play music on your phone and it shows up here through Connect.",
                fontSize = 17.sp, color = c.muted, modifier = Modifier.padding(top = 18.dp),
            )
            PillButton("Shuffle everything", { app.shufflePlay(all) }, enabled = all.isNotEmpty(), modifier = Modifier.padding(top = 36.dp))
        }
    }
}

/**
 * Now Playing (Figma "Now Playing"): the record sleeve on the left, what's
 * spinning on the right (with its waveform, elapsed in dot digits, and what's
 * next), and the ways on from here under them.
 */
@Composable
fun NowPlayingPage(
    app: DesktopApp,
    loader: ImageLoader,
    onOpenQueue: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenOutput: () -> Unit,
    onOpenDetails: () -> Unit,
) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val engine by app.player.engineState.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val position = rememberPosition(playing) { app.deck.positionMs() }
    val song = np ?: return NothingPlaying(app, "Now Playing")
    // The waveform is of the file playing here; a phone playing itself has none to show.
    val source = engine.source.takeIf { !song.onPhone }
    val bars by produceState(source?.let { com.harmony.desktop.engine.Waveforms.cached(it) }, source) {
        value = source?.let { com.harmony.desktop.engine.Waveforms.cached(it) ?: com.harmony.desktop.engine.Waveforms.of(it) }
    }
    ScrollPage(Modifier.testTag("now_playing")) {
        PageTop("Playback", "Now Playing")
        BoxWithConstraints(Modifier.padding(top = 27.dp).fillMaxWidth()) {
            val sleeveWidth = (maxWidth - 24.dp) * (644f / 1112f)
            // The record as big as the sleeve card allows, 348 at most.
            val cover = minOf(348.dp, (sleeveWidth - 67.dp - 30.dp) / 1.467f)
            val cardHeight = maxOf(505.dp, cover + 157.dp)
            Row(Modifier.fillMaxWidth().height(cardHeight), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                // The sleeve.
                Column(Modifier.weight(644f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(c.surface).padding(start = 28.dp, end = 28.dp, top = 29.dp, bottom = 26.dp)) {
                    Row {
                        Mono("Side A")
                        Spacer(Modifier.weight(1f))
                        Mono("33⅓ RPM", modifier = Modifier.padding(end = 40.dp))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        AnimatedContent(song, contentKey = { it.key }, transitionSpec = { fadeIn(tween(300)).togetherWith(fadeOut(tween(160))) }) { s ->
                            Vinyl(s.art, loader, cover, spinning = playing, modifier = Modifier.padding(start = 39.dp).semantics { contentDescription = "${s.album.ifBlank { s.title }} sleeve" })
                        }
                    }
                    HLine()
                    Mono(song.album.ifBlank { song.title }, modifier = Modifier.padding(top = 21.dp))
                }
                // What's spinning.
                Column(Modifier.weight(468f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(c.surface).padding(start = 26.dp, end = 26.dp, top = 31.dp)) {
                    Mono(if (song.onPhone) "Spinning on ${song.fromPhone}" else "Now spinning", c.accent)
                    AnimatedContent(song, contentKey = { it.key }, transitionSpec = { fadeIn(tween(300)).togetherWith(fadeOut(tween(150))) }) { s ->
                        Column {
                            Text(s.title, fontSize = 43.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp).testTag("np_title"))
                            Text(s.artist, fontSize = 22.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    val local = app.tracks.collectAsState().value.firstOrNull { it.path == song.key }
                    PillButton(
                        when {
                            local?.lossless == true -> "Lossless"
                            song.quality != null -> song.quality
                            else -> "Audio details"
                        },
                        onOpenDetails, kind = PillKind.Tonal, modifier = Modifier.padding(top = 21.dp), tag = "np_details",
                    )
                    WaveCard(bars, position, song.durationMs, app.deck::seek, Modifier.padding(top = 29.dp, start = 0.dp).fillMaxWidth().height(86.dp))
                    Spacer(Modifier.weight(1f))
                    HLine()
                    Mono("Up next", modifier = Modifier.padding(top = 24.dp))
                    val next = song.upNext.firstOrNull()
                    Row(
                        Modifier
                            .padding(top = 11.dp, bottom = 34.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .then(
                                if (next == null) Modifier else Modifier.hoverClick({
                                    val entry = next.entryId
                                    when {
                                        entry != null -> app.player.sharedPlay(entry)
                                        next.queueIndex != null -> app.deck.playQueueItem(next.queueIndex)
                                        else -> app.deck.next()
                                    }
                                }),
                            )
                            .testTag("np_next"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (next == null) {
                            Text("Nothing after this song", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(vertical = 18.dp))
                        } else {
                            ArtImage(next.art, loader, RoundedCornerShape(4.dp), Modifier.size(56.dp))
                            Column(Modifier.padding(start = 15.dp)) {
                                Text(next.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(next.artist, fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
            }
        }
        val local = song.fromPhone == null
        val fav = local && song.key in settings.favorites
        Row(Modifier.padding(top = 37.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            PillButton("Up next", onOpenQueue, kind = PillKind.Tonal, tag = "np_up_next")
            PillButton("Equalizer", onOpenEqualizer, kind = PillKind.Tonal, enabled = !song.onPhone, tag = "np_equalizer")
            PillButton("Play on", onOpenOutput, kind = PillKind.Tonal, tag = "np_play_on")
            if (local) PillButton(if (fav) "In favourites" else "Add to favourites", { app.toggleFavorite(song.key) }, kind = PillKind.Tonal, tag = "np_favourite")
            PillButton("Stop", app.deck::stop, kind = PillKind.Tonal, tag = "np_stop")
        }
    }
}

/**
 * The waveform card: "ELAPSED" and the time in dot digits, the song's shape
 * as 68 thin bars (played ones in the accent colour), and its start and end.
 * A click or a drag on the bars seeks.
 */
@Composable
private fun WaveCard(bars: FloatArray?, position: State<Long>, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val seek by rememberUpdatedState(onSeek)
    val shown = remember(bars) { resample(bars ?: FloatArray(96) { i -> 0.3f + 0.4f * (0.5f + 0.5f * sin(i * 0.55f)) * (0.6f + 0.4f * sin(i * 0.13f)) }, 68) }
    Row(modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 18.dp, top = 13.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(128.dp)) {
            Mono("Elapsed", c.ink)
            Text(
                formatTime(position.value), fontFamily = Bitcount, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, color = c.ink, maxLines = 1,
                modifier = Modifier.padding(top = 0.dp).testTag("np_elapsed"),
            )
        }
        Column(Modifier.weight(1f).padding(top = 15.dp)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(durationMs) { detectTapGestures { o -> if (durationMs > 0) seek(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) } }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures { ch, _ ->
                            ch.consume()
                            if (durationMs > 0) seek(((ch.position.x / size.width).coerceIn(0f, 1f) * durationMs).toLong())
                        }
                    }
                    .semantics { contentDescription = "Song waveform" }
                    .testTag("np_wave"),
            ) {
                val n = shown.size
                val step = size.width / n
                val w = 1.7.dp.toPx()
                val played = if (durationMs > 0) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                for (i in 0 until n) {
                    val h = size.height * shown[i].coerceIn(0.12f, 1f)
                    val done = (i + 0.5f) / n <= played
                    drawRoundRect(
                        if (done) c.accent else c.waveRest,
                        topLeft = Offset(i * step + (step - w) / 2, size.height - h), size = Size(w, h), cornerRadius = CornerRadius(w / 2),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 9.dp)) {
                Mono("0:00", c.ink)
                Spacer(Modifier.weight(1f))
                Mono(formatTime(durationMs), c.ink)
            }
        }
    }
}

/** [bars] as [n] bars, each the loudest of the ones it covers. */
private fun resample(bars: FloatArray, n: Int): FloatArray {
    if (bars.isEmpty()) return FloatArray(n) { 0.2f }
    val max = bars.max().coerceAtLeast(0.01f)
    return FloatArray(n) { i ->
        val from = i * bars.size / n
        val to = ((i + 1) * bars.size / n).coerceAtLeast(from + 1).coerceAtMost(bars.size)
        var m = 0f
        for (j in from until to) m = maxOf(m, bars[j])
        m / max
    }
}

/** The song's channels, from ffprobe; null if it can't tell. */
private fun probeChannels(source: String): Int? = runCatching {
    val p = ProcessBuilder(
        com.harmony.desktop.engine.FfmpegTools.ffprobe, "-v", "error", "-select_streams", "a:0",
        "-show_entries", "stream=channels", "-of", "csv=p=0", source,
    ).redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    p.waitFor()
    out.lineSequence().firstOrNull()?.trim()?.toIntOrNull()
}.getOrNull()

private fun channelsText(n: Int?) = when (n) {
    null -> "—"
    1 -> "1 · Mono"
    2 -> "2 · Stereo"
    6 -> "6 · 5.1 surround"
    8 -> "8 · 7.1 surround"
    else -> "$n channels"
}

/** Audio details (Figma "Audio details"): the song's format, in six cells. */
@Composable
fun AudioDetailsPage(app: DesktopApp, loader: ImageLoader, onBack: () -> Unit) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val all by app.tracks.collectAsState()
    val engine by app.player.engineState.collectAsState()
    val song = np ?: return NothingPlaying(app, "Audio details")
    val local = remember(all, song.key) { all.firstOrNull { it.path == song.key } }
    val source = engine.source.takeIf { !song.onPhone }
    val channels by produceState<Int?>(null, source) { value = source?.let { withContext(Dispatchers.IO) { probeChannels(it) } } }
    ScrollPage(Modifier.testTag("audio_details")) {
        PageTop("Playback", "Audio details")
        SurfaceCard(Modifier.padding(top = 29.dp).fillMaxWidth(), padding = PaddingValues(start = 32.dp, end = 38.dp, top = 32.dp, bottom = 34.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtImage(song.art, loader, RoundedCornerShape(2.dp), Modifier.size(150.dp))
                Column(Modifier.padding(start = 32.dp)) {
                    Mono("Track information", c.accent)
                    Text(song.title, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp))
                    Text(song.artist, fontSize = 20.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                }
            }
            val cells = detailCells(song, local, channels)
            cells.chunked(3).forEachIndexed { row, three ->
                Row(Modifier.padding(top = if (row == 0) 62.dp else 41.dp), horizontalArrangement = Arrangement.spacedBy(29.dp)) {
                    three.forEach { (label, value) ->
                        Column(Modifier.weight(1f)) {
                            Mono(label)
                            Text(value, fontSize = 20.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp, bottom = 18.dp))
                            HLine()
                        }
                    }
                }
            }
            PillButton("Back to player", onBack, kind = PillKind.Tonal, modifier = Modifier.padding(top = 55.dp), tag = "details_back")
        }
    }
}

private fun detailCells(song: NowPlaying, t: LocalTrack?, channels: Int?): List<Pair<String, String>> {
    // A phone's song has only its quality line ("FLAC 24/96").
    val q = song.quality.orEmpty()
    val codec = t?.quality?.substringBefore(' ') ?: q.substringBefore(' ').ifBlank { "—" }
    val depth = t?.bitDepth?.let { "$it bit" } ?: Regex("""(\d+)/""").find(q)?.groupValues?.get(1)?.let { "$it bit" } ?: t?.bitrateKbps?.let { "$it kbps" } ?: "—"
    val rate = t?.sampleRate?.let { khz(it) } ?: Regex("""/(\d+(?:\.\d+)?)""").find(q)?.groupValues?.get(1)?.let { "$it kHz" } ?: "—"
    val from = when {
        song.onPhone -> "${song.fromPhone} · on the phone"
        song.fromPhone != null -> "From ${song.fromPhone}"
        else -> "Local library"
    }
    return listOf(
        "Codec" to codec,
        (if (t?.bitDepth == null && t?.bitrateKbps != null) "Bit rate" else "Bit depth") to depth,
        "Sample rate" to rate,
        "Channels" to channelsText(channels),
        "Duration" to if (song.durationMs > 0) formatTime(song.durationMs) else "—",
        "Source" to from,
    )
}

private fun khz(hz: Int): String {
    val k = hz / 1000.0
    return (if (k % 1.0 == 0.0) k.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, k)) + " kHz"
}

/** Up next as a page (Figma "Queue"): the song playing, then what follows, grouped. */
@Composable
fun QueuePage(app: DesktopApp, loader: ImageLoader, onBack: () -> Unit) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val queue by app.player.queue.collectAsState()
    val song = np ?: return NothingPlaying(app, "Up next")
    ListPage(tag = "queue_page") {
        item {
            Row(verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) { PageTop("Playback", "Up next") }
                PillButton("Back to player", onBack, kind = PillKind.Tonal, modifier = Modifier.padding(bottom = 10.dp), tag = "queue_back")
            }
        }
        item { Mono("Now playing", c.accent, Modifier.padding(top = 33.dp, bottom = 12.dp)) }
        item {
            TrackRow(loader, song.art, song.title, song.artist, song.album, song.durationMs.takeIf { it > 0 }, current = true, onClick = null)
        }
        item { SectionTitle("Up next", Modifier.padding(top = 40.dp)) }
        if (song.upNext.isEmpty()) item { Text("Nothing after this song.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 18.dp)) }
        queueGroups(song).forEachIndexed { g, (label, entries) ->
            item(key = "g-$label") { Mono(label, modifier = Modifier.padding(top = if (g == 0) 18.dp else 36.dp, bottom = 12.dp)) }
            itemsIndexed(entries, key = { _, e -> "e-" + e.first }) { _, (_, item) ->
                val t = item.queueIndex?.let { queue.getOrNull(it) }
                val entry = item.entryId
                val play: (() -> Unit)? = when {
                    entry != null -> { { app.player.sharedPlay(entry) } }
                    else -> item.queueIndex?.let { qi -> { app.deck.playQueueItem(qi) } }
                }
                TrackRow(
                    loader, item.art, item.title, item.artist, t?.album, t?.durationMs?.takeIf { it > 0 }, current = false, onClick = play,
                    menu = listOfNotNull(play?.let { "Play now" to it }) + (entry?.let { e ->
                        listOf(
                            "Play next" to { app.player.sharedPlayNext(e) },
                            "Move up" to { app.player.sharedMoveUp(e) },
                            "Move down" to { app.player.sharedMoveDown(e) },
                            "Remove" to { app.player.sharedRemove(e) },
                        )
                    } ?: emptyList()),
                )
            }
        }
        if (song.fromPhone != null) item {
            Text(
                if (song.upNext.any { it.entryId != null }) "Shared with your phone: changes made here go to the phone, which stays in charge."
                else "This is your phone's queue: change it on the phone, or use next, shuffle and repeat here.",
                fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 24.dp),
            )
        }
    }
}
