package com.harmony.feature.downloads.get

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.AddContent
import com.harmony.feature.downloads.FigmaDelta
import com.harmony.feature.downloads.activity.ActivityCallbacks
import com.harmony.feature.downloads.activity.DownloadActivity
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
 * Add as the app draws it, against Figma's frames (design/figma/downloads/add_*),
 * pixel for pixel at 393 dp in mdpi.
 *
 * Compared from just under the top bar (Figma y 100, the app's 64: Figma adds a
 * 36 dp status bar) to the end of the content. The top bar is the shared one,
 * checked elsewhere; its actions are the shell's. Covers are masked: Figma
 * paints placeholder art, the app shows real covers. Output: build/shots/add-figma/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class AddFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(state: GetUiState, activity: DownloadActivity, dark: Boolean): Bitmap {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.width(393.dp).height(FRAME.dp).background(Room.ground)) {
                    AddContent(state, activity, GetCallbacks(), ActivityCallbacks())
                    // Figma: the note sits at y 722 of the frame, under the 36 dp status bar.
                    state.added?.let { AddedSnackbar(it, onAction = {}, modifier = Modifier.offset(16.dp, (722 - STATUS).dp).width(361.dp)) }
                }
            }
        }
        repeat(6) { Thread.sleep(80); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        File(repoRoot, "build/shots/add-figma").mkdirs()
        return full
    }

    /** Copies Figma's pixels in [x0, x1) × [y0, y1) (Figma rows) over the render. */
    private fun mask(figma: Bitmap, actual: Bitmap, x0: Int, x1: Int, y0: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) actual.setPixel(x, y - STATUS, figma.getPixel(x, y))
    }

    private fun frame(
        state: GetUiState,
        dark: Boolean,
        name: String,
        bottom: Int,
        activity: DownloadActivity = DownloadActivity(),
        covers: List<IntArray> = emptyList(),
    ): FigmaDelta {
        val shot = render(state, activity, dark)
        val figma = figmaPng(name)
        // Row covers at x 16–64; covers inside a card (top result, link card) at x 33–81.
        mask(figma, shot, 16, 64, TOP, bottom)
        covers.forEach { (y0, y1) -> mask(figma, shot, 33, 81, y0, y1) }
        return compareWithFigma(figma, TOP, shot, TOP - STATUS, bottom - TOP, "add-figma", name.removeSuffix(".png"))
    }

    private val topCard = listOf(intArrayOf(203, 275))

    @Test fun emptyLight() = assertClose(frame(AddSamples.empty, false, "add_empty_light.png", 790, AddSamples.startActivity))
    @Test fun emptyDark() = assertClose(frame(AddSamples.empty, true, "add_empty_dark.png", 790, AddSamples.startActivity))
    @Test fun typingLight() = assertClose(frame(AddSamples.typing, false, "add_typing_light.png", 680))
    @Test fun typingDark() = assertClose(frame(AddSamples.typing, true, "add_typing_dark.png", 680))
    @Test fun resultsLight() = assertClose(frame(AddSamples.found, false, "add_results_light.png", 786, covers = topCard))
    @Test fun resultsDark() = assertClose(frame(AddSamples.found, true, "add_results_dark.png", 786, covers = topCard))
    @Test fun ownedLight() = assertClose(frame(AddSamples.owned, false, "add_results_owned_light.png", 760, covers = topCard))
    @Test fun ownedDark() = assertClose(frame(AddSamples.owned, true, "add_results_owned_dark.png", 760, covers = topCard))
    @Test fun youTubeLight() = assertClose(frame(AddSamples.youTube, false, "add_link_youtube_light.png", 640, covers = linkCard))
    @Test fun youTubeDark() = assertClose(frame(AddSamples.youTube, true, "add_link_youtube_dark.png", 640, covers = linkCard))
    @Test fun playlistLight() = assertClose(frame(AddSamples.playlist, false, "add_link_spotify_playlist_light.png", 340))
    @Test fun playlistDark() = assertClose(frame(AddSamples.playlist, true, "add_link_spotify_playlist_dark.png", 340))
    @Test fun nothingLight() = assertClose(frame(AddSamples.nothing, false, "add_nothing_found_light.png", 500))
    @Test fun nothingDark() = assertClose(frame(AddSamples.nothing, true, "add_nothing_found_dark.png", 500))
    @Test fun offlineLight() = assertClose(frame(AddSamples.offline, false, "add_offline_light.png", 590, AddSamples.offlineActivity))
    @Test fun offlineDark() = assertClose(frame(AddSamples.offline, true, "add_offline_dark.png", 590, AddSamples.offlineActivity))
    @Test fun gettingLight() = assertClose(frame(AddSamples.getting, false, "add_getting_light.png", 736, covers = topCard))
    @Test fun gettingDark() = assertClose(frame(AddSamples.getting, true, "add_getting_dark.png", 736, covers = topCard))
    @Test fun addedLight() = assertClose(frame(AddSamples.added, false, "add_added_light.png", 778, covers = topCard))
    @Test fun addedDark() = assertClose(frame(AddSamples.added, true, "add_added_dark.png", 778, covers = topCard))

    @Config(qualifiers = "ro-w393dp-h1000dp-mdpi")
    @Test fun emptyRomanian() = assertClose(frame(AddSamples.empty, false, "add_empty_ro_light.png", 790, AddSamples.startActivity))

    private val linkCard get() = listOf(intArrayOf(240, 300))

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        const val STATUS = 36
        const val TOP = 100
        const val FRAME = 918 - STATUS
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
