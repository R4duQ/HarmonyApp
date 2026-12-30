package com.harmony.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.online.Lyrics
import com.harmony.desktop.player.NowPlaying
import com.harmony.desktop.player.Repeat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Now playing (Figma "Now playing"): over the whole window, the cover big on
 * a wash of its own colours, and beside it the song's Lyrics (LRCLIB, synced
 * when timed), its Artist or its Info; the controls along the bottom.
 */
@Composable
fun NowPlayingScreen(app: DesktopApp, loader: ImageLoader, tab: Int, onPopover: (PlayerPopover?) -> Unit, popover: PlayerPopover?, onFileInfo: (LocalTrack) -> Unit) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val np by app.deck.nowPlaying.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val track = app.currentTrack(np)
    Box(Modifier.fillMaxSize().background(c.background).clickable(remember { MutableInteractionSource() }, indication = null) {}.testTag("now_playing")) {
        // The wash: the cover, blurred far out.
        np?.art?.let { art ->
            ArtImage(art, loader, RoundedCornerShape(0.dp), Modifier.fillMaxSize().graphicsLayer { alpha = if (c.dark) 0.42f else 0.5f; scaleX = 1.3f; scaleY = 1.3f }.blur(120.dp))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to c.background.copy(alpha = 0.45f), 0.6f to c.background.copy(alpha = 0.62f), 1f to c.background.copy(alpha = 0.8f))))
        if (np == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                RichEmpty(RichIcons.Music, "Nothing playing", "Pick an album, a song or a mix and it shows up here.", action = "Close", onAction = nav::back)
            }
            return@Box
        }
        val now = np!!
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = (maxWidth * 0.066f).coerceIn(28.dp, 96.dp)
            val cover = minOf(maxWidth * 0.31f, maxHeight - 372.dp).coerceIn(200.dp, 600.dp) // Room under it for a title of two lines and the artist.
            Column(Modifier.fillMaxSize()) {
                NpTopBar(app, now, track, tab, popover, onPopover, onFileInfo)
                Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = side).padding(top = 30.dp), horizontalArrangement = Arrangement.spacedBy(side.coerceAtMost(72.dp))) {
                    // The cover and the song.
                    Column(Modifier.width(cover)) {
                        Cover(now.art, loader, cover, Modifier.richShadow(c, 30.dp, RoundedCornerShape(6.dp), 0.2f), radius = 6.dp)
                        Row(Modifier.padding(top = 18.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                SerifTitle(plainTitle(now.title), 44.sp, maxLines = 2)
                                Body(now.artist, Modifier.padding(top = 4.dp).press({ nav.artist(track?.albumArtist ?: now.artist.split(Regex(""",|&| feat""")).first().trim()) }, label = now.artist), size = 15.sp, weight = FontWeight.SemiBold, color = c.accent)
                                Body(listOfNotNull(now.album, track?.year?.toString(), track?.trackNumber?.let { "track $it" }).joinToString(" · "), Modifier.padding(top = 4.dp), size = 13.sp)
                            }
                            if (track != null) {
                                val settings by app.settingsFlow.collectAsState()
                                val fav = track.path in settings.favorites
                                SmallRound(if (fav) RichIcons.HeartFilled else RichIcons.Heart, if (fav) "Unlove" else "Love", { app.toggleFavorite(track.path) }, 34.dp, tint = c.accent, tag = "np_love")
                                var tags by remember { mutableStateOf(false) }
                                Box {
                                    SmallRound(RichIcons.Tag, "Tag", { tags = true }, 34.dp)
                                    if (tags) TagMenu(app, { tags = false }, tracks = listOf(track.path))
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (tab) {
                            1 -> LyricsPane(app, now, track, playing)
                            2 -> ArtistPane(app, loader, now, track)
                            3 -> InfoPane(app, now, track)
                            else -> UpNextPane(app, loader, now)
                        }
                    }
                }
                NpControls(app, loader, now, track, playing, side, cover, popover, onPopover)
            }
        }
    }
}

