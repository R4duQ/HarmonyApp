package com.harmony.feature.downloads.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.ui.boxed
import java.text.NumberFormat

/** What the two folder cards can ask for. */
data class StorageActions(
    val onChooseMusic: () -> Unit = {},
    val onDefaultMusic: () -> Unit = {},
    val onChooseUpload: () -> Unit = {},
    val onStopSharing: () -> Unit = {},
    val onConnectSoulseek: () -> Unit = {},
)

/**
 * Settings › Adding music › Where music is saved (Figma 218:6471, 218:6529,
 * 218:6595). Settings hosts it as a slot, so feature/settings never depends
 * on the download code.
 */
@Composable
fun StorageSettingsSection(
    onConnectSoulseek: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: StorageSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.chooseMusicFolder(uri)
    }
    // OpenDocumentTree grants recursive read on the subtree; the indexer walks
    // audio files only, bounded in count and depth.
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.shareFolder(uri)
    }

    // A grant can be lost while Harmony is in the background (an SD card taken
    // out); Android does not say so, so look again whenever Settings is back.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, viewModel) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val context = LocalContext.current
    val musicRefused = stringResource(R.string.storage_music_refused)
    val uploadRefused = stringResource(R.string.storage_upload_refused)
    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        val text = if (notice == StorageNotice.MUSIC_FOLDER_REFUSED) musicRefused else uploadRefused
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        viewModel.noticeShown()
    }

    StorageFolders(
        state,
        StorageActions(
            onChooseMusic = { musicPicker.launch(null) },
            onDefaultMusic = viewModel::useDefaultMusicFolder,
            onChooseUpload = { uploadPicker.launch(null) },
            onStopSharing = viewModel::stopSharing,
            onConnectSoulseek = onConnectSoulseek,
        ),
        modifier,
    )
}

/** The section without its ViewModel: what the design shots and the Figma test draw. */
@Composable
fun StorageFolders(state: StorageState, actions: StorageActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Text(
            stringResource(R.string.storage_title), style = RoomType.nameM.boxed(), color = Room.ink,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp).semantics { heading() },
        )
        MusicCard(state.music, actions)
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        UploadCard(state.upload, actions)
    }
}

@Composable
private fun MusicCard(folder: MusicFolder, actions: StorageActions) {
    val r = Room
    val lost = folder is MusicFolder.Lost
    FolderCard(
        icon = if (lost) Icons.Rounded.FolderOff else Icons.Rounded.Folder,
        iconTint = if (lost) r.wine else r.amberText,
        border = if (lost) r.wine else r.line,
        label = stringResource(R.string.storage_music_label),
        value = folder.label,
        reason = if (lost) Reason(Icons.Rounded.FolderOff, r.wine, stringResource(R.string.storage_music_lost)) else null,
        body = stringResource(if (lost) R.string.storage_music_lost_body else R.string.storage_music_body),
    ) {
        if (lost) {
            RoomButton(stringResource(R.string.storage_choose_again), actions.onChooseMusic)
        } else {
            RoomButton(stringResource(R.string.storage_choose), actions.onChooseMusic, kind = RoomButtonKind.Tonal)
        }
        if (folder !is MusicFolder.Default) {
            RoomButton(stringResource(R.string.storage_default), actions.onDefaultMusic, kind = RoomButtonKind.Text)
        }
    }
}

@Composable
private fun UploadCard(folder: UploadFolder, actions: StorageActions) {
    val r = Room
    val off = stringResource(R.string.storage_upload_off)
    val sharingBody = stringResource(R.string.storage_upload_body)
    val count = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])
    FolderCard(
        icon = Icons.Rounded.Upload,
        iconTint = r.amberText,
        border = r.line,
        label = stringResource(R.string.storage_upload_label),
        value = when (folder) {
            UploadFolder.Off -> off
            is UploadFolder.Reading -> folder.label ?: stringResource(R.string.storage_upload_reading)
            is UploadFolder.Sharing -> folder.label
            is UploadFolder.Waiting -> folder.label
        },
        valueMuted = folder == UploadFolder.Off || (folder is UploadFolder.Reading && folder.label == null),
        reason = when (folder) {
            UploadFolder.Off -> null
            // A first folder has no name yet: the value itself says it is being read.
            is UploadFolder.Reading -> folder.label?.let {
                Reason(Icons.Rounded.HourglassTop, r.muted, stringResource(R.string.storage_upload_reading))
            }
            is UploadFolder.Sharing -> Reason(
                Icons.Rounded.CheckCircle, r.moss,
                pluralStringResource(R.plurals.storage_upload_sharing, folder.songs, count.format(folder.songs)),
            )
            is UploadFolder.Waiting -> Reason(Icons.Rounded.CloudOff, r.slate, stringResource(R.string.storage_upload_waiting))
        },
        body = when {
            folder is UploadFolder.Waiting -> stringResource(R.string.storage_upload_waiting_body)
            folder is UploadFolder.Sharing && folder.truncated -> sharingBody + " " + stringResource(R.string.share_truncated)
            else -> sharingBody
        },
    ) {
        if (folder is UploadFolder.Waiting) {
            RoomButton(stringResource(R.string.storage_connect), actions.onConnectSoulseek, kind = RoomButtonKind.Tonal)
        } else {
            RoomButton(
                stringResource(R.string.storage_choose), actions.onChooseUpload, kind = RoomButtonKind.Tonal,
                enabled = folder !is UploadFolder.Reading,
            )
        }
        if (folder != UploadFolder.Off) {
            RoomButton(stringResource(R.string.storage_stop), actions.onStopSharing, kind = RoomButtonKind.Text)
        }
    }
}

private class Reason(val icon: ImageVector, val tint: Color, val text: String)

/**
 * One folder: icon, what it is, where, why (when something is off), what it
 * holds, then its actions under the text. Figma's auto layout counts the 1 dp
 * border inside the 16 dp padding, hence 17.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderCard(
    icon: ImageVector,
    iconTint: Color,
    border: Color,
    label: String,
    value: String,
    reason: Reason?,
    body: String,
    valueMuted: Boolean = false,
    buttons: @Composable () -> Unit,
) {
    val r = Room
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(r.surface)
            .border(1.dp, border, shape)
            .padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = RoomType.caption.boxed(), color = r.muted)
                Text(value, style = RoomType.title.boxed(), color = if (valueMuted) r.muted else r.ink)
                if (reason != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(reason.icon, contentDescription = null, tint = reason.tint, modifier = Modifier.size(16.dp))
                        Text(reason.text, style = RoomType.caption.boxed(), color = reason.tint)
                    }
                }
                Text(body, style = RoomType.bodySmall.boxed(), color = r.muted)
            }
        }
        FlowRow(
            Modifier.padding(start = 36.dp, top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { buttons() }
    }
}
