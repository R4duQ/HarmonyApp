package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.online.ReleaseInfo
import java.io.File

/** Initials in a lilac circle, for people with no photo: "MD". */
@Composable
fun Initials(name: String, size: Dp, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    val letters = name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
    Box(modifier.size(size).clip(CircleShape).background(c.selected), contentAlignment = Alignment.Center) {
        MonoText(letters, size = (size.value * 0.3f).sp, color = c.accent)
    }
}

/** A person's photo if Wikipedia has one, else their initials. */
@Composable
fun PersonAvatar(app: DesktopApp, name: String, size: Dp, fallback: com.harmony.desktop.player.Art? = null) {
    val url = rememberArtistImage(app, name)
    val c = LocalHarmonyColors.current
    if (url != null || fallback != null) Box(Modifier.size(size).clip(CircleShape).background(c.soft)) {
        ArtImage(
            url?.let { com.harmony.desktop.player.Art.Url(it) } ?: fallback,
            LocalImageLoader.current,
            CircleShape,
            Modifier.fillMaxSize(),
            fallback = if (url != null) fallback else null,
        )
    } else Initials(name, size)
}

val LocalImageLoader = androidx.compose.runtime.staticCompositionLocalOf<ImageLoader> { error("No loader") }

/** "the ends" and its feat. line: the song title without "(feat. …)". */
internal fun plainTitle(t: String) = t.replace(Regex("""\s*[(\[](feat\.?|ft\.?|with)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim()

/** The album's release story and credits from Wikipedia and MusicBrainz. */
@Composable
fun rememberRelease(app: DesktopApp, a: AlbumEntry?): ReleaseInfo? {
    val info by produceState<ReleaseInfo?>(null, a?.key) { value = a?.let { runCatching { app.online?.release(it.artist, it.title) }.getOrNull() } }
    return info
}

/** The versions of an album here: its files by folder, and albums named the same with an edition in brackets. */
fun versionsOf(a: AlbumEntry, index: LibraryIndex): List<Pair<String, List<LocalTrack>>> {
    val base = plainTitle(a.title).replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").trim().lowercase()
    val others = index.albums.filter { it.key != a.key && it.artist == a.artist && it.title.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").trim().lowercase() == base }
    val byFolder = a.tracks.groupBy { File(it.path).parent ?: "" }.values.toList()
    return byFolder.mapIndexed { i, ts -> (if (i == 0) "Your copy" else "Copy ${i + 1}") to ts } + others.map { it.title to it.tracks }
}

/**
 * The album page (Figma "Album"): the cover and title with its facts and
 * buttons; Overview (the songs, the story, the performers and the release),
 * Credits (performers, production and writers from MusicBrainz, with a
 * Focus on one person), and Versions (every copy here and other releases).
 */
@Composable
fun RichAlbumPage(app: DesktopApp, loader: ImageLoader, album: String, artist: String, tab: Int, onFileInfo: (LocalTrack) -> Unit) {
    val nav = LocalNav.current
    val index = LocalIndex.current
    val a = index.albumByKey[albumKey(album, artist)] ?: index.albums.firstOrNull { it.title == album }
    if (a == null) {
        RichPage { RichEmpty(RichIcons.Disc, "This album isn't here any more", "It may have been moved or taken out of your music folders.", action = "Back", onAction = nav::back) }
        return
    }
    val info = rememberRelease(app, a)
    androidx.compose.runtime.CompositionLocalProvider(LocalImageLoader provides loader) {
        RichPage(tag = "album_page") {
            if (tab == 0) AlbumHero(app, loader, a, info) else AlbumCompactHeader(app, loader, a)
            val credits = info?.let { it.performers.size + it.production.size + it.writers.size }
            val versions = versionsOf(a, index)
            var filter by rememberSaveable { mutableStateOf("") }
            Column(Modifier.padding(horizontal = RichGutter)) {
                RTabs(
                    listOf("Overview" to null, "Credits" to credits?.toString(), "Versions" to versions.size.toString()), tab,
                    { nav.replace(Place.AlbumPage(a.title, a.artist, it)) },
                ) { RFilterField(filter, { filter = it }, if (tab == 1) "Filter credits" else "Filter", width = 180.dp) }
                when (tab) {
                    0 -> AlbumOverview(app, loader, a, info, filter, onFileInfo)
                    1 -> AlbumCredits(app, a, info, filter)
                    else -> AlbumVersions(app, loader, a, info, versions)
                }
            }
        }
    }
}

/** Play, Start radio, Shuffle, the heart, tags, send to phone, more. */
@Composable
private fun RowScope.AlbumButtons(app: DesktopApp, a: AlbumEntry, compact: Boolean) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val settings by app.settingsFlow.collectAsState()
    val index = LocalIndex.current
    val nav = LocalNav.current
    var menu by remember { mutableStateOf<String?>(null) }
    val loved = a.tracks.all { it.path in settings.favorites }
    RButton("Play", { app.play(a.tracks) }, icon = RichIcons.Play, kind = RKind.Primary, tag = "album_play")
    RButton("Start radio", {
        val seed = a.tracks.first()
        app.play(listOf(seed) + radioPicks(index, seed, setOf(seed.path), 30))
        fx.toast("Radio from ${a.title}", RichIcons.Radio)
    }, icon = RichIcons.Radio, kind = if (compact) RKind.Ghost else RKind.Soft)
    if (!compact) RButton("Shuffle", { app.play(a.tracks.shuffled()) }, icon = RichIcons.Shuffle)
    RIconButton(if (loved) RichIcons.HeartFilled else RichIcons.Heart, if (loved) "Unlove album" else "Love album", {
        a.tracks.filter { (it.path in settings.favorites) == loved }.forEach { app.toggleFavorite(it.path) }
    }, tint = if (loved) c.accent else c.ink, tag = "album_love")
    if (!compact) Box { RIconButton(RichIcons.Tag, "Tag", { menu = "tag" }); if (menu == "tag") TagMenu(app, { menu = null }, albums = listOf(a.key)) }
    if (!compact) RIconButton(RichIcons.Phone, "Send to phone", { app.sendToPhone(a.tracks, fx) })
    Box {
        RIconButton(RichIcons.More, "More", { menu = "more" })
        if (menu == "more") RMenu({ menu = null }) {
            RMenuItem("Play next", RichIcons.Right) { app.queue(a.tracks, fx, next = true); menu = null }
            RMenuItem("Add to queue", RichIcons.Plus) { app.queue(a.tracks, fx); menu = null }
            RMenuItem("Add to playlist", RichIcons.Playlist) { menu = "playlist" }
            RMenuItem("Go to artist", RichIcons.User) { menu = null; nav.artist(a.artist) }
        }
        if (menu == "playlist") PlaylistMenu(app, a.tracks.map { it.path }, { menu = null })
    }
}

/** Sends songs to the first paired phone, saying so in a toast. */
fun DesktopApp.sendToPhone(tracks: List<LocalTrack>, fx: PlayerFx) {
    val phone = pairedPhones().entries.firstOrNull()
    if (phone == null) { fx.toast("Pair a phone in Connect first", RichIcons.Phone); return }
    val id = sendToPhone(phone.key, tracks, includeUnsupported = false)
    fx.toast(if (id == null) "Nothing here the phone can play" else "Sending ${tracks.size} song${if (tracks.size == 1) "" else "s"} to ${phone.value}", RichIcons.Phone)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumHero(app: DesktopApp, loader: ImageLoader, a: AlbumEntry, info: ReleaseInfo?) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    HeaderWash {
        Row(Modifier.fillMaxWidth().padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 30.dp)) {
            Cover(a.cover.art(), loader, 300.dp, Modifier.richShadow(c, 18.dp, RoundedCornerShape(8.dp), 0.12f), radius = 8.dp)
            Column(Modifier.padding(start = 36.dp).weight(1f)) {
                val label = info?.labels?.take(2)?.joinToString(" / ")?.uppercase()
                MonoText(listOfNotNull("ALBUM", a.year?.toString(), label).joinToString(" · "), size = 11.sp, color = c.accent)
                SerifTitle(a.title, 58.sp, Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    PersonAvatar(app, a.artist, 26.dp, a.cover.art())
                    Body(a.artist, Modifier.padding(start = 9.dp).press({ nav.artist(a.artist) }, label = a.artist), size = 15.sp, weight = FontWeight.SemiBold, color = c.accent)
                    Body(" · ${a.tracks.size} tracks · ${longDuration(a.durationMs)}" + (info?.date?.let { " · Released ${releaseDate(it)}" } ?: ""), size = 14.sp)
                }
                FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    a.genre?.let { g -> LibraryIndex.normalizeGenre(g).let { RSmallChip(it) { nav.genre(GenreFamily.of(it)) } } }
                    RBadge(a.format)
                    RBadge("This computer")
                    if (a.plays >= 20) RBadge("✓ Pick", accent = true)
                }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { AlbumButtons(app, a, compact = false) }
            }
        }
    }
}

/** "2 September 2016" from "2016-09-02". */
internal fun releaseDate(d: String): String = runCatching {
    when (d.length) {
        10 -> java.time.LocalDate.parse(d).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH))
        7 -> java.time.YearMonth.parse(d).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH))
        else -> d
    }
}.getOrDefault(d)

/** A small soft chip: "Hip hop", "Trap". */
@Composable
fun RSmallChip(label: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Box(Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.soft).press(onClick, label = label).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Body(label, size = 12.sp, weight = FontWeight.Medium, color = c.ink)
    }
}

/** The smaller header of the Credits and Versions tabs. */
@Composable
private fun AlbumCompactHeader(app: DesktopApp, loader: ImageLoader, a: AlbumEntry) {
    val c = LocalHarmonyColors.current
    HeaderWash {
        Row(Modifier.fillMaxWidth().padding(horizontal = RichGutter).padding(top = 28.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(a.cover.art(), loader, 104.dp, radius = 6.dp)
            Column(Modifier.padding(start = 22.dp).weight(1f)) {
                MonoText(listOfNotNull("ALBUM", a.year?.toString()).joinToString(" · "), size = 11.sp, color = c.accent)
                SerifTitle(a.title, 38.sp, Modifier.padding(top = 4.dp), maxLines = 1)
                Body("${a.artist} · ${a.tracks.size} tracks · ${longDuration(a.durationMs)}", Modifier.padding(top = 4.dp), size = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { AlbumButtons(app, a, compact = true) }
        }
    }
}

@Composable
private fun AlbumOverview(app: DesktopApp, loader: ImageLoader, a: AlbumEntry, info: ReleaseInfo?, filter: String, onFileInfo: (LocalTrack) -> Unit) {
    val devices by app.connect.state.collectAsState()
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val index = LocalIndex.current
    val fx = LocalPlayerFx.current
    val np by app.deck.nowPlaying.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val songs = a.tracks.filter { filter.isBlank() || it.title.contains(filter, true) || it.artist.contains(filter, true) }
    val maxPlays = (a.tracks.maxOfOrNull { index.plays(it.path) } ?: 1).coerceAtLeast(1)
    Row(Modifier.padding(top = 22.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                MonoText("#", Modifier.width(30.dp), size = 9.sp)
                MonoText("TITLE", Modifier.weight(1f), size = 9.sp)
                MonoText("PLAYS", Modifier.width(110.dp), size = 9.sp)
                MonoText("TIME", Modifier.width(40.dp), size = 9.sp)
            }
            HLine()
            songs.forEach { t ->
                val i = a.tracks.indexOf(t)
                val playing = np?.key == t.path
                var anchor by remember { mutableStateOf<Offset?>(null) }
                var menu by remember { mutableStateOf<String?>(null) }
                val feat = (t.artist.takeIf { it != a.artist }?.let { ar -> if (ar.startsWith(a.artist)) ar.removePrefix(a.artist).trim(',', ' ', '&').trim() else ar })
                    ?: Regex("""\((?:feat\.?|ft\.?) ([^)]+)\)""", RegexOption.IGNORE_CASE).find(t.title)?.groupValues?.get(1)
                HoverRow(Modifier.fillMaxWidth().height(if (feat.isNullOrBlank()) 40.dp else 50.dp).trackAnchor { anchor = it }, selected = playing, onClick = { app.play(a.tracks, i) }) { hovered ->
                    Box(Modifier.padding(start = 10.dp).width(30.dp)) {
                        if (playing) Icon(RichIcons.Wave, null, tint = c.accent, modifier = Modifier.size(14.dp)) else MonoText((t.trackNumber ?: i + 1).toString())
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Body(plainTitle(t.title), size = 13.sp, weight = FontWeight.SemiBold, color = if (playing) c.accent else c.ink)
                            if (index.plays(t.path) >= 20) RBadge("✓ Pick", Modifier.padding(start = 8.dp), accent = true)
                        }
                        if (!feat.isNullOrBlank()) Body("feat. $feat", size = 12.sp)
                    }
                    PlayDots(index.plays(t.path), maxPlays)
                    MonoText(index.plays(t.path).toString(), Modifier.padding(start = 6.dp).width(22.dp))
                    val fav = t.path in settings.favorites
                    Box(Modifier.size(26.dp).press({ app.toggleFavorite(t.path) }, label = if (fav) "Unlove" else "Love"), contentAlignment = Alignment.Center) {
                        Icon(if (fav) RichIcons.HeartFilled else RichIcons.Heart, null, tint = if (fav) c.accent else c.muted, modifier = Modifier.size(14.dp))
                    }
                    Box {
                        Box(Modifier.size(26.dp).press({ menu = "more" }, label = "More for ${t.title}", tag = "track_more_$i"), contentAlignment = Alignment.Center) {
                            Icon(RichIcons.More, null, tint = if (hovered) c.ink else c.muted, modifier = Modifier.size(14.dp))
                        }
                        if (menu == "more") RMenu({ menu = null }, offset = androidx.compose.ui.unit.IntOffset(-180, 30)) {
                            RMenuItem("Play next", RichIcons.Right) { app.queue(listOf(t), fx, next = true); menu = null }
                            if (devices.phones.isNotEmpty()) {
                                RMenuItem("Play on phone", RichIcons.Phone, tag = "menu_play_on_phone") {
                                    menu = null
                                    app.playOnPhone(t, fx)
                                }
                            }
                            RMenuItem("Add to queue", RichIcons.Plus) { app.queue(listOf(t), fx, anchor); menu = null }
                            RMenuItem("Add to playlist", RichIcons.Playlist) { menu = "playlist" }
                            RMenuItem("Tag", RichIcons.Tag) { menu = "tag" }
                            RMenuItem("File info", RichIcons.File, tag = "menu_file_info") { menu = null; onFileInfo(t) }
                        }
                        if (menu == "playlist") PlaylistMenu(app, listOf(t.path), { menu = null }, androidx.compose.ui.unit.IntOffset(-180, 30))
                        if (menu == "tag") TagMenu(app, { menu = null }, tracks = listOf(t.path), offset = androidx.compose.ui.unit.IntOffset(-180, 30))
                    }
                    MonoText(clock(t.durationMs), Modifier.padding(start = 8.dp, end = 10.dp).width(32.dp))
                }
            }
        }
        // The side cards.
        Column(Modifier.width(330.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            var more by remember { mutableStateOf(false) }
            RCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Heading("About this album", 19.sp, Modifier.weight(1f))
                        if (info?.about != null) MonoText("WIKIPEDIA", size = 9.sp, color = c.accent)
                    }
                    Body(
                        info?.about ?: if (app.online == null) "Album stories come from Wikipedia when Harmony is online." else "Looking for this album on Wikipedia…",
                        Modifier.padding(top = 10.dp), size = 13.sp, color = c.ink, maxLines = if (more) 40 else 8, lineHeight = 19.sp,
                    )
                    if (info?.about != null) RLink(if (more) "Show less" else "Read more", { more = !more }, Modifier.padding(top = 10.dp))
                }
            }
            if (info != null && info.performers.isNotEmpty()) RCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Heading("Main performers", 19.sp)
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        info.performers.take(4).forEach { p ->
                            Row(Modifier.press({ nav.artist(p.name) }, label = p.name), verticalAlignment = Alignment.CenterVertically) {
                                PersonAvatar(app, p.name, 30.dp)
                                Column(Modifier.padding(start = 10.dp)) {
                                    Body(p.name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                    Body(p.roles.take(2).joinToString(", ").replaceFirstChar { it.uppercase() } + " · " + (if (p.tracks.size >= a.tracks.size) "${p.tracks.size} tracks" else "${p.tracks.size} track${if (p.tracks.size == 1) "" else "s"}"), size = 11.sp)
                                }
                            }
                        }
                    }
                    val total = info.performers.size + info.production.size + info.writers.size
                    RLink("All $total credits", { nav.replace(Place.AlbumPage(a.title, a.artist, 1)) }, Modifier.padding(top = 12.dp))
                }
            }
            RCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Heading("Release", 19.sp)
                    InfoRow("Released", info?.date?.let(::releaseDate) ?: a.year?.toString() ?: "—")
                    if (!info?.labels.isNullOrEmpty()) InfoRow("Labels", info!!.labels.take(3).joinToString(" · "))
                    val first = a.tracks.first()
                    val size by androidx.compose.runtime.produceState("${a.tracks.size} files", a.tracks) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sizeOf(a.tracks) }
                    }
                    InfoRow("Your copy", formatLong(first, null).removeSuffix(" · stereo") + " · " + size)
                    InfoRow("Stored on", "This computer · " + (settings.folders.firstOrNull { first.path.startsWith(it) } ?: File(first.path).parent ?: ""))
                    InfoRow("Added", dateLabel(a.added))
                    if (info?.mbid != null) InfoRow("Identified by", "MusicBrainz release ${info.mbid.take(8)}")
                    val others = info?.otherReleases?.size ?: 0
                    if (others > 0) RLink("$others other versions", { nav.replace(Place.AlbumPage(a.title, a.artist, 2)) })
                }
            }
        }
    }
    // More by the artist.
    val more = index.albumsBy(a.artist).filter { it.key != a.key }
    if (more.isNotEmpty()) Column(Modifier.padding(top = 44.dp, bottom = 44.dp)) {
        RSectionHeader("More by ${a.artist}", action = "Discography", onAction = { nav.artist(a.artist, 1) })
        CardRow(more, Modifier.padding(top = 18.dp)) { m, w -> AlbumCard(m.title, listOfNotNull(m.year?.toString(), releaseKind(m)).joinToString(" · "), m.cover.art(), loader, { nav.album(m) }, width = w, onPlay = { app.play(m.tracks) }) }
    } else Spacer(Modifier.height(44.dp))
}

internal fun releaseKind(a: AlbumEntry) = when {
    a.compilation -> "Compilation"
    a.tracks.size <= 3 -> "Single"
    a.tracks.size <= 6 -> "EP"
    else -> "Album"
}

private fun sizeOf(tracks: List<LocalTrack>): String {
    val bytes = tracks.sumOf { runCatching { File(it.path).length() }.getOrDefault(0L) }
    return if (bytes <= 0) "${tracks.size} files" else "${bytes / 1_048_576} MB"
}

/** Five little bars, as many lit as the song's share of the album's plays. */
@Composable
private fun PlayDots(plays: Int, max: Int) {
    val c = LocalHarmonyColors.current
    val lit = if (plays == 0) 0 else (1 + 4 * plays / max).coerceIn(1, 5)
    Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(5) { i -> Box(Modifier.width(3.dp).height(11.dp).clip(RoundedCornerShape(1.dp)).background(if (i < lit) c.accentFill else c.waveRest)) }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth()) {
        MonoText(label.uppercase(), Modifier.width(110.dp).padding(top = 2.dp), size = 9.sp)
        Body(value, Modifier.weight(1f), size = 13.sp, color = c.ink, maxLines = 3)
    }
}

/** Credits: performers and production with how many songs each, the Focus on one, and the writers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumCredits(app: DesktopApp, a: AlbumEntry, info: ReleaseInfo?, filter: String) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    var focus by remember { mutableStateOf<com.harmony.desktop.online.Credit?>(null) }
    if (info == null || (info.performers.isEmpty() && info.production.isEmpty())) {
        RichEmpty(RichIcons.Users, if (app.online == null) "Credits need the internet" else "Looking for credits…", "Credits come from MusicBrainz, matched to your files by album and artist. If none show up, MusicBrainz may not know this release yet.")
        return
    }
    fun ok(p: com.harmony.desktop.online.Credit) = filter.isBlank() || p.name.contains(filter, true) || p.roles.any { it.contains(filter, true) }
    Row(Modifier.padding(top = 26.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        CreditColumn(app, "Performers", info.performers.filter(::ok), a, focus, Modifier.weight(1f), photos = true) { focus = it }
        CreditColumn(app, "Production", info.production.filter(::ok), a, focus, Modifier.weight(1f), photos = false) { focus = it }
        focus?.let { f ->
            RCard(Modifier.width(300.dp).richShadow(c, 10.dp, RoundedCornerShape(11.dp), 0.05f)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(c.selected), contentAlignment = Alignment.Center) { Icon(RichIcons.Focus, null, tint = c.accent, modifier = Modifier.size(14.dp)) }
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            MonoText("FOCUS · ${if (f in info.production) "PRODUCTION" else "PERFORMER"}", size = 9.sp, color = c.accent)
                            Heading("${f.name} on this album", 16.sp, maxLines = 2)
                        }
                        SmallRound(RichIcons.X, "Close", { focus = null }, 24.dp)
                    }
                    Body("${f.tracks.size} of ${a.tracks.size} tracks. " + f.roles.joinToString(", ").replaceFirstChar { it.uppercase() } + ".", Modifier.padding(top = 8.dp), size = 12.sp, maxLines = 3)
                    HLine(Modifier.padding(vertical = 10.dp))
                    val songs = f.tracks.mapNotNull { n -> a.tracks.firstOrNull { it.trackNumber == n } ?: a.tracks.getOrNull(n - 1) }
                    songs.forEach { t ->
                        Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                            MonoText((t.trackNumber ?: 0).toString(), Modifier.width(22.dp))
                            Column(Modifier.weight(1f)) {
                                Body(plainTitle(t.title), size = 12.sp, weight = FontWeight.SemiBold, color = c.ink)
                                Body(f.roles.take(2).joinToString(" · "), size = 11.sp)
                            }
                            SmallRound(RichIcons.Play, "Play ${t.title}", { app.play(songs, songs.indexOf(t)) }, 24.dp, tint = c.accent)
                        }
                    }
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RButton("Play these ${songs.size}", { app.play(songs) }, icon = RichIcons.Play, kind = RKind.Primary, height = 34.dp, enabled = songs.isNotEmpty())
                        RButton("All ${f.name.substringBefore(' ')}", { nav.artist(f.name) }, icon = RichIcons.User, height = 34.dp)
                    }
                }
            }
        }
    }
    if (info.writers.isNotEmpty()) Column(Modifier.padding(top = 36.dp, bottom = 44.dp)) {
        Row(verticalAlignment = Alignment.Bottom) { Heading("Written by", 23.sp); MonoText(info.writers.size.toString(), Modifier.padding(start = 8.dp, bottom = 4.dp)) }
        FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            info.writers.filter(::ok).forEach { w -> RChip("${w.name} ${w.tracks.size}", focus == w, { focus = if (focus == w) null else w }) }
        }
        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(RichIcons.Info, null, tint = c.muted, modifier = Modifier.size(13.dp))
            Body("Credits from MusicBrainz, matched to your files by album and artist. Tap a count to see only those tracks.", Modifier.padding(start = 6.dp), size = 12.sp)
        }
    }
}

@Composable
private fun CreditColumn(app: DesktopApp, title: String, people: List<com.harmony.desktop.online.Credit>, a: AlbumEntry, focus: com.harmony.desktop.online.Credit?, modifier: Modifier, photos: Boolean, onFocus: (com.harmony.desktop.online.Credit?) -> Unit) {
    val c = LocalHarmonyColors.current
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) { Heading(title, 23.sp); MonoText(people.size.toString(), Modifier.padding(start = 8.dp, bottom = 4.dp)) }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            people.forEach { p ->
                val on = focus == p
                HoverRow(Modifier.fillMaxWidth().height(48.dp), selected = on, onClick = { onFocus(if (on) null else p) }) {
                    Box(Modifier.padding(start = 6.dp)) { if (photos) PersonAvatar(app, p.name, 30.dp) else Initials(p.name, 30.dp) }
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Body(p.name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(p.roles.take(3).joinToString(", ").replaceFirstChar { it.uppercase() }, size = 11.sp)
                    }
                    val all = p.tracks.size >= a.tracks.size
                    Row(
                        Modifier.padding(end = 8.dp).height(22.dp).clip(RoundedCornerShape(11.dp)).background(if (on) c.accentFill else c.surface).border(1.dp, if (on) c.accentFill else c.line, RoundedCornerShape(11.dp)).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Body(if (all) "All tracks" else "${p.tracks.size} track${if (p.tracks.size == 1) "" else "s"}", size = 11.sp, weight = FontWeight.Medium, color = if (on) Color.White else c.ink)
                        Icon(RichIcons.Right, null, tint = if (on) Color.White else c.muted, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
    }
}

/** Versions: each copy here with its format and where it is, which one is primary, and other releases on MusicBrainz. */
@Composable
private fun AlbumVersions(app: DesktopApp, loader: ImageLoader, a: AlbumEntry, info: ReleaseInfo?, versions: List<Pair<String, List<LocalTrack>>>) {
    val c = LocalHarmonyColors.current
    val user by app.user.data.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val primaryKey = "primary:" + a.key
    val primary = user.pref(primaryKey, versions.firstOrNull()?.first ?: "")
    Column(Modifier.padding(top = 26.dp, bottom = 44.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading("${versions.size} version${if (versions.size == 1) "" else "s"} in your library", 23.sp)
                Body("Harmony shows the primary version in Albums. Plays, tags and hearts are shared by all versions.", Modifier.padding(top = 2.dp), size = 13.sp)
            }
            Body("Show every version in Albums", Modifier.padding(end = 10.dp), size = 12.sp)
            RToggle(user.flag("allVersions", false), { app.user.setPref("allVersions", it) })
        }
        RCard(Modifier.padding(top = 16.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(30.dp))
                MonoText("VERSION", Modifier.weight(1.4f), size = 9.sp)
                MonoText("FORMAT", Modifier.weight(1f), size = 9.sp)
                MonoText("TRACKS", Modifier.width(70.dp), size = 9.sp)
                MonoText("STORED ON", Modifier.weight(1f), size = 9.sp)
                Spacer(Modifier.width(40.dp))
            }
            versions.forEach { (name, ts) ->
                HLine()
                val on = name == primary
                val first = ts.first()
                HoverRow(Modifier.fillMaxWidth().height(62.dp), selected = on, radius = 0.dp, onClick = { app.user.setPref(primaryKey, name) }) {
                    Row(Modifier.padding(horizontal = 16.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(16.dp).clip(CircleShape).border(if (on) 5.dp else 1.5.dp, if (on) c.accentFill else c.line, CircleShape))
                        Spacer(Modifier.width(14.dp))
                        Row(Modifier.weight(1.4f), verticalAlignment = Alignment.CenterVertically) {
                            Cover(first.art(), loader, 36.dp, radius = 4.dp)
                            Column(Modifier.padding(start = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Body(name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                    if (on) RBadge("Primary", Modifier.padding(start = 8.dp))
                                    if (ts.size < a.tracks.size && name != versions.first().first) RBadge("Incomplete", Modifier.padding(start = 8.dp))
                                }
                                Body(listOfNotNull(first.year?.toString(), first.album).joinToString(" · "), size = 12.sp)
                            }
                        }
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(signalQuality(first, null, com.harmony.desktop.engine.EqConfig()).color(c)))
                            Column(Modifier.padding(start = 8.dp)) {
                                Body(formatLong(first, null).removeSuffix(" · stereo"), size = 12.sp, weight = FontWeight.Medium, color = c.ink)
                                Body(if (first.lossless) "Lossless · ${first.bitrateKbps ?: "—"} kbps" else "Lossy · ${first.bitrateKbps ?: "—"} kbps", size = 11.sp)
                            }
                        }
                        MonoText("${ts.size} / ${a.tracks.size}", Modifier.width(70.dp), color = if (ts.size < a.tracks.size) c.low else c.ink)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(RichIcons.Drive, null, tint = c.ink, modifier = Modifier.size(13.dp))
                                Body("This computer", Modifier.padding(start = 6.dp), size = 12.sp, weight = FontWeight.Medium, color = c.ink)
                            }
                            Body(File(first.path).parent ?: "", size = 11.sp)
                        }
                        RIconButton(RichIcons.Play, "Play $name", { app.play(ts) }, size = 30.dp, iconSize = 14.dp)
                    }
                }
            }
        }
        Row(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            RCard(Modifier.weight(1.4f)) {
                Column(Modifier.padding(18.dp)) {
                    Row { Heading("Resolution by version", 16.sp, Modifier.weight(1f)); MonoText("HIGHER IS MORE DETAIL", size = 9.sp) }
                    val max = versions.maxOf { (_, ts) -> ts.first().bitrateKbps ?: 1 }.coerceAtLeast(1)
                    versions.forEach { (name, ts) ->
                        val k = ts.first().bitrateKbps ?: 0
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Body(name, Modifier.width(140.dp), size = 12.sp, color = c.ink)
                            MeterBar(k.toFloat() / max, Modifier.weight(1f), height = 8.dp)
                            MonoText("$k kbps", Modifier.padding(start = 10.dp).width(70.dp), color = c.ink)
                        }
                    }
                    Body("Read from the files when they were added.", Modifier.padding(top = 12.dp), size = 11.sp)
                }
            }
            RCard(Modifier.weight(1f)) {
                Column(Modifier.padding(18.dp)) {
                    MonoText("PRIMARY VERSION", size = 9.sp, color = c.accent)
                    Heading("$primary · ${a.format}", 16.sp, Modifier.padding(top = 4.dp))
                    Body("Used for Albums, radio and recommendations. Harmony picks the best available copy if this one goes offline.", Modifier.padding(top = 6.dp), size = 12.sp, maxLines = 3)
                    Row(Modifier.padding(top = 12.dp).press({ app.user.setPref("preferLossless", !user.flag("preferLossless", true)) }, label = "Prefer lossless"), verticalAlignment = Alignment.CenterVertically) {
                        RCheck(user.flag("preferLossless", true)); Body("Prefer lossless over lossy", Modifier.padding(start = 8.dp), size = 12.sp, color = c.ink)
                    }
                }
            }
        }
        val others = info?.otherReleases.orEmpty()
        if (others.isNotEmpty()) Column(Modifier.padding(top = 36.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Heading("Other releases", 23.sp); MonoText("${others.size} ON MUSICBRAINZ", Modifier.padding(start = 8.dp, bottom = 4.dp).weight(1f), size = 9.sp)
                Body("Not in your library", size = 12.sp)
            }
            CardRow(others, Modifier.padding(top = 14.dp), cardWidth = 150.dp, gap = 12.dp) { (fmt, detail), w ->
                RCard(Modifier.width(w)) {
                    Column(Modifier.padding(14.dp)) {
                        Icon(if (fmt.contains("vinyl", true)) RichIcons.Disc else if (fmt.contains("digital", true)) RichIcons.Download else RichIcons.Disc, null, tint = c.accent, modifier = Modifier.size(16.dp))
                        Body(fmt, Modifier.padding(top = 8.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(detail, size = 11.sp, maxLines = 2)
                    }
                }
            }
        }
    }
}

/** A circle and a name: used for people in cards. */
@Composable
fun PersonCircle(app: DesktopApp, name: String, detail: String?, size: Dp, onClick: () -> Unit, fallback: com.harmony.desktop.player.Art? = null) {
    val c = LocalHarmonyColors.current
    Column(Modifier.width(size + 16.dp).press(onClick, label = name, tag = "card_$name"), horizontalAlignment = Alignment.CenterHorizontally) {
        PersonAvatar(app, name, size, fallback)
        Body(name, Modifier.padding(top = 8.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink, align = TextAlign.Center)
        if (detail != null) Body(detail, Modifier.padding(top = 2.dp), size = 11.sp, align = TextAlign.Center)
    }
}
