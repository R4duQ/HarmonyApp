package com.harmony.feature.downloads

import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.model.PlayerState
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** One transfer per recording, source and quality. The queue and a tap can join the same download. */
internal class OnlineFetches(
    private val scope: CoroutineScope,
    private val player: StateFlow<PlayerState>,
    private val download: suspend (Fetch) -> PrepareOutcome,
) {
    data class Request(
        val track: CatalogTrack,
        val server: OnlineMixServer?,
        val bitrate: Int,
        val target: File,
        val phone: PhoneMixRecording? = null,
        val folder: String? = null,
    ) {
        val youTube get() = server == null && phone == null
    }
    enum class Purpose { PLAY, NEXT, PREVIEW }

    private val active = ConcurrentHashMap<String, Fetch>()
    @Volatile private var tapped: Fetch? = null
    val videoIds: Set<String> get() = active.values.mapTo(HashSet()) { it.request.track.videoId }

    private fun PlayerState.hasEarlierSong(path: String): Boolean =
        queue.asSequence().drop((queueIndex + 1).coerceAtLeast(0)).any {
            // FLAC is whole before it is queued.
            OnlineSongs.isOnline(it) && !it.uri.endsWith(".flac") && it.uri != "file://$path"
        }

    suspend fun get(
        request: Request,
        purpose: Purpose,
        progressive: Boolean,
        onProgress: (Float?) -> Unit,
    ): PrepareOutcome {
        val path = request.target.path
        if (purpose == Purpose.NEXT) {
            // Keep just the next song ahead. The coordinator can still use ready local copies.
            player.first { !it.hasEarlierSong(path) }
        }
        val fetch = synchronized(active) {
            val previous = active[path]
            val chosen = previous?.takeUnless { it.job.isCancelled }
                ?: Fetch(request, purpose, previous?.job).also { active[path] = it }
            if (purpose == Purpose.PLAY) {
                tapped = chosen
                active.values.filter { it !== chosen && !it.published }.forEach { it.job.cancel() }
            }
            if (purpose == Purpose.PLAY || chosen.purpose == Purpose.PREVIEW) chosen.purpose = purpose
            if (progressive) chosen.earlyRequested = true
            chosen.waiters++
            chosen
        }
        fetch.listeners.add(onProgress)
        fetch.job.start()
        try {
            if (progressive) {
                val audio = select<PreparedAudio?> {
                    fetch.playable.onAwait { it }
                    fetch.job.onJoin { null }
                }
                if (audio != null) synchronized(active) {
                    if (fetch.job.isActive) {
                        fetch.published = true
                        OnlineStreams.put(path, fetch.stream)
                        return PrepareOutcome.Ready(audio)
                    }
                }
            }
            return fetch.job.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return PrepareOutcome.Held("another song came first", retryAfterMs = 0)
        } finally {
            fetch.listeners.remove(onProgress)
            synchronized(active) {
                if (--fetch.waiters == 0 && !fetch.published) fetch.job.cancel()
            }
        }
    }

    inner class Fetch(val request: Request, @Volatile var purpose: Purpose, after: Job?) {
        val part = File(request.target.path + ".part")
        val stream = OnlineStreams.Stream { part.takeIf(File::isFile) ?: request.target.takeIf(File::isFile) }
        val playable = CompletableDeferred<PreparedAudio>()
        val listeners = CopyOnWriteArrayList<(Float?) -> Unit>()
        var waiters = 0
        @Volatile var earlyRequested = false
        @Volatile var published = false
        @Volatile private var loadedMs = 0L

        /** Only audio counts towards the reserve, never cover art, tags or an index. */
        fun received(audio: PreparedAudio, bytes: Long, audioStart: Long) {
            stream.expectedLength = audio.sizeBytes
            loadedMs = (bytes - audioStart).coerceAtLeast(0) * 8 / request.bitrate
            listeners.forEach { it(bytes.toFloat() / audio.sizeBytes) }
            if (loadedMs >= START_MS && bytes < audio.sizeBytes) playable.complete(audio)
        }

        /** Called before lookup and between reads. Playback always wins, including after a seek or skip. */
        suspend fun awaitBandwidth() {
            while (true) {
                currentCoroutineContext().ensureActive()
                val state = player.value
                val current = state.currentSong?.let { active[it.uri.removePrefix("file://")] }
                val manual = tapped
                if (current === this) {
                    // The hand-off is complete. A later skip must give this priority to the new song.
                    if (manual === this && published) synchronized(active) {
                        if (tapped === this) tapped = null
                    }
                    return
                }
                if (this === manual && (!published || current == null)) return
                val focus = current ?: manual
                val position = if (current != null) state.positionMs else 0L
                val reserve = focus == null || focus.loadedMs - position >= RESERVE_MS
                val newTap = manual != null && !manual.published
                // A READY signal and the corresponding queue update run on different coroutines.
                // Do not race a third transfer into that interval.
                val waitingTurn = purpose == Purpose.NEXT && !published &&
                    (state.hasEarlierSong(request.target.path) || active.values.any {
                        it !== this && it !== current && it.purpose == Purpose.NEXT && it.published
                    })
                if (!newTap && !state.isBuffering && reserve && !waitingTurn &&
                    (purpose != Purpose.PREVIEW || focus == null)
                ) return
                delay(100)
            }
        }

        /** A pause between two pieces; none while the listener waits for this song, or is about to. */
        suspend fun rest(ms: Long) {
            repeat((ms / 100).toInt()) {
                val state = player.value
                val current = state.currentSong?.uri == "file://${request.target.path}"
                if (current && (state.isBuffering || loadedMs - state.positionMs < RESERVE_MS)) return
                delay(100)
            }
        }

        val job: Deferred<PrepareOutcome> = scope.async(start = CoroutineStart.LAZY) {
            after?.join()
            awaitBandwidth()
            var result = download(this@Fetch)
            var attempts = 0
            // A queued reader keeps its byte offsets across interruptions. The transport resumes via If-Range.
            while ((published || (earlyRequested && playable.isCompleted)) &&
                result is PrepareOutcome.TemporaryError && (result.retryAfterMs ?: 0) < LIMITED_MS && attempts < RETRIES
            ) {
                delay(minOf(RETRY_MS shl attempts++, RETRY_MAX_MS))
                awaitBandwidth()
                result = download(this@Fetch)
            }
            result
        }

        init {
            job.invokeOnCompletion {
                synchronized(active) {
                    OnlineStreams.finish(request.target.path, stream)
                    active.remove(request.target.path, this)
                    if (tapped === this) tapped = null
                }
            }
        }
    }

    private companion object {
        const val START_MS = 1_500L
        const val RESERVE_MS = 8_000L
        const val RETRIES = 12
        /** A source that asks for a longer wait than this is limiting us: not asked again for this song. */
        const val LIMITED_MS = 60_000L
        const val RETRY_MS = 250L
        const val RETRY_MAX_MS = 3_000L
    }
}
