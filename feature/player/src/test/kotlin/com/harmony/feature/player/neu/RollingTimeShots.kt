package com.harmony.feature.player.neu

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.feature.player.gesture.repoRoot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The time card's digits as they roll (0:41 → 0:42, 0:59 → 1:00), frame by
 * frame, into build/shots/np/time-roll.png; the digits that stay the same
 * must not move or dim while the others roll.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h300dp-mdpi")
class RollingTimeShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var text by mutableStateOf("0:41")

    private fun grab(): Bitmap {
        rule.waitForIdle()
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        return Bitmap.createBitmap(full, 0, 0, 200, 90)
    }

    @Test fun roll() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false) {
                val p = neuPalette()
                Box(Modifier.size(393.dp, 300.dp).background(p.ground)) {
                    NeuTimeCard(
                        elapsed = text, elapsedAlpha = 1f, elapsedMs = 260, forward = true,
                        duration = "3:11", outgoingDuration = null, settle = 1f, progress = 0.2f,
                        waveform = FloatArray(68) { 0.5f }, palette = p,
                        onScrub = {}, onScrubFinished = {}, onScrubCancel = {},
                        modifier = Modifier.offset(10.dp, 10.dp).width(345.dp),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(100); val before = grab()
        val frames = mutableListOf<Bitmap>()
        for (change in listOf("0:42", "0:59", "1:00")) {
            text = change
            if (change == "0:59") { rule.mainClock.advanceTimeBy(400); frames += grab(); continue }
            repeat(6) { rule.mainClock.advanceTimeBy(48); frames += grab() }
        }
        // While 0:41 rolls to 0:42, the "0:4" (2 digits * 26.4dp + colon 16dp) stays exactly as it was.
        val mid = frames[2]
        var moved = 0
        for (y in 36 until 86) for (x in 24 until 24 + 68) if (before.getPixel(x, y) != mid.getPixel(x, y)) moved++
        // Verify the top lip above the digits ("ELAPSED" band is y=20..32) is completely unaffected mid-roll.
        var labelDisturbed = 0
        for (y in 20 until 33) for (x in 24 until 180) if (before.getPixel(x, y) != mid.getPixel(x, y)) labelDisturbed++
        val strip = Bitmap.createBitmap(200 * frames.size, 90, Bitmap.Config.ARGB_8888)
        val c = Canvas(strip)
        frames.forEachIndexed { i, f -> c.drawBitmap(f, (i * 200).toFloat(), 0f, null) }
        File(repoRoot, "build/shots/np").mkdirs()
        File(repoRoot, "build/shots/np/time-roll.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$moved pixels of the steady digits changed mid-roll", moved == 0)
        assertTrue("$labelDisturbed pixels in the ELAPSED label band changed mid-roll", labelDisturbed == 0)
    }
}
