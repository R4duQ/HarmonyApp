package com.harmony.feature.downloads.activity

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomIconButton
import com.harmony.core.ui.room.RoomSectionTitle
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.queue.DownloadReason

/** Figma's text box: the full line height, the glyphs centred in it (Compose trims single lines by default). */
private val FigmaLine = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** What the rows hand back to the screen that shows them. */
data class ActivityCallbacks(
    /** Pause, Resume, Remove, Retry: the queues do these ([DownloadActivitySource.act]). */
    val onAct: (ActivityItem) -> Unit = {},
    /** A source wants its check in the browser; [page] when known. */
    val onCheck: (page: String?) -> Unit = {},
    val onConnectSoulseek: () -> Unit = {},
    val onPlay: (songId: Long) -> Unit = {},
    val onOpenPlaylist: (playlistId: Long) -> Unit = {},
    val onOpenAlbum: (albumId: String) -> Unit = {},
    val onOpenDiscover: () -> Unit = {},
    val onChooseFolder: () -> Unit = {},
    /** "Skip" on a song that came only as a lossy copy (R12). */
    val onSkip: (ActivityItem) -> Unit = {},
    /** "Search again" for a song nowhere in lossless: Add, with its name. */
    val onSearchAgain: (query: String) -> Unit = {},
)

internal enum class Tone { Amber, Muted, Slate, Moss, Wine }

@Composable
internal fun Tone.color(): Color = when (this) {
    Tone.Amber -> Room.amberText
    Tone.Muted -> Room.muted
    Tone.Slate -> Room.slate
    Tone.Moss -> Room.moss
    Tone.Wine -> Room.wine
}

private data class Line(val text: String, val tone: Tone, val icon: ImageVector)

/** "14:32", in the phone's own 12 or 24 hour format. */
@Composable
internal fun clock(ms: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(ms))

@Composable
internal fun reason(problem: DownloadReason.Problem): String? = when (problem) {
    DownloadReason.Problem.NOT_FOUND -> stringResource(R.string.dl_why_not_found)
    DownloadReason.Problem.NOTHING_ANYWHERE -> stringResource(R.string.dl_why_nothing_anywhere)
    DownloadReason.Problem.TIMEOUT -> stringResource(R.string.dl_why_timeout)
    DownloadReason.Problem.INTEGRITY -> stringResource(R.string.dl_why_integrity)
    DownloadReason.Problem.DISK_FULL -> stringResource(R.string.dl_why_disk_full)
    DownloadReason.Problem.FOLDER_LOST -> stringResource(R.string.dl_why_folder_lost)
    DownloadReason.Problem.CONVERSION -> stringResource(R.string.dl_why_conversion)
    DownloadReason.Problem.SOULSEEK_NOT_CONNECTED -> stringResource(R.string.dl_why_soulseek_not_connected)
    DownloadReason.Problem.SOULSEEK_NO_RESULTS -> stringResource(R.string.dl_why_soulseek_no_results)
    DownloadReason.Problem.SOULSEEK_UNREACHABLE -> stringResource(R.string.dl_why_soulseek_unreachable)
    DownloadReason.Problem.YOUTUBE -> stringResource(R.string.dl_why_youtube)
    DownloadReason.Problem.ANDROID_STOPPED -> stringResource(R.string.dl_why_android_stopped)
    DownloadReason.Problem.OTHER -> null
}

