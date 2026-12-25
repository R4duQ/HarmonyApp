package com.harmony.feature.downloads.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomIconButton
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R

/**
 * The Downloads page (§7 of the download rules): everything Harmony is
 * fetching, from every place a download starts, in full groups, with
 * Pause all / Resume all / Retry all and each row's own action.
 */
@Composable
fun DownloadsActivityScreen(
    onBack: () -> Unit,
    onOpenAdd: () -> Unit,
    onOpenSources: () -> Unit,
    callbacks: ActivityCallbacks,
    viewModel: DownloadActivityViewModel = hiltViewModel(),
) {
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    DownloadsActivityContent(
        activity = activity,
        callbacks = callbacks.copy(onAct = viewModel::act, onPlay = viewModel::play, onSkip = viewModel::skip),
        onBack = onBack,
        onOpenAdd = onOpenAdd,
        onOpenSources = onOpenSources,
        onBulk = { action ->
            when (action) {
                BulkAction.PAUSE_ALL -> viewModel.pauseAll()
                BulkAction.RESUME_ALL -> viewModel.resumeAll()
                BulkAction.RETRY_ALL -> viewModel.retryAll()
            }
        },
    )
}

@Composable
fun DownloadsActivityContent(
    activity: DownloadActivity,
    callbacks: ActivityCallbacks,
    onBack: () -> Unit,
    onOpenAdd: () -> Unit,
    onOpenSources: () -> Unit,
    onBulk: (BulkAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val r = Room
    Column(modifier.fillMaxSize().background(r.ground)) {
        RoomTopBar(stringResource(R.string.dl_page_title), onBack = onBack) {
            var menu by remember { mutableStateOf(false) }
            Box {
                RoomIconButton(Icons.Rounded.MoreVert, stringResource(R.string.dl_more), { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.get_title), style = RoomType.body) },
                        onClick = { menu = false; onOpenSources() },
                    )
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            if (activity.isEmpty) {
                EmptyPage(activity, onOpenAdd)
                return@Column
            }
            SummaryRow(activity, onBulk)
            ActivityGroups(activity, callbacks, Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun SummaryRow(activity: DownloadActivity, onBulk: (BulkAction) -> Unit) {
    val bulk = activity.bulkAction()
    Row(
        // Figma: 48 tall with a bulk button, one line of text without.
        Modifier.fillMaxWidth().then(if (bulk != null) Modifier.heightIn(min = 52.dp).padding(bottom = 4.dp) else Modifier.heightIn(min = 24.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            activitySummary(activity),
            style = RoomType.bodySmall,
            color = Room.muted,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (bulk != null) {
            val label = when (bulk) {
                BulkAction.PAUSE_ALL -> R.string.dl_pause_all
                BulkAction.RESUME_ALL -> R.string.dl_resume_all
                BulkAction.RETRY_ALL -> R.string.dl_retry_all
            }
            RoomButton(stringResource(label), { onBulk(bulk) }, kind = RoomButtonKind.Tonal)
        }
    }
}

private val FigmaLine = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Nothing running: what this page is for, a way to start, and what the history kept (Figma: Downloads · Empty). */
@Composable
private fun EmptyPage(activity: DownloadActivity, onOpenAdd: () -> Unit) {
    val r = Room
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Spacer(Modifier.height(120.dp))
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(r.raised), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Download, null, tint = r.muted, modifier = Modifier.size(32.dp))
            }
            Text(
                stringResource(R.string.dl_empty_title), style = RoomType.nameM.copy(lineHeightStyle = FigmaLine), color = r.ink,
                textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.dl_empty_body), style = RoomType.body.copy(lineHeightStyle = FigmaLine), color = r.muted,
                textAlign = TextAlign.Center,
            )
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RoomButton(stringResource(R.string.dl_empty_action), onOpenAdd, kind = RoomButtonKind.Tonal)
        }
        if (activity.addedLately + activity.failedLately > 0) {
            Spacer(Modifier.height(60.dp))
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(r.surface)
                    .border(1.dp, r.line, shape)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.Schedule, null, tint = r.muted, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.dl_history), style = RoomType.label.copy(lineHeightStyle = FigmaLine), color = r.ink)
                    Text(
                        stringResource(R.string.dl_history_detail, activity.addedLately, activity.failedLately),
                        style = RoomType.bodySmall.copy(lineHeightStyle = FigmaLine), color = r.muted,
                    )
                }
            }
        }
    }
}
