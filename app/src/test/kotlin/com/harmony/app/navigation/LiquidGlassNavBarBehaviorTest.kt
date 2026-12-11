package com.harmony.app.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class LiquidGlassNavBarBehaviorTest {

    @Test
    fun `3-button navigation uses compact bar height and keeps system inset`() {
        val standard = resolveAdaptiveNavBarMetrics(
            navBottomDp = 48.dp,
            tappableBottomDp = 48.dp,
            screenHeightDp = 800,
            screenWidthDp = 393,
        )
        assertEquals(SystemNavMode.BUTTONS, standard.mode)
        assertEquals(64.dp, standard.barHeight)
        assertEquals(48.dp, standard.bottomInset)

        val compact = resolveAdaptiveNavBarMetrics(
            navBottomDp = 48.dp,
            tappableBottomDp = 48.dp,
            screenHeightDp = 640,
            screenWidthDp = 360,
        )
        assertEquals(SystemNavMode.BUTTONS, compact.mode)
        assertEquals(60.dp, compact.barHeight)

        val tall = resolveAdaptiveNavBarMetrics(
            navBottomDp = 42.dp,
            tappableBottomDp = 42.dp,
            screenHeightDp = 915,
            screenWidthDp = 412,
        )
        assertEquals(SystemNavMode.BUTTONS, tall.mode)
        assertEquals(66.dp, tall.barHeight)
    }

    @Test
    fun `gesture pill navigation uses medium or tall bar height`() {
        val standard = resolveAdaptiveNavBarMetrics(
            navBottomDp = 24.dp,
            tappableBottomDp = 0.dp,
            screenHeightDp = 840,
            screenWidthDp = 393,
        )
        assertEquals(SystemNavMode.GESTURE_PILL, standard.mode)
        assertEquals(68.dp, standard.barHeight)
        assertEquals(24.dp, standard.bottomInset)

        val tall = resolveAdaptiveNavBarMetrics(
            navBottomDp = 20.dp,
            tappableBottomDp = 0.dp,
            screenHeightDp = 915,
            screenWidthDp = 412,
        )
        assertEquals(SystemNavMode.GESTURE_PILL, tall.mode)
        assertEquals(72.dp, tall.barHeight)
    }

    @Test
    fun `fullscreen swipe without gesture hint keeps minimum bottom clearance`() {
        val hiddenHint = resolveAdaptiveNavBarMetrics(
            navBottomDp = 0.dp,
            tappableBottomDp = 0.dp,
            screenHeightDp = 840,
            screenWidthDp = 393,
        )
        assertEquals(SystemNavMode.FULLSCREEN_SWIPE, hiddenHint.mode)
        assertEquals(68.dp, hiddenHint.barHeight)
        assertEquals(8.dp, hiddenHint.bottomInset)
    }

    @Test
    fun `glide to another tab selects hovered slot`() {
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 73f,
                endX = 195f,
                endSlot = 1.0f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        assertEquals(
            2,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 73f,
                endX = 320f,
                endSlot = 1.9f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        assertEquals(
            0,
            resolveSwipeTargetTab(
                startSelected = 2,
                startX = 320f,
                endX = 75f,
                endSlot = 0.1f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
    }

    @Test
    fun `short horizontal flick advances or rewinds adjacent tab`() {
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 50f,
                endX = 110f,
                endSlot = 0.35f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 2,
                startX = 340f,
                endX = 280f,
                endSlot = 1.65f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        // Clamped at edges
        assertEquals(
            0,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 90f,
                endX = 20f,
                endSlot = 0f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        assertEquals(
            2,
            resolveSwipeTargetTab(
                startSelected = 2,
                startX = 300f,
                endX = 370f,
                endSlot = 2f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
        // Below flick threshold stays put
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 1,
                startX = 196f,
                endX = 212f,
                endSlot = 1.1f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 48f,
            ),
        )
    }

    @Test
    fun `rtl flick direction mirrors tab step`() {
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 320f,
                endX = 250f,
                endSlot = 0.35f,
                tabCount = 3,
                isRtl = true,
                flickThresholdPx = 48f,
            ),
        )
        assertEquals(
            0,
            resolveSwipeTargetTab(
                startSelected = 1,
                startX = 200f,
                endX = 270f,
                endSlot = 0.7f,
                tabCount = 3,
                isRtl = true,
                flickThresholdPx = 48f,
            ),
        )
    }

    @Test
    fun `vertical rail swipe selects hovered or flicked destination and clamps bounds`() {
        // Glide down Listen (0) -> Add (2)
        assertEquals(
            2,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 50f,
                endX = 195f,
                endSlot = 1.9f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 44f,
            ),
        )
        // Quick downward flick Listen (0) -> Library (1)
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 50f,
                endX = 105f,
                endSlot = 0.35f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 44f,
            ),
        )
        // Quick upward flick Add (2) -> Library (1)
        assertEquals(
            1,
            resolveSwipeTargetTab(
                startSelected = 2,
                startX = 195f,
                endX = 140f,
                endSlot = 1.65f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 44f,
            ),
        )
        // Clamped at top (0)
        assertEquals(
            0,
            resolveSwipeTargetTab(
                startSelected = 0,
                startX = 50f,
                endX = 0f,
                endSlot = 0f,
                tabCount = 3,
                isRtl = false,
                flickThresholdPx = 44f,
            ),
        )
    }
}
