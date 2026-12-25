package com.harmony.feature.downloads.album

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.ui.room.FormatTag
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomIconButton
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.AlbumArtwork
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatchState
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackPhase
import com.harmony.feature.downloads.AlbumTrackRow
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.activity.Bar
import com.harmony.feature.downloads.activity.NoticeCard
import com.harmony.feature.downloads.activity.Tone
import com.harmony.feature.downloads.activity.reason
import com.harmony.feature.downloads.get.GetButton
import com.harmony.feature.downloads.get.GetButtonState
import com.harmony.feature.downloads.get.GetCard
import com.harmony.feature.downloads.get.Radio
import com.harmony.feature.downloads.get.ReasonLine
import com.harmony.feature.downloads.get.Ring
import com.harmony.feature.downloads.get.duration
import com.harmony.feature.downloads.get.formatTag
import com.harmony.feature.downloads.get.qualityName
import com.harmony.feature.downloads.queue.DownloadReason
import com.harmony.feature.downloads.ui.boxed

/** Where the album page's taps go. */
class AlbumPageActions(
    val onGet: () -> Unit = {},
    val onOptions: () -> Unit = {},
    val onEdition: () -> Unit = {},
    val onChoose: (Boolean) -> Unit = {},
    /** Null: every song that can still be got. */
    val onSelect: (String?, Boolean) -> Unit = { _, _ -> },
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onCheck: () -> Unit = {},
    val onRetry: (String) -> Unit = {},
    val onSkip: (String) -> Unit = {},
    val onPlay: (shuffle: Boolean) -> Unit = {},
    val onFavourite: (String) -> Unit = {},
    val onSearchAgain: () -> Unit = {},
    val onSoulseek: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/** The album page under its top bar (Figma DL · Album): the album, one main action, its songs. */
@Composable
fun AlbumPageContent(
    state: AlbumPageState,
    actions: AlbumPageActions,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val head = state.head
    LazyColumn(
        modifier.fillMaxWidth().background(Room.ground),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding() + 16.dp),
    ) {
        state.message?.let { item("message") { Message(it, actions) } }
        item("head") { Header(state) }
        val album = state.album
        if (album == null) {
            item("finding") { Finding(state, actions) }
            return@LazyColumn
        }
        item("action") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = if (head == AlbumHead.CHOOSING) 4.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (head) {
                    AlbumHead.READY, AlbumHead.CHOOSING, AlbumHead.FINDING -> Get(state, actions)
                    AlbumHead.GETTING, AlbumHead.PAUSED -> Progress(state, album, actions)
                    AlbumHead.NEEDS_CHECK -> NoticeCard(
                        Tone.Slate, Icons.Rounded.VerifiedUser,
                        title = stringResource(R.string.album_check_title),
                        body = stringResource(R.string.album_check_body),
                        action = stringResource(R.string.dl_notice_check_action),
                        onAction = actions.onCheck,
                    )
                    AlbumHead.PARTIAL -> Missing(state, album, actions)
                    AlbumHead.DONE -> Done(state, actions)
                }
            }
        }
        items(album.tracks, key = { it.track.id }) { row ->
            TrackRow(row, state, actions)
        }
    }
}

@Composable
private fun Header(state: AlbumPageState) {
    val r = Room
    val head = state.head
    val large = head == AlbumHead.READY || head == AlbumHead.DONE || head == AlbumHead.FINDING
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AlbumArtwork(state.album?.coverUrl?.ifBlank { null }, if (large) 168.dp else 120.dp, corner = 8.dp)
        Text(
            state.title, style = RoomType.nameXL.boxed(), color = r.ink, textAlign = TextAlign.Center,
            maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
        )
        if (state.artist.isNotBlank()) Text(state.artist, style = RoomType.label.boxed(), color = r.amberText, textAlign = TextAlign.Center)
        val album = state.album ?: return@Column
        val minutes = (state.totalMs / 60_000L).toInt()
        val last = when (head) {
            AlbumHead.READY, AlbumHead.CHOOSING, AlbumHead.DONE -> if (minutes > 0) stringResource(R.string.album_minutes, minutes) else null
            AlbumHead.GETTING, AlbumHead.PAUSED -> qualityName(SpotiFlacOutputFormat.fromName(album.format))
            else -> null
        }
        Text(
            listOfNotNull(album.year.ifBlank { null }, pluralStringResource(R.plurals.album_tracks, state.songs, state.songs), last).joinToString(" · "),
            style = RoomType.bodySmall.boxed(), color = r.muted, textAlign = TextAlign.Center,
        )
        if (head == AlbumHead.READY || head == AlbumHead.CHOOSING) {
            val (label, spoken) = formatTag(state.format)
            // Figma's tag is 24 tall with its hairline; the shared tag draws 22.
            Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.Center) { FormatTag(label, spoken = spoken) }
        }
    }
}

