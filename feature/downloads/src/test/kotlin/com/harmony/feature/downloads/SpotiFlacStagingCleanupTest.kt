package com.harmony.feature.downloads

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotiFlacStagingCleanupTest {
    private val root: File = Files.createTempDirectory("staging").toFile()

    @After fun tearDown() { root.deleteRecursively() }

    private fun file(dir: File, name: String, text: String = "x") = File(dir.apply { mkdirs() }, name).apply { writeText(text) }

    @Test
    fun anImportedSongTakesItsReadyFolderWithIt() {
        val ready = File(root, "${SpotiFlacStaging.READY_PREFIX}job1")
        val song = file(ready, "Song.flac")
        SpotiFlacStaging.discardHandedOff(song)
        assertFalse(song.exists())
        assertFalse("the ready folder was left behind", ready.exists())
    }

    @Test
    fun theReadyFolderStaysWhileSomethingIsStillInIt() {
        val ready = File(root, "${SpotiFlacStaging.READY_PREFIX}job2")
        val flac = file(ready, "Song.flac")
        val mp3 = file(ready, "Song.mp3")
        SpotiFlacStaging.discardHandedOff(flac)
        assertTrue("a file still in use was removed with its folder", mp3.exists())
        SpotiFlacStaging.discardHandedOff(mp3)
        assertFalse(ready.exists())
    }

    @Test
    fun aFileFromElsewhereNeverTakesItsFolder() {
        val other = File(root, "soulseek")
        val song = file(other, "Song.flac")
        SpotiFlacStaging.discardHandedOff(song)
        assertFalse(song.exists())
        assertTrue("a folder that is not an import folder was removed", other.isDirectory)
    }

    @Test
    fun retryingTheSameSourceKeepsWhatItCanContinueFrom() {
        val job = File(root, "track")
        val partial = file(job, "Song.flac.partial", "half")
        val leftover = file(job, "provider.log")
        SpotiFlacStaging.clearForRetry(job, sameSource = true)
        assertTrue("the partial transfer was thrown away before asking the same source again", partial.exists())
        assertEquals("half", partial.readText())
        assertFalse(leftover.exists())
    }

    @Test
    fun anotherSourceStartsFromACleanFolder() {
        val job = File(root, "track")
        val partial = file(job, "Song.flac.partial", "half")
        val nested = file(File(job, "tmp"), "chunk")
        SpotiFlacStaging.clearForRetry(job, sameSource = false)
        assertFalse(partial.exists())
        assertFalse(nested.exists())
        assertTrue(job.isDirectory)
    }
}
