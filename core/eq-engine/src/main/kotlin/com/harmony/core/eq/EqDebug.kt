package com.harmony.core.eq

import android.os.SystemClock
import android.util.Log
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Diagnostics for the playback chain, in Logcat under the tag `EQ_DEBUG`
 * (`adb logcat -s EQ_DEBUG`), so a stall or a silence can be matched to the
 * moment it happened:
 *
 *  - `NAN_HEAL`: the engine found non-finite state and healed it in place;
 *  - `CORRUPT_INPUT`: samples that were NaN, infinite or beyond +24 dBFS were repaired;
 *  - `PARTIAL_FRAME`: a buffer ended mid-frame; the bytes were carried over, not left behind;
 *  - `PIPELINE_WEDGED`: the EQ pipeline took no input with nothing to output, and was flushed;
 *  - `DECODER_ERROR`, `DECODER_SKIP`: a decode or container error, and the hop past it;
 *  - `PLAYBACK_STALL`: playback stood still at one position, and was nudged on.
 *
 * Every kind is rate-limited (one line per kind per second, with a count of
 * what was folded in), so a burst on the audio thread can't flood the log.
 * Rate-limiting is lock-free and log formatting / Binder IPC / listener dispatch
 * happen off the audio thread on a dedicated daemon worker.
 * Times are given as the media position where the caller knows it, and as
 * seconds into the stream since the last flush otherwise.
 */
object EqDebug {
    const val TAG = "EQ_DEBUG"

    /** Set false to silence everything (it is cheap either way: nothing is formatted unless logged). */
    @Volatile
    var enabled: Boolean = true

    /** Called with every line that is logged; tests and in-app diagnostics can watch it. */
    @Volatile
    var listener: ((kind: String, message: String) -> Unit)? = null

    private const val MIN_INTERVAL_MS = 1_000L
    private const val NEVER_LOGGED = Long.MIN_VALUE
    private const val MAX_QUEUED = 64

    private enum class Kind(val tag: String, val warn: Boolean) {
        NAN_HEAL("NAN_HEAL", warn = true),
        CORRUPT_INPUT("CORRUPT_INPUT", warn = true),
        PARTIAL_FRAME("PARTIAL_FRAME", warn = false),
        PIPELINE_WEDGED("PIPELINE_WEDGED", warn = true),
        DECODER_ERROR("DECODER_ERROR", warn = true),
        DECODER_SKIP("DECODER_SKIP", warn = true),
        PLAYBACK_STALL("PLAYBACK_STALL", warn = true),
    }

    private class LogEntry(
        val kind: Kind,
        val folded: Int,
        val preformatted: String? = null,
        val formatMessage: (() -> String)? = null,
    )

    private val lastLoggedMs = AtomicLongArray(Kind.entries.size).apply {
        for (i in 0 until length()) set(i, NEVER_LOGGED)
    }
    private val foldedCounts = AtomicIntegerArray(Kind.entries.size)

    private val queue = ConcurrentLinkedQueue<LogEntry>()
    private val queueSize = AtomicInteger(0)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "harmony-eq-debug").apply { isDaemon = true }
    }
    private val drainTask = Runnable {
        while (true) {
            val entry = queue.poll() ?: break
            queueSize.decrementAndGet()
            try {
                val text = entry.preformatted ?: run {
                    val extra = if (entry.folded > 0) " (+${entry.folded} more since the last line)" else ""
                    entry.formatMessage?.invoke().orEmpty() + extra
                }
                if (entry.kind.warn) Log.w(TAG, "${entry.kind.tag} $text") else Log.d(TAG, "${entry.kind.tag} $text")
            } catch (_: Throwable) {
                // Diagnostics must never crash the daemon worker.
            }
        }
    }

    fun nanHealed(times: Int, framesIntoStream: Long, sampleRate: Int) =
        log(Kind.NAN_HEAL) {
            "engine healed non-finite state ${times}x at ${at(framesIntoStream, sampleRate)}; playback continued"
        }

    fun corruptInput(samples: Int, framesIntoStream: Long, sampleRate: Int) =
        log(Kind.CORRUPT_INPUT) {
            "$samples NaN/Inf/out-of-range input samples repaired at ${at(framesIntoStream, sampleRate)}"
        }

    fun partialFrame(bytes: Int, frameBytes: Int) =
        log(Kind.PARTIAL_FRAME) { "buffer ended mid-frame: $bytes of $frameBytes bytes carried over" }

    fun pipelineWedged(remainingBytes: Int, presentationTimeUs: Long) =
        log(Kind.PIPELINE_WEDGED) {
            "EQ pipeline took none of $remainingBytes bytes at ${presentationTimeUs / 1000} ms with nothing to output; flushed it"
        }

    fun decoderError(code: String, positionMs: Long, detail: String?) =
        log(Kind.DECODER_ERROR) { "$code at $positionMs ms${detail?.let { ": $it" }.orEmpty()}" }

    fun decoderSkip(fromMs: Long, toMs: Long) =
        log(Kind.DECODER_SKIP) { "skipping past a bad stretch: $fromMs ms -> $toMs ms" }

    fun playbackStall(state: String, positionMs: Long, stuckMs: Long, nudgeToMs: Long) =
        log(Kind.PLAYBACK_STALL) {
            "playback stood still at $positionMs ms for $stuckMs ms ($state); nudged to $nudgeToMs ms"
        }

    private fun at(frames: Long, sampleRate: Int): String =
        if (sampleRate > 0) String.format(Locale.ROOT, "%.3f s into the stream", frames.toDouble() / sampleRate)
        else "frame $frames"

    private fun elapsedMs(): Long = try {
        SystemClock.elapsedRealtime()
    } catch (_: Throwable) {
        0L
    }

    /** Returns folded count (>= 0) if this call won the rate-limit slot, or -1 if folded. */
    private fun tryAcquireSlot(kind: Kind): Int {
        val idx = kind.ordinal
        val now = elapsedMs()
        while (true) {
            val last = lastLoggedMs.get(idx)
            if (last != NEVER_LOGGED && now != 0L && now - last < MIN_INTERVAL_MS) {
                foldedCounts.incrementAndGet(idx)
                return -1
            }
            if (lastLoggedMs.compareAndSet(idx, last, now)) {
                return foldedCounts.getAndSet(idx, 0)
            }
        }
    }

    private fun enqueue(kind: Kind, folded: Int, formatMessage: () -> String) {
        val activeListener = listener
        val entry = if (activeListener != null) {
            val extra = if (folded > 0) " (+$folded more since the last line)" else ""
            val text = formatMessage() + extra
            try {
                activeListener.invoke(kind.tag, text)
            } catch (_: Throwable) {
                // Diagnostics must never crash the caller.
            }
            LogEntry(kind, folded, preformatted = text)
        } else {
            LogEntry(kind, folded, formatMessage = formatMessage)
        }
        if (queueSize.incrementAndGet() > MAX_QUEUED) {
            queueSize.decrementAndGet()
            return
        }
        queue.offer(entry)
        worker.execute(drainTask)
    }

    private inline fun log(kind: Kind, crossinline message: () -> String) {
        if (!enabled) return
        val folded = tryAcquireSlot(kind)
        if (folded < 0) return
        enqueue(kind, folded) { message() }
    }
}