@Composable
private fun NpTopBar(app: DesktopApp, np: NowPlaying, track: LocalTrack?, tab: Int, popover: PlayerPopover?, onPopover: (PlayerPopover?) -> Unit, onFileInfo: (LocalTrack) -> Unit) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val fx = LocalPlayerFx.current
    val settings by app.settingsFlow.collectAsState()
    Box(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 28.dp)) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.height(34.dp).clip(RoundedCornerShape(7.dp)).background(c.surface.copy(alpha = 0.85f)).border(1.dp, c.line, RoundedCornerShape(7.dp))
                    .press(nav::back, label = "Close", tag = "np_close").padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RichIcons.Down, null, tint = c.ink, modifier = Modifier.size(15.dp))
                Body("Close", Modifier.padding(start = 6.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            }
            Column(Modifier.padding(start = 20.dp).width(260.dp)) {
                MonoText("PLAYING FROM", size = 9.sp)
                Body(if (np.fromPhone != null) "Your phone" else np.album, size = 13.sp, weight = FontWeight.Medium, color = c.ink)
            }
        }
        // The tabs.
        Row(
            Modifier.align(Alignment.Center).height(40.dp).clip(RoundedCornerShape(9.dp)).background(c.surface.copy(alpha = 0.85f)).border(1.dp, c.line, RoundedCornerShape(9.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(Triple("Now playing", RichIcons.Image, "np_tab_now"), Triple("Lyrics", RichIcons.Mic, "np_tab_lyrics"), Triple("Artist", RichIcons.Users, "np_tab_artist"), Triple("Info", RichIcons.Info, "np_tab_info")).forEachIndexed { i, (label, icon, tag) ->
                val on = i == tab
                val fill by animateColorAsState(if (on) c.accentFill else Color.Transparent, tween(160))
                Row(
                    Modifier.fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(fill).press({ nav.replace(Place.NowPlaying(i)) }, label = label, tag = tag).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = if (on) Color.White else c.ink, modifier = Modifier.size(14.dp))
                    Body(label, Modifier.padding(start = 6.dp), size = 13.sp, weight = FontWeight.Medium, color = if (on) Color.White else c.ink)
                }
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val q = signalQuality(track, np, settings.eq)
            var pill by remember { mutableStateOf(Rect.Zero) }
            Row(
                Modifier.height(34.dp).onGloballyPositioned { pill = it.boundsInRoot() }.clip(RoundedCornerShape(17.dp)).background(c.surface.copy(alpha = 0.9f)).border(1.dp, c.line, RoundedCornerShape(17.dp))
                    .press({ fx.signalAnchor = pill; onPopover(if (popover == PlayerPopover.SIGNAL) null else PlayerPopover.SIGNAL) }, label = "Signal path", tag = "np_signal").padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(q.color(c)))
                Body("${q.label} · ${(track?.codec?.uppercase() ?: "").let { if (it.isBlank()) "" else "$it " }}${formatShort(track, np).replace(" / ", "/")}", Modifier.padding(start = 8.dp), size = 12.sp, weight = FontWeight.Medium, color = c.ink)
            }
            var menu by remember { mutableStateOf(false) }
            Box {
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.surface.copy(alpha = 0.9f)).border(1.dp, c.line, CircleShape).press({ menu = true }, label = "More", tag = "np_more"), contentAlignment = Alignment.Center) {
                    Icon(RichIcons.More, null, tint = c.ink, modifier = Modifier.size(16.dp))
                }
                if (menu) RMenu({ menu = false }, IntOffset(-180, 44)) {
                    if (track != null) {
                        RMenuItem("Go to album", RichIcons.Disc) { menu = false; nav.album(track.album, track.albumArtist ?: track.artist) }
                        RMenuItem("Go to artist", RichIcons.User) { menu = false; nav.artist(track.albumArtist ?: track.artist) }
                        RMenuItem("File info", RichIcons.File) { menu = false; onFileInfo(track) }
                    }
                    RMenuItem("Queue", RichIcons.Playlist) { menu = false; nav.go(Place.Queue) }
                    RMenuItem("Sound studio", RichIcons.Eq) { menu = false; nav.go(Place.SoundStudio) }
                    RMenuItem("Stop", RichIcons.X) { menu = false; app.deck.stop() }
                }
            }
        }
    }
}

/** The line playing at [pos]: the last timed line that has started. */
internal fun currentLine(lines: List<Pair<Long?, String>>, pos: Long): Int {
    var cur = -1
    lines.forEachIndexed { i, (at, _) -> if (at != null && at <= pos + 150) cur = i }
    return cur
}

@Composable
private fun LyricsPane(app: DesktopApp, np: NowPlaying, track: LocalTrack?, playing: Boolean) {
    val c = LocalHarmonyColors.current
    val user by app.user.data.collectAsState()
    val follow = user.flag("lyricsFollow", true)
    val lyrics by produceState<Lyrics?>(null, np.key) {
        value = null
        value = try {
            app.online?.lyrics(np.artist.split(Regex(""",|&| feat""")).first().trim(), plainTitle(np.title), np.album, np.durationMs / 1000)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }
    var loaded by remember(np.key) { mutableStateOf(false) }
    LaunchedEffect(np.key) { kotlinx.coroutines.delay(6_000); loaded = true }
    Column(Modifier.fillMaxSize().padding(top = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MonoText(if (lyrics?.synced == true) "SYNCED LYRICS" else "LYRICS", Modifier.weight(1f), size = 10.sp, color = c.accent)
            if (lyrics?.synced == true) {
                Body("Follow along", Modifier.padding(end = 10.dp), size = 12.sp)
                RToggle(follow, { app.user.setPref("lyricsFollow", it) }, tag = "lyrics_follow")
            }
        }
        val l = lyrics
        when {
            l == null || l.lines.isEmpty() -> Column(Modifier.padding(top = 40.dp)) {
                Heading(if (app.online == null) "Lyrics need the internet" else if (!loaded && l == null) "Looking for the lyrics…" else "No lyrics for this song", 24.sp, color = c.muted)
                Body("Lyrics come from LRCLIB, a free, open library people add to. Instrumentals and rare songs may not be there.", Modifier.padding(top = 8.dp).width(420.dp), size = 13.sp, maxLines = 3)
            }
            !l.synced -> Column(Modifier.padding(top = 18.dp).weight(1f).verticalScroll(rememberScrollState())) {
                l.lines.forEach { (_, text) -> Text(text.ifBlank { " " }, fontFamily = Inter, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = c.ink.copy(alpha = 0.85f), lineHeight = 32.sp) }
                Spacer(Modifier.height(30.dp))
            }
            else -> {
                SyncedLyricsList(app, l.lines, playing, follow, Modifier.padding(top = 12.dp).weight(1f).fillMaxWidth())
            }
        }
        if (l != null && l.lines.isNotEmpty()) Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(RichIcons.Info, null, tint = c.muted, modifier = Modifier.size(13.dp))
            Body("Lyrics from LRCLIB" + if (l.synced) " · tap a line to jump to it" else "", Modifier.padding(start = 6.dp), size = 12.sp)
        }
    }
}