/** The album's songs aren't known yet: looking, offline, or not there. */
@Composable
private fun Finding(state: AlbumPageState, actions: AlbumPageActions) {
    val r = Room
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            !state.online -> NoticeCard(
                Tone.Slate, Icons.Rounded.CloudOff,
                title = stringResource(R.string.get_offline_title), body = stringResource(R.string.album_offline_body),
            )
            state.notFound -> NoticeCard(
                Tone.Slate, Icons.Rounded.SearchOff,
                title = stringResource(R.string.album_not_found_title),
                body = stringResource(R.string.album_not_found_body, state.title, state.artist),
                action = stringResource(R.string.album_search_again), onAction = actions.onSearchAgain,
            )
            state.message != null && !state.busy -> RoomButton(stringResource(R.string.album_search_again), actions.onSearchAgain, kind = RoomButtonKind.Tonal)
            else -> {
                CircularProgressIndicator(Modifier.size(24.dp), color = r.amberText, strokeWidth = 2.dp)
                Text(stringResource(R.string.album_finding), style = RoomType.bodySmall.boxed(), color = r.muted)
            }
        }
    }
}

/** Get, its options, and what will happen; with checkboxes, the count and Choose all. */
@Composable
private fun Get(state: AlbumPageState, actions: AlbumPageActions) {
    val r = Room
    val choosing = state.head == AlbumHead.CHOOSING
    if (!choosing && state.canPickEdition) EditionChip(state, actions.onEdition)
    if (!choosing && state.owned > 0) {
        Box(Modifier.padding(bottom = 4.dp)) {
            ReasonLine(stringResource(R.string.get_album_owned, state.owned, state.songs), Icons.Rounded.CheckCircle, r.moss)
        }
    }
    if (state.soulseekBlocked) {
        NoticeCard(
            Tone.Slate, Icons.Rounded.ErrorOutline,
            title = stringResource(R.string.album_soulseek_title), body = stringResource(R.string.album_soulseek_body),
            action = stringResource(R.string.album_soulseek_action), onAction = actions.onSoulseek,
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoomButton(
            if (state.chosen > 0) pluralStringResource(R.plurals.album_get_songs, state.chosen, state.chosen) else stringResource(R.string.get_options_do),
            actions.onGet,
            modifier = Modifier.weight(1f),
            enabled = state.chosen > 0 && !state.soulseekBlocked,
            loading = state.busy,
        )
        val label = stringResource(R.string.album_more_options, state.title)
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(r.raised)
                .clickable(role = Role.Button, onClick = actions.onOptions).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Tune, null, tint = r.ink, modifier = Modifier.size(22.dp)) }
    }
    if (choosing) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.album_chosen, state.chosen, state.missing + state.owned), style = RoomType.label.boxed(), color = r.ink, modifier = Modifier.weight(1f))
            val all = state.chosen == state.missing
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { actions.onSelect(null, !all) }.padding(vertical = 4.dp),
            ) {
                Text(stringResource(if (all) R.string.album_choose_none else R.string.album_choose_all), style = RoomType.label.boxed(), color = r.amberText)
            }
        }
    } else {
        Text(
            listOfNotNull(
                qualityName(state.format),
                stringResource(if (state.source == DownloadSource.SOULSEEK) R.string.get_s_soulseek else R.string.album_automatic),
                if (state.wifiOnly) stringResource(R.string.album_on_wifi) else null,
            ).joinToString(" · "),
            style = RoomType.caption.boxed(), color = r.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** "Original · 9 songs ⌄": another edition is one tap away (R7). */
@Composable
private fun EditionChip(state: AlbumPageState, onClick: () -> Unit) {
    val r = Room
    val edition = state.editions.firstOrNull { it.id == state.editionId } ?: state.shownEdition
    val line = editionLine(edition)
    val spoken = stringResource(R.string.album_edition_change, line)
    Row(
        Modifier.padding(bottom = 4.dp).heightIn(min = 36.dp).clip(CircleShape).border(1.dp, r.line, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(start = 15.dp, end = 11.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(line, style = RoomType.labelSmall.boxed(), color = r.ink, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.Rounded.ExpandMore, null, tint = r.muted, modifier = Modifier.size(18.dp))
    }
}

/** The card while it downloads, waits its turn or is paused. */
@Composable
private fun Progress(state: AlbumPageState, album: AlbumBatch, actions: AlbumPageActions) {
    val r = Room
    val paused = state.head == AlbumHead.PAUSED
    GetCard(padding = PaddingValues(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.album_getting), style = RoomType.title.boxed(), color = r.ink)
                when {
                    paused -> ReasonLine(stringResource(R.string.dl_state_paused), Icons.Rounded.Pause, r.muted)
                    !state.online -> ReasonLine(stringResource(R.string.dl_state_offline), Icons.Rounded.CloudOff, r.muted)
                    album.state == AlbumBatchState.QUEUED -> ReasonLine(
                        stringResource(if (state.behindAnother) R.string.album_behind else R.string.dl_state_waiting), Icons.Rounded.Schedule, r.muted,
                    )
                    album.state == AlbumBatchState.INDEXING -> ReasonLine(stringResource(R.string.album_phase_analysing), Icons.Rounded.CheckCircle, r.moss)
                    else -> ReasonLine(
                        stringResource(R.string.dl_state_group, (album.completed + 1).coerceAtMost(album.total), album.total), Icons.Rounded.Download, r.amberText,
                    )
                }
                Bar(album.fraction)
            }
            if (paused) RoomIconButton(Icons.Rounded.PlayArrow, stringResource(R.string.dl_do_resume, state.title), actions.onResume)
            else RoomIconButton(Icons.Rounded.Pause, stringResource(R.string.dl_do_pause, state.title), actions.onPause, tint = r.muted)
        }
    }
}

/** Some songs didn't come: how many are here, which are not, one Retry (R11). */
@Composable
private fun Missing(state: AlbumPageState, album: AlbumBatch, actions: AlbumPageActions) {
    val failed = album.tracks.filter { it.phase == AlbumTrackPhase.FAILED }
    val none = state.owned == 0
    NoticeCard(
        Tone.Wine, Icons.Rounded.ErrorOutline,
        title = if (none) stringResource(R.string.album_failed_title) else stringResource(R.string.album_partial_title, state.owned, state.songs),
        body = when {
            none -> stringResource(R.string.album_failed_body)
            failed.size == 1 -> stringResource(R.string.album_partial_one, failed.single().track.title, state.owned)
            else -> stringResource(R.string.album_partial_many, failed.size, state.owned)
        },
        action = pluralStringResource(R.plurals.album_retry_missing, failed.size, failed.size),
        onAction = actions.onResume,
    )
}

@Composable
private fun Done(state: AlbumPageState, actions: AlbumPageActions) {
    val line = when {
        state.missing > 0 -> stringResource(R.string.get_album_owned, state.owned, state.songs)
        state.songs == 1 -> stringResource(R.string.album_all_here_one)
        else -> stringResource(R.string.album_all_here, state.songs)
    }
    ReasonLine(line, Icons.Rounded.CheckCircle, Room.moss)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoomButton(stringResource(R.string.album_play), { actions.onPlay(false) }, Modifier.weight(1f), loading = state.busy)
        RoomButton(stringResource(R.string.album_shuffle), { actions.onPlay(true) }, Modifier.weight(1f), kind = RoomButtonKind.Tonal, enabled = !state.busy)
    }
    if (state.missing > 0) {
        RoomButton(stringResource(R.string.album_choose_rest, state.missing), { actions.onChoose(true) }, Modifier.padding(top = 4.dp), kind = RoomButtonKind.Text)
    }
}

