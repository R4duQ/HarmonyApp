package com.harmony.feature.downloads.get

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.room.FormatTag
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.activity.NoticeCard
import com.harmony.feature.downloads.activity.Tone
import com.harmony.feature.downloads.queue.MusicLink

internal val FigmaLine = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
private val FieldShape = RoundedCornerShape(14.dp)
private val CardShape = RoundedCornerShape(16.dp)
private val SnackShape = RoundedCornerShape(12.dp)

/** Where Add's taps go; the screen wires them to the view model and the shell. */
class GetCallbacks(
    val onText: (String) -> Unit = {},
    val onSearchNow: () -> Unit = {},
    val onIdentify: () -> Unit = {},
    val onGetSong: (SongHit) -> Unit = {},
    val onSongOptions: (SongHit) -> Unit = {},
    val onPlaySong: (Long) -> Unit = {},
    val onGetAlbum: (AlbumHit) -> Unit = {},
    val onAlbumOptions: (AlbumHit) -> Unit = {},
    val onMoreSongs: () -> Unit = {},
    val onMoreAlbums: () -> Unit = {},
    val onYouTubeAudio: (MusicLink.YouTube, SongHit?) -> Unit = { _, _ -> },
    val onFile: (MusicLink.DirectFlac) -> Unit = {},
    val onOpenImport: (String) -> Unit = {},
    val onOpenDownloads: () -> Unit = {},
    val onSpotify: () -> Unit = {},
    val onDiscover: () -> Unit = {},
    val onComputer: () -> Unit = {},
)

/** The quality tag a result carries: what Get will ask for (R4). */
@Composable
internal fun formatTag(format: SpotiFlacOutputFormat): Pair<String, String> = when (format) {
    SpotiFlacOutputFormat.FLAC_HI_RES_96 -> stringResource(R.string.get_tag_hires) to stringResource(R.string.get_tag_hires_spoken)
    SpotiFlacOutputFormat.FLAC_LOSSLESS -> stringResource(R.string.get_tag_cd) to stringResource(R.string.get_tag_cd_spoken)
    SpotiFlacOutputFormat.MP3_320 -> stringResource(R.string.get_tag_mp3) to stringResource(R.string.get_tag_mp3_spoken)
}

/** "Hi-Res", "CD quality", "MP3 320": what a song is being got in. */
@Composable
internal fun qualityName(format: SpotiFlacOutputFormat): String = when (format) {
    SpotiFlacOutputFormat.FLAC_HI_RES_96 -> "Hi-Res"
    SpotiFlacOutputFormat.FLAC_LOSSLESS -> stringResource(R.string.get_q_cd)
    SpotiFlacOutputFormat.MP3_320 -> stringResource(R.string.get_q_mp3)
}

internal fun duration(ms: Long): String? {
    if (ms <= 0) return null
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** Figma SearchField: 56 tall, 14 corners, a 2 dp amber edge while there is text. */
@Composable
internal fun GetSearchField(text: String, callbacks: GetCallbacks, modifier: Modifier = Modifier, link: Boolean = false) {
    val r = Room
    val active = text.isNotEmpty()
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(FieldShape)
            .background(r.surface)
            .border(if (active) 2.dp else 1.dp, if (active) r.amberText else r.line, FieldShape)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (link) Icons.Rounded.Link else Icons.Rounded.Search, null, tint = r.muted, modifier = Modifier.size(24.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text(stringResource(R.string.get_field_placeholder), style = RoomType.body.copy(lineHeightStyle = FigmaLine), color = r.muted, maxLines = 1)
            }
            val label = stringResource(R.string.add_search_label)
            BasicTextField(
                value = text,
                onValueChange = callbacks.onText,
                singleLine = true,
                textStyle = RoomType.body.copy(color = r.ink, lineHeightStyle = FigmaLine),
                cursorBrush = SolidColor(r.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { callbacks.onSearchNow() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
        }
        if (active) {
            IconTarget(Icons.Rounded.Close, stringResource(R.string.add_clear), r.muted) { callbacks.onText("") }
        } else {
            IconTarget(Icons.Rounded.Mic, stringResource(R.string.get_mic), r.ink, callbacks.onIdentify)
        }
    }
}

@Composable
private fun IconTarget(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp)) }
}