/** A row's state line, in the words, tone and icon of R10. [compact] is the Activity sheet's shorter wording. */
@Composable
private fun line(item: ActivityItem, compact: Boolean): Line = when (val s = item.state) {
    ActivityState.Waiting -> Line(
        item.songs?.takeIf { it > 1 && item.kind != ActivityKind.SONG }
            ?.let { pluralStringResource(R.plurals.dl_state_waiting_songs, it, it) }
            ?: stringResource(R.string.dl_state_waiting),
        Tone.Muted, Icons.Rounded.Schedule,
    )
    ActivityState.Finding -> Line(stringResource(R.string.dl_state_finding), Tone.Amber, Icons.Rounded.Download)
    is ActivityState.Getting -> Line(
        when {
            s.source != null && s.percent != null -> stringResource(R.string.dl_state_getting_from_percent, s.source, s.percent)
            s.source != null -> stringResource(R.string.dl_state_getting_from, s.source)
            s.percent != null -> stringResource(R.string.dl_state_getting_percent, s.percent)
            else -> stringResource(R.string.dl_state_getting)
        },
        Tone.Amber, Icons.Rounded.Download,
    )
    is ActivityState.GroupGetting -> Line(stringResource(R.string.dl_state_group, s.current, s.total), Tone.Amber, Icons.Rounded.Download)
    is ActivityState.Slowed -> Line(
        if (s.provider != null) stringResource(R.string.dl_state_slowed, s.provider, clock(s.untilMs))
        else stringResource(R.string.dl_state_slowed_short, clock(s.untilMs)),
        Tone.Slate, Icons.Rounded.HourglassEmpty,
    )
    ActivityState.Offline -> Line(stringResource(R.string.dl_state_offline), Tone.Slate, Icons.Rounded.CloudOff)
    is ActivityState.NeedsCheck -> {
        val base = if (compact || s.provider == null) stringResource(R.string.dl_state_check_short)
        else stringResource(R.string.dl_state_check, s.provider)
        Line(base, Tone.Slate, Icons.Rounded.VerifiedUser)
    }
    ActivityState.SoulseekOffline -> Line(stringResource(R.string.dl_state_soulseek), Tone.Slate, Icons.Rounded.CloudOff)
    is ActivityState.OnlyLossy -> Line(
        s.bitrateKbps?.let { stringResource(R.string.dl_state_lossy, it) } ?: stringResource(R.string.dl_state_lossy_short),
        Tone.Slate, Icons.Rounded.ErrorOutline,
    )
    ActivityState.Paused -> Line(stringResource(R.string.dl_state_paused), Tone.Muted, Icons.Rounded.Pause)
    is ActivityState.Added -> Line(
        if (s.lower != null) stringResource(R.string.dl_state_added_lower, s.lower) else stringResource(R.string.dl_state_added),
        Tone.Moss, Icons.Rounded.CheckCircle,
    )
    ActivityState.Owned -> Line(stringResource(R.string.dl_state_owned), Tone.Moss, Icons.Rounded.CheckCircle)
    is ActivityState.Partial -> Line(stringResource(R.string.dl_state_partial, s.done, s.total), Tone.Wine, Icons.Rounded.ErrorOutline)
    is ActivityState.Failed -> Line(
        reason(s.problem)?.let { stringResource(R.string.dl_state_failed_because, it) } ?: stringResource(R.string.dl_state_failed),
        Tone.Wine, Icons.Rounded.ErrorOutline,
    )
}

@Composable
private fun shownTitle(item: ActivityItem): String {
    val after = when (item.kind) {
        ActivityKind.PLAYLIST -> stringResource(R.string.dl_from_spotify)
        ActivityKind.DISCOVER -> stringResource(R.string.dl_from_discover)
        ActivityKind.ALBUM -> item.subtitle
        ActivityKind.SONG -> null
    }
    return if (after.isNullOrBlank()) item.title else "${item.title} · $after"
}

/**
 * One download: its cover, its name, its state in words with an icon, a bar
 * while it moves, and its one action (R11). 48 dp targets; read as one line
 * ("Getting So What, 34 percent") by TalkBack (R16).
 */
