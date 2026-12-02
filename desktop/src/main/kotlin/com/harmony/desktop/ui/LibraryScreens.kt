package com.harmony.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

/** Asks for a music folder with the system's own folder picker. */
fun chooseFolder(): File? = runCatching {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser(File(System.getProperty("user.home"))).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "Choose a music folder"
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}.getOrNull()

/** "1 song", "36 songs". */
internal fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/**
 * A page's button: [primary] is filled with the accent, the rest are quiet
 * tonal buttons; both light up under the mouse and give a little when pressed.
 */
@Composable
fun ActionButton(text: String, icon: ImageVector, onClick: () -> Unit, primary: Boolean = false, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(100))
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .height(38.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(
                if (primary) Brush.linearGradient(if (hovered) listOf(Color(0xFF9473FF), Accent.Purple) else listOf(Accent.Purple, Accent.PurpleDeep))
                else SolidColor(if (hovered) c.ink.copy(alpha = 0.1f) else c.ink.copy(alpha = 0.06f)),
            )
            .then(if (primary) Modifier else Modifier.border(1.dp, c.line, shape))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) Color.White else c.ink.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (primary) Color.White else c.ink, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
internal fun SearchBox(query: String, onChange: (String) -> Unit) {
    val c = LocalHarmonyColors.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .width(260.dp)
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.ink.copy(alpha = 0.05f))
            .border(1.dp, if (focused) Accent.Purple.copy(alpha = 0.7f) else c.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = c.muted, modifier = Modifier.size(17.dp))
        Box(Modifier.padding(start = 8.dp).weight(1f)) {
            if (query.isEmpty()) Text("Search songs, artists, albums", fontSize = 13.sp, color = c.muted)
            BasicTextField(
                query, onChange, singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = c.ink, fontFamily = Figtree),
                cursorBrush = SolidColor(Accent.Purple),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.testTag("search"),
            )
        }
    }
}

/** The first song of each album: stands in for the album's cover. */
internal fun albumCovers(tracks: List<LocalTrack>): Map<String, LocalTrack> =
    tracks.groupBy { it.album + "|" + (it.albumArtist ?: it.artist) }.mapValues { (_, t) -> t.firstOrNull { it.hasCover } ?: t.first() }

internal fun albumKey(t: LocalTrack) = t.album + "|" + (t.albumArtist ?: t.artist)