/** What a song's row says under its title: words, icon and tone, never colour alone (R10). */
private data class RowLine(val text: String, val icon: ImageVector, val color: Color)

@Composable
private fun line(row: AlbumTrackRow, head: AlbumHead): RowLine? {
    val r = Room
    val note = AlbumTrackNote.of(row.track.error)
    if (row.phase.done) {
        val noted = when (note) {
            AlbumTrackNote.AddedInCd -> stringResource(R.string.album_added_cd)
            is AlbumTrackNote.DolbyKept -> stringResource(R.string.album_dolby_kept, note.from)
            is AlbumTrackNote.NoDolby -> stringResource(
                when (note.why) {
                    AlbumTrackNote.Why.NO_VERSION -> R.string.album_no_dolby_version
                    AlbumTrackNote.Why.NO_DECODER -> R.string.album_no_dolby_decoder
                    AlbumTrackNote.Why.NEEDS_CHECK -> R.string.album_no_dolby_check
                    AlbumTrackNote.Why.OTHER -> R.string.album_no_dolby
                },
            )
            else -> null
        }
        val plain = when (head) {
            // The check beside the heart already says it is here.
            AlbumHead.DONE, AlbumHead.PARTIAL, AlbumHead.NEEDS_CHECK -> null
            AlbumHead.READY, AlbumHead.CHOOSING -> stringResource(R.string.dl_state_owned)
            else -> when (row.phase) {
                AlbumTrackPhase.INDEXING -> stringResource(R.string.album_phase_analysing)
                AlbumTrackPhase.IN_LIBRARY -> stringResource(R.string.dl_state_owned)
                else -> stringResource(R.string.dl_state_added)
            }
        }
        return (noted ?: plain)?.let { RowLine(it, Icons.Rounded.CheckCircle, r.moss) }
    }
    return when (row.phase) {
        AlbumTrackPhase.DOWNLOADING -> RowLine(
            row.fraction?.let { stringResource(R.string.dl_state_getting_percent, (it * 100).toInt()) } ?: stringResource(R.string.dl_state_getting),
            Icons.Rounded.Download, r.amberText,
        )
        AlbumTrackPhase.WAITING -> if (head == AlbumHead.READY || head == AlbumHead.CHOOSING) null
            else RowLine(stringResource(R.string.dl_state_waiting), Icons.Rounded.Schedule, r.muted)
        AlbumTrackPhase.VERIFY -> RowLine(stringResource(R.string.dl_state_check_short), Icons.Rounded.VerifiedUser, r.slate)
        AlbumTrackPhase.FAILED -> {
            val why = when (note) {
                is AlbumTrackNote.Failed -> reason(note.problem)
                AlbumTrackNote.Offline -> stringResource(R.string.album_why_offline)
                AlbumTrackNote.Slowed -> stringResource(R.string.album_why_slowed)
                else -> reason(DownloadReason.Problem.OTHER)
            }
            RowLine(
                why?.let { stringResource(R.string.dl_state_failed_because, it) } ?: stringResource(R.string.dl_state_failed),
                Icons.Rounded.ErrorOutline, r.wine,
            )
        }
        AlbumTrackPhase.SKIPPED -> if (head == AlbumHead.CHOOSING) null else RowLine(stringResource(R.string.album_phase_skipped), Icons.Rounded.RemoveCircleOutline, r.muted)
        AlbumTrackPhase.NOT_SELECTED -> if (head == AlbumHead.CHOOSING) null else RowLine(stringResource(R.string.album_phase_not_selected), Icons.Rounded.RemoveCircleOutline, r.muted)
        else -> null
    }
}