/** A section's name, 40 tall as in Figma. */
@Composable
internal fun GetSectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val r = Room
    Row(Modifier.fillMaxWidth().heightIn(min = if (action != null) 48.dp else 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, style = RoomType.nameM.copy(lineHeightStyle = FigmaLine), color = r.ink,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).semantics { heading() },
        )
        if (action != null && onAction != null) {
            Row(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(999.dp)).clickable(role = Role.Button, onClick = onAction)
                    .padding(start = 8.dp, end = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(action, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.amberText)
                Icon(Icons.Rounded.ChevronRight, null, tint = r.amberText, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** "More songs ›": 44 tall, amber text. */
@Composable
internal fun MoreRow(text: String, onClick: () -> Unit) {
    val r = Room
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.amberText)
        Icon(Icons.Rounded.ChevronRight, null, tint = r.amberText, modifier = Modifier.size(20.dp))
    }
}

/** A hairline card on the surface tone, 16 corners. */
@Composable
internal fun GetCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    gap: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        // Figma counts the 1 dp hairline in the layout: content sits 1 dp further in.
        modifier.fillMaxWidth().clip(CardShape).background(Room.surface).border(1.dp, Room.line, CardShape).padding(1.dp).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

@Composable
internal fun Overline(text: String, icon: ImageVector? = null) {
    val r = Room
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon != null) Icon(icon, null, tint = r.muted, modifier = Modifier.size(18.dp))
        Text(text.uppercase(), style = RoomType.micro.copy(lineHeightStyle = FigmaLine), color = r.muted)
    }
}

@Composable
private fun Cover(url: String?, size: Dp) {
    val r = Room
    val fallback: @Composable () -> Unit = {
        Box(Modifier.size(size).background(r.raised), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, null, tint = r.faint, modifier = Modifier.size(24.dp))
        }
    }
    if (url.isNullOrBlank()) Box(Modifier.size(size).clip(RoundedCornerShape(8.dp))) { fallback() }
    else Artwork(url, contentDescription = null, modifier = Modifier.size(size), cornerRadius = 8.dp, fallback = fallback)
}

