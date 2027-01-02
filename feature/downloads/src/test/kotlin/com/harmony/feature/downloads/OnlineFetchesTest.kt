package com.harmony.feature.downloads

import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.model.PlayerState
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import com.harmony.domain.playback.StreamReader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Each simulated 100 ms of network time supplies one second of MP3. */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineFetchesTest {
    @get:Rule val folder = TemporaryFolder()
    private val player = MutableStateFlow(PlayerState())
    private val server = OnlineMixServer.parse("127.0.0.1:8765/" + "a".repeat(64) + "/" + "f".repeat(32))!!
    private val starts = mutableListOf<String>()
    private val finished = mutableListOf<String>()
    private val drops = ArrayDeque<Int>()
    private val bytes = ByteArray(32_000) { (it * 31).toByte() }
    private val a by lazy { request("aaaaaaaaaaa") }
    private val b by lazy { request("bbbbbbbbbbb") }
    private val c by lazy { request("ccccccccccc") }

    private fun request(id: String): OnlineFetches.Request {
        val track = CatalogTrack(id, "Song $id", listOf("Mira Sol"), null, null, 20_000, CatalogKind.SONG, null, null)
        val file = OnlineSongs.mp3File(folder.root, id, server.cacheId, 256)
        file.parentFile!!.mkdirs()
        return OnlineFetches.Request(track, server, 256, file)
    }

    private fun song(request: OnlineFetches.Request) = OnlineSongs.song(
        request.track.videoId, "file://" + request.target.path, request.track.title, request.track.artist, "", 20_000,
    )

    private fun TestScope.fetches(receiveChunk: suspend () -> Unit = { delay(100) }) = OnlineFetches(backgroundScope, player) { fetch ->
        val request = fetch.request
        val id = request.track.videoId.take(1)
        val file = fetch.part
        val audio = PreparedAudio(request.target.path, "MP3", null, 44_100, 20_000, bytes.size * 20L, "Python")
        starts += "$id:${file.length() / bytes.size}"
        val drop = drops.removeFirstOrNull() ?: Int.MAX_VALUE
        var pieces = 0
        while (file.length() < audio.sizeBytes) {
            if (pieces++ == drop) return@OnlineFetches PrepareOutcome.TemporaryError("connection dropped")
            receiveChunk()
            fetch.awaitBandwidth()
            file.appendBytes(bytes)
            fetch.received(audio, file.length(), 0)
        }
        check(file.renameTo(request.target))
        fetch.stream.whole = request.target
        finished += id
        PrepareOutcome.Ready(audio)
    }

    private suspend fun OnlineFetches.play(request: OnlineFetches.Request) =
        get(request, OnlineFetches.Purpose.PLAY, progressive = true) {}

    private suspend fun OnlineFetches.next(request: OnlineFetches.Request) =
        get(request, OnlineFetches.Purpose.NEXT, progressive = true) {}

    private suspend fun OnlineFetches.preview(request: OnlineFetches.Request) =
        get(request, OnlineFetches.Purpose.PREVIEW, progressive = false) {}

    @Test fun startsBeforeTheEndAndKeepsDownloadingAfterReturn() = runTest {
        val fetches = fetches()
        val outcome = fetches.play(a) as PrepareOutcome.Ready
        assertEquals("MP3", outcome.audio.codec)
        assertFalse(a.target.exists())
        val stream = OnlineStreams.get(a.target.path)!!
        val reader = StreamReader(stream)
        reader.open(0)
        assertEquals(outcome.audio.sizeBytes, reader.length)
        val first = ByteArray(bytes.size)
        assertEquals(first.size, reader.read(first, 0, first.size))
        assertArrayEquals(bytes, first)
        reader.close()
        advanceTimeBy(2100)
        assertTrue(stream.over)
        assertEquals(a.target, stream.whole)
        assertNull(OnlineStreams.get(a.target.path))
    }

    @Test fun nextIsPlayableBeforeTheEndOfEitherDownloadAndYieldsOnBufferingOrSeek() = runTest {
        val fetches = fetches()
        fetches.play(a)
        player.value = PlayerState(song(a), listOf(song(a)), 0, isPlaying = true)
        val next = async { fetches.next(b) }
        advanceTimeBy(500)
        assertEquals(listOf("a:0"), starts)
        advanceTimeBy(500)
        assertTrue(next.await() is PrepareOutcome.Ready)
        assertTrue("current and next overlap", finished.isEmpty())
        val stream = OnlineStreams.get(b.target.path)!!
        val initial = stream.file()!!.length()
        player.value = player.value.copy(queue = listOf(song(a), song(b)), isBuffering = true)
        advanceTimeBy(200)
        assertEquals(initial, stream.file()!!.length())
        player.value = player.value.copy(isBuffering = false, positionMs = 12_000)
        advanceTimeBy(300)
        assertEquals(initial, stream.file()!!.length())
        assertTrue(OnlineStreams.get(a.target.path)!!.file()!!.length() > initial)
        advanceTimeBy(500)
        assertEquals(listOf("a"), finished)
        assertTrue(stream.file()!!.length() > initial)
        advanceTimeBy(2500)
        assertEquals(listOf("a", "b"), finished)
    }

    @Test fun twoTracksShareALimitedLinkWithoutRunningOutAtTheTransition() = runTest {
        // Both downloads share 32,000 bytes every 650 ms (~394 kbps total).
        val link = Mutex()
        val fetches = fetches { link.withLock { delay(650) } }
        val first = song(a)
        val second = song(b)
        assertTrue(fetches.play(a) is PrepareOutcome.Ready)
        player.value = PlayerState(first, listOf(first), 0, isPlaying = true)
        val next = async { fetches.next(b) }
        var readyAt: Long? = null
        for ((index, request) in listOf(a, b).withIndex()) {
            if (index == 1) {
                assertTrue("the next track was prepared during playback", next.isCompleted)
                assertTrue(next.await() is PrepareOutcome.Ready)
                assertTrue("the handoff uses a growing file", !b.target.exists())
                player.value = PlayerState(second, listOf(first, second), 1, isPlaying = true)
            }
            repeat(200) { step ->
                val position = step * 100L
                val available = OnlineStreams.get(request.target.path)?.file() ?: request.target
                val loaded = available.length() * 8 / request.bitrate
                assertTrue("track $index at $position ms only had $loaded ms", loaded >= position + 100)
                player.value = player.value.copy(positionMs = position)
                advanceTimeBy(100)
                runCurrent()
                if (readyAt == null && next.isCompleted) {
                    readyAt = position + 100
                    player.value = player.value.copy(queue = listOf(first, second))
                }
            }
        }
        assertTrue("the next track had at least a second to spare", (readyAt ?: Long.MAX_VALUE) <= 19_000L)
        assertEquals(listOf("a:0", "b:0"), starts)
        assertEquals(listOf("a", "b"), finished)
    }

    @Test fun onlyOneServerSongIsQueuedAheadAndNextStartsWithoutAnotherRequest() = runTest {
        val fetches = fetches()
        fetches.play(a)
        player.value = PlayerState(song(a), listOf(song(a)), 0, isPlaying = true)
        fetches.next(b)
        player.value = player.value.copy(queue = listOf(song(a), song(b)))
        val later = async { fetches.next(c) }
        advanceTimeBy(4000)
        assertFalse(later.isCompleted)
        assertTrue(b.target.isFile)
        player.value = player.value.copy(currentSong = song(b), queueIndex = 1)
        assertTrue(later.await() is PrepareOutcome.Ready)
        assertEquals(listOf("a:0", "b:0", "c:0"), starts)
        advanceTimeBy(2500)
    }

    @Test fun aDroppedConnectionResumesTheSameBytes() = runTest {
        drops += 5
        val fetches = fetches()
        fetches.play(a)
        advanceTimeBy(5000)
        assertEquals(listOf("a:0", "a:5"), starts)
        assertEquals(listOf("a"), finished)
        assertEquals(bytes.size * 20L, a.target.length())
    }

    @Test fun anImmediateSkipPrioritizesTheNewCurrentSongEvenWhileBuffering() = runTest {
        val fetches = fetches()
        fetches.play(a)
        player.value = PlayerState(song(a), listOf(song(a)), 0, isPlaying = true)
        fetches.next(b)
        val beforeA = OnlineStreams.get(a.target.path)!!.file()!!.length()
        val beforeB = OnlineStreams.get(b.target.path)!!.file()!!.length()
        player.value = PlayerState(song(b), listOf(song(a), song(b)), 1, isBuffering = true)
        advanceTimeBy(500)
        assertEquals(beforeA, OnlineStreams.get(a.target.path)!!.file()!!.length())
        assertTrue(OnlineStreams.get(b.target.path)!!.file()!!.length() > beforeB)
        player.value = player.value.copy(isBuffering = false, isPlaying = true)
        advanceTimeBy(3000)
        assertTrue(a.target.isFile && b.target.isFile)
    }

    @Test fun anotherCandidateWaitsEvenIfThePlayerHasNotAppendedTheNextSongYet() = runTest {
        val fetches = fetches()
        fetches.play(a)
        player.value = PlayerState(song(a), listOf(song(a)), 0, isPlaying = true)
        fetches.next(b)
        val third = async { fetches.next(c) }
        advanceTimeBy(400)
        assertEquals(listOf("a:0", "b:0"), starts)
        player.value = player.value.copy(queue = listOf(song(a), song(b)))
        advanceTimeBy(3000)
        assertFalse(third.isCompleted)
        player.value = player.value.copy(currentSong = song(b), queueIndex = 1)
        assertTrue(third.await() is PrepareOutcome.Ready)
        advanceTimeBy(2500)
    }

    @Test fun aDropImmediatelyAfterThePlayablePrefixResumesInsteadOfLosingTheSong() = runTest {
        drops += 2
        val fetches = fetches()
        assertTrue(fetches.play(a) is PrepareOutcome.Ready)
        advanceTimeBy(3000)
        assertEquals(listOf("a:0", "a:2"), starts)
        assertEquals(bytes.size * 20L, a.target.length())
    }

    @Test fun anAbandonedPreviewCanBeContinued() = runTest {
        val fetches = fetches()
        val preview = async { fetches.preview(a) }
        advanceTimeBy(450)
        preview.cancelAndJoin()
        fetches.preview(a)
        assertEquals(listOf("a:0", "a:4"), starts)
        assertEquals(listOf("a"), finished)
    }

    @Test fun aTapWinsBeforeTheFirstByteAndAPreviewWaitsForIt() = runTest {
        val fetches = fetches()
        val ahead = async { fetches.preview(b) }
        runCurrent()
        val tap = async { fetches.play(a) }
        runCurrent()
        assertTrue(ahead.await() is PrepareOutcome.Held)
        val preview = async { fetches.preview(b) }
        advanceTimeBy(100)
        assertFalse(tap.isCompleted)
        assertEquals(listOf("b:0", "a:0"), starts)
        assertTrue(tap.await() is PrepareOutcome.Ready)
        advanceTimeBy(1200)
        assertEquals(listOf("b:0", "a:0"), starts)
        assertTrue(preview.await() is PrepareOutcome.Ready)
        assertEquals(listOf("a", "b"), finished)
    }

    @Test fun tappingAPrefetchSharesTheTransfer() = runTest {
        val fetches = fetches()
        val preview = async { fetches.preview(a) }
        advanceTimeBy(120)
        assertTrue(fetches.play(a) is PrepareOutcome.Ready)
        assertNotNull(OnlineStreams.get(a.target.path))
        assertTrue(preview.await() is PrepareOutcome.Ready)
        assertEquals(listOf("a:0"), starts)
    }

    @Test fun aFailureBeforeTheStartIsReportedImmediately() = runTest {
        drops += 1
        val fetches = fetches()
        assertTrue(fetches.play(a) is PrepareOutcome.TemporaryError)
        assertTrue(fetches.videoIds.isEmpty())
        assertNull(OnlineStreams.get(a.target.path))
        assertFalse(a.target.exists())
    }

    @Test fun computerOutputWaitsForTheWholeFile() = runTest {
        val fetches = fetches()
        val complete = async { fetches.get(a, OnlineFetches.Purpose.PLAY, progressive = false) {} }
        advanceTimeBy(1_000)
        assertFalse(complete.isCompleted)
        assertNull(OnlineStreams.get(a.target.path))
        assertTrue(complete.await() is PrepareOutcome.Ready)
        assertTrue(a.target.isFile)
    }
}