@Composable
internal fun SyncedLyricsList(app: DesktopApp, lines: List<Pair<Long?, String>>, playing: Boolean, follow: Boolean, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val position = rememberPosition(playing) { app.deck.positionMs() }
    // Only a new line redraws the list, not every step of the clock.
    val cur by remember(lines) { derivedStateOf { currentLine(lines, position.value) } }
    val state = rememberLazyListState()
    LaunchedEffect(cur, follow) { if (follow && cur >= 0) state.animateScrollToItem((cur - 2).coerceAtLeast(0)) }
    LazyColumn(modifier, state = state, contentPadding = PaddingValues(bottom = 200.dp)) {
        itemsIndexed(lines) { i, (at, text) ->
            val d = i - cur
            val size by animateFloatAsState(if (d == 0) 30f else 21f, tween(260))
            val alpha by animateFloatAsState(when { d == 0 -> 1f; d < 0 -> 0.32f; d == 1 -> 0.78f; d == 2 -> 0.66f; else -> 0.52f }, tween(260))
            Text(
                text.ifBlank { "♪  · · ·" },
                fontFamily = Inter, fontSize = size.sp, lineHeight = (size * 1.25f).sp,
                fontWeight = if (d == 0) FontWeight.SemiBold else FontWeight.Medium,
                color = c.ink.copy(alpha = alpha), maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth()
                    .pointerInput(at) { detectTapGestures { at?.let { app.deck.seek(it) } } },
            )
        }
    }
}