/** The line under a title that says where a result stands (Figma ReasonLine). */
@Composable
internal fun ReasonLine(text: String, icon: ImageVector, color: Color, maxLines: Int = 2) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(text, style = RoomType.caption.copy(lineHeightStyle = FigmaLine), color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

/** A tag and "Artist · 2:48" (Figma Meta). */
@Composable
private fun Meta(format: SpotiFlacOutputFormat?, text: String) {
    // Figma's tag is 24 tall with its hairline; the shared tag draws 22.
    Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (format != null) {
            val (label, spoken) = formatTag(format)
            FormatTag(label, spoken = spoken)
        }
        Text(text, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = Room.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What the row's button shows (Figma GetButton states). */
internal sealed interface GetButtonState {
    data class Get(val label: String, val options: Boolean) : GetButtonState
    data object Play : GetButtonState
    data object Waiting : GetButtonState
    data class Getting(val fraction: Float?) : GetButtonState
    data object Added : GetButtonState
    data object Retry : GetButtonState
    data object Check : GetButtonState
}

private val PillShape = RoundedCornerShape(999.dp)

/** Figma GetButton: a pill, 10/16/10/12, a 20 dp icon and a 16/20 label. */
@Composable
internal fun GetButton(state: GetButtonState, subject: String, onMain: () -> Unit, onOptions: () -> Unit) {
    val r = Room
    val (fill, edge) = when (state) {
        is GetButtonState.Get -> r.amberSoft to null
        GetButtonState.Play, GetButtonState.Retry -> Color.Transparent to r.line
        GetButtonState.Waiting, is GetButtonState.Getting, GetButtonState.Check -> r.raised to null
        GetButtonState.Added -> Color.Transparent to null
    }
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(PillShape)
            .background(fill)
            .then(if (edge != null) Modifier.border(1.dp, edge, PillShape) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val mainLabel = when (state) {
            is GetButtonState.Get -> stringResource(R.string.get_do_get_song, subject)
            GetButtonState.Play -> stringResource(R.string.get_do_play_song, subject)
            else -> null
        }
        val clickable = state is GetButtonState.Get || state == GetButtonState.Play || state == GetButtonState.Retry || state == GetButtonState.Check
        Row(
            Modifier
                .then(if (clickable) Modifier.clickable(role = Role.Button, onClickLabel = mainLabel, onClick = onMain) else Modifier)
                .padding(start = 12.dp, end = if (state is GetButtonState.Get && state.options) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp)
                .then(if (mainLabel != null) Modifier.semantics { contentDescription = mainLabel } else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (state) {
                is GetButtonState.Get -> ButtonFace(Icons.Rounded.Download, state.label, r.onAmberSoft)
                GetButtonState.Play -> ButtonFace(Icons.Rounded.PlayArrow, stringResource(R.string.get_do_play), r.ink)
                GetButtonState.Waiting -> ButtonFace(Icons.Rounded.Schedule, stringResource(R.string.get_state_waiting), r.muted)
                GetButtonState.Added -> ButtonFace(Icons.Rounded.CheckCircle, stringResource(R.string.get_state_added), r.moss)
                GetButtonState.Retry -> ButtonFace(Icons.Rounded.Refresh, stringResource(R.string.get_state_retry), r.wine)
                GetButtonState.Check -> ButtonFace(Icons.Rounded.VerifiedUser, stringResource(R.string.get_state_check), r.slate)
                is GetButtonState.Getting -> {
                    val f = (state.fraction ?: 0f).coerceIn(0f, 1f)
                    Ring(f)
                    Text(
                        stringResource(R.string.get_state_percent, (f * 100).toInt()),
                        style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.ink,
                    )
                }
            }
        }
        if (state is GetButtonState.Get && state.options) {
            Box(Modifier.width(1.dp).height(20.dp).background(r.onAmberSoft))
            val label = stringResource(R.string.get_do_options, subject)
            Box(
                Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onOptions)
                    .padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
                    .semantics { contentDescription = label },
            ) { Icon(Icons.Rounded.ExpandMore, null, tint = r.onAmberSoft, modifier = Modifier.size(20.dp)) }
        }
    }
}

@Composable
private fun RowScope.ButtonFace(icon: ImageVector, label: String, color: Color) {
    Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
    Text(label, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = color, maxLines = 1)
}

/** The 20 dp progress ring of the Getting button. */
@Composable
internal fun Ring(fraction: Float) {
    val r = Room
    val track = r.line
    val done = r.amber
    Box(
        Modifier.size(20.dp).drawBehind {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            drawArc(done, -90f, 360f * fraction, false, Offset(inset, inset), arc, style = Stroke(stroke))
        },
    )
}

/** Figma SongResultRow: 12 dp above and below, a 48 dp cover, title, meta or reason, the button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongResultRow(
    hit: SongHit,
    row: RowState?,
    ceiling: SpotiFlacOutputFormat,
    callbacks: GetCallbacks,
    options: Boolean = false,
    /** 12 dp above and below; none inside a link card. */
    padded: Boolean = true,
) {
    val r = Room
    val c = hit.candidate
    val owned = hit.owned
    val meta = listOfNotNull(c.artist.takeIf { it.isNotBlank() }, duration(c.durationMs)).joinToString(" · ")
    val (button, reason) = when (row) {
        RowState.Waiting -> GetButtonState.Waiting to Triple(stringResource(R.string.get_waiting_line), Icons.Rounded.Schedule, r.muted)
        is RowState.Getting -> GetButtonState.Getting(row.fraction) to
            Triple(stringResource(R.string.get_getting_line, qualityName(ceiling)), Icons.Rounded.Download, r.amberText)
        RowState.Added -> GetButtonState.Added to null
        RowState.NeedsYou -> GetButtonState.Check to Triple(stringResource(R.string.get_needs_you_line), Icons.Rounded.VerifiedUser, r.slate)
        RowState.Failed -> GetButtonState.Retry to Triple(stringResource(R.string.get_failed_line), Icons.Rounded.ErrorOutline, r.wine)
        is RowState.Queued, null -> if (owned != null) {
            GetButtonState.Play to Triple(stringResource(R.string.get_in_library), Icons.Rounded.CheckCircle, r.moss)
        } else {
            GetButtonState.Get(stringResource(R.string.get_do_get), options) to null
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = { callbacks.onSongOptions(hit) })
            .padding(vertical = if (padded) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(c.thumbnailUrl, 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.title, style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (reason != null) ReasonLine(reason.first, reason.second, reason.third) else Meta(ceiling, meta)
        }
        GetButton(
            button, c.title,
            onMain = {
                when (button) {
                    GetButtonState.Play -> owned?.let { callbacks.onPlaySong(it.id) }
                    GetButtonState.Check -> callbacks.onOpenDownloads()
                    else -> callbacks.onGetSong(hit)
                }
            },
            onOptions = { callbacks.onSongOptions(hit) },
        )
    }
}

/** Figma AlbumResultRow: a 56 dp cover, "Artist · 9 songs", Get or Get 2. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumResultRow(hit: AlbumHit, row: RowState?, ceiling: SpotiFlacOutputFormat, callbacks: GetCallbacks, options: Boolean = false) {
    val r = Room
    val e = hit.edition
    val meta = if (e.trackCount > 0) stringResource(R.string.get_album_meta, e.artist, e.trackCount) else e.artist
    val queued = row as? RowState.Queued
    val (button, reason) = when {
        queued != null -> GetButtonState.Added to
            (if (queued.songs > 0) Triple(stringResource(R.string.get_queued_line, queued.songs), Icons.Rounded.Download, r.amberText) else null)
        hit.complete -> null to Triple(stringResource(R.string.get_in_library), Icons.Rounded.CheckCircle, r.moss)
        hit.owned > 0 -> GetButtonState.Get(stringResource(R.string.get_do_get_n, hit.missing), options) to
            Triple(stringResource(R.string.get_album_owned, hit.owned, hit.total), Icons.Rounded.CheckCircle, r.moss)
        else -> GetButtonState.Get(stringResource(R.string.get_do_get), options) to null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = { callbacks.onAlbumOptions(hit) })
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(e.cover, 56.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.title, style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (reason != null) ReasonLine(reason.first, reason.second, reason.third) else Meta(ceiling, meta)
        }
        if (button != null) GetButton(button, e.title, onMain = { callbacks.onGetAlbum(hit) }, onOptions = { callbacks.onAlbumOptions(hit) })
    }
}

/** The top result in its card (R5). */
@Composable
internal fun TopResultCard(top: TopHit, rows: Map<String, RowState>, ceiling: SpotiFlacOutputFormat, callbacks: GetCallbacks) {
    GetCard(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
        Overline(stringResource(R.string.get_top_result))
        when (top) {
            is TopHit.OfSong -> SongResultRow(top.hit, rows[top.hit.key], ceiling, callbacks, options = true)
            is TopHit.OfAlbum -> AlbumResultRow(top.hit, rows[top.hit.key], ceiling, callbacks, options = true)
        }
    }
}

/** Searching: the line and six skeleton rows (Figma DL · Adaugă · Scrie). */
@Composable
internal fun Searching() {
    val r = Room
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).height(30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Search, null, tint = r.muted, modifier = Modifier.size(16.dp))
        Text(stringResource(R.string.get_searching_all), style = RoomType.caption.copy(lineHeightStyle = FigmaLine), color = r.muted)
    }
    listOf(160, 152, 144, 136, 128, 120).forEach { w ->
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(r.raised))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(w.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(r.raised))
                Box(Modifier.width(110.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(r.raised))
            }
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = Room.muted)
}

