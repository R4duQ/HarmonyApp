package com.harmony.feature.downloads.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.FigmaDelta
import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.compareWithFigma
import com.harmony.feature.downloads.figmaPng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings › Adding music as the app draws it, against Figma at 393 dp in
 * mdpi: the whole section (folders, Quality, Only on Wi-Fi, Soulseek
 * account), the Quality sheet and the Soulseek account page, light and dark.
 * Output: build/shots/adding-music/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class AddingMusicFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val rows = AddingMusicState(SpotiFlacOutputFormat.FLAC_HI_RES_96, wifiOnly = false, soulseek = SoulseekLine.CONNECTED)
    private val signedOut = SoulseekAccountState(username = "mirasol", password = "secretpass")
    private val connected = SoulseekAccountState(
        username = "mirasol",
        connection = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTED, "mirasol"),
    )

    private fun render(dark: Boolean, background: @Composable () -> Color, content: @Composable () -> Unit): Bitmap {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.width(393.dp).background(background())) { content() }
            }
        }
        repeat(6) { Thread.sleep(80); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        return full
    }

    /** From the section heading (y 136) to the end of the Soulseek row (y 766). */
    private fun section(dark: Boolean, name: String): FigmaDelta {
        val shot = render(dark, { Room.ground }) {
            Column {
                StorageFolders(StorageState(MusicFolder.Default("Music/Harmony/Downloads"), UploadFolder.Off), StorageActions())
                AddingMusicRows(rows, AddingMusicActions())
            }
        }
        return compareWithFigma(figmaPng(name), 136, shot, 0, 766 - 136, "adding-music", name.removeSuffix(".png"))
    }

    /** The sheet starts at y 544 in the frame; compared from 16 under its rounded top to its last line (y 894). */
    private fun sheet(dark: Boolean, name: String): FigmaDelta {
        val shot = render(dark, { Room.surface }) { QualitySheetContent(SpotiFlacOutputFormat.FLAC_HI_RES_96, onPick = {}) }
        return compareWithFigma(figmaPng(name), SHEET_TOP + 16, shot, 16, 894 - SHEET_TOP - 16, "adding-music", name.removeSuffix(".png"))
    }

    /** The page under its top bar: Figma's intro is at y 104, the app's 4 dp under the bar. */
    private fun account(state: SoulseekAccountState, dark: Boolean, name: String, bottom: Int): FigmaDelta {
        val shot = render(dark, { Room.ground }) { SoulseekAccountContent(state, SoulseekAccountActions()) }
        return compareWithFigma(figmaPng(name), 104, shot, 4, bottom - 104, "adding-music", name.removeSuffix(".png"))
    }

    @Test fun sectionLight() = assertClose(section(false, "settings_folder_default_light.png"))
    @Test fun sectionDark() = assertClose(section(true, "settings_folder_default_dark.png"))
    @Test fun qualitySheetLight() = assertClose(sheet(false, "settings_quality_light.png"))
    @Test fun qualitySheetDark() = assertClose(sheet(true, "settings_quality_dark.png"))
    @Test fun signedOutLight() = assertClose(account(signedOut, false, "soulseek_signed_out_light.png", 444))
    @Test fun signedOutDark() = assertClose(account(signedOut, true, "soulseek_signed_out_dark.png", 444))
    @Test fun connectedLight() = assertClose(account(connected, false, "soulseek_connected_light.png", 372))
    @Test fun connectedDark() = assertClose(account(connected, true, "soulseek_connected_dark.png", 372))

    @Test fun pickingAQualityAsksForIt() {
        var picked: SpotiFlacOutputFormat? = null
        render(false, { Room.surface }) { QualitySheetContent(SpotiFlacOutputFormat.FLAC_HI_RES_96, onPick = { picked = it }) }
        rule.onNodeWithText("Hi-Res").assertIsSelected()
        rule.onNodeWithText("CD quality").performClick()
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, picked)
    }

    @Test fun theRowsAskForWhatTheySay() {
        var quality = 0; var soulseek = 0; var wifi: Boolean? = null
        render(false, { Room.ground }) {
            AddingMusicRows(rows.copy(wifiOnly = true), AddingMusicActions({ quality++ }, { wifi = it }, { soulseek++ }))
        }
        rule.onNodeWithText("Only on Wi-Fi", substring = true).assertIsOn()
        rule.onNodeWithText("Quality").performClick()
        rule.onNodeWithText("Soulseek account").performClick()
        rule.onNodeWithText("Only on Wi-Fi", substring = true).performClick()
        assertEquals(1, quality); assertEquals(1, soulseek); assertEquals(false, wifi)
    }

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        const val SHEET_TOP = 544
        // The same limits as the other Figma comparisons (StorageFigmaTest).
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
