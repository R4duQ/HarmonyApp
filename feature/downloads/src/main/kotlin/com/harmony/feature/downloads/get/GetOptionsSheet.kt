package com.harmony.feature.downloads.get

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.SpotiFlacOutputFormat

/** What Get options is for: one song or one album. */
sealed interface OptionsFor {
    data class Song(val hit: SongHit) : OptionsFor
    data class Album(val hit: AlbumHit) : OptionsFor
}

/** The quality choices of R7; Atmos only for a song. */
internal enum class QualityChoice { HI_RES, CD, MP3, ATMOS }

/** The rows only an album has: which songs, which edition. Both hand over what the sheet holds so far. */
class AlbumChoices(
    /** Songs a Get would fetch, when some were left out; null: the ones the library lacks. */
    val chosen: Int? = null,
    /** "Original · 9 songs"; null when there is no other edition. */
    val edition: String? = null,
    val onChooseSongs: (GetChoice) -> Unit = {},
    val onEdition: (GetChoice) -> Unit = {},
)

/** Get options as a sheet over Add (R7). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GetOptionsSheet(
    target: OptionsFor,
    ceiling: SpotiFlacOutputFormat,
    onDismiss: () -> Unit,
    wifiDefault: Boolean = false,
    choices: AlbumChoices = AlbumChoices(),
    initial: GetChoice? = null,
    onGet: (GetChoice) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Room.surface,
        dragHandle = null,
    ) {
        GetOptionsContent(target, ceiling, onGet = { onGet(it); onDismiss() }, wifiDefault = wifiDefault, choices = choices, initial = initial)
    }
}

/**
 * The sheet's content (Figma GetOptionsSheet): quality, source, Get it
 * anyway (and for an album, Wi-Fi only), one full-width Get. Only for this
 * download; the defaults stay in Settings › Adding music.
 */
@Composable
fun GetOptionsContent(
    target: OptionsFor,
    ceiling: SpotiFlacOutputFormat,
    onGet: (GetChoice) -> Unit,
    modifier: Modifier = Modifier,
    wifiDefault: Boolean = false,
    choices: AlbumChoices = AlbumChoices(),
    /** What was chosen before (the album page keeps it); null: the defaults. */
    initial: GetChoice? = null,
) {
    val r = Room
    val default = quality(ceiling)
    var quality by remember(target) { mutableStateOf(initial?.format?.let(::quality) ?: default) }
    var source by remember(target) { mutableStateOf(initial?.source ?: GetSource.AUTOMATIC) }
    var anyway by remember(target) { mutableStateOf(initial?.evenIfOwned ?: false) }
    var wifi by remember(target) { mutableStateOf(initial?.wifiOnly ?: wifiDefault) }
    fun choice() = GetChoice(
        format = when (quality) {
            QualityChoice.HI_RES -> SpotiFlacOutputFormat.FLAC_HI_RES_96
            QualityChoice.CD -> SpotiFlacOutputFormat.FLAC_LOSSLESS
            QualityChoice.MP3 -> SpotiFlacOutputFormat.MP3_320
            QualityChoice.ATMOS -> null
        }?.takeIf { it != ceiling },
        atmosOnly = quality == QualityChoice.ATMOS,
        source = source,
        evenIfOwned = anyway,
        wifiOnly = wifi,
    )
    val song = target as? OptionsFor.Song
    val album = target as? OptionsFor.Album
    val title = song?.hit?.candidate?.title ?: album!!.hit.edition.title
    val subtitle = song?.hit?.candidate?.let { listOf(it.artist, it.album).filter(String::isNotBlank).joinToString(" · ") }
        ?: album!!.hit.edition.let { e -> if (e.trackCount > 0) stringResource(R.string.get_album_meta, e.artist, e.trackCount) else e.artist }
    val cover = song?.hit?.candidate?.thumbnailUrl ?: album?.hit?.edition?.cover
    val defaultLabel = stringResource(R.string.get_q_default)

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(r.outline))
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val fallback: @Composable () -> Unit = {
                Box(Modifier.size(56.dp).background(r.raised), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MusicNote, null, tint = r.faint, modifier = Modifier.size(24.dp))
                }
            }
            if (cover.isNullOrBlank()) Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))) { fallback() }
            else Artwork(cover, null, Modifier.size(56.dp), cornerRadius = 8.dp, fallback = fallback)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.get_options_title), style = RoomType.micro.copy(lineHeightStyle = FigmaLine), color = r.muted)
                Text(title, style = RoomType.title.copy(fontSize = 18.sp, lineHeight = 24.sp, lineHeightStyle = FigmaLine), color = r.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        Heading(stringResource(R.string.get_options_quality))
        Radio(stringResource(R.string.get_q_hires), if (default == QualityChoice.HI_RES) defaultLabel else stringResource(R.string.get_q_hires_body), quality == QualityChoice.HI_RES) { quality = QualityChoice.HI_RES }
        Radio(stringResource(R.string.get_q_cd), if (default == QualityChoice.CD) defaultLabel else stringResource(R.string.get_q_cd_body), quality == QualityChoice.CD) { quality = QualityChoice.CD }
        Radio(stringResource(R.string.get_q_mp3), if (default == QualityChoice.MP3) defaultLabel else stringResource(R.string.get_q_mp3_body), quality == QualityChoice.MP3) { quality = QualityChoice.MP3 }
        if (song != null) {
            Radio(stringResource(R.string.get_q_atmos), stringResource(R.string.get_q_atmos_body), quality == QualityChoice.ATMOS) { quality = QualityChoice.ATMOS }
        }

        Heading(stringResource(R.string.get_options_source))
        Radio(stringResource(R.string.get_s_auto), stringResource(if (song != null) R.string.get_s_auto_body else R.string.get_s_auto_album), source == GetSource.AUTOMATIC) { source = GetSource.AUTOMATIC }
        // A song: Harmony searches Soulseek for it by itself. An album goes song by song, so no single search to name.
        Radio(stringResource(R.string.get_s_soulseek), if (song != null) stringResource(R.string.get_s_soulseek_body, title) else null, source == GetSource.SOULSEEK) { source = GetSource.SOULSEEK }
        if (song != null) {
            Radio(stringResource(R.string.get_s_youtube), stringResource(R.string.get_s_youtube_body), source == GetSource.YOUTUBE) { source = GetSource.YOUTUBE }
        }

        Heading(stringResource(R.string.get_options_other))
        if (song != null) {
            Toggle(
                stringResource(R.string.get_o_anyway),
                stringResource(if (song.hit.owned != null) R.string.get_o_anyway_body else R.string.get_o_anyway_body_new),
                anyway,
            ) { anyway = it }
        } else if (album != null) {
            val total = album.hit.total
            val chosen = choices.chosen ?: album.hit.missing
            Chevron(
                stringResource(R.string.get_o_songs),
                when {
                    total == 0 -> null
                    chosen == total -> stringResource(R.string.get_o_songs_all, total)
                    else -> stringResource(R.string.get_o_songs_some, chosen, total)
                },
            ) { choices.onChooseSongs(choice()) }
            choices.edition?.let { Chevron(stringResource(R.string.get_o_edition), it) { choices.onEdition(choice()) } }
            Toggle(stringResource(R.string.get_o_wifi), stringResource(R.string.get_o_wifi_body), wifi) { wifi = it }
        }

        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(1.dp).background(r.line))
        Text(stringResource(R.string.get_options_footer), style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
        val count = album?.let { choices.chosen ?: it.hit.missing } ?: 0
        val label = if (count > 0) pluralStringResource(R.plurals.album_get_songs, count, count) else stringResource(R.string.get_options_do)
        RoomButton(
            label,
            onClick = { onGet(choice()) },
            modifier = Modifier.padding(top = 16.dp),
            kind = RoomButtonKind.Filled,
            prominent = true,
            fillWidth = true,
        )
    }
}

