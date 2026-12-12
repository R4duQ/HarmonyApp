package com.harmony.feature.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Who may use the native download clients right now, and who goes next.
 *
 * A single download (a song, a Soulseek transfer) has the engines to itself,
 * as before. Album work may run several tracks at once when the engine says it
 * can (Mornye's runtime takes its provider per request, so two downloads no
 * longer change each other's route): callers that are all album transfers
 * share the gate, up to the smallest [run] `parallel` among them.
 *
 * Nobody is turned away any more. A caller that cannot go in waits its turn:
 * - a single download waits for whoever holds the engine to let go, then goes
 *   in ahead of the album tracks that asked after the current ones, so a song
 *   asked for while an album downloads starts at the next track boundary;
 * - single downloads go in the order they asked;
 * - album tracks go in the order they asked, and only while no single waits.
 * A caller cancelled while it waits gives up its place and nothing else.
 *
 * A background transfer ([runInBackground]: an online mix preparing its next
 * song) enters only when nobody holds or waits for the gate, and gives way:
 * any [run] cancels it and takes the gate once it has let go (its files tidied
 * as for any cancel). The background caller gets [DownloadEngineBusyException]
 * and tries again later.
 */
internal object DownloadEngineGate {
    private val lock = Any()
    private var holders = 0
    private var limit = 1
    private var backgroundHeld = false
    private var backgroundJob: Job? = null
    private class ForegroundRequested : CancellationException("a download the user started takes the engine")

    /** Callers of [run] that have not gone in yet, in the order they asked. */
    private val waiting = ArrayList<Waiter>()

    /** Bumped on every change that may let a waiter in. */
    private val changes = MutableStateFlow(0L)

    private class Waiter(val album: Boolean, val parallel: Int) {
        var entered = false
    }

    @Volatile var albumOwnsTransfer: Boolean = false
        private set

    /** How many callers wait for the engine right now. */
    val waitingCount: Int get() = synchronized(lock) { waiting.size }

    /** True when a foreground download holds or is waiting for the engine. */
    val isBusyForBackground: Boolean get() = synchronized(lock) { holders != 0 || waiting.isNotEmpty() }

    suspend fun <T> run(albumTransfer: Boolean = false, parallel: Int = 1, block: suspend () -> T): T {
        val me = Waiter(albumTransfer, parallel.coerceAtLeast(1))
        // In line before the background is asked to leave, so it cannot slip back in.
        synchronized(lock) { waiting += me }
        try {
            yieldBackground()
            changes.first { tryEnter(me) }
        } catch (e: Throwable) {
            synchronized(lock) {
                if (me.entered) release() else waiting.remove(me)
                bump()
            }
            throw e
        }
        return try { block() } finally { leave() }
    }

    suspend fun <T> runInBackground(block: suspend () -> T): T = coroutineScope {
        val job = async(start = CoroutineStart.LAZY) { block() }
        synchronized(lock) {
            if (holders != 0 || waiting.isNotEmpty()) {
                job.cancel()
                throw DownloadEngineBusyException()
            }
            holders = 1
            limit = 1
            albumOwnsTransfer = false
            backgroundHeld = true
            backgroundJob = job
        }
        try {
            job.await()
        } catch (e: CancellationException) {
            // Cancelled by a download the user started, not by our own caller: tell it apart.
            if (e is ForegroundRequested && currentCoroutineContext().isActive) throw DownloadEngineBusyException()
            throw e
        } finally {
            // await() can return as soon as the mix session is cancelled, before
            // its native transfer has stopped and released the staging files.
            if (!job.isCompleted) withContext(NonCancellable) { job.join() }
            synchronized(lock) {
                backgroundHeld = false
                backgroundJob = null
            }
            leave()
        }
    }

    /** Asks a background holder to let go; the caller then waits like anyone else. */
    private fun yieldBackground() {
        val job = synchronized(lock) { backgroundJob.takeIf { backgroundHeld } } ?: return
        job.cancel(ForegroundRequested())
    }

    private fun tryEnter(me: Waiter): Boolean = synchronized(lock) {
        val mayEnter = if (!me.album) {
            holders == 0 && waiting.first { !it.album } === me
        } else {
            // Album tracks stack only with album tracks, only as far as each allows, and never past a waiting song.
            waiting.none { !it.album } && waiting.first { it.album } === me &&
                (holders == 0 || (albumOwnsTransfer && holders < minOf(limit, me.parallel)))
        }
        if (!mayEnter) return@synchronized false
        waiting.remove(me)
        me.entered = true
        if (holders == 0) {
            holders = 1
            limit = me.parallel
            albumOwnsTransfer = me.album
        } else {
            holders++
            limit = minOf(limit, me.parallel)
        }
        // Another album track may fit beside this one.
        bump()
        true
    }

    private fun leave() = synchronized(lock) {
        release()
        bump()
    }

    /** Under [lock]. */
    private fun release() {
        holders--
        if (holders == 0) { albumOwnsTransfer = false; limit = 1 }
    }

    /** Under [lock]. */
    private fun bump() {
        changes.value = changes.value + 1
    }
}
class DownloadEngineBusyException : Exception("Another download is active. Wait for it to finish, then resume.")
