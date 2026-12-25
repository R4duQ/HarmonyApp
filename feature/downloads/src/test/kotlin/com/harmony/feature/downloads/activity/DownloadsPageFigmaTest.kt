package com.harmony.feature.downloads.activity

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.ActivitySheetContent
import com.harmony.feature.downloads.FigmaDelta
import com.harmony.feature.downloads.compareWithFigma
import com.harmony.feature.downloads.figmaPng
import com.harmony.feature.downloads.repoRoot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Downloads page and the Activity sheet as the app draws them, against
 * Figma's frames (design/figma/downloads), pixel for pixel at 393 dp in mdpi.
 *
 * The page is compared from its summary line down (the app's top bar is the
 * shared 64 dp one; Figma's back bar is 56), the sheet from its title down.
 * Covers are masked: Figma paints placeholder art, the app shows real covers.
 * Output: build/shots/downloads-page/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class DownloadsPageFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val running = ActivitySamples.running
    private val needsYou = ActivitySamples.needsYou
    private val slowed = ActivitySamples.slowed
    private val failed = ActivitySamples.failed
    private val nothing = ActivitySamples.nothing
    private val sheet = ActivitySamples.sheet

    private fun render(dark: Boolean, content: @Composable () -> Unit): Bitmap {
        // Figma says 14:32: the 24 hour clock.
        org.robolectric.shadows.ShadowSettings.set24HourTimeFormat(true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.width(393.dp).background(Room.ground)) { content() }
            }
        }
        repeat(6) { Thread.sleep(80); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        File(repoRoot, "build/shots/downloads-page").mkdirs()
        return full
    }

    /** Copies Figma's cover column (x 16–64) over the render, so placeholder art is not counted. */
    private fun maskCovers(figma: Bitmap, figmaTop: Int, actual: Bitmap, actualTop: Int, height: Int) {
        for (y in 0 until height) for (x in 16 until 64) actual.setPixel(x, actualTop + y, figma.getPixel(x, figmaTop + y))
    }

    private fun page(
        activity: DownloadActivity,
        dark: Boolean,
        figmaName: String,
        bottom: Int,
        figmaTop: Int = 96,
        actualTop: Int = 64,
    ): FigmaDelta {
        val shot = render(dark) {
            DownloadsActivityContent(activity, ActivityCallbacks(), onBack = {}, onOpenAdd = {}, onOpenSources = {}, onBulk = {})
        }
        val figma = figmaPng(figmaName)
        val height = bottom - figmaTop
        maskCovers(figma, figmaTop, shot, actualTop, height)
        return compareWithFigma(figma, figmaTop, shot, actualTop, height, "downloads-page", figmaName.removeSuffix(".png"))
    }

    private fun sheet(dark: Boolean, figmaName: String): FigmaDelta {
        val shot = render(dark) {
            Box(Modifier.background(Room.surface)) { ActivitySheetContent(sheet, ActivityCallbacks(), onOpenAll = {}) }
        }
        val figma = figmaPng(figmaName)
        // Figma: the sheet starts at y 286, its title row at 312; the button ends at 890.
        val figmaTop = 312
        val height = 890 - figmaTop
        maskCovers(figma, figmaTop, shot, 0, height)
        return compareWithFigma(figma, figmaTop, shot, 0, height, "downloads-page", figmaName.removeSuffix(".png"))
    }

    @Test fun runningLight() = assertClose(page(running, false, "downloads_running_light.png", 880))
    @Test fun runningDark() = assertClose(page(running, true, "downloads_running_dark.png", 880))
    @Test fun needsYouLight() = assertClose(page(needsYou, false, "downloads_needs_you_light.png", 806))
    @Test fun needsYouDark() = assertClose(page(needsYou, true, "downloads_needs_you_dark.png", 806))
    @Test fun slowedLight() = assertClose(page(slowed, false, "downloads_slowed_light.png", 700))
    @Test fun slowedDark() = assertClose(page(slowed, true, "downloads_slowed_dark.png", 700))
    // Nothing running: from under the top bar to the bottom of the History card.
    @Test fun emptyLight() = assertClose(page(nothing, false, "downloads_empty_light.png", 660))
    @Test fun emptyDark() = assertClose(page(nothing, true, "downloads_empty_dark.png", 660))
    // Didn't work: the YouTube card (R11), the rows, the folder card.
    @Test fun failedLight() = assertClose(page(failed, false, "downloads_failed_light.png", 640))
    @Test fun failedDark() = assertClose(page(failed, true, "downloads_failed_dark.png", 640))
    // Only a lossy copy came (R12): Get it anyway or Skip, then what came in today.
    @Test fun lossyLight() = assertClose(page(ActivitySamples.lossy, false, "downloads_added_lower_light.png", 590))
    @Test fun lossyDark() = assertClose(page(ActivitySamples.lossy, true, "downloads_added_lower_dark.png", 590))
    @Test fun sheetLight() = assertClose(sheet(false, "activity_sheet_light.png"))
    @Test fun sheetDark() = assertClose(sheet(true, "activity_sheet_dark.png"))

    @Config(qualifiers = "ro-w393dp-h1000dp-mdpi")
    @Test fun needsYouRomanian() = assertClose(page(needsYou, false, "downloads_needs_you_ro_light.png", 806))

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
