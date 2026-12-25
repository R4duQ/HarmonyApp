package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a screen does with the queue: put a song in once, stop it, try it again, pause everything. */
class DownloadJobRepositoryTest {
    private val dao = FakeDownloadJobDao()
    private val bus = DownloadProgressBus()
    private val running = RunningJobs()
    private val starter = object : QueueStarter {
        var starts = 0
        override suspend fun start() { starts++ }
        override suspend fun startAt(atMs: Long) = Unit
    }
    private var now = 1_000L
    private val queue = DownloadJobRepository(dao, bus, running, starter).also { it.clock = { now } }

    private fun request(title: String = "Get Lucky", url: String? = null, evenIfOwned: Boolean = false) = DownloadRequest(
        track = IdentifiedTrack(artist = "Daft Punk", title = title, sourceTitle = title),
        kind = DownloadJobKind.LOSSLESS, origin = DownloadOrigin.GET_MUSIC, format = SpotiFlacOutputFormat.FLAC_HI_RES_96,
        payload = JobPayload(url = url), evenIfOwned = evenIfOwned,
    )

    @Test fun aSongGoesInTheQueueAndTheWorkerStarts() = runTest {
        val id = queue.enqueue(request())
        assertEquals("QUEUED", dao.state(id))
        assertEquals(1, starter.starts)
        assertEquals("Get Lucky", queue.observe(id).first()?.title)
    }

    @Test fun theSameSongAskedTwiceIsQueuedOnce() = runTest {
        val first = queue.enqueue(request())
        val again = queue.enqueue(request())
        assertEquals(first, again)
        assertEquals(1, dao.rows.value.size)
        assertNotEquals(first, queue.enqueue(request(title = "Instant Crush")))
    }

    @Test fun aSongThatFailedGoesBackInTheQueueWhenAskedAgain() = runTest {
        val id = queue.enqueue(request())
        dao.update(dao.job(id)!!.copy(state = "FAILED", reason = "NOT_FOUND", attempts = 2, notBefore = 5))
        assertEquals(id, queue.enqueue(request(evenIfOwned = true)))
        dao.job(id)!!.let {
            assertEquals("QUEUED", it.state)
            assertEquals(null, it.reason)
            assertEquals(0, it.attempts)
            assertEquals(0L, it.notBefore)
            assertTrue(it.evenIfOwned)
        }
    }

    @Test fun aFreshSelectionCanRestoreMissingIdsWithoutMergingAnotherRecording() = runTest {
        val original = request()
        val id = queue.enqueue(original)
        dao.update(dao.job(id)!!.copy(state = "FAILED"))
        val selected = original.track.copy(qobuzId = "42", tidalId = "92")
        assertEquals(id, queue.enqueue(original.copy(track = selected)))
        assertEquals(selected, queue.job(id)?.track)
        assertNotEquals(id, queue.enqueue(original.copy(track = selected.copy(qobuzId = "43"))))
    }

    @Test fun aSongAlreadyAddedIsANewDownloadWhenAskedAgain() = runTest {
        val id = queue.enqueue(request())
        dao.update(dao.job(id)!!.copy(state = "DONE"))
        assertNotEquals(id, queue.enqueue(request()))
    }

    @Test fun cancellingStopsTheRunningSongAndMarksIt() = runTest {
        val id = queue.enqueue(request())
        val job = Job()
        var engineStopped = false
        running.register(id, job) { engineStopped = true }
        queue.cancel(id)
        assertEquals("CANCELLED", dao.state(id))
        assertTrue(job.isCancelled)
        assertTrue(engineStopped)
    }

    @Test fun aFinishedSongStaysAsItIsWhenCancelled() = runTest {
        val id = queue.enqueue(request())
        dao.update(dao.job(id)!!.copy(state = "DONE"))
        queue.cancel(id)
        assertEquals("DONE", dao.state(id))
    }

    @Test fun retryPutsAStoppedSongBack() = runTest {
        val id = queue.enqueue(request())
        dao.update(dao.job(id)!!.copy(state = "OWNED"))
        queue.retry(id, evenIfOwned = true)
        assertEquals("QUEUED", dao.state(id))
        assertTrue(dao.job(id)!!.evenIfOwned)
    }

    @Test fun pauseAllAndResume() = runTest {
        val a = queue.enqueue(request("A"))
        val b = queue.enqueue(request("B"))
        dao.update(dao.job(b)!!.copy(state = "RUNNING"))
        val job = Job()
        running.register(b, job) {}
        queue.pauseAll()
        assertEquals("PAUSED", dao.state(a))
        assertEquals("PAUSED", dao.state(b))
        assertTrue(job.isCancelled)
        queue.resumePaused()
        assertEquals("QUEUED", dao.state(a))
        assertEquals("QUEUED", dao.state(b))
    }

    @Test fun pausingOneSongStopsOnlyThatSong() = runTest {
        val a = queue.enqueue(request("A"))
        val b = queue.enqueue(request("B"))
        dao.update(dao.job(b)!!.copy(state = "RUNNING"))
        val job = Job()
        running.register(b, job) {}
        queue.pause(b)
        assertEquals("PAUSED", dao.state(b))
        assertTrue(job.isCancelled)
        assertEquals("QUEUED", dao.state(a))
        dao.update(dao.job(a)!!.copy(state = "DONE"))
        queue.pause(a)
        assertEquals("a finished song is not paused", "DONE", dao.state(a))
        queue.retry(b)
        assertEquals("QUEUED", dao.state(b))
    }

