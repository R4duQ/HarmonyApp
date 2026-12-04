package com.harmony.desktop

import com.harmony.desktop.ui.agoText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ListenHistoryTest {
    private val dir = createTempDir("harmony-history")

    @Test
    fun newestFirstOncePerSongAndKept() {
        var now = 1_000L
        val file = File(dir, "history.json")
        val h = ListenHistory(file) { now }
        h.record(Listened("One", "A", "X", 1000, path = "C:\\one.flac", at = 0))
        now = 2_000
        h.record(Listened("Two", "B", "Y", 1000, phone = "Pixel", phoneSongId = 7, at = 0))
        now = 3_000
        h.record(Listened("One", "A", "X", 1000, path = "C:\\one.flac", at = 0))
        assertEquals(listOf("One" to 3_000L, "Two" to 2_000L), h.entries.value.map { it.title to it.at })
        // The same song played on the phone is its own entry, matched by title and artist.
        h.record(Listened("two", "b", "Y", 1000, phone = "Pixel", at = 4_000))
        assertEquals(2, h.entries.value.size)
        h.flush()
        val again = ListenHistory(file) { now }
        assertEquals(h.entries.value, again.entries.value)
        again.clear()
        again.flush()
        assertTrue(again.entries.value.isEmpty())
        assertTrue(ListenHistory(file).entries.value.isEmpty())
    }

    @Test
    fun keepsTheLatestOnly() {
        val h = ListenHistory(File(dir, "many.json"))
        repeat(ListenHistory.MAX + 20) { h.record(Listened("S$it", "A", "", 0, path = "p$it", at = it + 1L)) }
        assertEquals(ListenHistory.MAX, h.entries.value.size)
        assertEquals("S${ListenHistory.MAX + 19}", h.entries.value.first().title)
    }

    @Test
    fun ago() {
        val now = 10L * 24 * 3_600_000
        assertEquals("Just now", agoText(now - 20_000, now))
        assertEquals("12 min ago", agoText(now - 12 * 60_000, now))
        assertEquals("3 h ago", agoText(now - 3 * 3_600_000, now))
        assertEquals("Yesterday", agoText(now - 30 * 3_600_000, now))
        assertEquals("4 days ago", agoText(now - 4 * 24 * 3_600_000, now))
    }
}
