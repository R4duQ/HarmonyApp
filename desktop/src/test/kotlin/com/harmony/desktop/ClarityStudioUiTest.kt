package com.harmony.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import com.harmony.clarity.StudioPanel
import com.harmony.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.*

@OptIn(ExperimentalTestApi::class)
class ClarityStudioUiTest {
    private fun exercise(width: Int, height: Int, phone: Boolean) = runDesktopComposeUiTest(width,height) {
        mainClock.autoAdvance = false
        var state = ClarityStudio(recover=54f,tame=65f,bias=-12f,brighten=4f,boostDb=5f,aHz=98f,bHz=14100f)
        val frame = FloatArray(ClarityStudio.READOUT)
        if (com.harmony.desktop.dsp.WindowsClarity.available) {
            StudioProcessor(48000,2,1024).use { dsp ->
                repeat(48) { n ->
                    for (i in 0 until 1024) {
                        val t = (n*1024+i)*2*PI/48000
                        val x = (.17*sin(t*590)+.017*sin(t*739.41)+.08*sin(t*100)+.04*sin(t*8100)).toFloat()
                        dsp.pcm.putFloat(8*i,x).putFloat(8*i+4,x)
                    }
                    dsp.process(1024,state,true)
                }
                check(dsp.poll(frame))
            }
        }
        setContent {
            StudioPanel(state,true,!phone,phone,"test", {state=it},
                { frame[24] += 1600; frame.copyInto(it); true },{""},{},{})
        }
        fun settle() { mainClock.advanceTimeBy(110); waitForIdle() }
        fun click(tag: String) {
            onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
            settle()
        }
        settle()
        onNodeWithTag("studio_panel").assertExists()
        val dest = File(System.getProperty("screenshots.dir","build/screenshots"))
        dest.mkdirs()
        ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(),"png",File(dest,"clarity-$width.png"))
        click("studio_presets")
        click("studio_preset_Balanced")
        assertEquals(50f,state.recover,0f)
        assertEquals(50f,state.tame,0f)
        assertEquals(98f,state.aHz,0f)
        assertEquals(5f,state.boostDb,0f)
        val advanced = state
        click("studio_view")
        assertTrue(state.simple)
        click("studio_view")
        assertEquals(advanced,state)
        click("studio_bypass")
        assertTrue(state.bypass)
        click("studio_session")
        assertTrue(StudioSession.bypassed)
        click("studio_restore_session")
        assertFalse(StudioSession.bypassed)
        assertTrue(state.bypass)
        click("studio_bypass")
        click("studio_mode_Master")
        assertEquals(StudioMode.Master,state.mode)
        click("studio_info")
        onNodeWithTag("studio_realtime_Best").assertDoesNotExist()
        click("studio_mode_Standard")
        click("studio_realtime_Best")
        assertEquals(StudioQuality.Best,state.realtime)
        click("studio_info")
        click("studio_recover")
        onNodeWithTag("studio_number").performTextReplacement("175")
        settle()
        click("studio_accept")
        assertEquals(175f,state.recover,0f)
        click("studio_home")
        assertEquals(0f,state.recover,0f)
        click("studio_home")
        assertEquals(175f,state.recover,0f)
        click("studio_side")
        assertTrue(state.sidechain)
        click("studio_offsetms")
        onNodeWithTag("studio_number").performTextReplacement("-8,25")
        settle()
        click("studio_accept")
        assertEquals(-8.25f,state.offsetMs,0f)
        click("studio_a")
        onNodeWithTag("studio_number").performTextReplacement("17000")
        settle()
        click("studio_accept")
        assertTrue(state.aHz > state.bHz)
        click("studio_reset")
        assertFalse(state.sidechain)
        assertFalse(state.hasCorrection)
    }
    @Test fun desktop() = exercise(1024,840,false)
    @Test fun narrow() = exercise(390,844,true)

    @Test fun pointerKeyboardAndGraphGesturesUseTheSameControls() = runDesktopComposeUiTest(1024,900) {
        mainClock.autoAdvance = false
        var state = ClarityStudio(recover=50f)
        setContent { StudioPanel(state,true,true,false,"test",{state=it},{false},{""},{},{}) }
        fun settle() { mainClock.advanceTimeBy(110); waitForIdle() }
        fun click(tag: String) {
            onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
            settle()
        }
        settle()
        val recover = onNodeWithTag("studio_recover")
        recover.performMouseInput { moveTo(center); press(); moveBy(Offset(0f,-29f)); release() }
        settle()
        assertTrue("vertical drag", state.recover > 50f)
        val coarse = state.recover
        recover.performKeyInput { pressKey(Key.DirectionUp) }
        settle()
        assertEquals(coarse+1f,state.recover,0.001f)
        recover.performMouseInput { moveTo(center); scroll(-1f) }
        settle()
        assertEquals(coarse+2f,state.recover,0.001f)
        click("studio_mode_Master")
        recover.performMouseInput { moveTo(center); scroll(-1f) }
        settle()
        assertEquals(coarse+2.1f,state.recover,0.01f)
        val graph = onNodeWithTag("studio_graph")
        graph.performMouseInput { click(Offset(25f,80f)) }
        settle()
        onNodeWithText("±18 dB").assertExists()
        graph.performMouseInput { moveTo(center); scroll(-1f) }
        settle()
        onNodeWithText("±12 dB").assertExists()
        graph.performMouseInput {
            moveTo(Offset(51f,25f)); press()
            moveTo(Offset(width*0.75f,35f)); release()
        }
        settle()
        val a = state.aHz
        assertTrue(a > 2000f)
        graph.performMouseInput {
            moveTo(Offset(width-18f, height-32f)); press()
            moveTo(Offset(width*0.3f, height-32f)); release()
        }
        settle()
        assertTrue(state.aHz > state.bHz)
        assertEquals(a,state.aHz,0f)
        click("studio_mask")
        click("studio_expand")
        onNodeWithText("Compact").assertExists()
    }

    @Test fun reactsToExternalSessionBypassAndInitialUpdates() = runDesktopComposeUiTest(1024, 840) {
        mainClock.autoAdvance = false
        val external = androidx.compose.runtime.mutableStateOf(ClarityStudio(recover = 40f))
        val updates = mutableListOf<ClarityStudio>()
        setContent {
            StudioPanel(external.value, true, true, false, "test", { updates.add(it) }, { false }, { "" }, {}, {})
        }
        fun settle() { mainClock.advanceTimeBy(110); waitForIdle() }
        settle()
        onNodeWithTag("studio_restore_session").assertDoesNotExist()
        try {
            StudioSession.toggle()
            settle()
            onNodeWithTag("studio_restore_session").assertExists()
            StudioSession.toggle()
            settle()
            onNodeWithTag("studio_restore_session").assertDoesNotExist()
        } finally {
            if (StudioSession.bypassed) StudioSession.toggle()
        }

        // External update (e.g. Android OpenDocument result or async settings load) syncs into panel.
        external.value = ClarityStudio(recover = 40f, sidechain = true, sideFile = "content://ref/test.wav")
        settle()
        onNodeWithText("test.wav").assertExists()

        // Stale echoed value from before a rapid local edit must NOT roll back the panel.
        val before = external.value
        onNodeWithTag("studio_recover").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithTag("studio_number").performTextReplacement("120")
        settle()
        onNodeWithTag("studio_accept").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithTag("studio_recover").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        onNodeWithTag("studio_number").performTextReplacement("135")
        settle()
        onNodeWithTag("studio_accept").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        // Echo the first update while the second (135) is already shown locally.
        external.value = before.copy(recover = 120f)
        settle()
        onNodeWithText("135", substring = true).assertExists()
        assertEquals(135f, updates.last().recover, 0f)
    }
}
