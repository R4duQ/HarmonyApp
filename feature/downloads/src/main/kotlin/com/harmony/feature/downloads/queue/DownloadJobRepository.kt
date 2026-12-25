package com.harmony.feature.downloads.queue

import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.feature.downloads.SoulseekSearchCandidate
import com.harmony.feature.downloads.OnlineSourceMatch
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Starts the queue's worker (RealQueueStarter: WorkManager, unique work "harmony-downloads"). */
internal interface QueueStarter {
    suspend fun start()

    /** Starts it again at [atMs]: the songs left are slowed down until then. */
    suspend fun startAt(atMs: Long)
}

/**
 * The download queue, as screens use it (11-download-rules.md R7–R9): put a
 * song in, follow it, cancel, retry, pause. Everything goes through the table
 * and the worker does the downloading, so a song carries on after the screen
 * that asked for it is gone.
 */
@Singleton
class DownloadJobRepository @Inject internal constructor(
    private val dao: DownloadJobDao,
    private val bus: DownloadProgressBus,
    private val running: RunningJobs,
    private val starter: QueueStarter,
) {
    internal var clock: () -> Long = System::currentTimeMillis
    private val mutex = Mutex()

    /** Every job, in the order it was asked for. */
    val jobs: Flow<List<DownloadJob>> = dao.observeJobs().map { rows -> rows.map(DownloadJob::of) }

    fun observe(id: Long): Flow<DownloadJob?> = dao.observeJob(id).map { it?.let(DownloadJob::of) }

    suspend fun job(id: Long): DownloadJob? = dao.job(id)?.let(DownloadJob::of)

    /** A group and its songs, in the group's order. */
    fun observeGroup(id: Long): Flow<Pair<DownloadGroupEntity?, List<DownloadJob>>> =
        combine(dao.observeGroups(), jobs) { groups, all ->
            groups.firstOrNull { it.id == id } to all.filter { it.groupId == id }.sortedBy { it.position }
        }

    val groups: Flow<List<DownloadGroupEntity>> = dao.observeGroups()

    /** Progress, as the worker reports it: steps, saved, owned, stopped. */
    val events = bus.events

    /** The last step of each running song: what a page opened again shows first. */
    val live = bus.live

    /**
     * Puts a song in the queue and starts the worker. The same song asked for
     * again is not queued twice: one already waiting or running is returned as
     * it is; one that stopped (failed, needs a check, paused) goes back to the
     * queue. [soulseekResults]: what the screen's own Soulseek search found, so
     * the worker does not search again.
     */
    suspend fun enqueue(request: DownloadRequest, soulseekResults: List<SoulseekSearchCandidate> = emptyList()): Long {
        val id = mutex.withLock {
            val now = clock()
            val existing = dao.jobsIn(REUSABLE).map(DownloadJob::of)
                .firstOrNull { it.groupId == null && sameRequest(it, request) }
            when {
                existing == null -> dao.insert(request.entity(DownloadJobState.QUEUED, now))
                existing.state == DownloadJobState.QUEUED || existing.state == DownloadJobState.RUNNING -> existing.id
                else -> {
                    // A fresh search may have found exact ids missing from the first attempt.
                    dao.update(
                        request.entity(DownloadJobState.QUEUED, now).copy(
                            id = existing.id, createdAt = existing.createdAt,
                        ),
                    )
                    existing.id
                }
            }
        }
        DiagnosticsLog.line("DOWNLOAD", "job=$id queued origin=${request.origin} kind=${request.kind}")
        bus.handOff(id, soulseekResults)
        wake()
        return id
    }

    /** Songs asked for together (a playlist): they download in [requests]' order, then the group finishes. */
    suspend fun enqueueGroup(kind: String, title: String, payload: String?, requests: List<DownloadRequest>): Long {
        require(requests.isNotEmpty()) { "A group needs at least one song to download." }
        val now = clock()
        val id = mutex.withLock {
            dao.insertGroupWithJobs(
                DownloadGroupEntity(
                    kind = kind, title = title, payload = payload, state = DownloadQueueRunner.GROUP_RUNNING,
                    createdAt = now, updatedAt = now,
                ),
                requests.map { it.entity(DownloadJobState.QUEUED, now) },
            )
        }
        wake()
        return id
    }

    /** Stops [id] and takes it out of the queue; a running song stops where it is, its files tidied. */
    suspend fun cancel(id: Long) {
        mutex.withLock { move(id, DownloadJobState.CANCELLED) }
        if (!running.stop(id)) bus.publish(DownloadProgressBus.Event.Cancelled(id))
        wake()
    }

    /** Stops a whole group: nothing is made from it. */
    suspend fun cancelGroup(groupId: Long) {
        val jobs = mutex.withLock {
            dao.group(groupId)?.let { dao.updateGroup(it.copy(state = DownloadQueueRunner.GROUP_CANCELLED, updatedAt = clock())) }
            dao.jobsInGroup(groupId).onEach { if (!DownloadJobState.of(it.state).finished) move(it.id, DownloadJobState.CANCELLED) }
        }
        jobs.forEach { running.stop(it.id) }
        wake()
    }

    /** Puts a song that stopped (failed, needs a check, paused, cancelled) back in the queue. */
    suspend fun retry(id: Long, evenIfOwned: Boolean? = null) {
        mutex.withLock {
            val row = dao.job(id) ?: return
            if (DownloadJobState.of(row.state) == DownloadJobState.QUEUED || DownloadJobState.of(row.state) == DownloadJobState.RUNNING) return
            dao.update(
                row.copy(
                    state = DownloadJobState.QUEUED.name, reason = null, message = null, notBefore = 0, attempts = 0,
                    evenIfOwned = evenIfOwned ?: row.evenIfOwned, updatedAt = clock(),
                ),
            )
        }
        wake()
    }

    /** The songs that waited for [reason] (DownloadWaits: a check, Soulseek) go back to the queue. */
    suspend fun resume(reason: String) {
        val moved = mutex.withLock {
            dao.requeue(DownloadJobState.NEEDS_YOU.name, reason, DownloadJobState.QUEUED.name, clock())
        }
        if (moved > 0) wake()
    }

    /** Pauses one song: a running one stops where it is; [retry] carries it on. */
    /**
     * "Try YouTube (lossy)" on a song the lossless sources and Soulseek did not
     * have (R11): the same row runs again as a YouTube conversion, the video
     * found by the song's name and length. Only for a song that failed.
     */
    suspend fun tryYouTube(id: Long) {
        mutex.withLock {
            val row = dao.job(id) ?: return
            if (DownloadJobState.of(row.state) != DownloadJobState.FAILED) return
            dao.update(
                row.copy(
                    kind = DownloadJobKind.YOUTUBE.name, state = DownloadJobState.QUEUED.name,
                    reason = null, message = null, notBefore = 0, attempts = 0, updatedAt = clock(),
                ),
            )
        }
        wake()
    }

    /** "Get it anyway" on a song that came only as a lossy copy (R12): it is kept, as added. */
    suspend fun keepLossy(id: Long) = mutex.withLock {
        val row = dao.job(id) ?: return@withLock
        if (row.state != DownloadJobState.NEEDS_YOU.name || row.reason != DownloadWaits.ONLY_LOSSY) return@withLock
        dao.update(row.copy(state = DownloadJobState.DONE.name, reason = null, message = null, updatedAt = clock()))
    }

    /** "Skip" on a lossy-only song: the row ends and the file it saved is returned, for the caller to remove. */
    suspend fun skipLossy(id: Long): String? = mutex.withLock {
        val row = dao.job(id) ?: return@withLock null
        if (row.state != DownloadJobState.NEEDS_YOU.name || row.reason != DownloadWaits.ONLY_LOSSY) return@withLock null
        dao.update(row.copy(state = DownloadJobState.CANCELLED.name, reason = null, message = null, resultUri = null, updatedAt = clock()))
        row.resultUri
    }

    suspend fun pause(id: Long) {
        val paused = mutex.withLock {
            val row = dao.job(id) ?: return
            val state = DownloadJobState.of(row.state)
            if (state != DownloadJobState.QUEUED && state != DownloadJobState.RUNNING) return
            dao.update(row.copy(state = DownloadJobState.PAUSED.name, updatedAt = clock()))
            true
        }
        if (paused) {
            running.stop(id)
            bus.poke()
        }
    }

    /** The paused songs of a group go back to the queue. */
    suspend fun resumeGroup(groupId: Long) {
        val moved = mutex.withLock {
            dao.jobsInGroup(groupId).count { row ->
                (DownloadJobState.of(row.state) == DownloadJobState.PAUSED).also { paused ->
                    if (paused) dao.update(row.copy(state = DownloadJobState.QUEUED.name, updatedAt = clock()))
                }
            }
        }
        if (moved > 0) wake()
    }

    /**
     * The songs of a group that didn't work go back to the queue, and the group
     * runs again: its playlist is made (or completed) when they are in.
     */
    suspend fun retryGroup(groupId: Long) {
        val moved = mutex.withLock {
            val group = dao.group(groupId) ?: return
            val failed = dao.jobsInGroup(groupId).filter { DownloadJobState.of(it.state) == DownloadJobState.FAILED }
            if (failed.isEmpty()) return
            failed.forEach {
                dao.update(it.copy(state = DownloadJobState.QUEUED.name, reason = null, message = null, notBefore = 0, attempts = 0, updatedAt = clock()))
            }
            dao.updateGroup(group.copy(state = DownloadQueueRunner.GROUP_RUNNING, updatedAt = clock()))
            failed.size
        }
        if (moved > 0) wake()
    }

    /** Every song that didn't work, on its own or in a group, goes back to the queue. */
    suspend fun retryFailed() {
        val (singles, groupIds) = mutex.withLock {
            val failed = dao.jobsIn(listOf(DownloadJobState.FAILED.name))
            failed.filter { it.groupId == null }.map { it.id } to failed.mapNotNull { it.groupId }.distinct()
        }
        singles.forEach { retry(it) }
        groupIds.forEach { retryGroup(it) }
    }

    /** Pause all: nothing downloads until [resumePaused]. */
    suspend fun pauseAll() {
        mutex.withLock {
            dao.moveAll(listOf(DownloadJobState.QUEUED.name, DownloadJobState.RUNNING.name), DownloadJobState.PAUSED.name, clock())
        }
        running.stopAll()
        bus.poke()
    }

    suspend fun resumePaused() {
        val moved = mutex.withLock {
            dao.moveAll(listOf(DownloadJobState.PAUSED.name), DownloadJobState.QUEUED.name, clock())
        }
        if (moved > 0) wake()
    }

    /** History: what failed stays 7 days, what was added 30 (11-download-rules.md). */
    suspend fun forgetOld() {
        val now = clock()
        dao.forget(listOf(DownloadJobState.FAILED.name), now - FAILED_KEPT_MS)
        dao.forget(listOf(DownloadJobState.DONE.name, DownloadJobState.OWNED.name, DownloadJobState.CANCELLED.name), now - DONE_KEPT_MS)
    }

    private suspend fun move(id: Long, to: DownloadJobState) {
        val row = dao.job(id) ?: return
        if (!DownloadJobState.of(row.state).finished) dao.update(row.copy(state = to.name, updatedAt = clock()))
    }

    private suspend fun wake() {
        bus.poke()
        starter.start()
    }

    companion object {
        private val REUSABLE = listOf(
            DownloadJobState.QUEUED, DownloadJobState.RUNNING, DownloadJobState.NEEDS_YOU,
            DownloadJobState.PAUSED, DownloadJobState.FAILED,
        ).map { it.name }
        const val FAILED_KEPT_MS = 7L * 24 * 60 * 60 * 1000
        const val DONE_KEPT_MS = 30L * 24 * 60 * 60 * 1000

        /** The same song from the same place, the same way: asking again does not queue it twice. */
        internal fun sameRequest(job: DownloadJob, request: DownloadRequest): Boolean =
            job.origin == request.origin &&
                job.kind == request.kind &&
                job.format == request.format &&
                job.track.title.equals(request.track.title, ignoreCase = true) &&
                job.track.artist.equals(request.track.artist, ignoreCase = true) &&
                job.track.sourceTitle.equals(request.track.sourceTitle, ignoreCase = true) &&
                compatible(job.track.isrc, request.track.isrc) &&
                compatible(job.track.tidalId, request.track.tidalId) &&
                compatible(job.track.qobuzId, request.track.qobuzId) &&
                compatible(job.track.metadataId, request.track.metadataId) &&
                OnlineSourceMatch.lengthAgrees(job.track.durationMs, request.track.durationMs) &&
                job.payload.url == request.payload.url &&
                job.payload.peerUsername == request.payload.peerUsername &&
                job.payload.peerPath == request.payload.peerPath

        private fun compatible(first: String?, second: String?) =
            first.isNullOrBlank() || second.isNullOrBlank() || first.equals(second, ignoreCase = true)
    }
}
