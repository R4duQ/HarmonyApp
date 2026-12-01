package com.harmony.feature.player.neu

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The elapsed time's clock: steady seconds from the player's half-second reports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NeuTimeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var reported by mutableLongStateOf(40_300L)
    private var playing by mutableStateOf(true)
    private var shown = 0L

    private fun show() {
        rule.mainClock.autoAdvance = false
        rule.setContent { shown = rememberPlayheadMs(reported, 191_000, playing, 1L, still = false) }
        rule.mainClock.advanceTimeBy(16); rule.waitForIdle()
    }

    /** Runs [ms] of playback in frames, the player reporting every 500 ms ([lag] behind the truth), and returns the seconds shown per frame. */
    private fun play(ms: Long, lag: (Int) -> Long = { 0L }): List<Pair<Long, Long>> {
        val start = rule.mainClock.currentTime
        val truthAtStart = reported
        val seen = mutableListOf<Pair<Long, Long>>()
        var nextReport = 500L
        var n = 0
        while (rule.mainClock.currentTime - start < ms) {
            rule.mainClock.advanceTimeBy(16)
            val t = rule.mainClock.currentTime - start
            if (t >= nextReport) { reported = truthAtStart + t - lag(n++); nextReport += 500 }
            rule.waitForIdle()
            seen += t to shown
        }
        return seen
    }

    @Test fun secondsTurnOverASecondApart() {
        show()
        val seen = play(6_000)
        val turns = seen.zipWithNext().filter { (a, b) -> b.second / 1000 != a.second / 1000 }.map { it.second.first }
        val gaps = turns.zipWithNext { a, b -> b - a }
        assertTrue("turns at $turns", gaps.size >= 4)
        gaps.forEach { assertEquals("turns at $turns", 1000.0, it.toDouble(), 32.0) }
    }

    @Test fun neverStepsBackForAStaleReport() {
        show()
        // The player's reports arrive up to 400 ms stale.
        val seen = play(4_000) { n -> if (n % 2 == 0) 400L else 0L }
        seen.zipWithNext().forEach { (a, b) -> assertTrue("$a then $b", b.second >= a.second) }
    }

    @Test fun aSeekMovesItAtOnce() {
        show()
        play(1_000)
        reported = 120_000
        // Two frames: the report is read, then shown.
        repeat(2) { rule.mainClock.advanceTimeBy(16); rule.waitForIdle() }
        assertTrue("shown $shown", shown in 120_000..120_050)
    }

    @Test fun pausedItShowsThePlayer() {
        show()
        play(1_000)
        playing = false
        reported = 41_250
        rule.mainClock.advanceTimeBy(16); rule.waitForIdle()
        assertEquals(41_250L, shown)
    }
}