@Composable
private fun UpNextPane(app: DesktopApp, loader: ImageLoader, np: NowPlaying) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val queue by app.player.queue.collectAsState()
    val release = rememberRelease(app, LocalIndex.current.albumByKey[albumKey(np.album, app.currentTrack(np)?.albumArtist ?: np.artist)])
    Column(Modifier.fillMaxSize().padding(top = 18.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MonoText("UP NEXT", Modifier.weight(1f), size = 10.sp, color = c.accent)
            RLink("Open queue", { nav.go(Place.Queue) })
        }
        if (np.upNext.isEmpty()) Body("Nothing after this song. Turn on Radio in the player to keep going with songs like it.", Modifier.padding(top = 12.dp), size = 14.sp, maxLines = 3)
        Column(Modifier.padding(top = 10.dp)) {
            np.upNext.take(6).forEach { u ->
                HoverRow(Modifier.fillMaxWidth().height(58.dp), onClick = { u.queueIndex?.let { app.deck.playQueueItem(it) } }) {
                    Cover(u.art, loader, 42.dp, Modifier.padding(start = 6.dp), radius = 4.dp)
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Body(plainTitle(u.title), size = 15.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(u.artist, size = 13.sp)
                    }
                    u.queueIndex?.let { queue.getOrNull(it) }?.let { MonoText(clock(it.durationMs), Modifier.padding(end = 10.dp)) }
                }
            }
        }
        release?.about?.let { about ->
            MonoText("ABOUT THIS ALBUM", Modifier.padding(top = 28.dp), size = 10.sp, color = c.accent)
            Body(about, Modifier.padding(top = 8.dp), size = 14.sp, color = c.ink, maxLines = 8, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun ArtistPane(app: DesktopApp, loader: ImageLoader, np: NowPlaying, track: LocalTrack?) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val name = track?.albumArtist ?: np.artist.split(Regex(""",|&| feat""")).first().trim()
    val info = rememberArtistInfo(app, name)
    Column(Modifier.fillMaxSize().padding(top = 18.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(app, name, 96.dp, np.art)
            Column(Modifier.padding(start = 20.dp).weight(1f)) {
                MonoText(listOfNotNull("ARTIST", info?.area?.uppercase()).joinToString(" · "), size = 10.sp, color = c.accent)
                Heading(name, 34.sp, Modifier.padding(top = 2.dp))
                Body(listOfNotNull(info?.born?.let { "Born $it" }, info?.activeSince?.let { "Active since $it" }).joinToString(" · ").ifBlank { count(index.albumsBy(name).size, "album") + " in your library" }, size = 13.sp)
            }
            RButton("Go to artist", { nav.artist(name) }, icon = RichIcons.User)
        }
        Body(info?.about ?: if (app.online == null) "Artist stories come from Wikipedia when Harmony is online." else "Looking for $name on Wikipedia…", Modifier.padding(top = 20.dp), size = 15.sp, color = c.ink, maxLines = 12, lineHeight = 23.sp)
        val albums = index.albumsBy(name)
        if (albums.isNotEmpty()) {
            MonoText("IN YOUR LIBRARY", Modifier.padding(top = 26.dp), size = 10.sp, color = c.accent)
            CardRow(albums, Modifier.padding(top = 12.dp), cardWidth = 130.dp, gap = 18.dp) { a, w -> AlbumCard(a.title, a.year?.toString() ?: "", a.cover.art(), loader, { nav.album(a) }, width = w) }
        }
    }
}

@Composable
private fun InfoPane(app: DesktopApp, np: NowPlaying, track: LocalTrack?) {
    val c = LocalHarmonyColors.current
    val index = LocalIndex.current
    val a = track?.let { index.albumByKey[albumKey(it.album, it.albumArtist ?: it.artist)] }
    val release = rememberRelease(app, a)
    val fileSizeMb by produceState<Long?>(null, track?.path) {
        value = track?.let { t ->
            withContext(Dispatchers.IO) {
                runCatching { java.io.File(t.path).length() / 1_048_576 }.getOrNull()
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 18.dp).verticalScroll(rememberScrollState())) {
        MonoText("ABOUT THIS FILE", size = 10.sp, color = c.accent)
        RCard(Modifier.padding(top = 12.dp).fillMaxWidth(), fill = c.surface.copy(alpha = 0.85f)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InfoPair("Format", formatLong(track, np))
                if (track != null) {
                    track.bitrateKbps?.let { InfoPair("Bitrate", "$it kbps") }
                    InfoPair("Length", clock(track.durationMs))
                    InfoPair("File", java.io.File(track.path).name)
                    InfoPair("Folder", java.io.File(track.path).parent ?: "")
                    InfoPair("Size", fileSizeMb?.let { "$it MB" } ?: "—")
                    InfoPair("Plays", "${index.plays(track.path)}" + index.lastPlayed(track.path).takeIf { it > 0 }?.let { " · last ${agoLabel(it)}" }.orEmpty())
                    track.genre?.let { InfoPair("Genre", it) }
                } else InfoPair("From", "Your phone")
            }
        }
        if (release != null) {
            MonoText("ABOUT THE RELEASE", Modifier.padding(top = 24.dp), size = 10.sp, color = c.accent)
            RCard(Modifier.padding(top = 12.dp).fillMaxWidth(), fill = c.surface.copy(alpha = 0.85f)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    release.date?.let { InfoPair("Released", releaseDate(it)) }
                    if (release.labels.isNotEmpty()) InfoPair("Labels", release.labels.take(3).joinToString(" · "))
                    val writers = release.writers.filter { w -> track?.trackNumber?.let { it in w.tracks } ?: false }.map { it.name }
                    if (writers.isNotEmpty()) InfoPair("Written by", writers.joinToString(", "))
                    val producers = release.production.filter { p -> track?.trackNumber?.let { it in p.tracks } ?: false }.map { it.name }
                    if (producers.isNotEmpty()) InfoPair("Production", producers.take(4).joinToString(", "))
                    release.mbid?.let { InfoPair("MusicBrainz", it.take(8)) }
                }
            }
        }
    }
}

/** The bottom row: progress under the cover, the transport, up next, volume and Connect. */
@Composable
private fun NpControls(app: DesktopApp, loader: ImageLoader, np: NowPlaying, track: LocalTrack?, playing: Boolean, side: androidx.compose.ui.unit.Dp, cover: androidx.compose.ui.unit.Dp, popover: PlayerPopover?, onPopover: (PlayerPopover?) -> Unit) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val user by app.user.data.collectAsState()
    val shuffle by app.deck.shuffle.collectAsState()
    val repeat by app.deck.repeat.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val muted by app.muted.collectAsState()
    val phoneVolume by app.deck.phoneVolume.collectAsState()
    BoxWithConstraints(Modifier.fillMaxWidth().height(112.dp).padding(horizontal = side)) {
    // The transport (272) and the volume with Connect (205) always fit; "up next" and the progress share the rest.
    val room = maxWidth - 272.dp - 205.dp
    val nextWidth = if (room < 360.dp) 0.dp else (room - cover).coerceIn(140.dp, 220.dp)
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // Progress, as wide as the cover.
        NpProgressBar(app, np, playing, minOf(cover, room - nextWidth))
        Spacer(Modifier.weight(0.6f))
        // The transport.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SmallRound(RichIcons.Shuffle, "Shuffle", { app.deck.toggleShuffle() }, 38.dp, tint = if (shuffle) c.accent else c.ink, tag = "np_shuffle")
            SmallRound(RichIcons.SkipBack, "Previous", { app.deck.previous() }, 38.dp, tag = "np_previous")
            Box(
                Modifier.size(64.dp).richShadow(c, 12.dp, CircleShape, 0.18f).clip(CircleShape).background(c.inkFill).press({ app.deck.togglePlay() }, label = if (playing) "Pause" else "Play", tag = "np_play"),
                contentAlignment = Alignment.Center,
            ) {
                if (playing) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(2) { Box(Modifier.width(5.dp).height(20.dp).clip(RoundedCornerShape(1.5.dp)).background(c.onInkFill)) } }
                else Icon(RichIcons.PlaySolid, null, tint = c.onInkFill, modifier = Modifier.padding(start = 3.dp).size(24.dp))
            }
            SmallRound(RichIcons.SkipForward, "Next", { app.deck.next() }, 38.dp, tag = "np_next")
            val radio = user.flag("radio", false)
            SmallRound(
                if (repeat == Repeat.ONE) RichIcons.RepeatOne else if (repeat == Repeat.ALL) RichIcons.Repeat else RichIcons.Radio,
                if (repeat != Repeat.OFF) "Repeat" else "Radio",
                { if (repeat != Repeat.OFF) app.deck.cycleRepeat() else app.user.setPref("radio", !radio) }, 38.dp,
                tint = if (repeat != Repeat.OFF || radio) c.accent else c.ink, tag = "np_radio",
            )
        }
        Spacer(Modifier.weight(0.6f))
        // Up next.
        val next = np.upNext.firstOrNull()
        if (nextWidth > 0.dp) Row(
            Modifier.width(nextWidth).height(66.dp).clip(RoundedCornerShape(9.dp)).background(c.surface.copy(alpha = 0.92f)).border(1.dp, c.line, RoundedCornerShape(9.dp))
                .press({ nav.go(Place.Queue) }, label = "Open queue", tag = "np_upnext").padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (next != null) {
                Cover(next.art, loader, 42.dp, radius = 4.dp)
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    MonoText("UP NEXT", size = 8.sp, color = c.accent)
                    Body(plainTitle(next.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                    Body(next.artist, size = 11.sp)
                }
            } else Body("Nothing up next", Modifier.weight(1f).padding(start = 4.dp), size = 12.sp)
            Icon(RichIcons.Playlist, null, tint = c.ink, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(24.dp))
        // Volume and Connect.
        val onPhone = np.onPhone
        val activeVolume = if (onPhone) (phoneVolume ?: 1f) else if (muted) 0f else settings.volume
        Icon(
            RichIcons.Volume,
            null,
            tint = c.ink,
            modifier = Modifier.size(17.dp).press({
                if (onPhone) app.setPhoneVolume(if (activeVolume > 0.01f) 0f else 0.5f) else app.toggleMute()
            }, label = "Mute"),
        )
        var v by remember { mutableFloatStateOf(activeVolume) }
        LaunchedEffect(activeVolume) { v = activeVolume }
        BoxWithConstraints(
            Modifier.padding(start = 10.dp).width(80.dp).height(18.dp).testTag("np_volume")
                .pointerInput(onPhone) {
                    detectTapGestures {
                        v = (it.x / size.width).coerceIn(0f, 1f)
                        if (onPhone) app.setPhoneVolume(v) else app.setVolumeLimited(v)
                    }
                }
                .pointerInput(onPhone) {
                    detectDragGestures { ch, _ ->
                        v = (ch.position.x / size.width).coerceIn(0f, 1f)
                        if (onPhone) app.setPhoneVolume(v) else app.setVolumeLimited(v)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.ink.copy(alpha = 0.12f)))
            Box(Modifier.fillMaxWidth(v.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.ink))
        }
        MonoText("${kotlin.math.round(v * 100f).toInt().coerceIn(0, 100)}", Modifier.padding(start = 8.dp).width(26.dp), size = 11.sp, color = c.ink)
        SmallRound(RichIcons.Cast, "Connect", { nav.section(Section.CONNECT) }, 36.dp, tag = "np_connect")
    }
    }
}

