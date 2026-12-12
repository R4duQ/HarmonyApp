package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.HarmonyDownloadException
import com.harmony.feature.downloads.SoulseekException
import com.harmony.feature.downloads.SoulseekQueuedException
import com.harmony.feature.downloads.SpotiFlacException
import com.harmony.feature.downloads.SpotiFlacFailureKind
import com.harmony.feature.downloads.SpotiFlacFailures
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale

/** The colour family a state word is drawn in (06-ux-copy.md §8); never the only signal. */
enum class DownloadTone { MUTED, AMBER, SLATE, MOSS, WINE }

/**
 * Where a download stands, in the words of 11-download-rules.md R10, and,
 * when it stopped, why (R11). One value per row; every surface (Add, the
 * album page, Activity, Downloads, the notification) shows the same one.
 *
 * Text lives in string resources and is chosen by the UI; this says only
 * which state it is and the numbers the words need.
 */
sealed interface DownloadReason {
    val tone: DownloadTone

    /** Harmony carries on by itself from here, with nothing for the listener to do (R13). */
    val continuesOnItsOwn: Boolean get() = false

    /** Nothing more will happen to this download. */
    val finished: Boolean get() = false

    data object Queued : DownloadReason {
        override val tone = DownloadTone.MUTED
        override val continuesOnItsOwn = true
    }

    data object Finding : DownloadReason {
        override val tone = DownloadTone.AMBER
        override val continuesOnItsOwn = true
    }

    /** Getting… 34%; [fraction] is null while the size is not known yet. */
    data class Running(val fraction: Float?) : DownloadReason {
        override val tone = DownloadTone.AMBER
        override val continuesOnItsOwn = true
        val percent: Int? get() = fraction?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
    }

    /** Getting song 4 of 9 (an album, a playlist, Discover). */
    data class GroupRunning(val position: Int, val total: Int) : DownloadReason {
        override val tone = DownloadTone.AMBER
        override val continuesOnItsOwn = true
    }

    /** Slowed by Tidal · continues at 14:32. */
    data class Slowed(val provider: String?, val resumeAtMs: Long) : DownloadReason {
        override val tone = DownloadTone.SLATE
        override val continuesOnItsOwn = true
    }

    data object Offline : DownloadReason {
        override val tone = DownloadTone.SLATE
        override val continuesOnItsOwn = true
    }

    data object WaitingForWifi : DownloadReason {
        override val tone = DownloadTone.SLATE
        override val continuesOnItsOwn = true
    }

    /** Needs a quick check: a source wants the browser. */
    data class NeedsCheck(val provider: String?, val verificationUrl: String?) : DownloadReason {
        override val tone = DownloadTone.SLATE
    }

    /** Only a lossy copy exists (R12): stops for [Get it anyway] · [Skip]. */
    data class OnlyLossy(val bitrateKbps: Int?) : DownloadReason {
        override val tone = DownloadTone.SLATE
    }

    data object Paused : DownloadReason {
        override val tone = DownloadTone.MUTED
    }

    data object Added : DownloadReason {
        override val tone = DownloadTone.MOSS
        override val finished = true
    }

    /** Added in CD quality · Hi-Res wasn't available (R12's quiet note). */
    data class AddedLower(val got: Quality, val wanted: Quality) : DownloadReason {
        override val tone = DownloadTone.MOSS
        override val finished = true
    }

    data object Owned : DownloadReason {
        override val tone = DownloadTone.MOSS
        override val finished = true
    }

    /** Partly added · 8 of 9. */
    data class Partial(val added: Int, val total: Int) : DownloadReason {
        override val tone = DownloadTone.WINE
        override val finished = true
    }

    /** Couldn't get it, with the three parts of R11 chosen by [problem]. */
    data class Failed(val problem: Problem, val details: String? = null) : DownloadReason {
        override val tone = DownloadTone.WINE
        override val finished = true
    }

    /** What went wrong, one per row of 06-ux-copy.md §7. */
    enum class Problem {
        /** No lossless source had it (`NOT_FOUND`). */
        NOT_FOUND,
        /** Not in lossless and not on Soulseek either: offers YouTube (lossy). */
        NOTHING_ANYWHERE,
        TIMEOUT,
        /** The file arrived damaged, after the one automatic retry (R13). */
        INTEGRITY,
        DISK_FULL,
        /** Harmony can't save to the music folder any more: sends the listener to Settings (R17). */
        FOLDER_LOST,
        CONVERSION,
        SOULSEEK_NOT_CONNECTED,
        SOULSEEK_NO_RESULTS,
        SOULSEEK_UNREACHABLE,
        YOUTUBE,
        /** Android stopped the background work. */
        ANDROID_STOPPED,
        OTHER,
    }