/** Figma TrackRow: number, title and its state, then what can be done about it. */
@Composable
private fun TrackRow(row: AlbumTrackRow, state: AlbumPageState, actions: AlbumPageActions) {
    val r = Room
    val head = state.head
    val track = row.track
    val choosing = head == AlbumHead.CHOOSING
    val looking = choosing || head == AlbumHead.READY
    val selectable = choosing && track.uri == null
    val dim = looking && (track.uri != null || (!choosing && !track.selectedForDownload))
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (selectable) Modifier.toggleable(track.selectedForDownload, role = Role.Checkbox) { actions.onSelect(track.id, it) }
                else Modifier,
            )
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (choosing) {
            // An owned song keeps the place of its box, so the numbers stay in line.
            if (selectable) CheckBox(track.selectedForDownload) else Box(Modifier.size(20.dp))
        }
        Text(
            // "2.03" on a second disc; "3" otherwise.
            if ('.' in row.number) row.number else track.number.toString(),
            style = RoomType.caption.boxed(), color = r.muted,
            modifier = Modifier.widthIn(min = with(LocalDensity.current) { 18.sp.toDp() }),
        )
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(track.title, style = RoomType.label.boxed(), color = if (dim) r.muted else r.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            line(row, head)?.let { ReasonLine(it.text, it.icon, it.color, maxLines = 5) }
        }
        if (looking) {
            duration(track.durationMs)?.let { Text(it, style = RoomType.caption.boxed(), color = r.muted) }
        } else {
            Trailing(row, state, actions)
        }
    }
}

@Composable
private fun Trailing(row: AlbumTrackRow, state: AlbumPageState, actions: AlbumPageActions) {
    val r = Room
    val track = row.track
    val uri = track.uri
    val active = state.head == AlbumHead.GETTING
    when {
        uri != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.head != AlbumHead.GETTING && state.head != AlbumHead.PAUSED) {
                Icon(Icons.Rounded.CheckCircle, stringResource(R.string.dl_state_owned), tint = r.moss, modifier = Modifier.size(20.dp))
            }
            val loved = uri in state.favourites
            RoomIconButton(
                if (loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                stringResource(if (loved) R.string.album_unfavourite else R.string.album_favourite, track.title),
                { actions.onFavourite(uri) }, tint = if (loved) r.amberText else r.muted, size = 22.dp,
            )
        }
        row.phase == AlbumTrackPhase.DOWNLOADING -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Ring(row.fraction ?: 0f) }
        active && row.canSkip -> RoomIconButton(Icons.Rounded.Close, stringResource(R.string.album_skip_song, track.title), { actions.onSkip(track.id) }, tint = r.muted, size = 20.dp)
        !active && row.phase == AlbumTrackPhase.FAILED -> GetButton(GetButtonState.Retry, track.title, { actions.onRetry(track.id) }) {}
    }
}

