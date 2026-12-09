package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.model.Song
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Problem 1, end to end below the screen: Get music queues a song the way
 * DownloadsViewModel does (from its own scope, which dies with the page), and
 * the queue's worker downloads it all the same. Problem 6 too: a song the
 * library has is not downloaded, and Get anyway gets it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GetMusicQueueTest {
    private val dao = FakeDownloadJobDao()
    private val bus = DownloadProgressBus()
    private val running = RunningJobs()
    private val starter = object : QueueStarter {
        var starts = 0
        override suspend fun start() { starts++ }
        override suspend fun startAt(atMs: Long) = Unit
    }
    private val queue = DownloadJobRepository(dao, bus, running, starter)
    private val fetched = mutableListOf<String>()
    private val owned = mutableListOf<Song>()

    private val engine = object : QueueEngine {
        override fun soulseekConnected() = false
        override suspend fun fetch(job: DownloadJob, route: DownloadPlanner.Route, onStep: (SongDownloader.Step) -> Unit): SongDownloader.Saved {
            fetched += job.title
            onStep(SongDownloader.Step.Inspecting("${job.title}.flac"))
            return SongDownloader.Saved(uri = "content://${job.title}", displayName = "${job.title}.flac", sizeBytes = 1, source = DownloadSource.SPOTIFLAC, bitDepth = 24, sampleRateHz = 96_000)
        }
        override fun stop(route: DownloadPlanner.Route) = Unit
    }
    private val library = object : QueueLibrary {
        override suspend fun owned(job: DownloadJob) = OwnedSongs(owned).find(job.track)
        override suspend fun songFor(saved: SongDownloader.Saved, job: DownloadJob): Song? = null
    }
    private val groups = object : GroupFinisher {
        override suspend fun finish(group: DownloadGroupEntity, jobs: List<DownloadJob>) = GroupFinisher.Result(null, null)
    }

    private fun TestScope.worker() = DownloadQueueRunner(dao, engine, library, groups, bus, running).also { it.clock = { testScheduler.currentTime } }

    private val track = IdentifiedTrack(artist = "Daft Punk", title = "Get Lucky", sourceTitle = "Get Lucky")

    @Test fun aSongAskedForOnGetMusicIsDownloadedAfterThePageIsGone() = runTest {
        val events = mutableListOf<DownloadProgressBus.Event>()
        backgroundScope.launch { bus.events.collect { events += it } }
        // The page's scope: it queues the song, then the listener leaves.
        val page = CoroutineScope(coroutineContext + Job())
        var id = 0L
        page.launch { id = withContext(NonCancellable) { queue.enqueue(GetMusicRequests.lossless(track, SpotiFlacOutputFormat.FLAC_HI_RES_96)) } }
        runCurrent()
        page.cancel()
        assertEquals("the worker was asked to start", 1, starter.starts)

        assertEquals(DownloadQueueRunner.Idle.Empty, worker().run())
        runCurrent()
        assertEquals("DONE", dao.state(id))
        assertEquals(listOf("Get Lucky"), fetched)
        assertTrue(events.any { it is DownloadProgressBus.Event.Saved && it.jobId == id })
    }

    @Test fun aSongTheLibraryHasIsNotDownloadedUntilGetAnyway() = runTest {
        owned += Song(
            id = 5, uri = "content://library/5", title = "Get Lucky", artist = "Daft Punk", album = "", albumId = 0, albumArtist = null,
            composer = null, year = null, genre = null, discNumber = null, trackNumber = null, durationMs = 0, bitrateKbps = null,
            sampleRateHz = 96_000, bitDepth = 24, channels = 2, artworkUri = null, embeddedLyrics = null,
            replayGainTrackDb = null, replayGainAlbumDb = null,
        )
        val followed = FollowedJobs<String>()
        val mark = followed.mark()
        backgroundScope.launch { bus.events.collect { followed.route(it) } }
        val id = queue.enqueue(GetMusicRequests.lossless(track, SpotiFlacOutputFormat.FLAC_HI_RES_96))
        worker().run()
        runCurrent()
        assertEquals("OWNED", dao.state(id))
        assertTrue("nothing was downloaded", fetched.isEmpty())
        // The page learnt the id after the worker ended the song: the end is handed over.
        assertTrue(followed.follow(id, "Get Lucky", since = mark) is DownloadProgressBus.Event.Owned)

        queue.retry(id, evenIfOwned = true)
        worker().run()
        assertEquals("DONE", dao.state(id))
        assertEquals(listOf("Get Lucky"), fetched)
    }
}
