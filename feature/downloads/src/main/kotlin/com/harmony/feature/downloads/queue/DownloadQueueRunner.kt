package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SpotiFlacOutputFormat

import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.database.entity.DownloadJobEntity
import com.harmony.core.model.Song
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SpotiFlacException
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the queue fetches songs with (RealQueueEngine: SongDownloader and the engines). */
internal interface QueueEngine {
    fun soulseekConnected(): Boolean

    suspend fun fetch(job: DownloadJob, route: DownloadPlanner.Route, onStep: (SongDownloader.Step) -> Unit): SongDownloader.Saved

    /** Stops the engine's transfer on [route]; its files are tidied as for any cancel. */
    fun stop(route: DownloadPlanner.Route)

    /** The quality Harmony asks for when a job names none (Settings › Adding music). */
    fun ceiling(): SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_LOSSLESS
}

/** What the queue asks the library (RealQueueLibrary). */
internal interface QueueLibrary {
    /** The library's copy of [job]'s song, when downloading it again would be a duplicate (R6). */
    suspend fun owned(job: DownloadJob): Song?

    /** The library's row for a song just saved, once scanned: a group needs it. */
    suspend fun songFor(saved: SongDownloader.Saved, job: DownloadJob): Song?
}

/** What a group does once all its songs have ended (SpotifyPlaylistGroups: makes the playlist). */
internal interface GroupFinisher {
    data class Result(val playlistId: Long?, val message: String?)

    suspend fun finish(group: DownloadGroupEntity, jobs: List<DownloadJob>): Result
}

/**
 * Runs the download queue, one song at a time, until nothing is left that
 * Harmony can do by itself (11-download-rules.md R8, R9, R13). The worker
 * calls [run]; everything a screen does goes through the table
 * (DownloadJobRepository), so the queue carries on without the screen.
 *
 * For each song: the library first (R6), then the planner's route, then the
 * next route when Harmony chose the source and the first had nothing (R3).
 * What stops a song decides where it goes: a check waits for the listener and
 * holds back the other songs from the same sources; a slow-down waits until
 * its time; no network waits for the network; a damaged file is tried once
 * more; anything else is "Couldn't get it" with the engine's words.
 */