@Composable
fun SongsPage(
    app: DesktopApp,
    loader: ImageLoader,
    filterArtist: String?,
    onOpenAlbum: (String, String) -> Unit,
    onBack: (() -> Unit)? = null,
    initialQuery: String = "",
    favoritesOnly: Boolean = false,
) {
    val c = LocalHarmonyColors.current
    val all by app.tracks.collectAsState()
    val np by app.player.nowPlaying.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    // A phone plays here with the shared queue: songs from here can go into its queue.
    val phone by app.player.phone.collectAsState()
    val toPhone = settings.sharedQueue && phone != null
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    // "Send to phone": songs picked with the round buttons, then sent together.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var sending by remember { mutableStateOf<List<LocalTrack>?>(null) }
    sending?.let { list -> SendToPhoneDialog(app, list, onDismiss = { sending = null }, onSent = { selecting = false; picked = emptySet() }) }
    val covers = remember(all) { albumCovers(all) }
    val favorites = settings.favorites.toSet()
    val shown = remember(all, query, filterArtist, favoritesOnly, favorites) {
        val base = when {
            favoritesOnly -> all.filter { it.path in favorites }
            filterArtist == null -> all
            else -> all.filter { it.artist == filterArtist || it.albumArtist == filterArtist }
        }
        val q = query.trim().lowercase()
        if (q.isEmpty()) base else base.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() }
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader(
            title = if (favoritesOnly) "Favourites" else filterArtist ?: "Songs",
            subtitle = count(shown.size, "song") + if (filterArtist == null && !favoritesOnly) " · ${settings.folders.size} folder${if (settings.folders.size == 1) "" else "s"}" else "",
            onBack = onBack,
        ) {
            SearchBox(query) { query = it }
            // Picking songs to send to a phone for good.
            if (selecting) {
                ActionButton(if (picked.isEmpty()) "Pick songs" else "Send ${picked.size} to phone", Icons.Rounded.PhoneAndroid, {
                    if (picked.isNotEmpty()) sending = shown.filter { it.path in picked }
                }, primary = picked.isNotEmpty())
                ActionButton("Done", Icons.Rounded.Close, { selecting = false; picked = emptySet() })
            } else {
                ActionButton("Send to phone", Icons.Rounded.PhoneAndroid, { selecting = true })
            }
            ActionButton("Shuffle", Icons.Rounded.Shuffle, {
                if (shown.isNotEmpty()) {
                    if (!app.player.shuffle.value) app.player.toggleShuffle()
                    app.player.playLocal(shown, shown.indices.random())
                }
            })
            ActionButton("Play", Icons.Rounded.PlayArrow, { if (shown.isNotEmpty()) app.player.playLocal(shown, 0) }, primary = true)
        }
        ScanBar(app)
        if (favoritesOnly && shown.isEmpty() && query.isEmpty()) {
            EmptyState("No favourites yet", "Tap the heart on a song, here or in the player, and it shows up here.")
            return@Column
        }
        if (all.isEmpty() && app.scan.value == null) {
            EmptyState(
                "Add your music",
                "Choose the folders where your songs are. Harmony reads them, with their covers, and keeps watching for new ones each time it opens.",
            ) {
                ActionButton("Choose a folder", Icons.Rounded.CreateNewFolder, { chooseFolder()?.let(app::addFolder) }, primary = true)
            }
            return@Column
        }
        // Column titles.
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            HeaderCell("#", Modifier.width(44.dp))
            HeaderCell("TITLE", Modifier.weight(3f))
            HeaderCell("ALBUM", Modifier.weight(2f))
            HeaderCell("QUALITY", Modifier.width(120.dp))
            HeaderCell("", Modifier.width(40.dp))
            HeaderCell("TIME", Modifier.width(56.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            itemsIndexed(shown, key = { _, t -> t.path }) { i, t ->
                SongRow(
                    index = i, track = t, cover = covers[albumKey(t)] ?: t, loader = loader,
                    current = np?.key == t.path,
                    favorite = t.path in favorites,
                    onFavorite = { app.toggleFavorite(t.path) },
                    onPlay = { app.player.playLocal(shown, i) },
                    onAlbum = { onOpenAlbum(t.album, t.albumArtist ?: t.artist) },
                    toPhone = if (toPhone) { next -> app.player.sharedAdd(t, next) } else null,
                    picked = if (selecting) t.path in picked else null,
                    onPick = { picked = if (t.path in picked) picked - t.path else picked + t.path },
                    onSend = { sending = listOf(t) },
                )
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier) {
    Text(text, fontSize = 10.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold, color = LocalHarmonyColors.current.muted, modifier = modifier)
}

@Composable
private fun SongRow(
    index: Int,
    track: LocalTrack,
    cover: LocalTrack,
    loader: ImageLoader,
    current: Boolean,
    favorite: Boolean,
    onFavorite: () -> Unit,
    onPlay: () -> Unit,
    onAlbum: () -> Unit,
    /** Into the phone's queue (true: play next); null while no phone shares its queue here. */
    toPhone: ((Boolean) -> Unit)? = null,
    /** Picked for sending to the phone (null: not picking). */
    picked: Boolean? = null,
    onPick: () -> Unit = {},
    /** Send this song to a phone for good. */
    onSend: () -> Unit = {},
) {
    val c = LocalHarmonyColors.current
    val accent = if (c.dark) Accent.PurpleLight else Accent.Purple
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    current -> Accent.Purple.copy(alpha = if (c.dark) 0.14f else 0.09f)
                    hovered -> c.ink.copy(alpha = 0.045f)
                    else -> Color.Transparent
                },
            )
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClick = if (picked != null) onPick else onPlay)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (picked != null) {
            androidx.compose.material3.Checkbox(picked, { onPick() }, Modifier.size(44.dp).testTag("pick_${index}"))
        } else Box(Modifier.width(44.dp)) {
            when {
                current -> Icon(Icons.Rounded.GraphicEq, contentDescription = "Playing", tint = accent, modifier = Modifier.size(18.dp))
                hovered -> Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = c.ink, modifier = Modifier.size(18.dp))
                else -> Text("${index + 1}", fontSize = 13.sp, color = c.muted)
            }
        }
        Row(Modifier.weight(3f), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(Art.Local(cover), loader, RoundedCornerShape(8.dp), Modifier.size(42.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 12.dp)) {
                Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (current) accent else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, fontSize = 12.5.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            if (toPhone != null && hovered) {
                PhoneQueueAction(Icons.Rounded.PlaylistPlay, "Play next on the phone") { toPhone(true) }
                PhoneQueueAction(Icons.Rounded.PlaylistAdd, "Add to the phone's queue") { toPhone(false) }
            }
            if (hovered && picked == null) SendToPhoneButton(onSend)
        }
        Text(
            track.album, fontSize = 13.sp, color = c.ink.copy(alpha = if (hovered) 0.9f else 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(2f).padding(end = 12.dp).clickable(onClick = onAlbum),
        )
        Box(Modifier.width(120.dp)) {
            QualityTag(track)
        }
        Box(Modifier.width(40.dp)) {
            if (favorite || hovered) {
                Icon(
                    if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (favorite) "Remove from favourites" else "Add to favourites",
                    tint = if (favorite) Accent.Pink else c.muted,
                    modifier = Modifier.size(18.dp).clickable(onClick = onFavorite),
                )
            }
        }
        Text(formatTime(track.durationMs), fontSize = 13.sp, color = c.muted, modifier = Modifier.width(56.dp))
    }
}

