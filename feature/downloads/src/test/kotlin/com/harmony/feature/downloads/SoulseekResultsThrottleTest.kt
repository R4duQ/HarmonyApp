package com.harmony.feature.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoulseekResultsThrottleTest {
    @Test
    fun theFirstAnswerShowsAtOnce() {
        assertTrue(SoulseekResultsThrottle(250).offer(now = 1_000))
    }

    @Test
    fun aBurstOfAnswersRedrawsTheListOncePerInterval() {
        val throttle = SoulseekResultsThrottle(250)
        val published = (0 until 1_000).count { i -> throttle.offer(now = 1_000L + i) } // 1 000 peers in one second
        assertEquals(4, published)
    }

    @Test
    fun aHeldBackAnswerIsShownByTheNextPoll() {
        val throttle = SoulseekResultsThrottle(250)
        assertTrue(throttle.offer(1_000))
        assertFalse(throttle.offer(1_100))
        assertTrue("the last answer would never be shown", throttle.flush(1_350))
        assertFalse("nothing new since, nothing to redraw", throttle.flush(1_700))
    }

    @Test
    fun aPollWithNothingHeldBackDoesNothing() {
        val throttle = SoulseekResultsThrottle(250)
        assertFalse(throttle.flush(1_000))
        assertTrue(throttle.offer(1_000))
        assertFalse(throttle.flush(1_350))
    }
}