    @Test fun aPausedPlaylistResumesAndOneThatPartlyWorkedRunsAgain() = runTest {
        val group = queue.enqueueGroup("SPOTIFY_PLAYLIST", "Road trip", null, listOf(request("A"), request("B"), request("C")))
        val (a, b, c) = dao.jobsInGroup(group)
        dao.update(a.copy(state = "PAUSED"))
        dao.update(b.copy(state = "DONE"))
        dao.update(c.copy(state = "PAUSED"))
        queue.resumeGroup(group)
        assertEquals(listOf("QUEUED", "DONE", "QUEUED"), dao.jobsInGroup(group).map { it.state })

        dao.update(dao.job(a.id)!!.copy(state = "FAILED", reason = "NOT_FOUND", attempts = 2))
        dao.update(dao.job(c.id)!!.copy(state = "DONE"))
        dao.updateGroup(dao.group(group)!!.copy(state = DownloadQueueRunner.GROUP_DONE))
        val before = starter.starts
        queue.retryGroup(group)
        assertEquals(listOf("QUEUED", "DONE", "DONE"), dao.jobsInGroup(group).map { it.state })
        assertEquals(0, dao.job(a.id)!!.attempts)
        assertEquals("the playlist is finished again when the song is in", DownloadQueueRunner.GROUP_RUNNING, dao.group(group)!!.state)
        assertEquals(before + 1, starter.starts)
    }

    @Test fun retryAllPutsBackEverySongThatDidNotWork() = runTest {
        val single = queue.enqueue(request("Alone"))
        val group = queue.enqueueGroup("SPOTIFY_PLAYLIST", "Road trip", null, listOf(request("A"), request("B")))
        val (a, b) = dao.jobsInGroup(group)
        dao.update(dao.job(single)!!.copy(state = "FAILED"))
        dao.update(a.copy(state = "FAILED"))
        dao.update(b.copy(state = "DONE"))
        dao.updateGroup(dao.group(group)!!.copy(state = DownloadQueueRunner.GROUP_DONE))
        queue.retryFailed()
        assertEquals("QUEUED", dao.state(single))
        assertEquals(listOf("QUEUED", "DONE"), dao.jobsInGroup(group).map { it.state })
        assertEquals(DownloadQueueRunner.GROUP_RUNNING, dao.group(group)!!.state)
    }

    @Test fun afterACheckOnlyTheSongsThatWaitedForItResume() = runTest {
        val check = queue.enqueue(request("A"))
        val soulseek = queue.enqueue(request("B"))
        dao.update(dao.job(check)!!.copy(state = "NEEDS_YOU", reason = DownloadWaits.VERIFY))
        dao.update(dao.job(soulseek)!!.copy(state = "NEEDS_YOU", reason = DownloadWaits.SOULSEEK_OFFLINE))
        val before = starter.starts
        queue.resume(DownloadWaits.VERIFY)
        assertEquals("QUEUED", dao.state(check))
        assertEquals("NEEDS_YOU", dao.state(soulseek))
        assertEquals(before + 1, starter.starts)
    }

    @Test fun cancellingAPlaylistCancelsItsSongsAndTheGroup() = runTest {
        val group = queue.enqueueGroup("SPOTIFY_PLAYLIST", "Road trip", null, listOf(request("A"), request("B")))
        val jobs = dao.jobsInGroup(group)
        dao.update(jobs[0].copy(state = "DONE"))
        queue.cancelGroup(group)
        assertEquals("CANCELLED", dao.group(group)!!.state)
        assertEquals(listOf("DONE", "CANCELLED"), dao.jobsInGroup(group).map { it.state })
    }

    @Test fun oldFailuresGoAfterAWeekAndAddedSongsAfterAMonth() = runTest {
        val failed = queue.enqueue(request("Failed"))
        val added = queue.enqueue(request("Added"))
        dao.update(dao.job(failed)!!.copy(state = "FAILED", updatedAt = 0))
        dao.update(dao.job(added)!!.copy(state = "DONE", updatedAt = 0))
        now = DownloadJobRepository.FAILED_KEPT_MS + 1
        queue.forgetOld()
        assertEquals(listOf("Added"), dao.rows.value.map { it.title })
        now = DownloadJobRepository.DONE_KEPT_MS + 1
        queue.forgetOld()
        assertTrue(dao.rows.value.isEmpty())
    }

    @Test fun tryYouTubeRunsTheSameSongAgainAsAConversion() = runTest {
        val id = queue.enqueue(request())
        dao.update(dao.job(id)!!.copy(state = "FAILED", reason = "NOTHING_ANYWHERE", attempts = 2))
        queue.tryYouTube(id)
        dao.job(id)!!.let {
            assertEquals("QUEUED", it.state)
            assertEquals("YOUTUBE", it.kind)
            assertEquals(0, it.attempts)
            assertEquals(null, it.reason)
        }
        // Only a song that failed: a queued one is left alone.
        val other = queue.enqueue(request("Blue Hour"))
        queue.tryYouTube(other)
        assertEquals("LOSSLESS", dao.job(other)!!.kind)
    }

    @Test fun aLossyCopyIsKeptOrSkippedAsTheListenerSays() = runTest {
        val keep = queue.enqueue(request("Low Tide"))
        val skip = queue.enqueue(request("High Tide"))
        for (id in listOf(keep, skip)) {
            dao.update(dao.job(id)!!.copy(state = "NEEDS_YOU", reason = DownloadWaits.ONLY_LOSSY, message = "320", resultUri = "content://$id"))
        }
        queue.keepLossy(keep)
        assertEquals("DONE", dao.state(keep))
        assertEquals("content://$keep", dao.job(keep)!!.resultUri)

        assertEquals("the file to remove", "content://$skip", queue.skipLossy(skip))
        assertEquals("CANCELLED", dao.state(skip))
        assertEquals("only once", null, queue.skipLossy(skip))
    }
}
