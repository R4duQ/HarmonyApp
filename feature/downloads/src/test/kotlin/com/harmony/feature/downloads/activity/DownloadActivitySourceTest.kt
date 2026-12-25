package com.harmony.feature.downloads.activity

import com.harmony.feature.downloads.ActiveDownload
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatchState
import com.harmony.feature.downloads.DownloadStatusCenter
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobRepository
import com.harmony.feature.downloads.queue.DownloadOrigin
import com.harmony.feature.downloads.queue.DownloadProgressBus
import com.harmony.feature.downloads.queue.DownloadRequest
import com.harmony.feature.downloads.queue.FakeDownloadJobDao
import com.harmony.feature.downloads.queue.JobPayload
import com.harmony.feature.downloads.queue.QueueStarter
import com.harmony.feature.downloads.queue.RunningJobs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one view of downloads, joined from the queue, the album queue and the mirror, and its actions. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadActivitySourceTest {
    private val dao = FakeDownloadJobDao()
    private val queue = DownloadJobRepository(dao, DownloadProgressBus(), RunningJobs(), object : QueueStarter {
        override suspend fun start() = Unit
        override suspend fun startAt(atMs: Long) = Unit
    }).also { it.clock = { NOW } }
    private val mirror = DownloadStatusCenter()

    private class Albums : AlbumControl {
        override val batches = MutableStateFlow<List<AlbumBatch>>(emptyList())
        val paused = mutableListOf<String>()
        val resumed = mutableListOf<String>()
        override suspend fun pause(albumId: String) { paused += albumId }
        override suspend fun resume(albumId: String) { resumed += albumId }
        override suspend fun cancel(albumId: String) = Unit
    }
    private val albums = Albums()

    private fun album(state: AlbumBatchState) = AlbumBatch(
        albumId = "a1", title = "Harbour Lights", artist = "Mira Sol", coverUrl = "", year = "", source = "SPOTIFLAC",
        format = "FLAC", state = state, completed = 3, total = 9, failed = 0, fraction = 3 / 9f,
        bytesPerSecond = 0, currentTrackId = null, tracks = emptyList(),
    )

    private fun request(title: String) = DownloadRequest(
        track = IdentifiedTrack(artist = "Mira Sol", title = title, sourceTitle = title),
        kind = DownloadJobKind.LOSSLESS, origin = DownloadOrigin.GET_MUSIC, format = null, payload = JobPayload(),
    )

    private fun TestScope.source(): DownloadActivitySource {
        val source = DownloadActivitySource(queue, albums, mirror, backgroundScope, { NOW }, flowOf(NOW))
        backgroundScope.launch { source.activity.collect {} }
        return source
    }

    @Test fun anAlbumAndASongAndDiscoverAreAllShownOnceEach() = runTest {
        val source = source()
        val song = queue.enqueue(request("Night Ferry"))
        dao.update(dao.job(song)!!.copy(state = "RUNNING"))
        albums.batches.value = listOf(album(AlbumBatchState.DOWNLOADING))
        // The queue and the album worker mirror themselves too: those are not counted twice.
        mirror.forOwner().publishActive(ActiveDownload("Night Ferry", "Tidal", null, 0.3f, origin = ActiveDownload.ORIGIN_QUEUE))
        mirror.forOwner(album = true).publishActive(ActiveDownload("Track 4", "Tidal", null, 0.5f, albumId = "a1"))
        mirror.forOwner(album = true).publishActive(
            ActiveDownload("Sunday picks", "SPOTIFLAC", "Song", null, origin = ActiveDownload.ORIGIN_DISCOVER, index = 2, of = 9),
        )
        runCurrent()

        val a = source.activity.value
        assertEquals(listOf("Night Ferry", "Harbour Lights", "Sunday picks"), a.gettingNow.map { it.title })
        assertEquals(3, a.running)
    }

    @Test fun pauseAllStopsTheQueueAndTheAlbumsAndResumeAllBringsThemBack() = runTest {
        val source = source()
        val song = queue.enqueue(request("Night Ferry"))
        albums.batches.value = listOf(album(AlbumBatchState.DOWNLOADING))
        runCurrent()

        source.pauseAll()
        runCurrent()
        assertEquals("PAUSED", dao.state(song))
        assertEquals(listOf("a1"), albums.paused)

        albums.batches.value = listOf(album(AlbumBatchState.PAUSED))
        runCurrent()
        assertTrue(source.activity.value.canResumeAll)
        source.resumeAll()
        runCurrent()
        assertEquals("QUEUED", dao.state(song))
        assertEquals(listOf("a1"), albums.resumed)
    }

    @Test fun eachRowsActionGoesToItsQueue() = runTest {
        val source = source()
        val waiting = queue.enqueue(request("Blue Hour Radio"))
        val failed = queue.enqueue(request("Last Boat Home"))
        dao.update(dao.job(failed)!!.copy(state = "FAILED", reason = "INTEGRITY"))
        runCurrent()

        val a = source.activity.value
        source.act(a.upNext.single { it.target.jobId == waiting })
        source.act(a.didntWork.single { it.target.jobId == failed })
        runCurrent()
        assertEquals("CANCELLED", dao.state(waiting))
        assertEquals("QUEUED", dao.state(failed))
    }

    private companion object {
        const val NOW = 1_000_000_000L
    }
}
