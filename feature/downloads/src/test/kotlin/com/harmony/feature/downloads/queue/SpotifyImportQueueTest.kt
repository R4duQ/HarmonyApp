package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.model.Song
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.PlaylistTransferTrack
import com.harmony.feature.downloads.PlaylistTransferTrackStatus
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SpotiFlacException
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacVerificationChallenge
import com.harmony.feature.downloads.SpotifyPlaylistTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Problem 1 for the Spotify import, below the screen: the page queues the
 * missing songs as a group from its own scope and is gone; the worker downloads
 * them and the playlist is made, in Spotify's order, when the last one ends.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyImportQueueTest {
    private val dao = FakeDownloadJobDao()
    private val bus = DownloadProgressBus()
    private val running = RunningJobs()
    private val starter = object : QueueStarter {
        override suspend fun start() = Unit
        override suspend fun startAt(atMs: Long) = Unit
    }
    private val queue = DownloadJobRepository(dao, bus, running, starter)
    private val fetched = mutableListOf<String>()
    private val failOnce = mutableMapOf<String, Throwable>()

    private val engine = object : QueueEngine {
        override fun soulseekConnected() = false
        override suspend fun fetch(job: DownloadJob, route: DownloadPlanner.Route, onStep: (SongDownloader.Step) -> Unit): SongDownloader.Saved {
            failOnce.remove(job.title)?.let { throw it }
            fetched += job.title
            return SongDownloader.Saved(uri = "content://${job.title}", displayName = "${job.title}.flac", sizeBytes = 1, source = DownloadSource.SPOTIFLAC, bitDepth = 16, sampleRateHz = 44_100)
        }
        override fun stop(route: DownloadPlanner.Route) = Unit
    }
    private val library = object : QueueLibrary {
        override suspend fun owned(job: DownloadJob): Song? = null
        override suspend fun songFor(saved: SongDownloader.Saved, job: DownloadJob) = song(100L + fetched.indexOf(job.title), job.title)
    }
    private val made = mutableListOf<List<Long>>()
    private val groups = object : GroupFinisher {
        override suspend fun finish(group: DownloadGroupEntity, jobs: List<DownloadJob>): GroupFinisher.Result {
            made += SpotifyGroupPayload.decode(group.payload)!!.orderedSongIds(jobs)
            return GroupFinisher.Result(77, "Created")
        }
    }

    private fun TestScope.worker() = DownloadQueueRunner(dao, engine, library, groups, bus, running).also { it.clock = { testScheduler.currentTime } }

    private fun song(id: Long, title: String) = Song(
        id = id, uri = "content://$title", title = title, artist = "Artist", album = "", albumId = 0, albumArtist = null,
        composer = null, year = null, genre = null, discNumber = null, trackNumber = null, durationMs = 0, bitrateKbps = null,
        sampleRateHz = 44_100, bitDepth = 16, channels = 2, artworkUri = null, embeddedLyrics = null,
        replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    private fun remote(id: String, title: String, position: Int) = SpotifyPlaylistTrack(
        spotifyId = id, title = title, artists = "Artist", album = "", durationMs = 0, isrc = null,
        artworkUrl = null, spotifyUrl = null, position = position,
    )

    // One is in the library already; Two and Three are missing; Two is listed twice.
    private val rows = listOf(
        PlaylistTransferTrack(remote("a", "One", 0), localSongId = 10, status = PlaylistTransferTrackStatus.IN_LIBRARY, selected = false),
        PlaylistTransferTrack(remote("b", "Two", 1)),
        PlaylistTransferTrack(remote("c", "Three", 2)),
        PlaylistTransferTrack(remote("b", "Two", 3)),
    )

    private fun plan() = SpotifyImportGroups.plan(
        rows, DownloadSource.SPOTIFLAC, SpotiFlacOutputFormat.FLAC_LOSSLESS, SoulseekFormatPreference.FLAC_ONLY,
        playlistName = "Road trip", spotifyPlaylistId = "37i9", existingPlaylistId = null,
    )

    /** Queued the way the page does it, from a scope that is then gone. */
    private fun TestScope.queueFromAPageThatLeaves(plan: SpotifyImportGroups.Plan): Long {
        val page = CoroutineScope(coroutineContext + Job())
        var id = 0L
        page.launch {
            id = withContext(NonCancellable) { queue.enqueueGroup(SpotifyGroupPayload.KIND, "Road trip", plan.payload.encode(), plan.requests) }
        }
        runCurrent()
        page.cancel()
        return id
    }

    @Test fun thePlaylistIsMadeAfterThePageIsGone() = runTest {
        val plan = plan()
        val group = queueFromAPageThatLeaves(plan)

        assertEquals(DownloadQueueRunner.Idle.Empty, worker().run())
        assertEquals("each missing song once", listOf("Two", "Three"), fetched)
        assertEquals("One, Two, Three: Spotify's order, the repeat once", listOf(listOf(10L, 100L, 101L)), made)
        assertEquals(DownloadQueueRunner.GROUP_DONE, dao.group(group)!!.state)
        assertEquals(77L, dao.group(group)!!.resultPlaylistId)

        // The page, opened again, reads it all back.
        val jobs = queue.jobs.first().filter { it.groupId == group }
        val shown = SpotifyImportGroups.applyJobs(rows, jobs, SpotifyImportGroups.sameAs(plan.payload, rows))
        assertEquals(
            listOf(PlaylistTransferTrackStatus.IN_LIBRARY, PlaylistTransferTrackStatus.DOWNLOADED, PlaylistTransferTrackStatus.DOWNLOADED, PlaylistTransferTrackStatus.IN_LIBRARY),
            shown.map { it.status },
        )
        assertEquals(listOf(10L, 100L, 101L, 100L), shown.map { it.localSongId })
    }

    @Test fun aCheckHoldsTheGroupOpenUntilItIsDone() = runTest {
        val challenge = SpotiFlacVerificationChallenge("qobuz", pending = true, verificationUrl = "https://check")
        failOnce["Two"] = SpotiFlacException("x", "verification_required", verificationChallenge = challenge)
        val group = queueFromAPageThatLeaves(plan())

        worker().run()
        assertTrue("no playlist yet: Two waits for the check", made.isEmpty())
        val progress = SpotifyImportGroups.progress(dao.group(group), queue.jobs.first().filter { it.groupId == group })
        assertEquals("Two", progress.waitingForCheck?.title)
        assertEquals(DownloadQueueRunner.GROUP_RUNNING, dao.group(group)!!.state)

        // The check is done (on this page or any other): the songs go on and the playlist is made.
        queue.resume(DownloadWaits.VERIFY)
        worker().run()
        assertEquals(listOf("Three", "Two").sorted(), fetched.sorted())
        assertEquals(1, made.size)
        assertEquals(DownloadQueueRunner.GROUP_DONE, dao.group(group)!!.state)
    }

    @Test fun stoppingTheImportMakesNoPlaylist() = runTest {
        val group = queueFromAPageThatLeaves(plan())
        queue.cancelGroup(group)
        worker().run()
        assertTrue(fetched.isEmpty())
        assertTrue(made.isEmpty())
        assertTrue(SpotifyImportGroups.progress(dao.group(group), queue.jobs.first().filter { it.groupId == group }).cancelled)
    }
}
