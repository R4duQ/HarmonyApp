package com.harmony.desktop.library

import com.harmony.desktop.PlayStat
import com.harmony.desktop.player.Art
import com.harmony.desktop.ui.ImageLoader
import com.harmony.desktop.ui.LibraryIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The library with drives that come and go, files that can't be read, and a great many songs. */
class LibraryStabilityTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun song(f: File) = LocalTrack(f.path, f.nameWithoutExtension, "Artist", "Album", modified = f.lastModified())
    private fun folder(name: String, vararg songs: String) = File(tmp.root, name).apply { mkdirs(); songs.forEach { File(this, it).writeText("x") } }

    @Test fun `songs on a drive that is unplugged now stay in the library`() {
        val here = folder("music", "a.mp3")
        val usb = File(tmp.root, "usb")
        val known = listOf(song(File(usb, "b.mp3")), song(File(usb, "live/c.mp3")), song(File(tmp.root, "usb2/other.mp3"))).associateBy { it.path }
        val found = LibraryScanner(::song).scan(listOf(here, usb), known)
        assertEquals(setOf("a", "b", "c"), found.map { it.title }.toSet())
    }

    @Test fun `songs of a folder taken off the list, or deleted from one that is there, go`() {
        val here = folder("music", "a.mp3")
        val removed = folder("removed", "b.mp3")
        val known = listOf(song(File(removed, "b.mp3")), song(File(here, "deleted.mp3"))).associateBy { it.path }
        assertEquals(listOf("a"), LibraryScanner(::song).scan(listOf(here), known).map { it.title })
    }

    @Test fun `a changed song that can't be read just now keeps what was known`() {
        val here = folder("music", "a.mp3")
        val f = File(here, "a.mp3")
        val known = mapOf(f.absolutePath to song(f).copy(title = "Known", modified = 1))
        assertEquals("Known", LibraryScanner { null }.scan(listOf(here), known).single().title)
    }

    @Test fun `a scroll past a hundred covers starts a few ffmpegs at a time, and never twice for a broken one`() = runBlocking {
        val now = AtomicInteger()
        val most = AtomicInteger()
        val started = AtomicInteger()
        val covers = CoverCache(tmp.root) {
            started.incrementAndGet()
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            Thread.sleep(20)
            now.decrementAndGet()
            File(tmp.root, "no-such-ffmpeg").path
        }
        val loader = ImageLoader(covers)
        val arts = List(100) { Art.Local(LocalTrack("/m/$it.flac", "t", "Artist", "Album $it", hasCover = true)) }
        arts.map { async(Dispatchers.Default) { loader.load(it) } }.awaitAll().forEach { assertNull(it) }
        assertTrue("${most.get()} at once", most.get() in 1..4)
        arts.map { async(Dispatchers.Default) { loader.load(it) } }.awaitAll()
        assertEquals(100, started.get())
        assertTrue(loader.retryInMs(arts[0]) > 60_000)
    }

    @Test fun `twenty thousand songs are grouped and searched in time for typing`() {
        val tracks = List(20_000) { i ->
            LocalTrack("/m/$i.flac", "Song number $i (feat. Guest ${i % 300})", "Artist ${i % 900}", "Album ${i % 2_000}", genre = listOf("Rock", "Pop", "Jazz")[i % 3], durationMs = 200_000, modified = i.toLong())
        }
        val stats = tracks.filterIndexed { i, _ -> i % 7 == 0 }.associate { it.path to PlayStat(3, 1L) }
        LibraryIndex(tracks.take(2_000), stats) // Warm: the first run compiles.
        val t0 = System.nanoTime()
        val index = LibraryIndex(tracks, stats)
        val built = (System.nanoTime() - t0) / 1_000_000
        assertEquals(20_000, index.tracks.size)
        assertTrue("grouping took $built ms", built < 3_000)
        val t1 = System.nanoTime()
        repeat(10) { n -> index.tracks.filter { it.title.contains("number $n", true) || it.artist.contains("number $n", true) || it.album.contains("number $n", true) } }
        val each = (System.nanoTime() - t1) / 10_000_000
        assertTrue("a filter took $each ms", each < 100)
    }
}