/** Figma Checkbox: 20 dp, drawn only (the row around it toggles). */
@Composable
private fun CheckBox(on: Boolean) {
    val r = Room
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier.size(20.dp).clip(shape).then(if (on) Modifier.background(r.amber) else Modifier.border(2.dp, r.outline, shape)),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Rounded.Check, null, tint = r.onAmber, modifier = Modifier.size(16.dp)) }
}

@Composable
private fun Message(message: AlbumMessage, actions: AlbumPageActions) {
    val (title, body) = when (message) {
        AlbumMessage.FAILED -> R.string.album_msg_failed to R.string.album_msg_failed_body
        AlbumMessage.SOULSEEK_OFF -> R.string.album_soulseek_title to R.string.album_soulseek_body
        AlbumMessage.NOT_INDEXED -> R.string.album_msg_not_indexed to R.string.album_msg_not_indexed_body
        AlbumMessage.STOPPED -> R.string.album_msg_stopped to R.string.album_msg_stopped_body
        AlbumMessage.NO_BROWSER -> R.string.album_msg_failed to R.string.album_no_browser
        AlbumMessage.BAD_LINK -> R.string.album_msg_failed to R.string.album_bad_link
    }
    val calm = message == AlbumMessage.STOPPED || message == AlbumMessage.NOT_INDEXED
    NoticeCard(
        if (calm) Tone.Slate else Tone.Wine, if (calm) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
        title = stringResource(title), body = stringResource(body),
        action = stringResource(R.string.activity_dismiss), onAction = actions.onDismiss,
        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
    )
}

/** The edition on the page, also when the search no longer lists it. */
internal val AlbumPageState.shownEdition: AlbumEdition
    get() = editions.firstOrNull { it.id == editionId }
        ?: AlbumEdition(id = editionId.orEmpty(), title = title, artist = artist, cover = album?.coverUrl.orEmpty(), trackCount = songs)

/** "Original", "Deluxe Edition", "Single". */
@Composable
internal fun editionName(edition: AlbumEdition): String = AlbumEditions.label(edition.title)
    ?: stringResource(if (edition.recordType == "single") R.string.album_edition_single else R.string.album_edition_original)

/** "Original · 9 songs". */
@Composable
internal fun editionLine(edition: AlbumEdition): String = listOfNotNull(
    editionName(edition),
    if (edition.trackCount > 0) pluralStringResource(R.plurals.album_tracks, edition.trackCount, edition.trackCount) else null,
).joinToString(" · ")

/** "Which edition?" over the album page or Add (R7). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditionSheet(editions: List<AlbumEdition>, selectedId: String?, onDismiss: () -> Unit, onPick: (AlbumEdition) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Room.surface,
        dragHandle = null,
    ) { EditionSheetContent(editions, selectedId, onPick) }
}

@Composable
fun EditionSheetContent(editions: List<AlbumEdition>, selectedId: String?, onPick: (AlbumEdition) -> Unit, modifier: Modifier = Modifier) {
    val r = Room
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp)) {
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(r.outline))
        }
        Text(stringResource(R.string.album_edition_title), style = RoomType.nameL.boxed(), color = r.ink, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.album_edition_body), style = RoomType.bodySmall.boxed(), color = r.muted, modifier = Modifier.padding(bottom = 8.dp))
        val now = editions.firstOrNull { it.id == selectedId }?.trackCount ?: 0
        Column(Modifier.selectableGroup()) {
            editions.forEach { e ->
                val more = if (now > 0) e.trackCount - now else 0
                Radio(
                    editionName(e),
                    listOfNotNull(
                        if (e.trackCount > 0) pluralStringResource(R.plurals.album_tracks, e.trackCount, e.trackCount) else null,
                        if (more > 0) stringResource(R.string.album_edition_more, more) else null,
                        if (e.explicit) stringResource(R.string.album_edition_explicit) else null,
                    ).joinToString(" · ").ifEmpty { null },
                    e.id == selectedId,
                ) { onPick(e) }
            }
        }
    }
}
