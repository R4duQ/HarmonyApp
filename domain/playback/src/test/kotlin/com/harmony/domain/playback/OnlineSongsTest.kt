package com.harmony.domain.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OnlineSongsTest {
    @Test
    fun keysIdsAndFilesRoundTrip() {
        val file = OnlineSongs.fileFor(File("/data/user/0/app/cache"), "ZrOKjDZOtkA")
        assertEquals("/data/user/0/app/cache/online-mix/ZrOKjDZOtkA.flac", file.invariantSeparatorsPath)
        val uri = "file://" + file.invariantSeparatorsPath
        assertEquals("ytm:ZrOKjDZOtkA", OnlineSongs.keyOf(uri))
        val song = OnlineSongs.song("ZrOKjDZOtkA", uri, "Wonderwall", "Oasis", "", 259_000, 44_100, 16)
        assertTrue(song.id < 0)
        assertEquals(OnlineSongs.idFor("ytm:ZrOKjDZOtkA"), song.id)
        assertTrue(OnlineSongs.isOnline(song))
    }

    @Test
    fun neverMistakenForALibraryOrAComputersSong() {
        val online = OnlineSongs.idFor("ytm:ZrOKjDZOtkA")
        assertTrue(online != RemoteSongs.idFor("pc:desk:ZrOKjDZOtkA"))
        assertFalse(RemoteSongs.isRemoteKey("ytm:ZrOKjDZOtkA"))
        assertNull(RemoteSongs.keyOf("file:///cache/online-mix/ZrOKjDZOtkA.flac"))
        assertNull(OnlineSongs.keyOf("content://media/external/audio/media/12"))
        assertNull(OnlineSongs.keyOf(RemoteSongs.uriFor("pc:desk:7")))
        // Only a file of the online cache, with a real video id.
        assertNull(OnlineSongs.keyOf("file:///sdcard/Music/online-mix/../x.flac"))
        assertNull(OnlineSongs.videoIdOf("ytm:../../etc"))
    }

    @Test
    fun serverQualityAndLegacyFilesHaveIndependentAddressesAndTheSameQueueKey() {
        val root = java.nio.file.Files.createTempDirectory("online").toFile()
        try {
            val id = "vid00000001"
            val first = OnlineSongs.mp3File(root, id, "1234567890abcdef", 256)
            val second = OnlineSongs.mp3File(root, id, "1234567890abcdef", 320)
            first.parentFile!!.mkdirs()
            first.writeBytes(byteArrayOf(1))
            val uri = "file://" + first.invariantSeparatorsPath
            assertEquals(256, OnlineSongs.mp3Bitrate(uri))
            assertEquals(OnlineSongs.keyFor(id), OnlineSongs.keyOf(uri))
            assertEquals(OnlineSongs.keyOf(uri), OnlineSongs.keyOf(second.invariantSeparatorsPath))
            assertEquals(first, OnlineSongs.preparedFile(root, id))
            assertEquals(second, OnlineSongs.preparedFile(root, id, second.name))
            assertEquals(first, OnlineSongs.preparedFile(root, id, "../" + second.name))
            assertNull(OnlineSongs.keyOf(uri + ".part"))
            assertNull(OnlineSongs.keyOf(uri.replace("256", "128")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aYouTubeM4aIsTheSameSongAndTheLosslessFileComesFirst() {
        val root = java.nio.file.Files.createTempDirectory("online").toFile()
        try {
            val m4a = OnlineSongs.fileFor(root, "ZrOKjDZOtkA", "m4a").apply { parentFile.mkdirs(); writeText("a") }
            assertEquals("ytm:ZrOKjDZOtkA", OnlineSongs.keyOf("file://" + m4a.invariantSeparatorsPath))
            assertEquals(m4a, OnlineSongs.preparedFile(root, "ZrOKjDZOtkA"))
            val flac = OnlineSongs.fileFor(root, "ZrOKjDZOtkA").apply { writeText("b") }
            assertEquals(flac, OnlineSongs.preparedFile(root, "ZrOKjDZOtkA"))
        } finally {
            root.deleteRecursively()
        }
    }
}
