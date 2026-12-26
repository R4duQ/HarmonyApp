package com.harmony.feature.equalizer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.harmony.core.model.PeqBand
import com.harmony.core.model.PeqType
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.EqPresets
import com.harmony.core.model.EqSettings
import com.harmony.core.model.StudioMode
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.playback.EqOutput
import com.harmony.domain.playback.EqStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class EqualizerScreenTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleEq(
        enabled: Boolean = true,
        clarity: Boolean = true,
        auto: Boolean = true,
    ) = EqSettings(
        enabled = enabled,
        bandGainsDb = EqPresets.named("Rock") ?: listOf(4f, 3f, 1.5f, -1f, -2f, -1f, 1.5f, 3f, 4f, 4.5f),
        auto = auto,
        clarity = clarity,
        studio = ClarityStudio(recover = 58f, tame = 44f, boostDb = 1.5f, mode = StudioMode.Standard),
    )

    private fun sampleStatus(
        output: EqOutput = EqOutput.USB_DAC,
        sampleRate: Int = 96_000,
        bitPerfectAvailable: Boolean = true,
        bitPerfect: Boolean = false,
        outputName: String = "FiiO KA13",
    ) = EqStatus(
        output = output,
        sampleRate = sampleRate,
        bitPerfectAvailable = bitPerfectAvailable,
        bitPerfect = bitPerfect,
        outputName = outputName,
    )

    private fun sampleTelemetry(): LiveDspTelemetry = LiveDspTelemetry().apply {
        live = true
        preampDb = -1.4f
        val eq = sampleEq()
        for (i in effectiveGains.indices) {
            effectiveGains[i] = eq.bandGainsDb[i] + if (i in 2..4) -0.8f else if (i >= 7) 0.9f else 0.2f
        }
        val spectrum = floatArrayOf(
            0.72f, 0.85f, 0.90f, 0.82f, 0.70f, 0.64f, 0.58f, 0.52f,
            0.48f, 0.55f, 0.60f, 0.54f, 0.45f, 0.42f, 0.50f, 0.56f,
            0.48f, 0.40f, 0.36f, 0.44f, 0.49f, 0.42f, 0.35f, 0.30f,
            0.28f, 0.34f, 0.38f, 0.31f, 0.25f, 0.20f, 0.16f, 0.12f,
        )
        for (i in bars.indices) {
            bars[i] = spectrum.getOrElse(i) { 0.2f }
            peaks[i] = (bars[i] + 0.08f).coerceAtMost(0.98f)
        }
        frameTick.longValue = 1L
    }

    private fun saveScreenshot(name: String) {
        val dir = File("build/shots/eq").apply { mkdirs() }
        val root: View = rule.activity.window.decorView.rootView
        val w = root.width.coerceAtLeast(1)
        val h = root.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir, name).outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun settle() {
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
    }

    @Test
    fun fourSquareTilesFormTwoByTwoGrid() {
        rule.mainClock.autoAdvance = false
        val telemetry = sampleTelemetry()
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                EqualizerContent(
                    eq = sampleEq(),
                    status = sampleStatus(),
                    receiver = null,
                    onBack = {},
                    onSetEnabled = {},
                    onToggleEq = {},
                    onToggleAuto = {},
                    onBand = { _, _ -> },
                    onApplyPreset = {},
                    onFlat = {},
                    onSetBitPerfect = {},
                    onToggleClarity = {},
                    onClarityIntensity = {},
                    onClarityBalance = {},
                    onStudio = {},
                    telemetry = telemetry,
                )
            }
        }
        settle()

        val graphic = rule.onNodeWithTag(EqTile.GRAPHIC_EQ.tag).getUnclippedBoundsInRoot()
        val clarity = rule.onNodeWithTag(EqTile.CLARITY.tag).getUnclippedBoundsInRoot()
        val auto = rule.onNodeWithTag(EqTile.AUTO_LIVE.tag).getUnclippedBoundsInRoot()
        val output = rule.onNodeWithTag(EqTile.OUTPUT.tag).getUnclippedBoundsInRoot()

        // 2 top, 2 bottom
        assertEquals(graphic.top.value, clarity.top.value, 1.5f)
        assertEquals(auto.top.value, output.top.value, 1.5f)
        assertTrue("Bottom row should sit below top row", auto.top > graphic.bottom)

        // Left & right column alignment
        assertEquals(graphic.left.value, auto.left.value, 1.5f)
        assertEquals(clarity.left.value, output.left.value, 1.5f)
        assertTrue("Right column should sit to the right of left column", clarity.left > graphic.right)

        // Every tile is square
        for ((name, b) in listOf("graphic" to graphic, "clarity" to clarity, "auto" to auto, "output" to output)) {
            val w = b.right.value - b.left.value
            val h = b.bottom.value - b.top.value
            assertTrue("Tile $name should be square ($w x $h)", abs(w - h) <= 2f)
        }
    }

    @Test
    fun tappingEachTileOpensCenteredModalAndControlsWork() {
        rule.mainClock.autoAdvance = false
        val telemetry = sampleTelemetry()
        val eqState = mutableStateOf(sampleEq())
        var openedStudio = false

        rule.setContent {
            var eq by remember { eqState }
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                EqualizerContent(
                    eq = eq,
                    status = sampleStatus(),
                    receiver = null,
                    onBack = {},
                    onSetEnabled = { eq = eq.copy(enabled = it) },
                    onToggleEq = { eq = eq.copy(enabled = !eq.enabled) },
                    onToggleAuto = { eq = eq.copy(auto = !eq.auto, enabled = eq.enabled || !eq.auto) },
                    onBand = { i, g ->
                        val next = eq.bandGainsDb.toMutableList().also { it[i] = g }
                        eq = eq.copy(enabled = true, bandGainsDb = next)
                    },
                    onApplyPreset = { name -> EqPresets.named(name)?.let { eq = eq.copy(enabled = true, bandGainsDb = it) } },
                    onFlat = { eq = eq.copy(bandGainsDb = EqSettings.FLAT, preampDb = 0f) },
                    onSetBitPerfect = { eq = eq.copy(bitPerfectUsb = it) },
                    onToggleClarity = { eq = eq.copy(enabled = true, clarity = !(eq.enabled && eq.clarity)) },
                    onClarityIntensity = { eq = eq.copy(clarityIntensity = it) },
                    onClarityBalance = { eq = eq.copy(clarityBalance = it) },
                    onStudio = { eq = eq.copy(studio = it); openedStudio = true },
                    telemetry = telemetry,
                )
            }
        }
        settle()

        // Graphic EQ tile -> modal -> FLAT resets gains
        rule.onNodeWithTag(EqTile.GRAPHIC_EQ.tag).performClick()
        settle()
        rule.onNodeWithTag("eq_modal_window").assertIsDisplayed()
        val modal = rule.onNodeWithTag("eq_modal_window").getUnclippedBoundsInRoot()
        assertTrue("Modal should be centered horizontally", abs((modal.left.value + modal.right.value) / 2f - 393f / 2f) < 6f)
        rule.onNodeWithTag("eq_flat_btn").performClick()
        settle()
        assertEquals(EqSettings.FLAT, eqState.value.bandGainsDb)
        rule.onNodeWithTag("eq_modal_close").performClick()
        settle()

        // Clarity tile -> switch Classic -> toggle off
        rule.onNodeWithTag(EqTile.CLARITY.tag).performClick()
        settle()
        rule.onNodeWithTag("eq_modal_window").assertIsDisplayed()
        rule.onNodeWithTag("eq_clarity_mode_classic").performClick()
        settle()
        assertTrue(openedStudio)
        assertTrue(eqState.value.studio.classic)
        rule.onNodeWithTag("eq_clarity_switch").performClick()
        settle()
        assertFalse(eqState.value.clarity)
        rule.onNodeWithTag("eq_modal_close").performClick()
        settle()

        // Auto Live tile -> toggle off
        rule.onNodeWithTag(EqTile.AUTO_LIVE.tag).performClick()
        settle()
        rule.onNodeWithTag("eq_modal_window").assertIsDisplayed()
        rule.onNodeWithTag("eq_auto_switch").performClick()
        settle()
        assertFalse(eqState.value.auto)
        rule.onNodeWithTag("eq_modal_close").performClick()
        settle()

        // Output tile -> toggle Bit-perfect USB
        rule.onNodeWithTag(EqTile.OUTPUT.tag).performClick()
        settle()
        rule.onNodeWithTag("eq_modal_window").assertIsDisplayed()
        rule.onNodeWithTag("eq_bit_perfect_switch").performClick()
        settle()
        assertTrue(eqState.value.bitPerfectUsb)
        rule.onNodeWithTag("eq_modal_close").performClick()
        settle()
    }

    private fun renderShot(dark: Boolean, tile: EqTile?, filename: String) {
        rule.mainClock.autoAdvance = false
        val telemetry = sampleTelemetry()
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                EqualizerContent(
                    eq = sampleEq(),
                    status = sampleStatus(),
                    receiver = null,
                    onBack = {},
                    onSetEnabled = {},
                    onToggleEq = {},
                    onToggleAuto = {},
                    onBand = { _, _ -> },
                    onApplyPreset = {},
                    onFlat = {},
                    onSetBitPerfect = {},
                    onToggleClarity = {},
                    onClarityIntensity = {},
                    onClarityBalance = {},
                    onStudio = {},
                    telemetry = telemetry,
                    initialTile = tile,
                )
            }
        }
        settle()
        saveScreenshot(filename)
        assertTrue("Expected screenshot $filename", File("build/shots/eq", filename).isFile)
    }

    @Test fun shotGridDark() = renderShot(true, null, "eq-grid-dark.png")
    @Test fun shotGridLight() = renderShot(false, null, "eq-grid-light.png")
    @Test fun shotModalGraphicDark() = renderShot(true, EqTile.GRAPHIC_EQ, "eq-modal-graphic-dark.png")
    @Test fun shotModalClarityDark() = renderShot(true, EqTile.CLARITY, "eq-modal-clarity-dark.png")
    @Test fun shotModalAutoDark() = renderShot(true, EqTile.AUTO_LIVE, "eq-modal-auto-dark.png")
    @Test fun shotModalOutputDark() = renderShot(true, EqTile.OUTPUT, "eq-modal-output-dark.png")

    private val proEq = com.harmony.core.model.ProEq(
        on = true,
        bands = listOf(
            PeqBand(PeqType.LOW_SHELF, 105f, 5f, 0.7f),
            PeqBand(PeqType.PEAK, 1_000f, -4f, 1.4f),
            PeqBand(PeqType.PEAK, 3_200f, 3f, 2f),
            PeqBand(PeqType.HIGH_PASS, 25f),
        ),
    )

    private fun showPro(start: EqSettings, status: EqStatus = sampleStatus(), dark: Boolean = true, tile: EqTile? = EqTile.PRO): () -> EqSettings {
        val state = mutableStateOf(start)
        rule.mainClock.autoAdvance = false
        val telemetry = sampleTelemetry()
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                EqualizerContent(
                    eq = state.value,
                    status = status,
                    receiver = null,
                    onBack = {},
                    onSetEnabled = { state.value = state.value.copy(enabled = it) },
                    onToggleEq = {},
                    onToggleAuto = {},
                    onBand = { _, _ -> },
                    onApplyPreset = {},
                    onFlat = {},
                    onSetBitPerfect = {},
                    onToggleClarity = {},
                    onClarityIntensity = {},
                    onClarityBalance = {},
                    onStudio = {},
                    onPro = { state.value = state.value.copy(pro = it, enabled = state.value.enabled || it.on) },
                    telemetry = telemetry,
                    initialTile = tile,
                )
            }
        }
        settle()
        return { state.value }
    }

    @Test
    fun proBandsAreAddedDraggedAndRemoved() {
        val eq = showPro(sampleEq(enabled = false))
        rule.onNodeWithTag("eq_pro_add").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertTrue(eq().proActive)
        assertEquals(PeqBand(), eq().pro.bands.single())
        settle() // the new band is drawn on the frame after

        // 1 kHz sits at ln(50)/ln(1000) of the width; drag it up and to the right.
        rule.onNodeWithTag("eq_pro_graph", useUnmergedTree = true).performTouchInput {
            val from = Offset(width * (kotlin.math.ln(50f) / kotlin.math.ln(1000f)), height / 2f)
            swipe(from, from + Offset(width * 0.1f, -height * 0.2f), 200)
        }
        settle()
        val moved = eq().pro.bands.single()
        assertEquals(1_000f * Math.pow(1000.0, 0.1).toFloat(), moved.freqHz, 40f)
        assertEquals(6f, moved.gainDb, 0.3f)
        assertEquals(-moved.gainDb, eq().pro.effectivePreampDb, 0.02f)

        rule.onNodeWithTag("eq_pro_remove").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertTrue(eq().pro.bands.isEmpty())
    }

    @Test
    fun proRestsTheSlidersAndTheirSwitchTakesThemBack() {
        val eq = showPro(sampleEq().copy(pro = proEq), tile = EqTile.GRAPHIC_EQ)
        rule.onNodeWithTag("eq_graphic_switch").assertIsOff().performClick()
        settle()
        assertTrue(eq().enabled)
        assertFalse(eq().pro.on)
        assertEquals(proEq.bands, eq().pro.bands)
        assertTrue(eq().autoActive)
        rule.onNodeWithTag("eq_graphic_switch").assertIsOn()
    }

    @Test
    fun aPastedCurveReplacesTheBandsAndCanBeUndone() {
        val clipboard = rule.activity.getSystemService(android.content.ClipboardManager::class.java)
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("eq", "Preamp: -2 dB\nFilter 1: ON PK Fc 105 Hz Gain -2.3 dB Q 1.4"))
        val eq = showPro(sampleEq().copy(pro = proEq))
        rule.onNodeWithTag("eq_pro_paste").performSemanticsAction(SemanticsActions.OnClick)
        // Parsing runs off the main thread, outside the test clock.
        for (i in 0 until 100) {
            if (eq().pro.bands.size == 1) break
            Thread.sleep(20)
            settle()
        }
        settle()
        assertEquals(105f, eq().pro.bands.single().freqHz, 0f)
        rule.onNodeWithTag("eq_pro_undo").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(proEq, eq().pro)
    }

    @Test
    fun bitPerfectSaysTheBandsAreNotHeard() {
        showPro(sampleEq().copy(pro = proEq), sampleStatus(bitPerfect = true))
        rule.onNodeWithTag("eq_pro_bit_perfect", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("eq_pro_switch").assertIsOff()
    }

    @Test fun shotProDark() { showPro(sampleEq().copy(pro = proEq)); saveScreenshot("eq-modal-pro-dark.png") }
    @Test fun shotProLight() { showPro(sampleEq().copy(pro = proEq), dark = false); saveScreenshot("eq-modal-pro-light.png") }
    @Test fun shotProGrid() { showPro(sampleEq().copy(pro = proEq), tile = null)
        saveScreenshot("eq-grid-pro.png") }
}
