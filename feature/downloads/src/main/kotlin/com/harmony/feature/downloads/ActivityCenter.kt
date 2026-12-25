package com.harmony.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomEmptyState
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.activity.ActivityCallbacks
import com.harmony.feature.downloads.activity.ActivityGroups
import com.harmony.feature.downloads.activity.ActivityRow
import com.harmony.feature.downloads.activity.DownloadActivity
import com.harmony.feature.downloads.activity.DownloadActivityViewModel

/** How much is going on, for the Activity pill in every top bar. */
data class ActivityCounts(val running: Int, val needsYou: Int, val failed: Int) {
    companion object {
        fun of(activity: DownloadActivity) = ActivityCounts(
            running = activity.running,
            needsYou = activity.needsYou.size,
            failed = activity.didntWork.size,
        )
    }
}

/**
 * Counts everything running, waiting on the listener, and failed, from the
 * one view of downloads ([DownloadActivity]): songs, albums, playlists and
 * Discover together, so an album no longer hides the song next to it.
 */
@Composable
fun rememberActivityCounts(viewModel: DownloadActivityViewModel = hiltViewModel()): ActivityCounts {
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    return ActivityCounts.of(activity)
}

/** How many rows of each group the sheet shows before "See all downloads". */
private const val SHEET_ROWS = 3

/**
 * Everything Harmony is fetching, in one place (§7): what needs you, what is
 * coming in, the next few, what didn't work and what was added today. The
 * full list, with Pause all and the notices, is one tap away ([onOpenAll]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivitySheet(
    onDismiss: () -> Unit,
    onOpenAll: () -> Unit,
    callbacks: ActivityCallbacks = ActivityCallbacks(),
    viewModel: DownloadActivityViewModel = hiltViewModel(),
) {
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = Room.surface,
        contentColor = Room.ink,
    ) {
        ActivitySheetContent(
            activity = activity,
            callbacks = callbacks.copy(onAct = viewModel::act, onPlay = viewModel::play, onSkip = viewModel::skip),
            onOpenAll = { onDismiss(); onOpenAll() },
        )
    }
}

@Composable
fun ActivitySheetContent(activity: DownloadActivity, callbacks: ActivityCallbacks, onOpenAll: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.activity_title), style = RoomType.nameL, color = Room.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            CountChip(ActivityCounts.of(activity))
        }
        if (activity.isEmpty) {
            RoomEmptyState(
                title = stringResource(R.string.activity_idle_title),
                body = stringResource(R.string.activity_idle_body),
            )
        } else {
            ActivityGroups(activity, callbacks, Modifier.padding(top = 2.dp), compact = true, limit = SHEET_ROWS, showNotices = false, gap = 2.dp)
        }
        Spacer(Modifier.height(14.dp))
        RoomButton(
            stringResource(R.string.activity_open_all),
            onClick = onOpenAll,
            kind = RoomButtonKind.Tonal,
            fillWidth = true,
        )
    }
}

/** The pill's count, as it is in the top bar, at the sheet's title. Read once, with the title. */
@Composable
private fun CountChip(counts: ActivityCounts) {
    val r = Room
    val (dot, count) = when {
        counts.failed > 0 -> r.wine to counts.failed
        counts.needsYou > 0 -> r.slate to counts.needsYou
        else -> r.amberText to counts.running
    }
    if (count == 0) return
    val spoken = stringResource(com.harmony.core.ui.R.string.room_activity_summary, counts.running, counts.needsYou, counts.failed)
    Row(
        Modifier
            .clip(CircleShape)
            .background(r.raised)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(
            count.toString(), color = r.ink,
            // Figma's 18 dp line box, so the chip is 30 tall like the pill.
            style = RoomType.labelSmall.copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)),
        )
    }
}

/**
 * The first few downloads that need you or are moving, for Add's
 * "In progress" section: the same rows as the sheet and the Downloads page.
 */
@Composable
fun ActivityList(
    modifier: Modifier = Modifier,
    showEmpty: Boolean = false,
    callbacks: ActivityCallbacks = ActivityCallbacks(),
    viewModel: DownloadActivityViewModel = hiltViewModel(),
) {
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val rows = (activity.needsYou + activity.gettingNow + activity.upNext).take(SHEET_ROWS)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (rows.isEmpty()) {
            if (showEmpty) {
                RoomEmptyState(
                    title = stringResource(R.string.activity_idle_title),
                    body = stringResource(R.string.activity_idle_body),
                )
            }
            return@Column
        }
        val wired = callbacks.copy(onAct = viewModel::act, onPlay = viewModel::play, onSkip = viewModel::skip)
        rows.forEach { ActivityRow(it, wired, compact = true) }
    }
}
