package com.harmony.feature.downloads.album

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.FigmaDelta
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
 * The album page and the edition sheet as the app draws them, against Figma
 * at 393 dp in mdpi, from under the top bar (y 96) to the last whole song
 * the frame shows; the cover is a picture and is masked. Then what each tap
 * asks for. Output: build/shots/album-page/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class AlbumPageFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(dark: Boolean, background: @Composable () -> Color = { Room.ground }, content: @Composable () -> Unit): Bitmap {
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

    private fun page(state: AlbumPageState, dark: Boolean, frame: String, bottom: Int, cover: Int): FigmaDelta {
        val shot = render(dark) { AlbumPageContent(state, AlbumPageActions()) }
        val name = "${frame}_${if (dark) "dark" else "light"}.png"
        val figma = figmaPng(name)
        val left = (393 - cover) / 2
        for (y in 0 until cover + 1) for (x in left - 1 until left + cover + 1) shot.setPixel(x, 4 + y, figma.getPixel(x, TOP + 4 + y))
        return compareWithFigma(figma, TOP, shot, 0, bottom - TOP, "album-page", name.removeSuffix(".png"))
    }

    private fun editions(dark: Boolean): FigmaDelta {
        val shot = render(dark, { Room.surface }) { EditionSheetContent(AlbumSamples.editions, "1", {}) }
        val name = "album_edition_${if (dark) "dark" else "light"}.png"
        return compareWithFigma(figmaPng(name), SHEET_TOP + 16, shot, 16, 890 - SHEET_TOP - 16, "album-page", name.removeSuffix(".png"))
    }

    @Test fun readyLight() = assertClose(page(AlbumSamples.ready, false, "album_ready", 814, 168))
    @Test fun readyDark() = assertClose(page(AlbumSamples.ready, true, "album_ready", 814, 168))
    @Test fun choosingLight() = assertClose(page(AlbumSamples.choosing, false, "album_choose_songs", 880, 120))
    @Test fun choosingDark() = assertClose(page(AlbumSamples.choosing, true, "album_choose_songs", 880, 120))
    @Test fun gettingLight() = assertClose(page(AlbumSamples.getting, false, "album_getting", 890, 120))
    @Test fun gettingDark() = assertClose(page(AlbumSamples.getting, true, "album_getting", 890, 120))
    @Test fun partialLight() = assertClose(page(AlbumSamples.partial, false, "album_partial", 890, 120))
    @Test fun partialDark() = assertClose(page(AlbumSamples.partial, true, "album_partial", 890, 120))
    @Test fun doneLight() = assertClose(page(AlbumSamples.done, false, "album_done", 742, 168))
    @Test fun doneDark() = assertClose(page(AlbumSamples.done, true, "album_done", 742, 168))
    @Test fun editionsLight() = assertClose(editions(false))
    @Test fun editionsDark() = assertClose(editions(true))

    private fun act(state: AlbumPageState, actions: AlbumPageActions) { render(false) { AlbumPageContent(state, actions) } }

    @Test fun getOptionsAndEditionAreOneTapAway() {
        val taps = mutableListOf<String>()
        act(AlbumSamples.ready, AlbumPageActions(onGet = { taps += "get" }, onOptions = { taps += "options" }, onEdition = { taps += "edition" }))
        rule.onNodeWithText("Get 9 songs").performClick()
        rule.onNodeWithContentDescription("Get options for Harbour Lights").performClick()
        rule.onNodeWithContentDescription("Edition: Original · 9 songs. Change it").performClick()
        assertEquals(listOf("get", "options", "edition"), taps)
    }

    @Test fun theCheckboxesSayAndChangeWhatIsChosen() {
        val picks = mutableListOf<Pair<String?, Boolean>>()
        act(AlbumSamples.choosing, AlbumPageActions(onSelect = { id, on -> picks += id to on }))
        rule.onNodeWithText("Night Ferry").assertIsOn().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("Orchard Lane").assertIsOff().performClick()
        rule.onNodeWithText("Choose all").performClick()
        // The owned song has nothing to tick.
        rule.onNodeWithText("Paper Coast").performClick()
        assertEquals(listOf("1" to false, "6" to true, null to true), picks)
    }

    @Test fun nothingChosenCannotBeGot() {
        act(AlbumSamples.state(choosing = true) { _, t -> t.copy(selectedForDownload = false) }, AlbumPageActions())
        rule.onNodeWithText("Get").assertIsNotEnabled()
        rule.onNodeWithText("0 of 9 chosen").assertExists()
    }

    @Test fun gettingPausesAndSkips() {
        val taps = mutableListOf<String>()
        act(AlbumSamples.getting, AlbumPageActions(onPause = { taps += "pause" }, onSkip = { taps += "skip $it" }, onFavourite = { taps += "heart $it" }))
        rule.onNodeWithContentDescription("Pause Harbour Lights").performClick()
        rule.onNodeWithContentDescription("Skip Salt & Static").performClick()
        rule.onNodeWithContentDescription("Skip Night Ferry").assertDoesNotExist()
        assertEquals(listOf("pause", "skip 5"), taps)
    }

    @Test fun partialRetriesOneOrAll() {
        val taps = mutableListOf<String>()
        act(AlbumSamples.partial, AlbumPageActions(onResume = { taps += "all" }, onRetry = { taps += "one $it" }))
        rule.onNodeWithText("Retry the missing song").performClick()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(listOf("all", "one 8"), taps)
    }

    @Test fun doneOnlyPlays() {
        val plays = mutableListOf<Boolean>()
        act(AlbumSamples.done, AlbumPageActions(onPlay = { plays += it }))
        rule.onNodeWithText("Play").performClick()
        rule.onNodeWithText("Shuffle").performClick()
        assertEquals(listOf(false, true), plays)
    }

    @Test fun songsLeftOutCanStillBeChosen() {
        var choose = false
        act(AlbumSamples.leftOut, AlbumPageActions(onChoose = { choose = it }))
        rule.onNodeWithText("6 of 9 in your library").assertExists()
        rule.onNodeWithText("Choose from the other 3").performClick()
        assertTrue(choose)
    }

    @Test fun anAlbumPartlyOwnedGetsTheRest() {
        act(AlbumSamples.ownedSome, AlbumPageActions())
        rule.onNodeWithText("7 of 9 in your library").assertExists()
        rule.onNodeWithText("Get 2 songs").assertExists()
    }

    @Test fun aCheckIsOneButton() {
        var checks = 0
        act(AlbumSamples.needsCheck, AlbumPageActions(onCheck = { checks++ }))
        rule.onNodeWithText("A source wants a quick check in your browser.").assertExists()
        rule.onNodeWithText("Open browser").performClick()
        assertEquals(1, checks)
    }

    @Test fun pickingAnEditionAsksForIt() {
        var picked: String? = null
        render(false) { EditionSheetContent(AlbumSamples.editions, "1", { picked = it.id }) }
        rule.onNodeWithText("Original").assertIsSelected()
        rule.onNodeWithText("Deluxe Edition").performClick()
        assertEquals("2", picked)
    }

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        const val TOP = 96
        const val SHEET_TOP = 584
        // The same limits as the other Figma comparisons (StorageFigmaTest).
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