@Composable
private fun PhoneQueueAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Box(
        Modifier
            .padding(end = 4.dp)
            .size(30.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

internal data class AlbumEntry(val album: String, val artist: String, val tracks: List<LocalTrack>, val cover: LocalTrack)

internal fun albums(tracks: List<LocalTrack>): List<AlbumEntry> = tracks
    .groupBy { albumKey(it) }
    .map { (_, t) -> AlbumEntry(t.first().album, t.first().albumArtist ?: t.first().artist, t, t.firstOrNull { it.hasCover } ?: t.first()) }
    .sortedBy { it.album.lowercase() }

@Composable
fun AlbumsPage(app: DesktopApp, loader: ImageLoader, onOpen: (String, String) -> Unit) {
    val all by app.tracks.collectAsState()
    val list = remember(all) { albums(all) }
    val c = LocalHarmonyColors.current
    Column(Modifier.fillMaxSize()) {
        PageHeader("Albums", count(list.size, "album")) {
            ActionButton("Add folder", Icons.Rounded.CreateNewFolder, { chooseFolder()?.let(app::addFolder) })
            ActionButton("Rescan", Icons.Rounded.Refresh, app::rescan)
        }
        ScanBar(app)
        LazyVerticalGrid(
            GridCells.Adaptive(190.dp),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(list, key = { it.album + "|" + it.artist }) { a ->
                AlbumCard(a, loader, onOpen = { onOpen(a.album, a.artist) }, onPlay = { app.player.playLocal(a.tracks, 0) })
            }
        }
    }
}

@Composable
fun AlbumPage(app: DesktopApp, loader: ImageLoader, album: String, artist: String, onBack: () -> Unit) {
    val all by app.tracks.collectAsState()
    val np by app.player.nowPlaying.collectAsState()
    val c = LocalHarmonyColors.current
    val tracks = remember(all, album, artist) {
        all.filter { it.album == album && (it.albumArtist ?: it.artist) == artist }
            .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 }, { it.title }))
    }
    val cover = tracks.firstOrNull { it.hasCover } ?: tracks.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        PageHeader(album, null, onBack = onBack)
        Row(Modifier.fillMaxSize().padding(horizontal = 32.dp)) {
            Column(Modifier.width(300.dp)) {
                ArtImage(cover?.let { Art.Local(it) }, loader, RoundedCornerShape(22.dp), Modifier.size(300.dp))
                Text(artist, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(top = 16.dp))
                val total = tracks.sumOf { it.durationMs }
                Text(
                    listOfNotNull(tracks.firstOrNull()?.year?.toString(), count(tracks.size, "song"), formatTime(total)).joinToString(" · "),
                    fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 4.dp),
                )
                tracks.firstOrNull()?.let { Pill(it.quality, if (it.lossless) Accent.Cyan else c.muted, Modifier.padding(top = 10.dp)) }
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Play", Icons.Rounded.PlayArrow, { app.player.playLocal(tracks, 0) }, primary = true)
                    ActionButton("Shuffle", Icons.Rounded.Shuffle, {
                        if (!app.player.shuffle.value) app.player.toggleShuffle()
                        if (tracks.isNotEmpty()) app.player.playLocal(tracks, tracks.indices.random())
                    })
                }
                var sendAlbum by remember { mutableStateOf(false) }
                ActionButton("Send to phone", Icons.Rounded.PhoneAndroid, { sendAlbum = true }, modifier = Modifier.padding(top = 10.dp))
                if (sendAlbum) SendToPhoneDialog(app, tracks, onDismiss = { sendAlbum = false })
            }
            LazyColumn(Modifier.weight(1f).padding(start = 32.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(tracks, key = { _, t -> t.path }) { i, t ->
                    val current = np?.key == t.path
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (current) Accent.Purple.copy(alpha = 0.16f) else Color.Transparent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Button) { app.player.playLocal(tracks, i) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${t.trackNumber ?: i + 1}", fontSize = 13.sp, color = c.muted, modifier = Modifier.width(36.dp))
                        Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (current) Accent.PurpleLight else c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatTime(t.durationMs), fontSize = 12.sp, color = c.muted)
                    }
                }
            }
        }
    }
}

