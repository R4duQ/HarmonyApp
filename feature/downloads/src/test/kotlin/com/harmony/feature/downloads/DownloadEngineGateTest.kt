package com.harmony.feature.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * An online mix preparing in the background gives the engine to the user's own
 * downloads, and a song asked for during an album waits its turn (it goes in at
 * the next track boundary) instead of failing as "busy".
 */
class DownloadEngineGateTest {
    @Test
    fun aDownloadTheUserStartsTakesTheEngineFromTheBackground() = runBlocking {
        withTimeout(10_000) {
            val inside = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            val background = async {
                runCatching {
                    DownloadEngineGate.runInBackground {
                        inside.complete(Unit)
                        try { awaitCancellation() } finally {
                            // The engine tidies its staging folder before letting go.
                            withContext(NonCancellable) { events += "background tidied" }
                        }
                    }
                }
            }
            inside.await()
            val mine = DownloadEngineGate.run { events += "user download"; "done" }
            assertEquals("done", mine)
            assertEquals("the background let go before the user's download ran", listOf("background tidied", "user download"), events)
            assertTrue(background.await().exceptionOrNull() is DownloadEngineBusyException)
        }
    }

    @Test
    fun theBackgroundNeverEntersWhileSomeoneHoldsTheEngine() = runBlocking {
        withTimeout(10_000) {
            val inside = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val user = async { DownloadEngineGate.run { inside.complete(Unit); release.await() } }
            inside.await()
            try {
                DownloadEngineGate.runInBackground { fail("must not run") }
                fail("expected busy")
            } catch (_: DownloadEngineBusyException) {
            }
            release.complete(Unit)
            user.await()
            // Free again: the background may enter.
            assertEquals(1, DownloadEngineGate.runInBackground { 1 })
        }
    }

    @Test
    fun cancellingTheBackgroundCallerItselfIsACancellationNotBusy() = runBlocking {
        withTimeout(10_000) {
            val inside = CompletableDeferred<Unit>()
            val background = async { DownloadEngineGate.runInBackground { inside.complete(Unit); awaitCancellation() } }
            inside.await()
            background.cancel()
            val outcome = runCatching { background.await() }.exceptionOrNull()
            assertTrue("$outcome", outcome is kotlinx.coroutines.CancellationException)
            assertEquals("free again", 2, DownloadEngineGate.run { 2 })
        }
    }

    @Test
    fun anInternalTimeoutIsNotAUserTakingTheEngine() = runBlocking {
        val error = runCatching {
            DownloadEngineGate.runInBackground { withTimeout(20) { awaitCancellation() } }
        }.exceptionOrNull()
        assertTrue("$error", error is kotlinx.coroutines.TimeoutCancellationException)
    }

    @Test
    fun changingMixSessionsKeepsTheGateUntilCleanupFinishes() = runBlocking {
        withTimeout(10_000) {
            val inside = CompletableDeferred<Unit>()
            val cleaning = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val background = async {
                DownloadEngineGate.runInBackground {
                    inside.complete(Unit)
                    try { awaitCancellation() } finally {
                        withContext(NonCancellable) {
                            cleaning.complete(Unit)
                            release.await()
                        }
                    }
                }
            }
            inside.await()
            background.cancel()
            cleaning.await()
            kotlinx.coroutines.yield()
            val heldUntilTidy = DownloadEngineGate.isBusyForBackground
            release.complete(Unit)
            background.join()
            assertTrue("native cleanup must not overlap a new transfer", heldUntilTidy)
            assertEquals(42, DownloadEngineGate.run { 42 })
        }
    }

    // ── Waiting in line instead of "busy" (problem 3) ──

    /** Holds the engine as [album] work until [release] completes. */
    private fun CoroutineScope.holder(album: Boolean, events: MutableList<String>, name: String, release: CompletableDeferred<Unit>, parallel: Int = 1): Pair<Deferred<Unit>, CompletableDeferred<Unit>> {
        val inside = CompletableDeferred<Unit>()
        val job = async { DownloadEngineGate.run(album, parallel) { events += "$name in"; inside.complete(Unit); release.await(); events += "$name out" } }
        return job to inside
    }

    private suspend fun waitersReach(n: Int) {
        while (DownloadEngineGate.waitingCount != n) delay(2)
    }