private fun quality(format: SpotiFlacOutputFormat): QualityChoice = when (format) {
    SpotiFlacOutputFormat.FLAC_HI_RES_96 -> QualityChoice.HI_RES
    SpotiFlacOutputFormat.FLAC_LOSSLESS -> QualityChoice.CD
    SpotiFlacOutputFormat.MP3_320 -> QualityChoice.MP3
}

@Composable
private fun Heading(text: String) {
    Text(
        text.uppercase(), style = RoomType.micro.copy(lineHeightStyle = FigmaLine), color = Room.muted,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
    )
}

/** Figma OptionRow, radio: 12 dp above and below, a 20 dp ring, title and line. */
@Composable
internal fun Radio(title: String, body: String?, on: Boolean, onClick: () -> Unit) {
    val r = Room
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(20.dp).border(2.dp, if (on) r.amberText else r.outline, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(r.amberText))
        }
        OptionText(title, body, Modifier.weight(1f))
    }
}

@Composable
private fun OptionText(title: String, body: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = Room.ink)
        if (body != null) Text(body, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = Room.muted)
    }
}

/** Figma OptionRow, chevron: the name, what it is now, and one tap further. */
@Composable
private fun Chevron(title: String, value: String?, onClick: () -> Unit) {
    val r = Room
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.ink, modifier = Modifier.weight(1f))
        Row(Modifier.weight(1.4f, fill = false), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (value != null) {
                Text(value, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted, modifier = Modifier.weight(1f, fill = false))
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = r.muted, modifier = Modifier.size(20.dp))
        }
    }
}

/** Figma OptionRow, toggle: the text, then a 52 × 32 switch. */
@Composable
private fun Toggle(title: String, body: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        OptionText(title, body, Modifier.weight(1f))
        SwitchTrack(on)
    }
}

/** Figma Switch: a 52 × 32 track, drawn only (the row around it toggles). */
@Composable
internal fun SwitchTrack(on: Boolean) {
    val r = Room
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.width(52.dp).height(32.dp).clip(shape).background(if (on) r.amber else r.raised)
            .then(if (on) Modifier else Modifier.border(2.dp, r.outline, shape)),
        contentAlignment = Alignment.CenterStart,
    ) {
        val knob = if (on) 24.dp else 16.dp
        Box(
            Modifier.offset(x = if (on) 24.dp else 8.dp).size(knob).clip(CircleShape)
                .background(if (on) r.onAmber else r.outline),
        )
    }
}
