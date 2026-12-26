package com.harmony.playback.service.connect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoneSongsTest {
    @Test fun onlyASongWhoseFileIsGoneIsSkippedAndOnlyOnceUntilSomethingPlays() {
        val songs = GoneSongs()
        assertFalse("a song that is there but wouldn't play is not skipped", songs.skip("a"))
        songs.missing("a")
        songs.missing("b")
        assertTrue(songs.skip("a"))
        assertTrue(songs.skip("b"))
        assertFalse("a repeating queue of missing songs must stop", songs.skip("a"))
        songs.played()
        assertTrue(songs.skip("a"))
        songs.found("a")
        songs.played()
        assertFalse(songs.skip("a"))
    }
}
