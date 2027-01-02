package com.harmony.domain.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.concurrent.thread

class OnlineStreamsTest {
    @get:Rule val folder = TemporaryFolder()
    private val song = ByteArray(5_000) { (it * 31).toByte() }
    private val part get() = File(folder.root, "source.140.m4a.part")
    private val done get() = File(folder.root, "source.140.m4a")
    private fun stream() = OnlineStreams.Stream { folder.root.listFiles()!!.firstOrNull() }

    private fun StreamReader.rest(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(700)
        while (true) { val n = read(buffer, 0, buffer.size); if (n < 0) return out.toByteArray(); out.write(buffer, 0, n) }
    }

    @Test fun aSongIsReadWhileItComes() {
        val stream = stream()
        thread {
            for (piece in song.toList().chunked(1_000)) { Thread.sleep(30); part.appendBytes(piece.toByteArray()) }
            // Not renamed here: Windows does not rename a file being read.
            stream.whole = done
        }
        val reader = StreamReader(stream)
        reader.open(0)
        assertArrayEquals(song, reader.rest())
        reader.close()
    }

    @Test fun aRenamedDownloadIsTheSameOne() {
        val stream = stream()
        part.writeBytes(song.copyOf(2_000))
        val reader = StreamReader(stream)
        reader.open(0)
        assertEquals(500, reader.read(ByteArray(500), 0, 500))
        reader.close()
        part.appendBytes(song.copyOfRange(2_000, 5_000))
        assertTrue(part.renameTo(done))
        stream.whole = done
        reader.open(4_000)
        assertArrayEquals(song.copyOfRange(4_000, 5_000), reader.rest())
        assertEquals(5_000L, reader.length)
        reader.close()
    }

    @Test fun aStoppedDownloadPlaysWhatCameThenSaysSo() {
        val stream = stream()
        part.writeBytes(song.copyOf(1_000))
        stream.over = true
        val reader = StreamReader(stream)
        reader.open(400)
        assertEquals(600, reader.read(ByteArray(900), 0, 900))
        assertThrows(IOException::class.java) { reader.read(ByteArray(900), 0, 900) }
        reader.close()
    }

    @Test fun anotherFileIsNotTakenForTheSameOne() {
        val stream = stream()
        part.writeBytes(song.copyOf(1_000))
        val reader = StreamReader(stream)
        reader.open(0)
        reader.read(ByteArray(1_000), 0, 1_000)
        stream.whole = File(folder.root, "source.251.webm").apply { writeBytes(song) }
        assertThrows(IOException::class.java) { reader.read(ByteArray(900), 0, 900) }
        reader.close()
    }

    @Test fun waitingEndsWhenThePlayerLetsGo() {
        var thrown: Throwable? = null
        val waiting = thread { thrown = runCatching { StreamReader(stream()).apply { open(0) }.read(ByteArray(1), 0, 1) }.exceptionOrNull() }
        Thread.sleep(100)
        waiting.interrupt()
        waiting.join(2_000)
        assertTrue("$thrown", thrown is InterruptedIOException)
    }

    @Test fun aThirdDownloadCannotEvictEitherActiveReader() {
        val (a, b, c) = List(3) { stream() }
        OnlineStreams.put("/a", a)
        OnlineStreams.put("/b", b)
        OnlineStreams.put("/c", c)
        assertEquals(a, OnlineStreams.get("/a"))
        OnlineStreams.finish("/a", a)
        assertEquals(b, OnlineStreams.get("/b"))
        assertEquals(null, OnlineStreams.get("/a"))
        val replacement = stream()
        OnlineStreams.put("/b", replacement)
        OnlineStreams.finish("/b", b)
        assertEquals(replacement, OnlineStreams.get("/b"))
        OnlineStreams.finish("/b", replacement)
        OnlineStreams.finish("/c", c)
    }
}
