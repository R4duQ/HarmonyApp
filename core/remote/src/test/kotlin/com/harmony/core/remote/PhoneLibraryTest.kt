package com.harmony.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The phone's library for a linked computer: its format, its version, fetching it, and playing from it. */
class PhoneLibraryTest {
    private val closers = mutableListOf<AutoCloseable>()
    @After fun tearDown() = closers.asReversed().forEach { runCatching { it.close() } }

    private fun song(id: Long, title: String = "Song $id", art: Boolean = true) = LibrarySong(
        id, title, "Artist ${id % 7}", "Album ${id % 40}", if (id % 3 == 0L) "Various" else null, id % 40,
        180_000 + id, (id % 12).toInt() + 1, if (id % 2 == 0L) 1 else null, 2000 + (id % 25).toInt(), art, if (id % 2 == 0L) "FLAC 16/44.1" else null,
    )

    @Test fun theLibraryRoundTripsWithEverythingTheComputerShows() {
        val lib = PhoneLibrary("v1", listOf(song(1), song(2, "$$$ (feat. Normani) — „ăîșț”", art = false), song(3)))
        assertEquals(lib, PhoneLibrary.fromJson(lib.toJson()))
    }

    @Test fun aBigLibraryStaysSmallOnTheWire() {
        val lib = PhoneLibrary("v", List(10_000) { song(it.toLong()) })
        val bytes = lib.toJson().toByteArray().size
        assertTrue("10,000 songs in $bytes bytes", bytes < 1_500_000)
        assertEquals(10_000, PhoneLibrary.fromJson(lib.toJson())!!.songs.size)
    }

    @Test fun theVersionChangesWithAnyChangeThatShows() {
        val a = List(50) { song(it.toLong()) }
        val v = PhoneLibrary.versionOf(a)
        assertEquals(v, PhoneLibrary.versionOf(a.map { it.copy() }))
        assertNotEquals("a song added", v, PhoneLibrary.versionOf(a + song(99)))
        assertNotEquals("a song removed", v, PhoneLibrary.versionOf(a.drop(1)))
        assertNotEquals("re-tagged", v, PhoneLibrary.versionOf(a.mapIndexed { i, s -> if (i == 7) s.copy(title = "New") else s }))
        assertNotEquals("a cover found", v, PhoneLibrary.versionOf(a.mapIndexed { i, s -> if (i == 3) s.copy(hasArt = !s.hasArt) else s }))
    }

    @Test fun theComputerFetchesTheLibraryFromThePhone() {
        val lib = PhoneLibrary("v7", List(3_000) { song(it.toLong()) })
        val body = lib.toJson()
        val phone = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/library" && req.query["t"] == "secret") HttpResponse.json(body) else HttpResponse.text(403, "no")
        }.start().also { closers += it }
        val got = LibraryFetch.get("http://127.0.0.1:${phone.boundPort}/library?t=secret")
        assertEquals(lib, got)
        try {
            LibraryFetch.get("http://127.0.0.1:${phone.boundPort}/library?t=wrong")
            fail("fetched without the secret")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("403"))
        }
    }

    @Test fun theOfferRidesWithWhatThePhonePlaysAndNamesEachCover() {
        val offer = LibraryOffer("v7", "http://10.0.0.5:4000/library?t=s", "http://10.0.0.5:4000/libart/{id}?t=s")
        val np = PhoneNowPlaying("Pixel", null, 0, 0, false, library = offer)
        assertEquals(offer, PhoneNowPlaying.fromJson(np.toJson())!!.library)
        assertEquals("http://10.0.0.5:4000/libart/42?t=s", offer.artUrl(42))
        assertNull("older phones offer none", PhoneNowPlaying.fromJson(np.copy(library = null).toJson())!!.library)
    }

    @Test fun playingFromTheLibraryCarriesTheSongsAndWhereToStart() {
        val links = PhoneLinks()
        links.state("tok", PhoneNowPlaying("Pixel", null, 0, 0, false))
        val mark = links.commands("tok", -1, 0).latest
        links.send(LinkAction.PLAY_SONGS, songIds = listOf(5, 6, 7), index = 1)
        links.send(LinkAction.PLAY_NEXT, songIds = listOf(9))
        val got = LinkCommands.fromJson(links.commands("tok", mark, 0).toJson())!!.commands
        assertEquals(LinkAction.PLAY_SONGS, got[0].action)
        assertEquals(listOf(5L, 6L, 7L), got[0].songIds)
        assertEquals(1, got[0].index)
        assertEquals(listOf(9L), got[1].songIds)
    }

    @Test fun aPhoneThatDoesNotKnowAnActionSkipsIt() {
        val json = """{"latest":3,"commands":[{"seq":2,"action":"teleport"},{"seq":3,"action":"pause"}]}"""
        assertEquals(listOf(LinkAction.PAUSE), LinkCommands.fromJson(json)!!.commands.map { it.action })
    }
}