@Composable
fun ActivityRow(
    item: ActivityItem,
    callbacks: ActivityCallbacks,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val r = Room
    val title = shownTitle(item)
    val line = line(item, compact)
    val percent = (item.state as? ActivityState.Getting)?.percent
    val spoken = if (percent != null) stringResource(R.string.dl_spoken_getting, title, percent)
    else stringResource(R.string.dl_spoken_row, title, line.text)
    val open: (() -> Unit)? = when {
        item.kind == ActivityKind.ALBUM && item.target.albumId != null -> ({ callbacks.onOpenAlbum(item.target.albumId) })
        item.kind == ActivityKind.DISCOVER -> callbacks.onOpenDiscover
        else -> null
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Leading(item)
        Column(
            Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {
                    contentDescription = spoken
                    item.fraction?.let { progressBarRangeInfo = ProgressBarRangeInfo(it.coerceIn(0f, 1f), 0f..1f) }
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(line.icon, null, tint = line.tone.color(), modifier = Modifier.padding(top = 1.dp).size(16.dp))
                Text(line.text, style = RoomType.caption.copy(lineHeightStyle = FigmaLine), color = line.tone.color(), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            item.fraction?.let { Bar(it) }
        }
        Trailing(item, title, callbacks, fallbackOpen = open)
    }
}

@Composable
private fun Leading(item: ActivityItem) {
    val r = Room
    val tileIcon = when (item.kind) {
        ActivityKind.PLAYLIST -> Icons.Rounded.QueueMusic
        ActivityKind.DISCOVER -> Icons.Rounded.AutoAwesome
        else -> null
    }
    val tile: @Composable () -> Unit = {
        Box(Modifier.size(48.dp).background(r.raised), contentAlignment = Alignment.Center) {
            Icon(tileIcon ?: Icons.Rounded.MusicNote, null, tint = if (tileIcon != null) r.ink else r.faint, modifier = Modifier.size(24.dp))
        }
    }
    if (tileIcon != null || item.artworkUrl.isNullOrBlank()) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) { tile() }
    } else {
        Artwork(item.artworkUrl, contentDescription = null, modifier = Modifier.size(48.dp), cornerRadius = 8.dp, fallback = tile)
    }
}

/** 3 dp, rounded, on the hairline colour, as in the Figma row. */
@Composable
internal fun Bar(fraction: Float) {
    val r = Room
    val shape = RoundedCornerShape(2.dp)
    Box(Modifier.fillMaxWidth().height(3.dp).clip(shape).background(r.line)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).clip(shape).background(r.amber))
    }
}

@Composable
private fun Trailing(item: ActivityItem, title: String, callbacks: ActivityCallbacks, fallbackOpen: (() -> Unit)?) {
    val r = Room
    val t = item.target
    when (item.action) {
        ActivityAction.CHECK -> RoomButton(stringResource(R.string.dl_action_check), {
            callbacks.onCheck((item.state as? ActivityState.NeedsCheck)?.page)
        }, kind = RoomButtonKind.Text)
        ActivityAction.CONNECT_SOULSEEK -> RoomButton(stringResource(R.string.dl_action_connect), callbacks.onConnectSoulseek, kind = RoomButtonKind.Text)
        ActivityAction.TRY_YOUTUBE -> RoomButton(stringResource(R.string.dl_try_youtube_short), { callbacks.onAct(item) }, kind = RoomButtonKind.Text)
        ActivityAction.GET_ANYWAY -> RoomButton(stringResource(R.string.dl_lossy_keep), { callbacks.onAct(item) }, kind = RoomButtonKind.Text)
        ActivityAction.PAUSE -> RoomIconButton(Icons.Rounded.Pause, stringResource(R.string.dl_do_pause, title), { callbacks.onAct(item) })
        ActivityAction.RESUME -> RoomIconButton(Icons.Rounded.PlayArrow, stringResource(R.string.dl_do_resume, title), { callbacks.onAct(item) })
        ActivityAction.CANCEL -> RoomIconButton(Icons.Rounded.Close, stringResource(R.string.dl_do_cancel, title), { callbacks.onAct(item) }, tint = r.muted)
        ActivityAction.RETRY -> RoomIconButton(Icons.Rounded.Refresh, stringResource(R.string.dl_do_retry, title), { callbacks.onAct(item) }, tint = r.wine)
        ActivityAction.PLAY -> t.songId?.let { id ->
            RoomIconButton(Icons.Rounded.PlayArrow, stringResource(R.string.dl_do_play, title), { callbacks.onPlay(id) })
        }
        ActivityAction.OPEN -> t.playlistId?.let { id ->
            RoomIconButton(Icons.Rounded.ChevronRight, stringResource(R.string.dl_do_open, title), { callbacks.onOpenPlaylist(id) }, tint = r.muted)
        }
        ActivityAction.NONE -> if (fallbackOpen != null) {
            RoomIconButton(Icons.Rounded.ChevronRight, stringResource(R.string.dl_do_open, title), fallbackOpen, tint = r.muted)
        }
    }
}