internal class DownloadQueueRunner @Inject constructor(
    private val dao: DownloadJobDao,
    private val engine: QueueEngine,
    private val library: QueueLibrary,
    private val groups: GroupFinisher,
    private val bus: DownloadProgressBus,
    private val running: RunningJobs,
) {
    /** Clock for the waits; tests pass a virtual one. */
    internal var clock: () -> Long = System::currentTimeMillis
    private val dbMutex = Mutex()

    sealed interface Idle {
        data object Empty : Idle
        /** The songs left need the network. */
        data object Offline : Idle
        /** The songs left are slowed down until [atMs], further than worth waiting here. */
        data class Until(val atMs: Long) : Idle
    }

    private sealed interface Outcome {
        data class Saved(val saved: SongDownloader.Saved, val route: DownloadPlanner.Route) : Outcome
        data class Owned(val song: Song) : Outcome
        data class Failed(val failure: Throwable, val reason: DownloadReason) : Outcome
        /** The listener cancelled or paused it. */
        data object Stopped : Outcome
    }

    /** [onJob]: the song that starts now (null: none), for the notification. */
    suspend fun run(onJob: suspend (DownloadJob?) -> Unit = {}): Idle {
        // A song that was running when the process died goes back to the queue.
        dao.moveAll(listOf(DownloadJobState.RUNNING.name), DownloadJobState.QUEUED.name, clock())
        val offline = mutableSetOf<Long>()
        while (true) {
            currentCoroutineContext().ensureActive()
            finishCompletedGroups()
            val seen = bus.queueChanges.value
            val queued = dao.jobsIn(listOf(DownloadJobState.QUEUED.name)).map(DownloadJob::of)
            val now = clock()
            // Ignore stale verification holds older than VERIFY_HOLD_WINDOW_MS so an abandoned
            // job from an earlier session never permanently freezes newly requested downloads.
            val checkUntil = dao.jobsIn(listOf(DownloadJobState.NEEDS_YOU.name))
                .filter { it.reason == DownloadWaits.VERIFY && (now - it.updatedAt) in 0L until VERIFY_HOLD_WINDOW_MS }
                .filterNot { JobPayload.decode(it.payload).checkThisTrackOnly }
                .maxOfOrNull { it.updatedAt + VERIFY_HOLD_WINDOW_MS }
            // A check only holds back *other* songs for a bounded time. Arrange
            // a wake even if the browser never sends a verification event.
            val wake = checkUntil?.takeIf { queued.any { job -> QueueOrder.usesLosslessSources(job.kind) } }
            when (val next = QueueOrder.next(queued, now, checkUntil != null, offline)) {
                is QueueOrder.Next.Run -> {
                    // From the tap to the start of its turn (retries included): the first part of "slow to start".
                    DiagnosticsLog.line("QUEUE", "start job=${next.job.id} waited_ms=${(now - next.job.createdAt).coerceAtLeast(0L)} attempt=${next.job.attempts + 1}")
                    onJob(next.job)
                    try {
                        runJob(next.job, offline)
                    } catch (cancelled: CancellationException) {
                        // The worker itself was stopped: the song goes back to the queue,
                        // unless the listener already put it somewhere (paused, cancelled).
                        withContext(NonCancellable) { requeueIfRunning(next.job.id) }
                        throw cancelled
                    }
                }
                is QueueOrder.Next.Wait -> {
                    if (wake != null && wake <= next.atMs) return Idle.Until(wake)
                    val wait = next.atMs - clock()
                    if (wait > MAX_WAIT_HERE_MS) return Idle.Until(next.atMs)
                    onJob(null)
                    // Waits, but a song asked for meanwhile does not wait behind it.
                    withTimeoutOrNull(wait.coerceAtLeast(1)) { bus.queueChanges.first { it != seen } }
                }
                QueueOrder.Next.Offline -> return Idle.Offline
                QueueOrder.Next.Nothing -> return if (wake != null) Idle.Until(wake) else Idle.Empty
            }
        }
    }

    private suspend fun runJob(job: DownloadJob, offline: MutableSet<Long>) {
        if (!updateIfState(job.id, DownloadJobState.QUEUED) {
                it.copy(state = DownloadJobState.RUNNING.name, reason = null, message = null)
            }
        ) return
        val route = AtomicReference(DownloadPlanner.first(job.kind))
        val started = clock()
        DiagnosticsLog.line("DOWNLOAD", "job=${job.id} origin=${job.origin} kind=${job.kind} format=${job.format} started")
        val outcome = coroutineScope {
            val work = async { attempt(job) { route.set(it) } }
            running.register(job.id, work) { engine.stop(route.get()) }
            try {
                work.await()
            } catch (cancelled: CancellationException) {
                // Only this song was stopped (from a screen); the queue goes on.
                if (currentCoroutineContext().isActive) Outcome.Stopped else throw cancelled
            } finally {
                running.unregister(job.id)
            }
        }
        record(job, outcome, offline)
        val status = when (outcome) {
            is Outcome.Saved -> "saved bytes=${outcome.saved.sizeBytes}"
            is Outcome.Owned -> "already_in_library"
            is Outcome.Failed -> when (val reason = outcome.reason) {
                is DownloadReason.Failed -> "failed problem=${reason.problem} type=${outcome.failure.javaClass.simpleName}"
                is DownloadReason.Slowed -> "busy retryMs=${reason.resumeAtMs - clock()}"
                is DownloadReason.NeedsCheck -> "verification_required page=${reason.verificationUrl != null}"
                else -> "waiting reason=${reason.javaClass.simpleName}"
            }
            Outcome.Stopped -> "stopped"
        }
        DiagnosticsLog.line("DOWNLOAD", "job=${job.id} route=${route.get()} $status ms=${clock() - started}")
        job.groupId?.let { finishGroupIfDone(it) }
    }

    private suspend fun attempt(job: DownloadJob, onRoute: (DownloadPlanner.Route) -> Unit): Outcome {
        if (!job.evenIfOwned && checksLibrary(job.kind)) {
            library.owned(job)?.let { return Outcome.Owned(it) }
        }
        var route = DownloadPlanner.first(job.kind)
        var triedSoulseek = false
        while (true) {
            onRoute(route)
            try {
                val saved = engine.fetch(job, route) { step -> bus.publish(DownloadProgressBus.Event.Step(job.id, step)) }
                return Outcome.Saved(saved, route)
            } catch (timeout: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                return Outcome.Failed(timeout, DownloadReason.Failed(DownloadReason.Problem.TIMEOUT, "The transfer timed out."))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (route == DownloadPlanner.Route.SOULSEEK) triedSoulseek = true
                val reason = DownloadReasons.fromFailure(failure, route.source ?: DownloadSource.SPOTIFLAC, clock(), triedSoulseek)
                route = DownloadPlanner.next(job.kind, route, reason, engine.soulseekConnected())
                    ?: return Outcome.Failed(failure, reason)
            }
        }
    }

    private suspend fun record(job: DownloadJob, outcome: Outcome, offline: MutableSet<Long>) {
        when (outcome) {
            is Outcome.Owned -> {
                val updated = updateIfState(job.id, DownloadJobState.RUNNING) {
                    it.copy(state = DownloadJobState.OWNED.name, resultUri = outcome.song.uri, resultSongId = outcome.song.id)
                }
                if (updated) {
                    bus.publish(DownloadProgressBus.Event.Owned(job.id, outcome.song))
                } else {
                    publishCancelledIfNeeded(job.id)
                }
            }
            is Outcome.Saved -> {
                val saved = outcome.saved
                // A group finds its songs in the library by id (the playlist is made from them).
                val songId = if (job.groupId != null) {
                    runCatching { library.songFor(saved, job)?.id }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrNull()
                } else null
                val judged = qualityOf(job, outcome.route, saved)
                val lower = judged as? DownloadReason.AddedLower
                // Lossless was asked for and only a lossy copy came: the listener decides (R12).
                val lossy = (judged as? DownloadReason.OnlyLossy)?.takeIf { job.groupId == null }
                val updated = updateIfState(job.id, DownloadJobState.RUNNING) {
                    if (lossy != null) return@updateIfState it.copy(
                        state = DownloadJobState.NEEDS_YOU.name,
                        resultUri = saved.uri,
                        provider = saved.provider ?: saved.soulseekUsername ?: it.provider,
                        reason = DownloadWaits.ONLY_LOSSY,
                        message = lossy.bitrateKbps?.toString(),
                    )
                    it.copy(
                        state = DownloadJobState.DONE.name,
                        resultUri = saved.uri,
                        resultSongId = songId,
                        provider = saved.provider ?: saved.soulseekUsername ?: it.provider,
                        reason = lower?.let { DownloadWaits.ADDED_LOWER },
                        message = lower?.let { l -> "${l.got.name}/${l.wanted.name}" },
                    )
                }
                if (updated) {
                    bus.publish(DownloadProgressBus.Event.Saved(job.id, saved))
                } else {
                    publishCancelledIfNeeded(job.id)
                }
            }
            is Outcome.Failed -> {
                if (recordFailure(job, outcome.reason, outcome.failure, offline)) {
                    bus.publish(DownloadProgressBus.Event.Stopped(job.id, outcome.failure, outcome.reason))
                } else {
                    publishCancelledIfNeeded(job.id)
                }
            }
            Outcome.Stopped -> {
                // The screen put it where it belongs (cancelled, paused) before stopping it.
                requeueIfRunning(job.id, to = DownloadJobState.CANCELLED)
                publishCancelledIfNeeded(job.id)
            }
        }
    }

    /**
     * What arrived against what was asked (R10, R12), for the ways that aim
     * at lossless: the lossless sources, and Soulseek when Harmony chose it.
     * Null for the rest (a link, an MP3 asked for, Dolby Atmos).
     */
    private fun qualityOf(job: DownloadJob, route: DownloadPlanner.Route, saved: SongDownloader.Saved): DownloadReason? {
        val aimsLossless = route == DownloadPlanner.Route.LOSSLESS ||
            (route == DownloadPlanner.Route.SOULSEEK && job.kind == DownloadJobKind.AUTO)
        if (!aimsLossless) return null
        val asked = DownloadPlanner.format(job.format, engine.ceiling())
        return DownloadReasons.fromResult(asked, saved.lossless, saved.bitDepth, saved.sampleRateHz, saved.bitrateKbps)
    }

    private suspend fun recordFailure(job: DownloadJob, reason: DownloadReason, failure: Throwable, offline: MutableSet<Long>): Boolean {
        return when (reason) {
            is DownloadReason.NeedsCheck -> updateIfState(job.id, DownloadJobState.RUNNING) {
                it.copy(
                    state = DownloadJobState.NEEDS_YOU.name,
                    reason = DownloadWaits.VERIFY,
                    provider = reason.provider,
                    message = reason.verificationUrl,
                    payload = job.payload.copy(checkThisTrackOnly = (failure as? SpotiFlacException)?.otherSourceCheckedTrack == true).encode(),
                )
            }
            is DownloadReason.Slowed -> updateIfState(job.id, DownloadJobState.RUNNING) {
                it.copy(
                    state = DownloadJobState.QUEUED.name,
                    reason = DownloadWaits.SLOWED,
                    provider = reason.provider,
                    notBefore = reason.resumeAtMs,
                )
            }
            DownloadReason.Offline -> updateIfState(job.id, DownloadJobState.RUNNING) {
                it.copy(state = DownloadJobState.QUEUED.name, reason = DownloadWaits.OFFLINE)
            }.also { updated ->
                if (updated) offline += job.id
            }
            is DownloadReason.Failed -> {
                val attempts = job.attempts + 1
                when {
                    reason.problem == DownloadReason.Problem.SOULSEEK_NOT_CONNECTED -> updateIfState(job.id, DownloadJobState.RUNNING) {
                        it.copy(state = DownloadJobState.NEEDS_YOU.name, reason = DownloadWaits.SOULSEEK_OFFLINE, message = reason.details)
                    }
                    // A damaged file is tried once more by itself (R13).
                    DownloadReasons.retriesOnce(reason) && attempts < MAX_ATTEMPTS -> updateIfState(job.id, DownloadJobState.RUNNING) {
                        it.copy(state = DownloadJobState.QUEUED.name, attempts = attempts)
                    }
                    else -> updateIfState(job.id, DownloadJobState.RUNNING) {
                        it.copy(
                            state = DownloadJobState.FAILED.name,
                            attempts = attempts,
                            reason = reason.problem.name,
                            message = (reason.details ?: failure.message)?.take(MAX_MESSAGE),
                        )
                    }
                }
            }
            else -> updateIfState(job.id, DownloadJobState.RUNNING) {
                it.copy(state = DownloadJobState.FAILED.name, reason = DownloadReason.Problem.OTHER.name, message = failure.message?.take(MAX_MESSAGE))
            }
        }
    }

    private suspend fun finishCompletedGroups() {
        val runningGroups = dao.observeGroups().first().filter { it.state == GROUP_RUNNING }
        for (group in runningGroups) {
            finishGroupIfDone(group.id)
        }
    }

    private suspend fun publishCancelledIfNeeded(id: Long) {
        if (dao.job(id)?.state != DownloadJobState.PAUSED.name) {
            bus.publish(DownloadProgressBus.Event.Cancelled(id))
        }
    }

    private suspend fun finishGroupIfDone(groupId: Long) {
        val group = dao.group(groupId) ?: return
        if (group.state != GROUP_RUNNING) return
        val jobs = dao.jobsInGroup(groupId).map(DownloadJob::of)
        if (jobs.any { !it.state.finished }) return
        val result = try {
            groups.finish(group, jobs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            GroupFinisher.Result(null, failure.message ?: failure.javaClass.simpleName)
        }
        dao.updateGroup(
            group.copy(state = GROUP_DONE, resultPlaylistId = result.playlistId, message = result.message, updatedAt = clock()),
        )
        bus.poke()
    }

    private suspend fun requeueIfRunning(id: Long, to: DownloadJobState = DownloadJobState.QUEUED) {
        updateIfState(id, DownloadJobState.RUNNING) { it.copy(state = to.name) }
    }

    private suspend fun updateIfState(
        id: Long,
        expected: DownloadJobState,
        change: (DownloadJobEntity) -> DownloadJobEntity,
    ): Boolean = dbMutex.withLock {
        val row = dao.job(id) ?: return@withLock false
        if (row.state != expected.name) return@withLock false
        dao.update(change(row).copy(updatedAt = clock()))
        true
    }

    private fun checksLibrary(kind: DownloadJobKind): Boolean =
        kind == DownloadJobKind.AUTO || kind == DownloadJobKind.LOSSLESS || kind == DownloadJobKind.SOULSEEK

    companion object {
        /** A slow-down shorter than this is waited out with the notification up; a longer one ends the run. */
        const val MAX_WAIT_HERE_MS = 10 * 60_000L

        /** How long a pending verification job holds back newer lossless jobs before expiring as stale. */
        const val VERIFY_HOLD_WINDOW_MS = 10 * 60_000L
        const val MAX_ATTEMPTS = 2
        private const val MAX_MESSAGE = 2_000
        const val GROUP_RUNNING = "RUNNING"
        const val GROUP_DONE = "DONE"
        const val GROUP_CANCELLED = "CANCELLED"
    }
}