/** Under results that hold a song already owned: where "Get it anyway" lives (R6). */
@Composable
internal fun OwnedHint() {
    val r = Room
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(r.raised).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Tune, null, tint = r.muted, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.get_owned_hint), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
    }
}

/** Under a YouTube link's results: why YouTube is only ever asked for (R11). */
@Composable
internal fun YouTubeNote() {
    val r = Room
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.SmartDisplay, null, tint = r.muted, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.get_link_youtube_note), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
    }
}

/** "Nothing found for …" (Figma DL · Adaugă · Nimic). */
@Composable
internal fun NothingFound(query: String) {
    val r = Room
    Spacer(Modifier.height(32.dp))
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(r.raised), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Search, null, tint = r.muted, modifier = Modifier.size(32.dp))
        }
        Text(
            stringResource(R.string.get_nothing_title, query), style = RoomType.nameM.copy(lineHeightStyle = FigmaLine), color = r.ink,
            textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.get_nothing_body), style = RoomType.body.copy(lineHeightStyle = FigmaLine), color = r.muted, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun SearchFailed(onRetry: () -> Unit) {
    NoticeCard(
        Tone.Wine, Icons.Rounded.ErrorOutline,
        title = stringResource(R.string.get_failed_title),
        body = stringResource(R.string.get_failed_body),
        action = stringResource(R.string.get_try_again),
        onAction = onRetry,
    )
}

