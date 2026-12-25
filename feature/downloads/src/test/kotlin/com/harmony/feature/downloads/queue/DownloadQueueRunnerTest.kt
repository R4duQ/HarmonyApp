package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.model.Song
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacException
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.SpotiFlacVerificationChallenge
import com.harmony.feature.downloads.queue.DownloadPlanner.Route
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue's worker loop (problems 1 and 6): it runs every song by itself,
 * checks the library first, waits out what it can and stops only for what it
 * cannot. The engine, the library and the table are fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueRunnerTest {
    private val dao = FakeDownloadJobDao()
    private val bus = DownloadProgressBus()
    private val running = RunningJobs()
    private val engine = FakeEngine()
    private val library = FakeLibrary()
    private val groups = FakeGroups()

    private fun TestScope.runner() = DownloadQueueRunner(dao, engine, library, groups, bus, running).also { r ->
        r.clock = { testScheduler.currentTime }
    }

    private suspend fun add(
        title: String,
        kind: DownloadJobKind = DownloadJobKind.LOSSLESS,
        at: Long = 0,
        evenIfOwned: Boolean = false,
        state: DownloadJobState = DownloadJobState.QUEUED,
        format: SpotiFlacOutputFormat? = SpotiFlacOutputFormat.FLAC_HI_RES_96,
    ): Long = dao.insert(
        DownloadRequest(
            track = IdentifiedTrack(artist = "Artist", title = title, sourceTitle = title),
            kind = kind, origin = DownloadOrigin.GET_MUSIC, format = format, evenIfOwned = evenIfOwned,
            payload = if (kind == DownloadJobKind.YOUTUBE) JobPayload(url = "https://youtu.be/x") else JobPayload(),
        ).entity(state, at),
    )

    private fun spoti(type: String) = SpotiFlacException("x", errorType = type, provider = "tidal-web")

    @Test fun aSongIsDownloadedAndRecordedWithoutAnyScreen() = runTest {
        val events = mutableListOf<DownloadProgressBus.Event>()
        backgroundScope.launch { bus.events.collect { events += it } }
        val id = add("Get Lucky")
        runCurrent()
        assertEquals(DownloadQueueRunner.Idle.Empty, runner().run())
        val row = dao.job(id)!!
        assertEquals("DONE", row.state)
        assertEquals("content://Get Lucky", row.resultUri)
        assertEquals("qobuz", row.provider)
        runCurrent()
        assertTrue(events.first() is DownloadProgressBus.Event.Step)
        assertTrue(events.last() is DownloadProgressBus.Event.Saved)
        assertTrue("the live step is cleared", bus.live.value.isEmpty())
    }

    @Test fun aSongTheLibraryHasIsNotDownloadedAgain() = runTest {
        library.have += song(11, "Get Lucky")
        val id = add("Get Lucky")
        runner().run()
        val row = dao.job(id)!!
        assertEquals("OWNED", row.state)
        assertEquals(11L, row.resultSongId)
        assertEquals("content://library/11", row.resultUri)
        assertTrue("nothing was downloaded", engine.calls.isEmpty())
    }

    @Test fun getAnywayDownloadsASongTheLibraryHas() = runTest {
        library.have += song(11, "Get Lucky")
        val id = add("Get Lucky", evenIfOwned = true)
        runner().run()
        assertEquals("DONE", dao.state(id))
        assertEquals(listOf("Get Lucky" to Route.LOSSLESS), engine.calls)
    }

    @Test fun aLinkOrAnAtmosVersionIsNotCheckedAgainstTheLibrary() = runTest {
        library.have += song(11, "Clip")
        library.have += song(12, "Atmos")
        add("Clip", kind = DownloadJobKind.YOUTUBE)
        add("Atmos", kind = DownloadJobKind.ATMOS, at = 1)
        runner().run()
        assertEquals(listOf("Clip" to Route.YOUTUBE, "Atmos" to Route.ATMOS), engine.calls)
        assertEquals(0, library.asked)
    }

    @Test fun aCheckStopsTheSongAndHoldsBackOnlyTheSameSources() = runTest {
        val challenge = SpotiFlacVerificationChallenge("qobuz", pending = true, verificationUrl = "https://check")
        engine.answers["A"] = ArrayDeque(listOf(SpotiFlacException("x", "verification_required", verificationChallenge = challenge)))
        val a = add("A", at = 1)
        val b = add("B", at = 2)
        val c = add("C", kind = DownloadJobKind.SOULSEEK, at = 3)
        assertEquals(DownloadQueueRunner.Idle.Until(DownloadQueueRunner.VERIFY_HOLD_WINDOW_MS), runner().run())
        dao.job(a)!!.let {
            assertEquals("NEEDS_YOU", it.state)
            assertEquals(DownloadWaits.VERIFY, it.reason)
            assertEquals("qobuz", it.provider)
            assertEquals("https://check", it.message)
        }
        assertEquals("B waits for the check instead of failing the same way", "QUEUED", dao.state(b))
        assertEquals("DONE", dao.state(c))

        // The check is done in the browser: everything that waited goes on.
        dao.requeue("NEEDS_YOU", DownloadWaits.VERIFY, "QUEUED", 5)
        runner().run()
        assertEquals("DONE", dao.state(a))
        assertEquals("DONE", dao.state(b))
    }

    @Test fun aTrackSpecificCheckDoesNotHoldBackOtherLosslessSongs() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(SpotiFlacException("check", "verification_required",
            provider = "amazon", otherSourceCheckedTrack = true)))
        val a = add("A", at = 1)
        val b = add("B", at = 2)
        assertEquals(DownloadQueueRunner.Idle.Empty, runner().run())
        assertEquals("NEEDS_YOU", dao.state(a))
        assertEquals("DONE", dao.state(b))
    }

    @Test fun anEngineTimeoutIsReportedAsATimeoutNotACancellation() = runTest {
        val timedOut = runCatching { kotlinx.coroutines.withTimeout(5) { kotlinx.coroutines.awaitCancellation() } }.exceptionOrNull()!!
        engine.answers["A"] = ArrayDeque(listOf(timedOut))
        val a = add("A")
        runner().run()
        assertEquals("FAILED", dao.state(a))
        assertEquals("TIMEOUT", dao.job(a)?.reason)
    }

    @Test fun anAbandonedCheckSchedulesAnotherRunForTheWaitingSongs() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(spoti("verification_required")))
        val a = add("A", at = 1)
        val b = add("B", at = 2)
        val runner = runner()
        val wake = DownloadQueueRunner.VERIFY_HOLD_WINDOW_MS
        assertEquals(DownloadQueueRunner.Idle.Until(wake), runner.run())
        testScheduler.advanceTimeBy(wake)
        assertEquals(DownloadQueueRunner.Idle.Empty, runner.run())
        assertEquals("NEEDS_YOU", dao.state(a))
        assertEquals("DONE", dao.state(b))
    }

    @Test fun aSlowDownIsWaitedOutThenTheSongCarriesOn() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(spoti("rate_limit")))
        val a = add("A")
        assertEquals(DownloadQueueRunner.Idle.Empty, runner().run())
        assertEquals("DONE", dao.state(a))
        assertTrue("waited the source's time", testScheduler.currentTime >= DownloadReasons.DEFAULT_SLOW_DOWN_MS)
    }

    @Test fun aSongAskedForDuringASlowDownDoesNotWaitBehindIt() = runTest {
        dao.insert(
            DownloadRequest(IdentifiedTrack("Artist", "Slow", "Slow"), DownloadJobKind.LOSSLESS, DownloadOrigin.GET_MUSIC)
                .entity(DownloadJobState.QUEUED, 0).copy(notBefore = 5 * 60_000L),
        )
        val run = launch { runner().run() }
        runCurrent()
        val now = add("Now", at = 1)
        bus.poke()
        runCurrent()
        assertEquals("DONE", dao.state(now))
        assertTrue("well before the slowed song's time", testScheduler.currentTime < 5 * 60_000L)
        run.join()
    }

    @Test fun aLongSlowDownEndsTheRunUntilItsTime() = runTest {
        val at = DownloadQueueRunner.MAX_WAIT_HERE_MS + 60_000
        dao.insert(
            DownloadRequest(IdentifiedTrack("Artist", "Slow", "Slow"), DownloadJobKind.LOSSLESS, DownloadOrigin.GET_MUSIC)
                .entity(DownloadJobState.QUEUED, 0).copy(notBefore = at),
        )
        assertEquals(DownloadQueueRunner.Idle.Until(at), runner().run())
    }

    @Test fun noNetworkEndsTheRunAndTheSongWaitsForIt() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(IOException("wrapped", UnknownHostException("api"))))
        val a = add("A")
        assertEquals(DownloadQueueRunner.Idle.Offline, runner().run())
        assertEquals("QUEUED", dao.state(a))
        assertEquals(DownloadWaits.OFFLINE, dao.job(a)!!.reason)
        // The worker's next run, with the network back.
        assertEquals(DownloadQueueRunner.Idle.Empty, runner().run())
        assertEquals("DONE", dao.state(a))
    }

    @Test fun harmonyTriesSoulseekWhenTheLosslessSourcesHadNothing() = runTest {
        engine.connected = true
        engine.answers["A"] = ArrayDeque(listOf(spoti("not_found")))
        val a = add("A", kind = DownloadJobKind.AUTO)
        runner().run()
        assertEquals(listOf("A" to Route.LOSSLESS, "A" to Route.SOULSEEK), engine.calls)
        assertEquals("DONE", dao.state(a))
    }

    @Test fun aSongNobodyHasSaysWhy() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(spoti("not_found")))
        val a = add("A", kind = DownloadJobKind.AUTO)
        runner().run()
        dao.job(a)!!.let {
            assertEquals("FAILED", it.state)
            assertEquals(DownloadReason.Problem.NOT_FOUND.name, it.reason)
        }
    }

    @Test fun aDamagedFileIsTriedOnceMoreThenFails() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(spoti("integrity_failed"), spoti("integrity_failed")))
        val a = add("A")
        runner().run()
        assertEquals(2, engine.calls.size)
        dao.job(a)!!.let {
            assertEquals("FAILED", it.state)
            assertEquals(DownloadReason.Problem.INTEGRITY.name, it.reason)
        }
    }

    @Test fun soulseekNotConnectedWaitsForTheListener() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(IllegalStateException("Soulseek disconnected before this track could start.")))
        val a = add("A", kind = DownloadJobKind.SOULSEEK)
        runner().run()
        assertEquals("NEEDS_YOU", dao.state(a))
        assertEquals(DownloadWaits.SOULSEEK_OFFLINE, dao.job(a)!!.reason)
    }

    @Test fun aLowerQualityThanAskedIsAddedWithANote() = runTest {
        engine.answers["A"] = ArrayDeque(listOf(saved("A", bitDepth = 16, rate = 44_100)))
        val a = add("A", format = SpotiFlacOutputFormat.FLAC_HI_RES_96)
        runner().run()
        dao.job(a)!!.let {
            assertEquals("DONE", it.state)
            assertEquals(DownloadWaits.ADDED_LOWER, it.reason)
            assertEquals("CD/HI_RES", it.message)
        }
    }

    @Test fun aSongThatWasRunningWhenTheAppDiedRunsAgain() = runTest {
        val a = add("A", state = DownloadJobState.RUNNING)
        runner().run()
        assertEquals("DONE", dao.state(a))
    }

    @Test fun stoppingOneSongLetsTheNextOneRun() = runTest {
        engine.blockers["A"] = CompletableDeferred()
        val a = add("A", at = 1)
        val b = add("B", at = 2)
        val run = launch { runner().run() }
        runCurrent()
        assertTrue(running.isRunning(a))
        // What DownloadJobRepository.cancel does: the table first, then the song.
        dao.update(dao.job(a)!!.copy(state = "CANCELLED"))
        running.stop(a)
        advanceUntilIdle()
        run.join()
        assertEquals("CANCELLED", dao.state(a))
        assertEquals("DONE", dao.state(b))
        assertEquals("the engine's transfer was stopped too", listOf(Route.LOSSLESS), engine.stopped)
    }

    @Test fun stoppingTheWorkerPutsTheSongBackInTheQueue() = runTest {
        engine.blockers["A"] = CompletableDeferred()
        val a = add("A")
        val run = launch { runner().run() }
        runCurrent()
        run.cancel()
        advanceUntilIdle()
        assertEquals("QUEUED", dao.state(a))
    }

    @Test fun aPausedSongStaysPausedWhenTheWorkerStops() = runTest {
        engine.blockers["A"] = CompletableDeferred()
        val a = add("A")
        val run = launch { runner().run() }
        runCurrent()
        dao.moveAll(listOf("QUEUED", "RUNNING"), "PAUSED", 1)
        running.stopAll()
        advanceUntilIdle()
        run.join()
        assertEquals("PAUSED", dao.state(a))
    }

    @Test fun aPlaylistFinishesOnceAfterItsLastSongWithEverySongInOrder() = runTest {
        library.have += song(21, "Second")
        library.scanned["content://First"] = song(20, "First")
        val group = dao.insertGroupWithJobs(
            DownloadGroupEntity(kind = "SPOTIFY_PLAYLIST", title = "Road trip", state = "RUNNING", createdAt = 0, updatedAt = 0),
            listOf("First", "Second").mapIndexed { i, title ->
                DownloadRequest(IdentifiedTrack("Artist", title, title), DownloadJobKind.LOSSLESS, DownloadOrigin.SPOTIFY_IMPORT, position = i)
                    .entity(DownloadJobState.QUEUED, 0)
            },
        )
        runner().run()
        assertEquals(1, groups.finished.size)
        assertEquals(listOf(20L, 21L), groups.finished.single().second.map { it.resultSongId })
        dao.group(group)!!.let {
            assertEquals("DONE", it.state)
            assertEquals(99L, it.resultPlaylistId)
        }
    }

    @Test fun aCancelledPlaylistMakesNothing() = runTest {
        dao.insertGroupWithJobs(
            DownloadGroupEntity(kind = "SPOTIFY_PLAYLIST", title = "g", state = "CANCELLED", createdAt = 0, updatedAt = 0),
            listOf(DownloadRequest(IdentifiedTrack("Artist", "x", "x"), DownloadJobKind.LOSSLESS, DownloadOrigin.SPOTIFY_IMPORT).entity(DownloadJobState.QUEUED, 0)),
        )
        runner().run()
        assertTrue(groups.finished.isEmpty())
    }

    // ── Fakes ──

    @Test fun onlyALossyCopyWaitsForTheListenerWithTheFileKept() = runTest {
        engine.answers["Low Tide"] = ArrayDeque(listOf(saved("Low Tide").copy(lossless = false, format = "MP3", bitDepth = null, bitrateKbps = 320)))
        val id = add("Low Tide", kind = DownloadJobKind.AUTO, format = null)
        assertEquals(DownloadQueueRunner.Idle.Empty, runner().run())
        dao.job(id)!!.let {
            assertEquals("NEEDS_YOU", it.state)
            assertEquals(DownloadWaits.ONLY_LOSSY, it.reason)
            assertEquals("320", it.message)
            assertEquals("the file stays until the listener decides", "content://Low Tide", it.resultUri)
        }
    }

    @Test fun anMp3AskedForIsSimplyAdded() = runTest {
        engine.answers["Clip"] = ArrayDeque(listOf(saved("Clip").copy(lossless = false, format = "MP3", bitDepth = null, bitrateKbps = 320)))
        val id = add("Clip", format = SpotiFlacOutputFormat.MP3_320)
        runner().run()
        assertEquals("DONE", dao.state(id))
    }

    @Test fun aSongWithNoFormatIsJudgedAgainstTheCeiling() = runTest {
        // The engine's ceiling is CD here: a CD file is simply added, no "lower" note.
        engine.answers["Night Ferry"] = ArrayDeque(listOf(saved("Night Ferry", bitDepth = 16, rate = 44_100)))
        val id = add("Night Ferry", kind = DownloadJobKind.AUTO, format = null)
        runner().run()
        dao.job(id)!!.let {
            assertEquals("DONE", it.state)
            assertNull(it.reason)
        }
    }

    @Test fun tryYouTubeWithNoLinkGoesToTheConverter() = runTest {
        val id = dao.insert(
            DownloadRequest(
                track = IdentifiedTrack(artist = "Artist", title = "So What", sourceTitle = "So What"),
                kind = DownloadJobKind.YOUTUBE, origin = DownloadOrigin.GET_MUSIC,
            ).entity(DownloadJobState.QUEUED, 0),
        )
        runner().run()
        assertEquals(listOf("So What" to Route.YOUTUBE), engine.calls)
        assertEquals("DONE", dao.state(id))
    }

    private fun saved(title: String, bitDepth: Int = 24, rate: Int = 96_000) = SongDownloader.Saved(
        uri = "content://$title", displayName = "$title.flac", sizeBytes = 1, source = DownloadSource.SPOTIFLAC,
        provider = "qobuz", format = "FLAC", lossless = true, bitDepth = bitDepth, sampleRateHz = rate,
    )

    private fun song(id: Long, title: String) = Song(
        id = id, uri = "content://library/$id", title = title, artist = "Artist", album = "", albumId = 0, albumArtist = null,
        composer = null, year = null, genre = null, discNumber = null, trackNumber = null, durationMs = 0, bitrateKbps = null,
        sampleRateHz = 44_100, bitDepth = 16, channels = 2, artworkUri = null, embeddedLyrics = null,
        replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    private inner class FakeEngine : QueueEngine {
        var connected = false
        val calls = mutableListOf<Pair<String, Route>>()
        val answers = mutableMapOf<String, ArrayDeque<Any>>()
        val blockers = mutableMapOf<String, CompletableDeferred<Unit>>()
        val stopped = mutableListOf<Route>()

        override fun soulseekConnected() = connected

        override suspend fun fetch(job: DownloadJob, route: Route, onStep: (SongDownloader.Step) -> Unit): SongDownloader.Saved {
            calls += job.title to route
            onStep(SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.PREPARING)))
            blockers[job.title]?.await()
            return when (val answer = answers[job.title]?.removeFirstOrNull()) {
                is Throwable -> throw answer
                is SongDownloader.Saved -> answer
                else -> saved(job.title)
            }
        }

        override fun stop(route: Route) {
            stopped += route
        }
    }

    private class FakeLibrary : QueueLibrary {
        val have = mutableListOf<Song>()
        val scanned = mutableMapOf<String, Song>()
        var asked = 0

        override suspend fun owned(job: DownloadJob): Song? {
            asked++
            return OwnedSongs(have).find(job.track)
        }

        override suspend fun songFor(saved: SongDownloader.Saved, job: DownloadJob): Song? = scanned[saved.uri]
    }

    private class FakeGroups : GroupFinisher {
        val finished = mutableListOf<Pair<DownloadGroupEntity, List<DownloadJob>>>()

        override suspend fun finish(group: DownloadGroupEntity, jobs: List<DownloadJob>): GroupFinisher.Result {
            finished += group to jobs
            return GroupFinisher.Result(playlistId = 99, message = "made")
        }
    }

    @Test fun aSongThatStoppedOnItsOwnIsNotMarkedCancelled() = runTest {
        // Guard for Outcome.Stopped: only a song still marked running becomes cancelled.
        val a = add("A", state = DownloadJobState.DONE)
        runner().run()
        assertEquals("DONE", dao.state(a))
        assertNull(dao.job(a)!!.reason)
    }
}
