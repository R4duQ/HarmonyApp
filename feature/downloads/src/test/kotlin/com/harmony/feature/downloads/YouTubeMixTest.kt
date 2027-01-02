package com.harmony.feature.downloads

import com.harmony.core.model.PlayerState
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeMixTest {
    @get:Rule val folder = TemporaryFolder()
    private val player = MutableStateFlow(PlayerState())
    private val audio = ByteArray(1_500_000) { (it * 31 + it / 999).toByte() }
    private val track = CatalogTrack("aaaaaaaaaaa", "Night Ferry", listOf("Mira Sol"), null, null, 91_000, CatalogKind.SONG, null, null)
    private val request by lazy {
        OnlineFetches.Request(track, null, YouTubeMix.KBPS, OnlineSongs.fileFor(folder.root, track.videoId, "m4a"))
    }

    private val web = object : YouTubeWeb {
        val links = mutableListOf<String>()
        val reads = mutableListOf<Long>()
        var onLink: (String) -> Unit = {}
        var status: (Long) -> Int = { 206 }
        var found = emptyList<YouTubeVideo>()
        override fun link(videoId: String): YouTubeWeb.Link {
            links += videoId
            onLink(videoId)
            return YouTubeWeb.Link(videoId, "https://audio/$videoId", 90_000, 1_000)
        }
        override fun search(track: CatalogTrack) = found
        override fun read(url: String, from: Long, to: Long): YouTubeWeb.Piece {
            reads += from
            val status = status(from)
            return if (status != 206) YouTubeWeb.Piece(status, 0, ByteArray(0))
            else YouTubeWeb.Piece(206, audio.size.toLong(), audio.copyOfRange(from.toInt(), minOf(to.toInt() + 1, audio.size)))
        }
    }
    private val spares = mutableListOf<String>()
    private var spareAudio = audio

    private fun TestScope.fetches() = OnlineFetches(backgroundScope, player, YouTubeMix(
        OnlineCache(folder.root), { setOf(track.videoId) }, { null },
        spare = { id ->
            spares += id
            File(folder.newFolder(), "spare.m4a").apply { writeBytes(spareAudio) }
        },
        web,
    )::download)

    private suspend fun OnlineFetches.play(progressive: Boolean = true) = get(request, OnlineFetches.Purpose.PLAY, progressive) {}
    private suspend fun OnlineFetches.preview() = get(request, OnlineFetches.Purpose.PREVIEW, progressive = false) {}
    private fun assertWhole() {
        assertArrayEquals(audio, request.target.readBytes())
        assertEquals(listOf(request.target.name), request.target.parentFile!!.list()!!.toList())
    }

    @Test fun startsAfterTheFirstPieceAndTheRestComesAtAListenersPace() = runTest {
        val outcome = fetches().play() as PrepareOutcome.Ready
        assertEquals("AAC", outcome.audio.codec)
        assertEquals(90_000L, outcome.audio.durationMs)
        assertEquals(0L, currentTime)
        assertFalse(request.target.exists())
        OnlineStreams.settle(request.target.path)
        assertWhole()
        // 64 KB, 192 KB, then 256 KB every four seconds.
        assertEquals(listOf(0L, 65_536L, 262_144L, 524_288L), web.reads.take(4))
        assertTrue("took $currentTime ms", currentTime in 15_000..25_000)
        assertEquals(1, web.links.size)
    }

    @Test fun aListenerWhoCatchesUpIsNotKeptWaiting() = runTest {
        val fetches = fetches()
        fetches.play()
        val song = OnlineSongs.song(track.videoId, "file://" + request.target.path, track.title, track.artist, "", 90_000)
        player.value = PlayerState(song, listOf(song), 0, positionMs = 80_000, isPlaying = true, isBuffering = true)
        OnlineStreams.settle(request.target.path)
        assertWhole()
        assertTrue("took $currentTime ms", currentTime < 1_000)
    }

    @Test fun aPreviewTakesTheStartAndATapPlaysItWithoutAskingAgain() = runTest {
        val fetches = fetches()
        assertEquals(YouTubeMix.START_READY, fetches.preview())
        assertEquals(262_144L, File(request.target.path + ".part").length())
        assertEquals(listOf(0L, 65_536L), web.reads)
        val before = web.reads.size
        assertTrue(fetches.play() is PrepareOutcome.Ready)
        assertEquals("played from what was there", before, web.reads.size)
        OnlineStreams.settle(request.target.path)
        assertEquals(1, web.links.size)
        assertWhole()
    }

    @Test fun anOldAddressIsAskedForOnceMore() = runTest {
        web.status = { from -> if (from == 524_288L && web.links.size == 1) 403 else 206 }
        fetches().play()
        OnlineStreams.settle(request.target.path)
        assertEquals(2, web.links.size)
        assertTrue(spares.isEmpty())
        assertWhole()
    }

    @Test fun aSongRefusedHalfWayGoesOnFromTheSpare() = runTest {
        web.status = { from -> if (from >= 524_288L) 403 else 206 }
        fetches().play()
        OnlineStreams.settle(request.target.path)
        assertEquals(2, web.links.size)
        assertEquals(listOf(track.videoId), spares)
        assertWhole()
    }

    @Test fun anotherFileNeverContinuesTheSongBeingHeard() = runTest {
        web.status = { from -> if (from >= 524_288L) 403 else 206 }
        spareAudio = audio.copyOf().also { it[100] = (it[100] + 1).toByte() }
        fetches().play()
        OnlineStreams.settle(request.target.path)
        assertFalse(request.target.exists())
        assertArrayEquals(audio.copyOf(524_288), File(request.target.path + ".part").readBytes())
    }

    @Test fun aPageTheExtractorCantReadAndAComputerGoStraightToTheSpare() = runTest {
        assertTrue(fetches().play(progressive = false) is PrepareOutcome.Ready)
        assertTrue(web.links.isEmpty())
        assertWhole()
        request.target.delete()
        web.onLink = { throw ParsingException("YouTube changed") }
        assertTrue(fetches().play() is PrepareOutcome.Ready)
        assertEquals(2, spares.size)
        assertWhole()
    }

    @Test fun whenYouTubeLimitsNothingElseIsAsked() = runTest {
        web.onLink = { throw SignInConfirmNotBotException("Sign in to confirm you're not a bot") }
        val outcome = fetches().play() as PrepareOutcome.TemporaryError
        assertTrue(outcome.blocksQueue)
        assertEquals(1, web.links.size)
        assertTrue(spares.isEmpty())

        web.onLink = {}
        web.status = { from -> if (from >= 524_288L) 429 else 206 }
        fetches().play()
        OnlineStreams.settle(request.target.path)
        assertEquals("not asked again and again", 1, web.reads.count { it == 524_288L })
        assertTrue(spares.isEmpty())
    }

    @Test fun anotherUploadOfTheSameRecordingTakesTheMissingOnesPlace() = runTest {
        web.onLink = { if (it == track.videoId) throw ContentNotAvailableException("gone") }
        assertEquals(PrepareOutcome.NotAvailable("not available on YouTube"), fetches().play())
        web.found = listOf(
            YouTubeVideo("bbbbbbbbbbb", "Night Ferry (Live)", "Mira Sol", 91_000),
            YouTubeVideo("ccccccccccc", "Mira Sol - Night Ferry (Official Audio)", "Some Label", 91_000),
        )
        assertTrue(fetches().play() is PrepareOutcome.Ready)
        assertEquals("ccccccccccc", web.links.last())
    }

    @Test fun aDroppedConnectionGoesOnWhereItWas() = runTest {
        var drops = 2
        web.status = { from -> if (from == 524_288L && drops-- > 0) throw IOException("dropped") else 206 }
        fetches().play()
        OnlineStreams.settle(request.target.path)
        assertWhole()
        assertEquals(1, web.links.size)
    }

    /** HARMONY_YOUTUBE_LIVE=1: the real YouTube, with the libraries the app ships. */
    @Test fun liveSongStartsAndComesWhole() = runBlocking {
        assumeTrue(System.getenv("HARMONY_YOUTUBE_LIVE") == "1")
        for (id in listOf("J7p4bzqLvCw", "Rgrt_8mXrK8")) {
            val started = System.nanoTime()
            val link = NewPipeWeb.link(id)
            val linked = System.nanoTime()
            val first = NewPipeWeb.read(link.url, 0, 65_535)
            println("LIVE $id link=${(linked - started) / 1_000_000} ms, sound=${(System.nanoTime() - started) / 1_000_000} ms, audioStart=${link.audioStart}, ${link.durationMs} ms, ${first.total} B")
            assertEquals(206, first.status)
            assertEquals(65_536, first.bytes.size)
            assertEquals("ftyp", String(first.bytes, 4, 4))
            // The music starts where the index ends.
            assertEquals("moof", String(first.bytes, link.audioStart.toInt() + 4, 4))
            delay(1_500)
        }
        val found = NewPipeWeb.search(CatalogTrack("aaaaaaaaaaa", "Blinding Lights", listOf("The Weeknd"), null, null, 202_000, CatalogKind.SONG, null, null))
        println("LIVE search ${found.take(3)}")
        assertTrue(found.isNotEmpty() && found.all { CatalogTrack.isVideoId(it.id) })
    }
}