@Composable
internal fun Offline() {
    NoticeCard(
        Tone.Slate, Icons.Rounded.WifiOff,
        title = stringResource(R.string.get_offline_title),
        body = stringResource(R.string.get_offline_body),
    )
}

/** Figma "Other ways": a card of three 52 dp rows. */
@Composable
internal fun OtherWays(callbacks: GetCallbacks) {
    GetCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        WayRow(Icons.Rounded.PlaylistAdd, stringResource(R.string.get_way_spotify), callbacks.onSpotify)
        WayRow(Icons.Rounded.AutoAwesome, stringResource(R.string.get_way_discover), callbacks.onDiscover)
        WayRow(Icons.Rounded.Computer, stringResource(R.string.get_way_computer), callbacks.onComputer)
    }
}

@Composable
private fun WayRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val r = Room
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = r.ink, modifier = Modifier.size(24.dp))
        Text(label, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.ink, modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, null, tint = r.muted, modifier = Modifier.size(20.dp))
    }
}

/** The card a pasted link shows (R5, Figma LinkCard). */
@Composable
internal fun LinkCardView(card: LinkCard, rows: Map<String, RowState>, ceiling: SpotiFlacOutputFormat, callbacks: GetCallbacks) {
    val r = Room
    GetCard(gap = 10.dp) {
        when (card) {
            is LinkCard.Looking -> {
                Overline(service(card.link), icon(card.link))
                Text(stringResource(R.string.get_link_looking), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
            }
            is LinkCard.Song -> {
                Overline(if (card.youTube) stringResource(R.string.get_link_youtube) else stringResource(R.string.get_link_track, service(card.link)), icon(card.link))
                val hit = card.hit
                Text(
                    stringResource(if (hit != null) R.string.get_link_found else R.string.get_link_not_found),
                    style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted,
                )
                if (hit != null) LinkSongRow(hit, rows[hit.key], ceiling, callbacks)
                val yt = card.link as? MusicLink.YouTube
                if (yt != null) {
                    TextAction(stringResource(if (hit != null) R.string.get_link_youtube_audio else R.string.get_link_youtube_only)) {
                        callbacks.onYouTubeAudio(yt, hit)
                    }
                }
            }
            is LinkCard.Album -> {
                Overline(stringResource(R.string.get_link_album, service(card.link)), Icons.Rounded.Album)
                AlbumResultRow(card.hit, rows[card.hit.key], ceiling, callbacks, options = true)
            }
            is LinkCard.Playlist -> {
                Overline(stringResource(R.string.get_link_playlist, service(card.link)), Icons.Rounded.QueueMusic)
                Text(stringResource(R.string.get_link_playlist_body), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
                com.harmony.core.ui.room.RoomButton(
                    stringResource(R.string.get_link_playlist_open), { callbacks.onOpenImport(card.link.url) },
                    kind = com.harmony.core.ui.room.RoomButtonKind.Filled,
                )
            }
            is LinkCard.FlacFile -> {
                Overline(stringResource(R.string.get_link_file), Icons.Rounded.AudioFile)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(card.link.url.substringAfterLast('/'), style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.get_link_file_body), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
                    }
                    GetButton(GetButtonState.Get(stringResource(R.string.get_do_get), false), card.link.url.substringAfterLast('/'), { callbacks.onFile(card.link) }, {})
                }
            }
            is LinkCard.Unreadable -> {
                val known = card.link !is MusicLink.Other
                Overline(if (known) service(card.link) else stringResource(R.string.get_link_unknown_kind), if (known) icon(card.link) else Icons.Rounded.Link)
                if (known) {
                    Text(stringResource(R.string.get_link_unread, service(card.link)), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
                } else {
                    Text(stringResource(R.string.get_link_unknown), style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink)
                    Text(stringResource(R.string.get_link_unknown_body), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
                }
            }
        }
    }
}

/** The song inside a link card: no row padding, the cover and the split Get. */
@Composable
private fun LinkSongRow(hit: SongHit, row: RowState?, ceiling: SpotiFlacOutputFormat, callbacks: GetCallbacks) {
    SongResultRow(hit, row, ceiling, callbacks, options = true, padded = false)
}

@Composable
private fun TextAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(PillShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = Room.amberText) }
}