@Composable
private fun NpProgressBar(app: DesktopApp, np: NowPlaying, playing: Boolean, cover: androidx.compose.ui.unit.Dp) {
    val c = LocalHarmonyColors.current
    val position by rememberPosition(playing) { app.deck.positionMs() }
    Column(Modifier.width(cover)) {
        var drag by remember { mutableStateOf<Float?>(null) }
        val dur = np.durationMs.coerceAtLeast(1)
        val k = drag ?: (position.toFloat() / dur).coerceIn(0f, 1f)
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(18.dp).testTag("np_progress")
                .pointerInput(dur) { detectTapGestures { if (size.width > 0) app.deck.seek((it.x / size.width * dur).toLong()) } }
                .pointerInput(dur) {
                    detectDragGestures(
                        onDragStart = { if (size.width > 0) drag = (it.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let { app.deck.seek((it * dur).toLong()) }; drag = null },
                        onDragCancel = { drag = null },
                    ) { ch, _ -> if (size.width > 0) drag = (ch.position.x / size.width).coerceIn(0f, 1f) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.ink.copy(alpha = 0.12f)))
            Box(Modifier.fillMaxWidth(k).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.accentFill))
            Box(Modifier.offset(x = maxWidth * k - 6.dp).size(12.dp).clip(CircleShape).background(c.accentFill))
        }
        Row(Modifier.padding(top = 4.dp).fillMaxWidth()) {
            MonoText(clock((k * dur).toLong()), Modifier.weight(1f), size = 11.sp, color = c.ink)
            MonoText("-" + clock(dur - (k * dur).toLong()), size = 11.sp, color = c.ink)
        }
    }
}

/**
 * Queue (Figma "Queue"): what's playing, what's next (drag to reorder), the
 * radio's picks after it, what played before, and how playing should work.
 */