    @Test
    fun aSongAskedForDuringAnAlbumWaitsInsteadOfFailing() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val (album, inside) = holder(album = true, events, "track 1", release)
            inside.await()
            val song = async { DownloadEngineGate.run { events += "song in"; "song" } }
            waitersReach(1)
            assertTrue("the song waits while the track runs", song.isActive)
            release.complete(Unit)
            assertEquals("song", song.await())
            album.await()
            assertEquals(listOf("track 1 in", "track 1 out", "song in"), events)
            assertEquals(0, DownloadEngineGate.waitingCount)
        }
    }

    @Test
    fun aSongGoesInAtTheNextTrackBoundaryAheadOfTheAlbum() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val (track1, inside) = holder(album = true, events, "track 1", release, parallel = 3)
            inside.await()
            val song = async { DownloadEngineGate.run { events += "song" } }
            waitersReach(1)
            // The album asks for its next track after the song: it waits behind it, though the album could run 3.
            val track2 = async { DownloadEngineGate.run(albumTransfer = true, parallel = 3) { events += "track 2" } }
            waitersReach(2)
            release.complete(Unit)
            track1.await(); song.await(); track2.await()
            assertEquals(listOf("track 1 in", "track 1 out", "song", "track 2"), events)
        }
    }

    @Test
    fun songsGoInTheOrderTheyAsked() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val (first, inside) = holder(album = false, events, "first", release)
            inside.await()
            val second = async { DownloadEngineGate.run { events += "second" } }
            waitersReach(1)
            val third = async { DownloadEngineGate.run { events += "third" } }
            waitersReach(2)
            release.complete(Unit)
            first.await(); second.await(); third.await()
            assertEquals(listOf("first in", "first out", "second", "third"), events)
        }
    }

    @Test
    fun aSongCancelledWhileWaitingGivesUpItsPlace() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val (track1, inside) = holder(album = true, events, "track 1", release)
            inside.await()
            val song = async { DownloadEngineGate.run { events += "song" } }
            waitersReach(1)
            val track2 = async { DownloadEngineGate.run(albumTransfer = true) { events += "track 2" } }
            waitersReach(2)
            song.cancel()
            waitersReach(1)
            release.complete(Unit)
            track1.await(); track2.await()
            assertTrue(runCatching { song.await() }.exceptionOrNull() is CancellationException)
            assertEquals(listOf("track 1 in", "track 1 out", "track 2"), events)
            assertEquals("free again", 3, DownloadEngineGate.run { 3 })
        }
    }

    @Test
    fun albumTracksStillShareTheEngineAsFarAsTheyAllow() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val tracks = (1..3).map { holder(album = true, events, "track $it", release, parallel = 3) }
            tracks.forEach { it.second.await() }
            assertEquals("three run side by side", 3, events.count { it.endsWith(" in") })
            val fourth = async { DownloadEngineGate.run(albumTransfer = true, parallel = 3) { events += "track 4" } }
            waitersReach(1)
            release.complete(Unit)
            tracks.forEach { it.first.await() }
            fourth.await()
            assertEquals("track 4", events.last())
        }
    }

    @Test
    fun theBackgroundStaysOutWhileASongWaits() = runBlocking {
        withTimeout(10_000) {
            val events = mutableListOf<String>()
            val release = CompletableDeferred<Unit>()
            val (holding, inside) = holder(album = true, events, "track", release)
            inside.await()
            val song = async { DownloadEngineGate.run { events += "song" } }
            waitersReach(1)
            release.complete(Unit)
            // The track has let go but the song may not have gone in yet: either way the background is refused.
            try {
                DownloadEngineGate.runInBackground { fail("must not run") }
            } catch (_: DownloadEngineBusyException) {
            }
            holding.await(); song.await()
            assertEquals(listOf("track in", "track out", "song"), events)
        }
    }

    @Test
    fun aSongWaitsForTheBackgroundToTidyUp() = runBlocking {
        withTimeout(10_000) {
            val inside = CompletableDeferred<Unit>()
            val tidy = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            val background = async {
                runCatching {
                    DownloadEngineGate.runInBackground {
                        inside.complete(Unit)
                        try { awaitCancellation() } finally {
                            withContext(NonCancellable) { tidy.await(); events += "background tidied" }
                        }
                    }
                }
            }
            inside.await()
            val song = async { DownloadEngineGate.run { events += "song" } }
            waitersReach(1)
            assertTrue("the song waits while the background tidies", song.isActive)
            tidy.complete(Unit)
            song.await()
            assertEquals(listOf("background tidied", "song"), events)
            assertTrue(background.await().exceptionOrNull() is DownloadEngineBusyException)
        }
    }
}
