package com.harmony.feature.downloads.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.FigmaDelta
import com.harmony.feature.downloads.compareWithFigma
import com.harmony.feature.downloads.figmaPng
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Where music is saved, as the app draws it (StorageFolders), against Figma's
 * render of the Settings frames, pixel for pixel at 393 dp in mdpi. Only the
 * section is compared: from its heading (y 136 in the frame) to the bottom
 * of the upload card. Output: build/shots/storage/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class StorageFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val default = StorageState(MusicFolder.Default("Music/Harmony/Downloads"), UploadFolder.Off)
    private val chosen = StorageState(MusicFolder.Chosen("SD card/Music/FLAC"), UploadFolder.Sharing("Music/Shared", 1284, truncated = false))
    private val lost = StorageState(MusicFolder.Lost("SD card/Music/FLAC"), UploadFolder.Waiting("Music/Shared"))

    private fun compare(state: StorageState, dark: Boolean, figmaName: String, bottom: Int): FigmaDelta {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.width(393.dp).background(Room.ground)) { StorageFolders(state, StorageActions()) }
            }
        }
        repeat(6) { Thread.sleep(80); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        // The section starts at the heading's frame, y 136 in every Settings frame.
        return compareWithFigma(figmaPng(figmaName), 136, full, 0, bottom - 136, "storage", figmaName.removeSuffix(".png"))
    }

    @Test fun defaultLight() = assertClose(compare(default, false, "settings_folder_default_light.png", 544))
    @Test fun defaultDark() = assertClose(compare(default, true, "settings_folder_default_dark.png", 544))
    @Test fun chosenLight() = assertClose(compare(chosen, false, "settings_folder_chosen_light.png", 564))
    @Test fun chosenDark() = assertClose(compare(chosen, true, "settings_folder_chosen_dark.png", 564))
    @Test fun lostLight() = assertClose(compare(lost, false, "settings_folder_lost_light.png", 714))
    @Test fun lostDark() = assertClose(compare(lost, true, "settings_folder_lost_dark.png", 714))

    @Config(qualifiers = "ro-w393dp-h1000dp-mdpi")
    @Test fun lostRomanian() = assertClose(compare(lost, false, "settings_folder_lost_ro_light.png", 696))

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        // Calibrated on Settings · Chosen: the right layout measures raw 7.4 /
        // smooth 3.6 (glyph edges); the same render moved by 1 px, 10.4 / 6.0, by
        // 2 px 12.0 / 8.8. Line boxes 3 dp short measured raw 14–22.
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
