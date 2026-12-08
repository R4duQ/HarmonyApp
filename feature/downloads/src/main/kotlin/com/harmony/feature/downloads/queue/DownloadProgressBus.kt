package com.harmony.feature.downloads.queue

import com.harmony.core.model.Song
import com.harmony.feature.downloads.SoulseekSearchCandidate
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the queue's running song is doing, in memory: every step would be too
 * many writes for the table, and a step means nothing after a restart. The
 * table says where each job is; this says how far the running one got.
 */
@Singleton
class DownloadProgressBus @Inject constructor() {
    sealed interface Event {
        val jobId: Long

        /** A step of the running download, as SongDownloader reports it. */
        data class Step(override val jobId: Long, val step: SongDownloader.Step) : Event

        /** The song is in the music folder and the history. */
        data class Saved(override val jobId: Long, val saved: SongDownloader.Saved) : Event

        /** Not downloaded: the library already has [song] (R6). */
        data class Owned(override val jobId: Long, val song: Song) : Event

        /**
         * The download stopped with [failure]. [reason] says why and whether Harmony
         * carries on by itself (a slow-down, the network) or needs the listener.
         */
        data class Stopped(override val jobId: Long, val failure: Throwable, val reason: DownloadReason) : Event

        /** Cancelled or paused by the listener. */
        data class Cancelled(override val jobId: Long) : Event
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val _live = MutableStateFlow<Map<Long, SongDownloader.Step>>(emptyMap())

    /** The last step of each running job. */
    val live: StateFlow<Map<Long, SongDownloader.Step>> = _live.asStateFlow()

    fun publish(event: Event) {
        when (event) {
            is Event.Step -> _live.update { it + (event.jobId to event.step) }
            else -> _live.update { it - event.jobId }
        }
        _events.tryEmit(event)
    }

    private val _queueChanges = MutableStateFlow(0L)

    /** Bumped whenever the queue changes: a song waiting out a slow-down does not hold back one asked for now. */
    val queueChanges: StateFlow<Long> = _queueChanges.asStateFlow()

    fun poke() = _queueChanges.update { it + 1 }

    private val handoffs = ConcurrentHashMap<Long, List<SoulseekSearchCandidate>>()

    /** Soulseek results a screen already has, for the job it queued: no second search. */
    fun handOff(jobId: Long, results: List<SoulseekSearchCandidate>) {
        if (results.isNotEmpty()) handoffs[jobId] = results
    }

    fun takeHandOff(jobId: Long): List<SoulseekSearchCandidate>? = handoffs.remove(jobId)
}

/** The queue's running jobs, so one can be stopped from a screen while the others go on. */
@Singleton
class RunningJobs @Inject constructor() {
    private class Entry(val job: Job, val stopEngine: () -> Unit)

    private val entries = ConcurrentHashMap<Long, Entry>()

    fun register(id: Long, job: Job, stopEngine: () -> Unit) {
        entries[id] = Entry(job, stopEngine)
    }

    fun unregister(id: Long) {
        entries.remove(id)
    }

    fun isRunning(id: Long): Boolean = entries.containsKey(id)

    /** Stops [id] if it runs: the engine's transfer first (its files tidied), then its coroutine. */
    fun stop(id: Long): Boolean {
        val entry = entries[id] ?: return false
        runCatching { entry.stopEngine() }
        entry.job.cancel()
        return true
    }

    fun stopAll() {
        entries.keys.toList().forEach(::stop)
    }
}
