package com.harmony.feature.downloads

import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.OnlineStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The songs coming from YouTube now. One song is downloaded once, however many
 * ask for it, and stops when nobody does; the one being played while it comes
 * goes on to its end and has the connection to itself.
 */
internal class OnlineFetches(
    private val scope: CoroutineScope,
    /** Where a video is downloaded. */
    private val workDir: (videoId: String) -> File,
    /** What came of the download in a folder, and the length YouTube lists for it. */
    private val source: (File) -> File?,
    private val length: (File) -> Long?,
    /** Downloads a song to its place in the cache, or goes on with it. */
    private val download: suspend (Fetch) -> PrepareOutcome,
) {
    /** By video id. Added to only under its own lock. */
    private val fetches = ConcurrentHashMap<String, Fetch>()
    private val playing = MutableStateFlow<Fetch?>(null)

    val videoIds: Set<String> get() = fetches.keys

    /** All of [track], after the song being played now has come. */
    suspend fun whole(track: CatalogTrack, onProgress: (Float?) -> Unit): PrepareOutcome {
        playing.first { it == null || it.track.videoId == track.videoId }
        return joined(track, onProgress) { it.result() }
    }

    /** As much of [track] as it takes to play it from [path], where the player finds the rest as it comes. */
    suspend fun start(track: CatalogTrack, path: String, onProgress: (Float?) -> Unit): PrepareOutcome {
        // Someone is waiting for this one: the others go on later, from where they are.
        fetches.values.forEach { if (it.track.videoId != track.videoId && !it.played) it.job.cancel() }
        return joined(track, onProgress) { fetch ->
            val length = select<Long?> {
                fetch.playable.onAwait { it }
                fetch.job.onJoin { null }
            }
            if (length == null || !play(fetch, path)) fetch.result()
            else PrepareOutcome.Ready(PreparedAudio(path, "AAC", null, null, length, 0, null))
        }
    }

    /** From here on [fetch] is the player's: it goes on, whoever stops waiting. False when it is over already. */
    private fun play(fetch: Fetch, path: String): Boolean {
        val before = synchronized(fetches) {
            if (!fetch.job.isActive) return false
            fetch.played = true
            playing.value.also { playing.value = fetch }
        }
        if (!fetch.job.isActive) playing.compareAndSet(fetch, null)
        if (before !== fetch) before?.job?.cancel()
        OnlineStreams.put(path, fetch.stream).forEach { gone ->
            // One that is not whole stays, to be continued.
            val folder = gone.whole?.parentFile ?: return@forEach
            if (fetches.values.none { it.workDir == folder }) folder.deleteRecursively()
        }
        return true
    }

    private suspend fun <T> joined(track: CatalogTrack, onProgress: (Float?) -> Unit, block: suspend (Fetch) -> T): T {
        val fetch = synchronized(fetches) {
            val now = fetches[track.videoId]
            val fetch = now?.takeUnless { it.job.isCancelled } ?: Fetch(track, after = now?.job).also { fetches[track.videoId] = it }
            fetch.waiting++
            fetch
        }
        fetch.listeners += onProgress
        fetch.job.start()
        try {
            return block(fetch)
        } finally {
            fetch.listeners -= onProgress
            synchronized(fetches) { if (--fetch.waiting == 0 && !fetch.played) fetch.job.cancel() }
        }
    }

    /** One song on its way, for everyone who asked for it. */
    inner class Fetch(val track: CatalogTrack, after: Job?) {
        val listeners = CopyOnWriteArrayList<(Float?) -> Unit>()
        /** The song's length, once enough of it came to start. */
        val playable = CompletableDeferred<Long>()
        var waiting = 0
        @Volatile var played = false
        /** Another video's folder when the recommended one can't be had. */
        @Volatile var workDir: File = workDir(track.videoId)
        val stream = OnlineStreams.Stream { source(workDir) }

        val job: Deferred<PrepareOutcome> = scope.async(start = CoroutineStart.LAZY) {
            // The one before was stopped, and may still be letting go of the same files.
            after?.join()
            coroutineScope {
                val watch = launch { awaitPlayable() }
                var outcome = download(this@Fetch)
                var tries = 0
                // Being listened to: a connection that comes and goes is waited for, not the end of the song.
                while (played && outcome.isPassing() && stream.whole == null && tries < RETRIES) {
                    delay(minOf(RETRY_MS shl tries++, RETRY_MAX_MS))
                    outcome = download(this@Fetch)
                }
                watch.cancel()
                outcome
            }
        }

        init {
            job.invokeOnCompletion {
                stream.over = true
                fetches.remove(track.videoId, this)
                playing.compareAndSet(this, null)
            }
        }

        /** How it ended; "later" when a song someone tapped took its place. */
        suspend fun result(): PrepareOutcome = try {
            job.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            PrepareOutcome.Held("another song came first", TAKEN_RETRY_MS)
        }

        private suspend fun awaitPlayable() {
            while (true) {
                if (stream.whole != null || (stream.file()?.length() ?: 0L) >= PLAYABLE_BYTES) {
                    val length = length(workDir)
                    // Another recording is not played at all: the whole file is turned away later.
                    if (OnlineSourceMatch.lengthAgrees(length, track.durationMs)) playable.complete(length ?: track.durationMs ?: 0L)
                    return
                }
                delay(100)
            }
        }
    }

    private fun PrepareOutcome.isPassing() = this is PrepareOutcome.Held || this is PrepareOutcome.TemporaryError && !blocksQueue

    companion object {
        /** About four seconds of music, with the index YouTube puts in front. */
        const val PLAYABLE_BYTES = 64L * 1024
        private const val TAKEN_RETRY_MS = 8_000L
        /** Two minutes and a half in all. */
        private const val RETRIES = 12
        private const val RETRY_MS = 2_000L
        private const val RETRY_MAX_MS = 15_000L
    }
}
