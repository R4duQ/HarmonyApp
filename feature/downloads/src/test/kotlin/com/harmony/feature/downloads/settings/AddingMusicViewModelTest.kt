package com.harmony.feature.downloads.settings

import com.harmony.feature.downloads.QualityCeilingStore
import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.WifiOnlyStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Adding music rows follow the quality ceiling, Only on Wi-Fi and the Soulseek session. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddingMusicViewModelTest {
    private class Ceiling : QualityCeilingStore {
        override val ceiling = MutableStateFlow(SpotiFlacOutputFormat.FLAC_HI_RES_96)
        override fun set(format: SpotiFlacOutputFormat) { ceiling.value = format }
    }

    private class Wifi : WifiOnlyStore {
        override val on = MutableStateFlow(false)
        override fun set(on: Boolean) { this.on.value = on }
    }

    private val ceiling = Ceiling()
    private val wifi = Wifi()
    private val connection = MutableStateFlow(SoulseekConnectionState())
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val viewModel = AddingMusicViewModel(ceiling, wifi, connection, scope)

    @Test fun startsFromWhatIsSaved() {
        assertEquals(AddingMusicState(SpotiFlacOutputFormat.FLAC_HI_RES_96, false, SoulseekLine.OFF), viewModel.state.value)
    }

    @Test fun choosingAQualitySavesTheCeiling() {
        viewModel.setCeiling(SpotiFlacOutputFormat.FLAC_LOSSLESS)
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, ceiling.ceiling.value)
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, viewModel.state.value.ceiling)
    }

    @Test fun theSwitchSavesOnlyOnWifi() {
        viewModel.setWifiOnly(true)
        assertEquals(true, wifi.on.value)
        assertEquals(true, viewModel.state.value.wifiOnly)
    }

    @Test fun theSoulseekRowFollowsTheSession() {
        connection.value = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTING)
        assertEquals(SoulseekLine.CONNECTING, viewModel.state.value.soulseek)
        connection.value = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTED, "mirasol")
        assertEquals(SoulseekLine.CONNECTED, viewModel.state.value.soulseek)
        connection.value = SoulseekConnectionState(SoulseekConnectionStatus.ERROR, message = "Wrong password")
        assertEquals(SoulseekLine.OFF, viewModel.state.value.soulseek)
    }
}
