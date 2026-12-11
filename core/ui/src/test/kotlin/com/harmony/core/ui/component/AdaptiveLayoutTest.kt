package com.harmony.core.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun `phone portrait is neither wide nor expanded`() {
        assertFalse(isWideWindowSize(widthDp = 393, heightDp = 852))
        assertFalse(isExpandedWindowSize(widthDp = 393, heightDp = 852))
    }

    @Test
    fun `phone landscape stays non-wide because height is under 480dp`() {
        assertFalse(isWideWindowSize(widthDp = 852, heightDp = 393))
        assertFalse(isExpandedWindowSize(widthDp = 852, heightDp = 393))
    }

    @Test
    fun `tablet portrait is wide but not expanded`() {
        assertTrue(isWideWindowSize(widthDp = 768, heightDp = 1024))
        assertFalse(isExpandedWindowSize(widthDp = 768, heightDp = 1024))
    }

    @Test
    fun `unfolded foldable and landscape tablet are both wide and expanded`() {
        assertTrue(isWideWindowSize(widthDp = 840, heightDp = 700))
        assertTrue(isExpandedWindowSize(widthDp = 840, heightDp = 700))

        assertTrue(isWideWindowSize(widthDp = 1180, heightDp = 820))
        assertTrue(isExpandedWindowSize(widthDp = 1180, heightDp = 820))
    }
}