private fun service(link: MusicLink): String = when (link) {
    is MusicLink.YouTube -> "YouTube"
    is MusicLink.SpotifyTrack, is MusicLink.SpotifyAlbum, is MusicLink.SpotifyPlaylist -> "Spotify"
    is MusicLink.DeezerTrack, is MusicLink.DeezerAlbum, is MusicLink.DeezerPlaylist -> "Deezer"
    is MusicLink.TidalTrack, is MusicLink.TidalAlbum -> "Tidal"
    is MusicLink.DirectFlac -> "FLAC"
    is MusicLink.Other -> "Link"
}

private fun icon(link: MusicLink): ImageVector = when (link) {
    is MusicLink.YouTube -> Icons.Rounded.SmartDisplay
    is MusicLink.SpotifyAlbum, is MusicLink.DeezerAlbum, is MusicLink.TidalAlbum -> Icons.Rounded.Album
    is MusicLink.SpotifyPlaylist, is MusicLink.DeezerPlaylist -> Icons.Rounded.QueueMusic
    is MusicLink.DirectFlac -> Icons.Rounded.AudioFile
    is MusicLink.Other -> Icons.Rounded.Link
    else -> Icons.Rounded.MusicNote
}

/** The note after a Get (Figma Snackbar): on the record colour, one action. */
@Composable
internal fun AddedSnackbar(note: AddedNote, onAction: () -> Unit, modifier: Modifier = Modifier) {
    val r = Room
    val text = when {
        note.songs > 1 || note.songs == 0 -> if (note.songs > 0) stringResource(R.string.get_added_album, note.songs, note.title)
            else stringResource(R.string.get_added_album_none, note.title)
        note.format != null -> stringResource(R.string.get_added_note, note.title, formatTag(note.format).first)
        else -> stringResource(R.string.get_added_note_plain, note.title)
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(SnackShape).background(r.record)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.CheckCircle, null, tint = r.recordLive, modifier = Modifier.size(20.dp))
        Text(text, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.onRecord, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.heightIn(min = 44.dp).clip(PillShape).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.get_open_downloads), style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.recordLive) }
    }
}