/**
 * A banner over a group (R11): what happened, what Harmony does about it,
 * and one action when there is one. The Figma StatusCard: a hairline card,
 * a 3 dp tone rule, 12 dp inside, the action a 48 dp target (R16).
 */
@Composable
fun ActivityNoticeCard(notice: ActivityNotice, callbacks: ActivityCallbacks, modifier: Modifier = Modifier) {
    when (notice) {
        is ActivityNotice.Check -> {
            val who = notice.provider ?: "Tidal"
            NoticeCard(
                Tone.Slate, Icons.Rounded.VerifiedUser,
                title = stringResource(R.string.dl_notice_check_title, who),
                body = stringResource(R.string.dl_notice_check_body, who),
                action = stringResource(R.string.dl_notice_check_action),
                onAction = { callbacks.onCheck(notice.page) },
                modifier = modifier,
            )
        }
        is ActivityNotice.Slowed -> NoticeCard(
            Tone.Slate, Icons.Rounded.HourglassEmpty,
            title = stringResource(R.string.dl_notice_slowed_title, notice.provider ?: "Tidal"),
            body = stringResource(R.string.dl_notice_slowed_body, clock(notice.untilMs)),
            modifier = modifier,
        )
        ActivityNotice.FolderLost -> NoticeCard(
            Tone.Wine, Icons.Rounded.FolderOff,
            title = stringResource(R.string.dl_notice_folder_title),
            body = stringResource(R.string.dl_notice_folder_body),
            action = stringResource(R.string.dl_notice_folder_action),
            onAction = callbacks.onChooseFolder,
            modifier = modifier,
        )
    }
}

private val NoticeShape = RoundedCornerShape(12.dp)

@Composable
internal fun NoticeCard(
    tone: Tone,
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    secondAction: String? = null,
    onSecondAction: (() -> Unit)? = null,
) {
    val r = Room
    val color = tone.color()
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(NoticeShape)
            .background(r.surface)
            .border(1.dp, r.line, NoticeShape)
            .padding(1.dp)
            .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(color))
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = RoomType.title.copy(lineHeightStyle = FigmaLine), color = r.ink)
                Text(body, style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted)
                if (action != null && onAction != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        NoticeAction(action, onAction)
                        if (secondAction != null && onSecondAction != null) NoticeAction(secondAction, onSecondAction)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeAction(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = Room.amberText)
    }
}

/**
 * A song that waits on the listener in more words than a row holds (R11,
 * R12): nowhere in lossless, with [Try YouTube (lossy)] · [Search again],
 * or only lossy, with [Get it anyway] · [Skip]. The page shows these as
 * cards; the sheet keeps them as rows.
 */
@Composable
fun ActivityItemCard(item: ActivityItem, callbacks: ActivityCallbacks, modifier: Modifier = Modifier) {
    when (val s = item.state) {
        is ActivityState.OnlyLossy -> NoticeCard(
            Tone.Slate, Icons.Rounded.ErrorOutline,
            title = s.bitrateKbps?.let { stringResource(R.string.dl_lossy_title, item.title, it) }
                ?: stringResource(R.string.dl_lossy_title_short, item.title),
            body = stringResource(R.string.dl_looked_everywhere),
            action = stringResource(R.string.dl_lossy_keep),
            onAction = { callbacks.onAct(item) },
            secondAction = stringResource(R.string.dl_lossy_skip),
            onSecondAction = { callbacks.onSkip(item) },
            modifier = modifier,
        )
        is ActivityState.Failed -> NoticeCard(
            Tone.Wine, Icons.Rounded.ErrorOutline,
            title = stringResource(R.string.dl_not_found_title, item.title),
            body = stringResource(
                if (s.problem == DownloadReason.Problem.NOTHING_ANYWHERE) R.string.dl_looked_everywhere else R.string.dl_looked_lossless,
            ),
            action = stringResource(R.string.dl_try_youtube),
            onAction = { callbacks.onAct(item) },
            secondAction = stringResource(R.string.dl_search_again),
            onSecondAction = { callbacks.onSearchAgain(item.title) },
            modifier = modifier,
        )
        else -> ActivityRow(item, callbacks, modifier)
    }
}

