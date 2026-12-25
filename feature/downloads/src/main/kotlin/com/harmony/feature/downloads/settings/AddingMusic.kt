package com.harmony.feature.downloads.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.QualityCeiling
import com.harmony.feature.downloads.QualityCeilingStore
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.WifiOnly
import com.harmony.feature.downloads.WifiOnlyStore
import com.harmony.feature.downloads.get.Radio
import com.harmony.feature.downloads.get.SwitchTrack
import com.harmony.feature.downloads.ui.boxed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** How the Soulseek account row reads. */
enum class SoulseekLine { CONNECTED, CONNECTING, OFF }

data class AddingMusicState(
    val ceiling: SpotiFlacOutputFormat = QualityCeiling.DEFAULT,
    val wifiOnly: Boolean = false,
    val soulseek: SoulseekLine = SoulseekLine.OFF,
)

data class AddingMusicActions(
    val onQuality: () -> Unit = {},
    val onWifiOnly: (Boolean) -> Unit = {},
    val onSoulseek: () -> Unit = {},
)

/** The rows' state: the quality ceiling, Only on Wi-Fi and whether Soulseek is signed in. */
@HiltViewModel
class AddingMusicViewModel internal constructor(
    private val quality: QualityCeilingStore,
    private val wifi: WifiOnlyStore,
    connection: StateFlow<SoulseekConnectionState>,
    scope: CoroutineScope?,
) : ViewModel() {
    @Inject constructor(quality: QualityCeiling, wifi: WifiOnly, soulseek: SoulseekClient) :
        this(quality, wifi, soulseek.connectionState, null)

    val state: StateFlow<AddingMusicState> = combine(quality.ceiling, wifi.on, connection) { ceiling, wifiOnly, slsk ->
        AddingMusicState(ceiling, wifiOnly, line(slsk.status))
    }.stateIn(
        scope ?: viewModelScope, SharingStarted.Eagerly,
        AddingMusicState(quality.ceiling.value, wifi.on.value, line(connection.value.status)),
    )

    fun setCeiling(format: SpotiFlacOutputFormat) = quality.set(format)

    fun setWifiOnly(on: Boolean) = wifi.set(on)

    companion object {
        fun line(status: SoulseekConnectionStatus): SoulseekLine = when (status) {
            SoulseekConnectionStatus.CONNECTED -> SoulseekLine.CONNECTED
            SoulseekConnectionStatus.CONNECTING -> SoulseekLine.CONNECTING
            else -> SoulseekLine.OFF
        }
    }
}

/**
 * Settings › Adding music (Figma 218:6471): where music is saved, then
 * Quality, Only on Wi-Fi and the Soulseek account. Settings hosts it as a
 * slot, so feature/settings never depends on the download code.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddingMusicSettings(
    onOpenSoulseekAccount: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AddingMusicViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        StorageSettingsSection(onConnectSoulseek = onOpenSoulseekAccount)
        AddingMusicRows(
            state,
            AddingMusicActions(
                onQuality = { choosing = true },
                onWifiOnly = viewModel::setWifiOnly,
                onSoulseek = onOpenSoulseekAccount,
            ),
        )
    }
    if (choosing) {
        ModalBottomSheet(
            onDismissRequest = { choosing = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Room.surface,
            dragHandle = null,
        ) {
            QualitySheetContent(state.ceiling, onPick = { viewModel.setCeiling(it); choosing = false })
        }
    }
}

/** Quality, Only on Wi-Fi, Soulseek account: Figma SettingRow, 12 dp above and below, 4 dp apart. */
@Composable
fun AddingMusicRows(state: AddingMusicState, actions: AddingMusicActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinkRow(stringResource(R.string.adding_quality), qualityLine(state.ceiling), actions.onQuality)
        Row(
            Modifier.fillMaxWidth().toggleable(state.wifiOnly, role = Role.Switch, onValueChange = actions.onWifiOnly).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RowText(stringResource(R.string.adding_wifi), stringResource(R.string.adding_wifi_body), Modifier.weight(1f))
            SwitchTrack(state.wifiOnly)
        }
        LinkRow(
            stringResource(R.string.adding_soulseek),
            stringResource(
                when (state.soulseek) {
                    SoulseekLine.CONNECTED -> R.string.adding_soulseek_connected
                    SoulseekLine.CONNECTING -> R.string.adding_soulseek_connecting
                    SoulseekLine.OFF -> R.string.adding_soulseek_off
                },
            ),
            actions.onSoulseek,
        )
    }
}

@Composable
private fun qualityLine(ceiling: SpotiFlacOutputFormat): String = stringResource(
    when (ceiling) {
        SpotiFlacOutputFormat.FLAC_HI_RES_96 -> R.string.get_q_hires
        SpotiFlacOutputFormat.FLAC_LOSSLESS -> R.string.adding_quality_cd
        SpotiFlacOutputFormat.MP3_320 -> R.string.adding_quality_mp3
    },
)

@Composable
private fun LinkRow(title: String, line: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RowText(title, line, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Room.muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RowText(title: String, line: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = RoomType.label.boxed(), color = Room.ink)
        Text(line, style = RoomType.bodySmall.boxed(), color = Room.muted)
    }
}

/**
 * The Quality sheet (Figma "DL · Setări · Calitate"): the ceiling Get asks
 * for. Picking one saves it and closes the sheet; Get options can still pick
 * another for a single download.
 */
@Composable
fun QualitySheetContent(ceiling: SpotiFlacOutputFormat, onPick: (SpotiFlacOutputFormat) -> Unit, modifier: Modifier = Modifier) {
    val r = Room
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(r.outline))
        }
        Text(
            stringResource(R.string.adding_quality), style = RoomType.nameM.boxed(), color = r.ink,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.quality_sheet_line), style = RoomType.bodySmall.boxed(), color = r.muted)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.selectableGroup()) {
            Radio(stringResource(R.string.quality_sheet_hires), stringResource(R.string.get_q_hires_body), ceiling == SpotiFlacOutputFormat.FLAC_HI_RES_96) {
                onPick(SpotiFlacOutputFormat.FLAC_HI_RES_96)
            }
            Radio(stringResource(R.string.get_q_cd), stringResource(R.string.get_q_cd_body), ceiling == SpotiFlacOutputFormat.FLAC_LOSSLESS) {
                onPick(SpotiFlacOutputFormat.FLAC_LOSSLESS)
            }
            Radio(stringResource(R.string.get_q_mp3), stringResource(R.string.get_q_mp3_body), ceiling == SpotiFlacOutputFormat.MP3_320) {
                onPick(SpotiFlacOutputFormat.MP3_320)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.quality_sheet_footer), style = RoomType.bodySmall.boxed(), color = r.muted)
    }
}
