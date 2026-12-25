package com.harmony.feature.downloads.activity

import com.harmony.feature.downloads.ActiveDownload
import com.harmony.feature.downloads.AlbumDownloadQueue
import com.harmony.feature.downloads.DownloadStatusCenter
import com.harmony.feature.downloads.queue.DownloadJobRepository
import com.harmony.feature.downloads.queue.DownloadedFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's one view of what is being fetched ([DownloadActivity]), and the
 * actions on it. The Activity pill, the Activity sheet and the Downloads page
 * read only this (R7), so they always agree, wherever the download started.
 */
/** What the source needs of the album queue (lets the tests stand in for WorkManager). */
internal interface AlbumControl {
    val batches: Flow<List<com.harmony.feature.downloads.AlbumBatch>>
    suspend fun pause(albumId: String)
    suspend fun resume(albumId: String)
    suspend fun cancel(albumId: String)
}

@Singleton
class DownloadActivitySource internal constructor(
    private val queue: DownloadJobRepository,
    private val albums: AlbumControl,
    statusCenter: DownloadStatusCenter,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    ticks: Flow<Long>,
    /** Removes a skipped lossy file. */
    private val discard: suspend (String) -> Unit = {},
) {
    @Inject constructor(
        queue: DownloadJobRepository,
        albums: AlbumDownloadQueue,
        statusCenter: DownloadStatusCenter,
        files: DownloadedFiles,
    ) : this(
        queue,
        object : AlbumControl {
            override val batches = albums.batches
            override suspend fun pause(albumId: String) { albums.pause(albumId) }
            override suspend fun resume(albumId: String) = albums.resume(albumId)
            override suspend fun cancel(albumId: String) { albums.cancel(albumId) }
        },
        statusCenter,
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        System::currentTimeMillis,
        flow { while (true) { emit(System.currentTimeMillis()); delay(TICK_MS) } },
        { uri -> files.delete(uri) },
    )

    /** The mirror's transfers that neither the queue nor the album queue already shows. */
    private val others = statusCenter.all.map { all ->
        all.filter { it.origin != ActiveDownload.ORIGIN_QUEUE && it.albumId == null }
    }

    private val queueState = combine(queue.jobs, queue.groups, queue.live) { jobs, groups, live -> Triple(jobs, groups, live) }

    val activity: StateFlow<DownloadActivity> =
        combine(queueState, albums.batches, others, ticks) { (jobs, groups, live), batches, more, _ ->
            val now = clock()
            DownloadActivity.build(jobs, groups, live, batches, more, now, startOfDay(now))
        }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), DownloadActivity.EMPTY)

    fun pauseAll() {
        val shown = activity.value
        act {
            queue.pauseAll()
            (shown.gettingNow + shown.upNext).mapNotNull { it.target.albumId }.forEach { albums.pause(it) }
        }
    }

    fun resumeAll() {
        val shown = activity.value
        act {
            queue.resumePaused()
            shown.upNext.filter { it.state is ActivityState.Paused }.mapNotNull { it.target.albumId }.forEach { albums.resume(it) }
        }
    }

    fun retryAll() {
        val shown = activity.value
        act {
            queue.retryFailed()
            shown.didntWork.mapNotNull { it.target.albumId }.forEach { albums.resume(it) }
        }
    }

    /** The row's own action ([ActivityItem.action]); Check, Play and Open belong to the screen. */
    fun act(item: ActivityItem) = act {
        val t = item.target
        when (item.action) {
            ActivityAction.PAUSE -> when {
                t.jobId != null -> queue.pause(t.jobId)
                t.albumId != null -> albums.pause(t.albumId)
            }
            ActivityAction.RESUME -> when {
                t.jobId != null -> queue.retry(t.jobId)
                t.groupId != null -> queue.resumeGroup(t.groupId)
                t.albumId != null -> albums.resume(t.albumId)
            }
            ActivityAction.CANCEL -> when {
                t.jobId != null -> queue.cancel(t.jobId)
                t.groupId != null -> queue.cancelGroup(t.groupId)
                t.albumId != null -> albums.cancel(t.albumId)
            }
            ActivityAction.RETRY -> when {
                t.jobId != null -> queue.retry(t.jobId)
                t.groupId != null -> queue.retryGroup(t.groupId)
                t.albumId != null -> albums.resume(t.albumId)
            }
            ActivityAction.TRY_YOUTUBE -> t.jobId?.let { queue.tryYouTube(it) }
            ActivityAction.GET_ANYWAY -> t.jobId?.let { queue.keepLossy(it) }
            ActivityAction.CHECK, ActivityAction.CONNECT_SOULSEEK, ActivityAction.PLAY,
            ActivityAction.OPEN, ActivityAction.NONE -> Unit
        }
    }

    /** "Skip" on a lossy-only song (R12): the row ends and its file goes. */
    fun skip(item: ActivityItem) = act {
        val id = item.target.jobId ?: return@act
        queue.skipLossy(id)?.let { discard(it) }
    }

    private fun act(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    companion object {
        /** Slowed rows say when they carry on; once a minute is enough to keep that true. */
        const val TICK_MS = 30_000L
        private const val STOP_AFTER_MS = 5_000L

        fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