@Composable
fun RichQueuePage(app: DesktopApp, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val fx = LocalPlayerFx.current
    val np by app.deck.nowPlaying.collectAsState()
    val queue by app.player.queue.collectAsState()
    val qi by app.player.index.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val user by app.user.data.collectAsState()
    val listState = rememberLazyListState()
    val upcoming: List<Pair<Int, LocalTrack>> = remember(np, queue, qi) {
        // In the order they play. While a phone plays here, this computer's own queue as it waits.
        np?.takeIf { it.fromPhone == null }?.upNext?.mapNotNull { u -> u.queueIndex?.let { i -> queue.getOrNull(i)?.let { i to it } } }
            ?: queue.withIndex().filter { it.index > qi }.map { it.index to it.value }
    }
    val drag = remember(listState) { QueueDrag(listState) }
    val latest by rememberUpdatedState(upcoming)
    if (drag.key != null) {
        val density = androidx.compose.ui.platform.LocalDensity.current.density
        LaunchedEffect(drag) { drag.scrollAtEdges(edge = 52 * density, step = 24 * density) }
    }
    val upcomingDurationMs = remember(upcoming) { upcoming.sumOf { it.second.durationMs } }
    var menu by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(c.background).testTag("queue_page")) {
        Column(Modifier.fillMaxSize().padding(horizontal = RichGutter).padding(top = 34.dp)) {
            QueueHeader(app, np, playing, queue, upcoming, upcomingDurationMs, menu, { menu = it }, fx)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RChip("Queue", true, {})
                RChip("History", false, { nav.section(Section.HISTORY) })
            }
            Row(Modifier.padding(top = 20.dp).weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("queue_list").dragRows(drag) { from, to ->
                            val a = latest.firstOrNull { queueKey(it) == from }?.first
                            val b = latest.firstOrNull { queueKey(it) == to }?.first
                            if (a != null && b != null) app.player.moveInQueue(a, b)
                        },
                        state = listState, contentPadding = PaddingValues(bottom = 44.dp)) {
                        item(key = "now_playing") {
                            val now = np
                            if (now == null) RichEmpty(RichIcons.Playlist, "The queue is empty", "Play an album, a song or a mix, or add songs with “Add to queue” from any menu.", action = "Open albums", onAction = { nav.section(Section.ALBUMS) })
                            else RCard(Modifier.fillMaxWidth().press({ nav.nowPlaying() }, label = "Now playing"), fill = c.selected, stroke = c.selected) {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Cover(now.art, loader, 48.dp, radius = 5.dp)
                                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                                        MonoText("NOW PLAYING", size = 9.sp, color = c.accent)
                                        Body(plainTitle(now.title), size = 15.sp, weight = FontWeight.SemiBold, color = c.ink)
                                        Body("${now.artist} · ${now.album}", size = 12.sp)
                                    }
                                    if (playing) Icon(RichIcons.Wave, null, tint = c.accent, modifier = Modifier.size(18.dp))
                                    QueueNowPlayingTime(app, now.durationMs, playing)
                                }
                            }
                        }
                        if (upcoming.isNotEmpty()) {
                            item(key = "up_next_head") {
                                val fromAlbum = upcoming.all { it.second.album == queue.getOrNull(qi)?.album }
                                Row(Modifier.padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
                                    Heading("Up next", 19.sp)
                                    MonoText((if (fromAlbum) "FROM THE ALBUM · " else "") + upcoming.size, Modifier.padding(start = 8.dp, bottom = 3.dp).weight(1f), size = 9.sp)
                                    Body(if (np?.fromPhone == null) "Drag to reorder" else "", size = 12.sp)
                                }
                            }
                            itemsIndexed(upcoming, key = { _, row -> queueKey(row) }) { pos, (qIndex, t) ->
                                val isFirst = pos == 0
                                val isLast = pos == upcoming.lastIndex
                                val shape = RoundedCornerShape(
                                    topStart = if (isFirst) 11.dp else 0.dp,
                                    topEnd = if (isFirst) 11.dp else 0.dp,
                                    bottomStart = if (isLast) 11.dp else 0.dp,
                                    bottomEnd = if (isLast) 11.dp else 0.dp,
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(shape)
                                        .background(c.surface)
                                        .border(1.dp, c.line, shape)
                                        .padding(horizontal = 6.dp)
                                        .padding(top = if (isFirst) 6.dp else 0.dp, bottom = if (isLast) 6.dp else 0.dp),
                                ) {
                                    val key = queueKey(qIndex to t)
                                    val held = drag.key
                                    QueueRow(app, loader, t, qIndex, pos, Modifier.graphicsLayer { alpha = if (held == key) 0.35f else 1f })
                                    // Where the row would land.
                                    if (held != null && held != key && drag.over == key) {
                                        val below = upcoming.indexOfFirst { queueKey(it) == held } < pos
                                        Box(Modifier.align(if (below) Alignment.BottomCenter else Alignment.TopCenter).fillMaxWidth().height(2.dp).background(c.accent).testTag("queue_drop"))
                                    }
                                }
                            }
                        }
                        item(key = "radio") {
                            RadioSection(app, loader, queue.getOrNull(qi), queue)
                        }
                    }
                    drag.key?.let { key -> upcoming.firstOrNull { queueKey(it) == key } }?.let { (_, t) ->
                        Row(
                            Modifier.offset { IntOffset(0, drag.top.toInt()) }.fillMaxWidth().height(52.dp)
                                .shadow(8.dp, RoundedCornerShape(8.dp)).background(c.selected, RoundedCornerShape(8.dp)).padding(start = 12.dp).testTag("queue_dragged"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(RichIcons.ListIcon, null, tint = c.muted, modifier = Modifier.size(14.dp)) }
                            QueueSong(t, loader)
                        }
                    }
                    VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
                }
                Column(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 44.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val before = remember(queue, qi) { queue.withIndex().take(qi.coerceAtLeast(0)).reversed().take(8) }
                    if (before.isNotEmpty()) RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(RichIcons.History, null, tint = c.accent, modifier = Modifier.size(15.dp))
                                Heading("Played before", 16.sp, Modifier.padding(start = 8.dp).weight(1f))
                                RLink("Open History", { nav.section(Section.HISTORY) }, size = 12.sp, chevron = false)
                            }
                            before.forEach { (idx, t) ->
                                HoverRow(Modifier.padding(top = 4.dp).fillMaxWidth().height(40.dp), onClick = { app.player.playQueueItem(idx) }) {
                                    Cover(t.art(), loader, 28.dp, Modifier.padding(start = 4.dp), radius = 3.dp)
                                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                        Body(plainTitle(t.title), size = 12.sp, weight = FontWeight.SemiBold, color = c.ink)
                                        Body(t.artist, size = 11.sp)
                                    }
                                    RBadge("Played", Modifier.padding(end = 4.dp))
                                }
                            }
                        }
                    }
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Heading("When you play", 16.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Body("Playing an album", Modifier.weight(1f), size = 13.sp, color = c.ink)
                                RSelect(user.pref("playMode", "Replace queue"), listOf("Replace queue", "Add to queue"), { app.user.setPref("playMode", it) })
                            }
                            HLine()
                            ToggleLine("Radio when the queue ends", user.flag("radio", false), "queue_radio") { app.user.setPref("radio", it) }
                            ToggleLine("Avoid tracks played today", user.flag("radioAvoidToday", false), "queue_avoid") { app.user.setPref("radioAvoidToday", it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun QueueHeader(
    app: DesktopApp,
    np: NowPlaying?,
    playing: Boolean,
    queue: List<LocalTrack>,
    upcoming: List<Pair<Int, LocalTrack>>,
    upcomingDurationMs: Long,
    menu: String?,
    onMenu: (String?) -> Unit,
    fx: PlayerFx,
) {
    val position = rememberPosition(playing) { app.deck.positionMs() }
    val left by remember(upcomingDurationMs, np?.durationMs) {
        derivedStateOf { longDuration(upcomingDurationMs + ((np?.durationMs ?: 0) - position.value).coerceAtLeast(0)) }
    }
    RichTitle("Queue", eyebrow = "This computer · ${upcoming.size + if (np != null) 1 else 0} tracks · $left left") {
        RButton("Shuffle", { app.deck.toggleShuffle() }, icon = RichIcons.Shuffle, enabled = upcoming.size > 1, tag = "queue_shuffle")
        Box {
            RButton("Save as playlist", { onMenu("save") }, icon = RichIcons.Playlist, enabled = queue.isNotEmpty())
            if (menu == "save") RMenu({ onMenu(null) }) {
                RMenuField("Name the playlist") { n -> app.user.addToPlaylist(n, queue.map { it.path }); fx.toast("Saved ${queue.size} songs to $n", RichIcons.Playlist); onMenu(null) }
            }
        }
        RButton("Clear", { app.player.clearUpcoming() }, icon = RichIcons.X, enabled = upcoming.isNotEmpty(), tag = "queue_clear")
    }
}

@Composable
private fun QueueNowPlayingTime(app: DesktopApp, durationMs: Long, playing: Boolean) {
    val c = LocalHarmonyColors.current
    val position by rememberPosition(playing) { app.deck.positionMs() }
    MonoText("${clock(position)} / ${clock(durationMs)}", Modifier.padding(start = 10.dp), size = 11.sp, color = c.ink)
}

@Composable
private fun ToggleLine(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val c = LocalHarmonyColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Body(label, Modifier.weight(1f), size = 13.sp, color = c.ink)
        RToggle(on, onChange, tag = tag)
    }
}

private fun queueKey(row: Pair<Int, LocalTrack>) = QueueDrag.ROW + row.first + "_" + row.second.path

@Composable
private fun RowScope.QueueSong(t: LocalTrack, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    Cover(t.art(), loader, 34.dp, Modifier.padding(start = 6.dp), radius = 4.dp)
    Column(Modifier.padding(start = 12.dp).weight(1f)) {
        Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
        Body(listOfNotNull(t.artist, LocalIndex.current.featured(t).firstOrNull()).distinct().joinToString(" · "), size = 12.sp)
    }
    MonoText(clock(t.durationMs), Modifier.padding(end = 10.dp))
}

@Composable
private fun QueueRow(app: DesktopApp, loader: ImageLoader, t: LocalTrack, qIndex: Int, pos: Int, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    HoverRow(
        modifier.fillMaxWidth().height(52.dp).testTag("queue_row_$pos"),
        selected = false, onClick = { app.player.playQueueItem(qIndex) },
    ) { hovered ->
        Box(
            Modifier.padding(start = 6.dp).size(24.dp),
            contentAlignment = Alignment.Center,
        ) { Icon(RichIcons.ListIcon, "Drag to reorder", tint = c.muted, modifier = Modifier.size(14.dp)) }
        QueueSong(t, loader)
        if (hovered) Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).press({ app.player.removeFromQueue(qIndex) }, label = "Remove ${t.title}", tag = "queue_remove_$pos"), contentAlignment = Alignment.Center) {
            Icon(RichIcons.X, null, tint = c.ink, modifier = Modifier.size(14.dp))
        }
        Box {
            Box(Modifier.padding(start = 4.dp, end = 6.dp).size(30.dp).clip(RoundedCornerShape(7.dp)).background(c.soft).press({ menu = true }, label = "More for ${t.title}"), contentAlignment = Alignment.Center) {
                Icon(RichIcons.More, null, tint = c.ink, modifier = Modifier.size(14.dp))
            }
            if (menu) RMenu({ menu = false }, IntOffset(-180, 34)) {
                RMenuItem("Play now", RichIcons.Play) { app.player.playQueueItem(qIndex); menu = false }
                RMenuItem("Remove from queue", RichIcons.X) { app.player.removeFromQueue(qIndex); menu = false }
                RMenuItem("Go to album", RichIcons.Disc) { menu = false; nav.album(t.album, t.albumArtist ?: t.artist) }
                RMenuItem("Go to artist", RichIcons.User) { menu = false; nav.artist(t.albumArtist ?: t.artist) }
            }
        }
    }
}