/** Shown as a card on the page (ActivityItemCard), not a row. */
private val ActivityItem.asCard: Boolean
    get() = action == ActivityAction.TRY_YOUTUBE || action == ActivityAction.GET_ANYWAY

/**
 * The groups of §7 in order: Needs you, Getting now, Up next, Didn't work,
 * Done today. The sheet passes [limit] (the first few of each) and leaves
 * the notices to the page.
 */
@Composable
fun ActivityGroups(
    activity: DownloadActivity,
    callbacks: ActivityCallbacks,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    limit: Int? = null,
    showNotices: Boolean = true,
    /** Space between every heading, card and row: 4 dp on the page, 2 in the sheet (Figma). */
    gap: androidx.compose.ui.unit.Dp = 4.dp,
) {
    val checks = activity.notices.filterIsInstance<ActivityNotice.Check>()
    val slowed = activity.notices.filterIsInstance<ActivityNotice.Slowed>()
    val folder = activity.notices.filterIsInstance<ActivityNotice.FolderLost>()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
        Group(R.string.dl_group_needs_you, activity.needsYou, callbacks, compact, limit, before = if (showNotices) checks else emptyList())
        Group(R.string.dl_group_getting, activity.gettingNow, callbacks, compact, limit, before = if (showNotices) slowed else emptyList())
        Group(R.string.dl_group_up_next, activity.upNext, callbacks, compact, limit ?: Int.MAX_VALUE)
        Group(R.string.dl_group_didnt_work, activity.didntWork, callbacks, compact, limit, after = if (showNotices) folder else emptyList())
        Group(R.string.dl_group_done_today, activity.doneToday, callbacks, compact, limit)
    }
}

@Composable
private fun Group(
    title: Int,
    items: List<ActivityItem>,
    callbacks: ActivityCallbacks,
    compact: Boolean,
    limit: Int?,
    before: List<ActivityNotice> = emptyList(),
    after: List<ActivityNotice> = emptyList(),
) {
    if (items.isEmpty() && before.isEmpty() && after.isEmpty()) return
    RoomSectionTitle(stringResource(title), Modifier.padding(vertical = 8.dp).heightIn(min = 24.dp))
    before.forEach { ActivityNoticeCard(it, callbacks) }
    items.take(limit ?: Int.MAX_VALUE).forEach { item ->
        androidx.compose.runtime.key(item.key) {
            if (!compact && item.asCard) ActivityItemCard(item, callbacks) else ActivityRow(item, callbacks, compact = compact)
        }
    }
    after.forEach { ActivityNoticeCard(it, callbacks) }
}

/** "1 needs you · 1 getting · 3 waiting", the page's one-line summary. */
@Composable
fun activitySummary(activity: DownloadActivity): String {
    val parts = mutableListOf<String>()
    if (activity.needsYou.isNotEmpty()) parts += stringResource(R.string.dl_sum_needs_you, activity.needsYou.size)
    val slowedUntil = activity.slowedUntil
    if (slowedUntil != null) parts += stringResource(R.string.dl_sum_slowed, clock(slowedUntil))
    else if (activity.gettingNow.isNotEmpty()) parts += stringResource(R.string.dl_sum_getting, activity.gettingNow.size)
    if (activity.waiting > 0) parts += stringResource(R.string.dl_sum_waiting, activity.waiting)
    val running = activity.gettingNow.isNotEmpty() || activity.waiting > 0
    if (!running && activity.needsYou.isEmpty() && activity.didntWork.isNotEmpty()) {
        parts += stringResource(R.string.dl_sum_didnt_work, activity.didntWork.size)
    }
    if (!running && activity.doneToday.isNotEmpty() && parts.size < 2) parts += stringResource(R.string.dl_sum_done, activity.doneToday.size)
    return parts.joinToString(" · ")
}

/** The page's one button: Retry all when only failures are left, else Pause all or Resume all. */
enum class BulkAction { PAUSE_ALL, RESUME_ALL, RETRY_ALL }

fun DownloadActivity.bulkAction(): BulkAction? = when {
    canPauseAll -> BulkAction.PAUSE_ALL
    canResumeAll -> BulkAction.RESUME_ALL
    didntWork.isNotEmpty() && needsYou.isEmpty() -> BulkAction.RETRY_ALL
    else -> null
}
