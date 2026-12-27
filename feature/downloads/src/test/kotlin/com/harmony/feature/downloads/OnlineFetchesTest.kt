package com.harmony.feature.downloads

import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.OnlineStreams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Downloads over a connection that is slow, stops, and comes back. */
class OnlineFetchesTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = CopyOnWriteArrayList<String>()
    /** Pieces of 32 KB until the connection drops, for each try. */
    private val drops = ArrayDeque<Int>()
    private var listed: Long? = 200_000L
    private val a = track("aaaaaaaaaaa")
    private val b = track("bbbbbbbbbbb")

    private fun track(id: String) = CatalogTrack(id, "Song $id", listOf("Mira Sol"), null, null, 200_000, CatalogKind.SONG, null, null)
    private fun path(t: CatalogTrack) = File(folder.root, "${t.videoId}.m4a").path

    private val fetches: OnlineFetches = OnlineFetches(
        scope, workDir = { File(folder.root, "mix-$it").apply { mkdirs() } }, source = { dir -> dir.listFiles().orEmpty().firstOrNull() }, length = { listed },
        download = ::download,
    )

    private suspend fun download(fetch: OnlineFetches.Fetch): PrepareOutcome {
        val part = File(fetch.workDir, "source.m4a.part")
        log += "from ${part.length() / PIECE} ${fetch.track.videoId.first()}"
        val drop = drops.removeFirstOrNull() ?: Int.MAX_VALUE
        var pieces = 0
        while (part.length() < WHOLE * PIECE) {
            if (pieces++ == drop) return PrepareOutcome.TemporaryError("network")
            delay(30)
            part.appendBytes(ByteArray(PIECE))
        }
        fetch.stream.whole = part
        log += "whole ${fetch.track.videoId.first()}"
        return PrepareOutcome.Ready(PreparedAudio(path(fetch.track), "AAC", null, null, 200_000, 1, null))
    }

    @After fun tearDown() = scope.cancel()

    @Test fun aSongStartsBeforeItIsWholeAndGoesOnWithoutTheOneWhoAsked() = runBlocking {
        val outcome = withTimeout(5_000) { fetches.start(a, path(a)) {} }
        assertEquals(200_000L, (outcome as PrepareOutcome.Ready).audio.durationMs)
        assertFalse("whole a" in log)
        val stream = OnlineStreams.get(path(a))!!
        withTimeout(5_000) { OnlineStreams.settle(path(a)) }
        assertEquals(WHOLE * PIECE, stream.whole!!.length())
    }

    @Test fun aDroppedConnectionIsWaitedForWhileTheSongPlays() = runBlocking {
        drops += 5
        withTimeout(5_000) { fetches.start(a, path(a)) {} }
        withTimeout(8_000) { OnlineStreams.settle(path(a)) }
        assertEquals(listOf("from 0 a", "from 5 a", "whole a"), log)
    }

    @Test fun whatNobodyWaitsForStopsAndLaterGoesOn() = runBlocking {
        val background = launch(Dispatchers.Default) { fetches.whole(a) {} }
        delay(140)
        background.cancel()
        background.join()
        withTimeout(5_000) { fetches.whole(a) {} }
        assertEquals(3, log.size)
        assertTrue("$log", log[1] != "from 0 a" && log[1].startsWith("from "))
        assertEquals("whole a", log[2])
    }

    @Test fun aTappedSongGoesFirstAndTheNextOneWaitsForIt() = runBlocking {
        val background = async(Dispatchers.Default) { fetches.whole(b) {} }
        delay(100)
        withTimeout(5_000) { fetches.start(a, path(a)) {} }
        assertTrue("${background.await()}", background.await() is PrepareOutcome.Held)
        withTimeout(5_000) { fetches.whole(b) {} }
        assertEquals(listOf("whole a", "whole b"), log.filter { it.startsWith("whole") })
        assertTrue("$log", log.indexOf("whole a") < log.indexOfLast { it.startsWith("from") })
    }

    @Test fun aSongOnItsWayIsNotAskedForTwice() = runBlocking {
        val ahead = async(Dispatchers.Default) { fetches.whole(a) {} }
        delay(50)
        assertTrue(withTimeout(5_000) { fetches.start(a, path(a)) {} } is PrepareOutcome.Ready)
        assertTrue(withTimeout(5_000) { ahead.await() } is PrepareOutcome.Ready)
        assertEquals(listOf("from 0 a", "whole a"), log)
    }

    @Test fun anotherRecordingIsNotPlayedWhileItComes() = runBlocking {
        listed = 60_000
        withTimeout(5_000) { fetches.start(a, path(a)) {} }
        assertTrue("$log", "whole a" in log)
    }

    @Test fun aConnectionThatStopsBeforeTheStartIsSaidAtOnce() = runBlocking {
        drops += 1
        assertTrue(withTimeout(1_500) { fetches.start(a, path(a)) {} } is PrepareOutcome.TemporaryError)
        assertEquals(emptySet<String>(), fetches.videoIds)
    }

    private companion object {
        const val PIECE = 32 * 1024
        const val WHOLE = 20L
    }
}