@Composable
fun ArtistsPage(app: DesktopApp, loader: ImageLoader, onOpen: (String) -> Unit) {
    val all by app.tracks.collectAsState()
    val c = LocalHarmonyColors.current
    val artists = remember(all) {
        all.groupBy { it.albumArtist ?: it.artist }.map { (name, t) -> Triple(name, t, t.firstOrNull { it.hasCover } ?: t.first()) }.sortedBy { it.first.lowercase() }
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Artists", "${artists.size} artists")
        LazyVerticalGrid(
            GridCells.Adaptive(170.dp),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(artists, key = { it.first }) { (name, tracks, cover) ->
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(role = Role.Button) { onOpen(name) }
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ArtImage(Art.Local(cover), loader, CircleShape, Modifier.fillMaxWidth().aspectRatio(1f).border(2.dp, Brush.sweepGradient(Accent.Rim), CircleShape))
                    Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                    Text(count(tracks.size, "song"), fontSize = 12.sp, color = c.muted)
                }
            }
        }
    }
}

@Composable
fun FolderList(app: DesktopApp) {
    val settings by app.settingsFlow.collectAsState()
    val c = LocalHarmonyColors.current
    Column {
        settings.folders.forEach { f ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f, fontSize = 13.sp, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Remove", fontSize = 12.sp, color = Accent.Pink, modifier = Modifier.clickable { app.removeFolder(f) }.padding(6.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        ActionButton("Add folder", Icons.Rounded.CreateNewFolder, { chooseFolder()?.let(app::addFolder) })
    }
}

/**
 * A song's quality, quietly: hi-res (over 16-bit or 48 kHz) as an accent
 * badge, other lossless as an outlined one, lossy as plain text.
 */
@Composable
internal fun QualityTag(track: LocalTrack) {
    val c = LocalHarmonyColors.current
    val hiRes = track.lossless && ((track.bitDepth ?: 16) > 16 || (track.sampleRate ?: 44_100) > 48_000)
    val shape = RoundedCornerShape(6.dp)
    when {
        hiRes -> Text(
            track.quality, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = if (c.dark) Accent.Orange else Color(0xFFB4661C),
            modifier = Modifier.clip(shape).background(Accent.Orange.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 3.dp),
        )
        track.lossless -> Text(
            track.quality, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = c.ink.copy(alpha = 0.7f),
            modifier = Modifier.border(1.dp, c.ink.copy(alpha = 0.18f), shape).padding(horizontal = 7.dp, vertical = 3.dp),
        )
        else -> Text(track.quality, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = c.muted, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
    }
}

/** An album in the grid: the cover lifts a little under the mouse and shows a play button. */
@Composable
private fun AlbumCard(a: AlbumEntry, loader: ImageLoader, onOpen: () -> Unit, onPlay: () -> Unit) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val lift by animateFloatAsState(if (hovered) 1f else 0f, tween(160))
    Column(
        Modifier
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Button, onClick = onOpen)
            .padding(4.dp),
    ) {
        Box(Modifier.graphicsLayer { translationY = -4.dp.toPx() * lift }) {
            ArtImage(Art.Local(a.cover), loader, RoundedCornerShape(14.dp), Modifier.fillMaxWidth().aspectRatio(1f))
            if (lift > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .graphicsLayer { alpha = lift; translationY = 8.dp.toPx() * (1 - lift) }
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF9B78FF), Accent.PurpleDeep)))
                        .clickable(role = Role.Button, onClickLabel = "Play ${a.album}", onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp)) }
            }
        }
        Text(a.album, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
        Text("${a.artist} · ${count(a.tracks.size, "song")}", fontSize = 12.5.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}
