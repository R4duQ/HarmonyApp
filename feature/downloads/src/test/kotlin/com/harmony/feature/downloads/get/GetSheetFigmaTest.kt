package com.harmony.feature.downloads.get

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.FigmaDelta
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.compareWithFigma
import com.harmony.feature.downloads.figmaPng
import com.harmony.feature.downloads.repoRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Get options as the app draws it, against Figma's sheets (options_song_*,
 * options_album_*), from under the drag handle to the bottom of Get. The
 * cover is masked. Output: build/shots/get-sheet-figma/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class GetSheetFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(target: OptionsFor, dark: Boolean, wifiDefault: Boolean = false, choices: AlbumChoices = AlbumChoices(edition = "Original · 9 songs"), onGet: (GetChoice) -> Unit = {}): Bitmap {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.width(393.dp).background(Room.surface)) {
                    GetOptionsContent(target, SpotiFlacOutputFormat.FLAC_HI_RES_96, onGet, wifiDefault = wifiDefault, choices = choices)
                }
            }
        }
        repeat(4) { Thread.sleep(60); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        File(repoRoot, "build/shots/get-sheet-figma").mkdirs()
        return full
    }

    /** [sheetTop]: where the sheet starts in the Figma frame. */
    private fun sheet(target: OptionsFor, dark: Boolean, name: String, sheetTop: Int): FigmaDelta {
        val shot = render(target, dark)
        val figma = figmaPng(name)
        // The cover: x 24–80, 28–84 under the sheet's top.
        for (y in 28 until 84) for (x in 24 until 80) shot.setPixel(x, y, figma.getPixel(x, sheetTop + y))
        val from = 16
        return compareWithFigma(figma, sheetTop + from, shot, from, BUTTON_END - sheetTop - from, "get-sheet-figma", name.removeSuffix(".png"))
    }

    private val song = OptionsFor.Song(AddSamples.nightFerryOwned)
    private val album = OptionsFor.Album(AddSamples.harbourLights)

    @Test fun songLight() = assertClose(sheet(song, false, "options_song_light.png", SONG_TOP))
    @Test fun songDark() = assertClose(sheet(song, true, "options_song_dark.png", SONG_TOP))
    @Test fun albumLight() = assertClose(sheet(album, false, "options_album_light.png", ALBUM_TOP))
    @Test fun albumDark() = assertClose(sheet(album, true, "options_album_dark.png", ALBUM_TOP))

    @Config(qualifiers = "ro-w393dp-h1000dp-mdpi")
    @Test fun songRomanian() = assertClose(sheet(song, false, "options_song_ro_light.png", SONG_TOP))

    @Test fun theDefaultQualityIsNotSentAsAnOverride() {
        val got = mutableListOf<GetChoice>()
        render(song, false) { got += it }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Get").performClick()
        rule.onNodeWithText("CD quality").performClick()
        rule.onNodeWithText("YouTube").performClick()
        rule.onNodeWithText("Get").performClick()
        assertEquals(GetChoice(), got[0])
        assertEquals(GetChoice(format = SpotiFlacOutputFormat.FLAC_LOSSLESS, source = GetSource.YOUTUBE), got[1])
    }

    @Test fun anAlbumSaysHowManySongsItGets() {
        render(OptionsFor.Album(AddSamples.softMachines), false)
        rule.onNodeWithText("Get 2 songs").assertExists()
    }

    @Test fun anAlbumStartsFromTheWifiOnlySetting() {
        val got = mutableListOf<GetChoice>()
        render(OptionsFor.Album(AddSamples.softMachines), false, wifiDefault = true) { got += it }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Get 2 songs").performClick()
        rule.onNodeWithText("Wi-Fi", substring = true).performClick()
        rule.onNodeWithText("Get 2 songs").performClick()
        assertEquals(listOf(true, false), got.map { it.wifiOnly })
    }

    @Test fun choosingSongsAndEditionTakeWhatWasPickedAlong() {
        val asked = mutableListOf<Pair<String, GetChoice>>()
        render(OptionsFor.Album(AddSamples.harbourLights), false, choices = AlbumChoices(
            chosen = 6, edition = "Original · 9 songs", onChooseSongs = { asked += "songs" to it }, onEdition = { asked += "edition" to it },
        ))
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("6 of 9", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Get 6 songs").assertExists()
        rule.onNodeWithText("CD quality").performClick()
        rule.onNodeWithText("Choose songs").performClick()
        rule.onNodeWithText("Edition").performClick()
        val cd = GetChoice(format = SpotiFlacOutputFormat.FLAC_LOSSLESS)
        assertEquals(listOf("songs" to cd, "edition" to cd), asked)
    }

    @Test fun oneEditionHasNoEditionRow() {
        render(OptionsFor.Album(AddSamples.harbourLights), false, choices = AlbumChoices())
        rule.onNodeWithText("Edition").assertDoesNotExist()
        rule.onNodeWithText("All 9 songs", useUnmergedTree = true).assertExists()
    }

    private fun assertClose(delta: FigmaDelta) = assertTrue(delta.toString(), delta.raw < RAW_LIMIT && delta.smooth < SMOOTH_LIMIT)

    private companion object {
        const val SONG_TOP = 21
        const val ALBUM_TOP = 79
        const val BUTTON_END = 894
        const val RAW_LIMIT = 9.0
        const val SMOOTH_LIMIT = 4.5
    }
}