/** What the radio would play after the queue, with a reason for each; thumbs to keep or drop. */
@Composable
private fun RadioSection(app: DesktopApp, loader: ImageLoader, seed: LocalTrack?, queue: List<LocalTrack>) {
    val c = LocalHarmonyColors.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val user by app.user.data.collectAsState()
    val on = user.flag("radio", false)
    if (seed == null) return
    val banned = user.pref("radioBanned", "").split('\u0001').filter { it.isNotBlank() }.toSet()
    val picks = remember(seed.path, queue.size, banned.size) { radioPicks(index, seed, queue.map { it.path }.toSet() + banned, 4) }
    var removed by remember(seed.path) { mutableStateOf(setOf<String>()) }
    Row(Modifier.padding(top = 26.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(RichIcons.Radio, null, tint = c.accent, modifier = Modifier.size(16.dp))
        Heading("Radio · coming up", 19.sp, Modifier.padding(start = 8.dp))
        MonoText("BASED ON ${(seed.albumArtist ?: seed.artist).uppercase()}", Modifier.padding(start = 8.dp, top = 3.dp).weight(1f), size = 9.sp)
        Body("Radio when the queue ends", Modifier.padding(end = 10.dp), size = 12.sp)
        RToggle(on, { app.user.setPref("radio", it) }, tag = "radio_toggle")
    }
    RCard(Modifier.fillMaxWidth().graphicsLayer { alpha = if (on) 1f else 0.6f }, stroke = c.line) {
        Column(Modifier.padding(6.dp)) {
            if (picks.isEmpty()) Body("Add more music and the radio has songs to pick from.", Modifier.padding(12.dp), size = 13.sp)
            picks.forEach { t ->
                val gone = t.path in removed
                val reason = when {
                    (t.albumArtist ?: t.artist).equals(seed.albumArtist ?: seed.artist, true) -> "More from ${seed.albumArtist ?: seed.artist}"
                    GenreFamily.of(t.genre) == GenreFamily.of(seed.genre) && t.genre != null -> "Same genre"
                    else -> "From your library"
                }
                Row(Modifier.fillMaxWidth().height(52.dp).graphicsLayer { alpha = if (gone) 0.5f else 1f }, verticalAlignment = Alignment.CenterVertically) {
                    Cover(t.art(), loader, 34.dp, Modifier.padding(start = 8.dp), radius = 4.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(t.artist, size = 12.sp)
                    }
                    Box(Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(c.soft).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                        Body(if (gone) "Removed · will not play" else reason, size = 11.sp)
                    }
                    MonoText(clock(t.durationMs), Modifier.padding(horizontal = 10.dp))
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).border(1.dp, c.line, RoundedCornerShape(7.dp)).press({ app.player.enqueue(listOf(t), next = false); fx.toast("Added ${t.title} to the queue", RichIcons.ThumbUp) }, label = "Keep ${t.title}"), contentAlignment = Alignment.Center) {
                        Icon(RichIcons.ThumbUp, null, tint = c.accent, modifier = Modifier.size(14.dp))
                    }
                    Box(
                        Modifier.padding(start = 6.dp, end = 8.dp).size(30.dp).clip(RoundedCornerShape(7.dp)).border(1.dp, c.line, RoundedCornerShape(7.dp)).press({
                            removed = removed + t.path
                            app.user.setPref("radioBanned", (banned + t.path).joinToString("\u0001"))
                        }, label = "Don't play ${t.title}"),
                        contentAlignment = Alignment.Center,
                    ) { Icon(RichIcons.ThumbDown, null, tint = c.clip, modifier = Modifier.size(14.dp)) }
                }
            }
        }
    }
}
