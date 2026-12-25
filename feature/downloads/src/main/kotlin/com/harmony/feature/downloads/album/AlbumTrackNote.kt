package com.harmony.feature.downloads.album

import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.queue.DownloadReason
import com.harmony.feature.downloads.queue.DownloadReasons

/**
 * What an album's song says about itself besides its status: why it failed
 * (R11), or a quiet note once it is here (R12, Dolby Atmos). The saved album
 * keeps one text per track (AlbumJourneyTrack.error), so the kind is written
 * as a code the page puts into words in the app's language; texts saved by
 * older versions are still read.
 */
sealed interface AlbumTrackNote {
    data class Failed(val problem: DownloadReason.Problem) : AlbumTrackNote
    data object Offline : AlbumTrackNote
    data object Slowed : AlbumTrackNote
    /** Lossless, but only CD where Hi-Res was asked for. */
    data object AddedInCd : AlbumTrackNote
    data class DolbyKept(val from: String) : AlbumTrackNote
    data class NoDolby(val why: Why) : AlbumTrackNote

    enum class Why { NO_VERSION, NO_DECODER, NEEDS_CHECK, OTHER }

    companion object {
        private const val PREFIX = "#"
        private const val OFFLINE = "OFFLINE"
        private const val SLOWED = "SLOWED"
        private const val CD = "ADDED_IN_CD"

        /** The code saved for a song whose download failed. */
        fun ofFailure(failure: Throwable, source: DownloadSource, nowMs: Long): String {
            // The worker's own check for room says so in words, as an IllegalStateException.
            if (failure is IllegalStateException && failure.message.orEmpty().contains("storage", ignoreCase = true)) {
                return PREFIX + DownloadReason.Problem.DISK_FULL.name
            }
            return PREFIX + when (val reason = DownloadReasons.fromFailure(failure, source, nowMs)) {
                is DownloadReason.Failed -> reason.problem.name
                DownloadReason.Offline -> OFFLINE
                is DownloadReason.Slowed -> SLOWED
                else -> DownloadReason.Problem.OTHER.name
            }
        }

        /** The code saved for a song that arrived, or null when there is nothing to add. */
        fun ofSaved(asked: SpotiFlacOutputFormat, lossless: Boolean, bitDepth: Int?, sampleRateHz: Int?): String? =
            if (lossless && DownloadReasons.fromResult(asked, true, bitDepth, sampleRateHz) is DownloadReason.AddedLower) PREFIX + CD else null

        fun of(text: String?): AlbumTrackNote? {
            if (text.isNullOrBlank()) return null
            if (text.startsWith(PREFIX)) return when (val code = text.removePrefix(PREFIX)) {
                OFFLINE -> Offline
                SLOWED -> Slowed
                CD -> AddedInCd
                else -> Failed(DownloadReason.Problem.entries.firstOrNull { it.name == code } ?: DownloadReason.Problem.OTHER)
            }
            // DolbyCompanionDownloads' notes: "Dolby Atmos kept, from Tidal.", "No Dolby Atmos: … (type)".
            val kept = text.substringAfter(" kept, from ", "")
            if (kept.isNotEmpty()) return DolbyKept(kept.trim().removeSuffix("."))
            if (text.startsWith("No Dolby Atmos")) return NoDolby(
                when {
                    "no_playable_dolby" in text || "no Dolby decoder" in text -> Why.NO_DECODER
                    "no_dolby_version" in text || "no_atmos_version" in text || "no_dolby_source" in text -> Why.NO_VERSION
                    "verification_required" in text -> Why.NEEDS_CHECK
                    else -> Why.OTHER
                },
            )
            // An older version's raw message.
            return Failed(DownloadReason.Problem.OTHER)
        }
    }
}