    enum class Quality { LOSSY, CD, HI_RES }
}

object DownloadReasons {
    /** How long to wait when a source is asked too often and gives no time (06 §7.1: "in 2 minutes"). */
    const val DEFAULT_SLOW_DOWN_MS = 2 * 60_000L

    /**
     * The state a failure leaves a download in. Rate limits, a lost network
     * and checks are not failures to the listener: Harmony waits (R13).
     *
     * [triedSoulseek] turns "not found in lossless" into "not anywhere",
     * which offers YouTube instead of Soulseek.
     */
    fun fromFailure(
        failure: Throwable,
        source: DownloadSource,
        nowMs: Long,
        triedSoulseek: Boolean = false,
        slowDownMs: Long = DEFAULT_SLOW_DOWN_MS,
    ): DownloadReason {
        storageProblem(failure)?.let { return DownloadReason.Failed(it, detailsOf(failure)) }
        if (isOffline(failure)) return DownloadReason.Offline
        return when (failure) {
            is SpotiFlacException -> fromSpotiFlac(failure, nowMs, triedSoulseek, slowDownMs)
            is SoulseekQueuedException -> DownloadReason.Failed(DownloadReason.Problem.SOULSEEK_UNREACHABLE, failure.message)
            is SoulseekException -> DownloadReason.Failed(soulseekProblem(failure), failure.message)
            is HarmonyDownloadException -> DownloadReason.Failed(
                if (source == DownloadSource.YTCONVERTER) DownloadReason.Problem.YOUTUBE else DownloadReason.Problem.CONVERSION,
                failure.technicalDetails ?: failure.userMessage,
            )
            is IllegalStateException ->
                // SoulseekClient.requireConnected and the workers' check(connected) say so this way.
                if (source == DownloadSource.SOULSEEK && mentionsConnection(failure.message)) {
                    DownloadReason.Failed(DownloadReason.Problem.SOULSEEK_NOT_CONNECTED, failure.message)
                } else {
                    DownloadReason.Failed(DownloadReason.Problem.OTHER, detailsOf(failure))
                }
            else -> DownloadReason.Failed(
                if (source == DownloadSource.YTCONVERTER) DownloadReason.Problem.YOUTUBE else DownloadReason.Problem.OTHER,
                detailsOf(failure),
            )
        }
    }

    private fun fromSpotiFlac(
        failure: SpotiFlacException,
        nowMs: Long,
        triedSoulseek: Boolean,
        slowDownMs: Long,
    ): DownloadReason = when (SpotiFlacFailures.kind(failure.errorType, failure.message)) {
        SpotiFlacFailureKind.VERIFICATION -> DownloadReason.NeedsCheck(
            provider = failure.provider ?: failure.verificationChallenge?.providerId,
            verificationUrl = failure.verificationChallenge?.verificationUrl ?: failure.verificationUrl,
        )
        SpotiFlacFailureKind.RATE_LIMITED -> DownloadReason.Slowed(failure.provider, nowMs + (failure.retryAfterMs ?: slowDownMs))
        SpotiFlacFailureKind.NO_NETWORK -> DownloadReason.Offline
        SpotiFlacFailureKind.TIMEOUT -> failed(DownloadReason.Problem.TIMEOUT, failure)
        SpotiFlacFailureKind.INTEGRITY -> failed(DownloadReason.Problem.INTEGRITY, failure)
        SpotiFlacFailureKind.NOT_FOUND -> failed(
            if (triedSoulseek) DownloadReason.Problem.NOTHING_ANYWHERE else DownloadReason.Problem.NOT_FOUND,
            failure,
        )
        SpotiFlacFailureKind.LOCAL -> failed(DownloadReason.Problem.CONVERSION, failure)
        SpotiFlacFailureKind.OTHER -> failed(DownloadReason.Problem.OTHER, failure)
    }

    /** Whether the worker tries once more by itself before saying "Couldn't get it" (R13). */
    fun retriesOnce(reason: DownloadReason): Boolean =
        reason is DownloadReason.Failed && reason.problem == DownloadReason.Problem.INTEGRITY

