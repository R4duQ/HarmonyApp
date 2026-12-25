package com.harmony.feature.downloads.activity

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.ActivitySheetContent
import com.harmony.feature.downloads.repoRoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File

/**
 * The Downloads page and the Activity sheet with the Figma frames' rows, in
 * light, dark, Romanian and at 200% text. Output: build/shots/activity-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h1400dp-xhdpi")
class ActivityDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        ShadowSettings.set24HourTimeFormat(true)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.fillMaxSize().background(Room.ground)) { content() }
            }
        }
        repeat(6) { Thread.sleep(80); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        val dir = File(repoRoot, "build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun Page(activity: DownloadActivity) =
        DownloadsActivityContent(activity, ActivityCallbacks(), onBack = {}, onOpenAdd = {}, onOpenSources = {}, onBulk = {})

    @Composable
    private fun Sheet() = Box(Modifier.background(Room.surface)) {
        ActivitySheetContent(ActivitySamples.sheet, ActivityCallbacks(), onOpenAll = {})
    }

    @Test fun pageLight() {
        shot("activity-page-running-light") { Page(ActivitySamples.running) }
        // TalkBack reads a moving song as one line (R16).
        rule.onNodeWithContentDescription("Getting Night Ferry, 34 percent").assertIsDisplayed()
    }
    @Test fun pageDark() = shot("activity-page-running-dark", dark = true) { Page(ActivitySamples.running) }
    @Test fun needsYouLight() = shot("activity-page-needs-you-light") { Page(ActivitySamples.needsYou) }
    @Test fun slowedDark() = shot("activity-page-slowed-dark", dark = true) { Page(ActivitySamples.slowed) }
    @Test fun failedLight() = shot("activity-page-failed-light") { Page(ActivitySamples.failed) }
    @Test fun emptyLight() = shot("activity-page-empty-light") { Page(ActivitySamples.nothing) }
    @Test fun sheetLight() = shot("activity-sheet-light") { Sheet() }
    @Test fun sheetDark() = shot("activity-sheet-dark", dark = true) { Sheet() }

    @Config(qualifiers = "ro-w392dp-h1400dp-xhdpi")
    @Test fun needsYouRomanian() = shot("activity-page-needs-you-ro") { Page(ActivitySamples.needsYou) }

    @Config(qualifiers = "w392dp-h2400dp-xhdpi", fontScale = 2.0f)
    @Test fun runningAt200() = shot("activity-page-running-200") { Page(ActivitySamples.running) }

    @Config(qualifiers = "w392dp-h2000dp-xhdpi", fontScale = 2.0f)
    @Test fun sheetAt200() = shot("activity-sheet-200") { Sheet() }
}