    /** The state of a SpotiFLAC download from its progress: Finding until bytes move. */
    fun fromProgress(progress: SpotiFlacTransferProgress): DownloadReason = when (progress.stage) {
        SpotiFlacStage.PREPARING, SpotiFlacStage.PROVIDERS, SpotiFlacStage.RESOLVING -> DownloadReason.Finding
        SpotiFlacStage.COMPLETED -> DownloadReason.Running(1f)
        else -> DownloadReason.Running(progress.fraction)
    }

    /**
     * What arrived against what was asked for (R12). Lossless below the ceiling
     * is *Added* with a quiet note; lossy when lossless was wanted stops for the
     * listener; MP3 asked for is simply *Added*.
     */
    fun fromResult(
        requested: SpotiFlacOutputFormat,
        lossless: Boolean,
        bitDepth: Int?,
        sampleRateHz: Int?,
        bitrateKbps: Int? = null,
    ): DownloadReason {
        if (!requested.isLosslessOutput) return DownloadReason.Added
        if (!lossless) return DownloadReason.OnlyLossy(bitrateKbps)
        val wanted = qualityOf(requested)
        val got = qualityOf(lossless = true, bitDepth = bitDepth, sampleRateHz = sampleRateHz)
        return if (got < wanted) DownloadReason.AddedLower(got, wanted) else DownloadReason.Added
    }

    fun qualityOf(format: SpotiFlacOutputFormat): DownloadReason.Quality = when (format) {
        SpotiFlacOutputFormat.FLAC_HI_RES_96 -> DownloadReason.Quality.HI_RES
        SpotiFlacOutputFormat.FLAC_LOSSLESS -> DownloadReason.Quality.CD
        SpotiFlacOutputFormat.MP3_320 -> DownloadReason.Quality.LOSSY
    }

    /**
     * Hi-Res is more than CD in either measure: 24 bits, or a rate above 48 kHz.
     * Unknown numbers count as CD, since a lossless file is at least that.
     */
    fun qualityOf(lossless: Boolean, bitDepth: Int?, sampleRateHz: Int?): DownloadReason.Quality = when {
        !lossless -> DownloadReason.Quality.LOSSY
        (bitDepth ?: 0) > 16 || (sampleRateHz ?: 0) > 48_000 -> DownloadReason.Quality.HI_RES
        else -> DownloadReason.Quality.CD
    }

    private fun failed(problem: DownloadReason.Problem, failure: SpotiFlacException) =
        DownloadReason.Failed(problem, failure.technicalDetails ?: failure.message)

    private fun soulseekProblem(failure: SoulseekException): DownloadReason.Problem {
        val text = failure.message.orEmpty().lowercase(Locale.ROOT)
        return when {
            "no matching" in text || "no results" in text || "nobody" in text -> DownloadReason.Problem.SOULSEEK_NO_RESULTS
            mentionsConnection(text) -> DownloadReason.Problem.SOULSEEK_NOT_CONNECTED
            else -> DownloadReason.Problem.SOULSEEK_UNREACHABLE
        }
    }

    private fun mentionsConnection(message: String?): Boolean {
        val text = message.orEmpty().lowercase(Locale.ROOT)
        return "not connected" in text || "disconnected" in text || "connect soulseek" in text ||
            "connect to soulseek" in text || "log in" in text || "login" in text
    }

    /** A lost network anywhere in the chain, whatever wrapped it. */
    private fun isOffline(failure: Throwable): Boolean = causes(failure).any {
        it is UnknownHostException || it is ConnectException ||
            (it is IOException && it.message.orEmpty().contains("network is unreachable", ignoreCase = true))
    } && causes(failure).none { it is SocketTimeoutException }

    private fun storageProblem(failure: Throwable): DownloadReason.Problem? {
        for (cause in causes(failure)) {
            val text = cause.message.orEmpty().lowercase(Locale.ROOT)
            if ("enospc" in text || "no space left" in text) return DownloadReason.Problem.DISK_FULL
            // A tree URI whose grant Android took back answers with one of these.
            if (cause is SecurityException) return DownloadReason.Problem.FOLDER_LOST
            if (cause is FileNotFoundException && "content://" in text) return DownloadReason.Problem.FOLDER_LOST
        }
        return null
    }

    private fun causes(failure: Throwable): Sequence<Throwable> =
        generateSequence(failure) { it.cause?.takeIf { cause -> cause !== it } }.take(8)

    private fun detailsOf(failure: Throwable): String = failure.message ?: failure.javaClass.simpleName
}
