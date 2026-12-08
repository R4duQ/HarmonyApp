package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SpotiFlacOutputFormat

/**
 * How the queue gets a song (11-download-rules.md R3): which source first,
 * which next when it had nothing, and in what format. No state, no engine:
 * the worker asks, then does.
 */
object DownloadPlanner {
    /** One way of getting a song. */
    enum class Route(val source: DownloadSource?) {
        LOSSLESS(DownloadSource.SPOTIFLAC),
        ATMOS(DownloadSource.SPOTIFLAC),
        SOULSEEK(DownloadSource.SOULSEEK),
        YOUTUBE(DownloadSource.YTCONVERTER),
        DIRECT_FLAC(null),
    }

    fun first(kind: DownloadJobKind): Route = when (kind) {
        DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS -> Route.LOSSLESS
        DownloadJobKind.ATMOS -> Route.ATMOS
        DownloadJobKind.SOULSEEK -> Route.SOULSEEK
        DownloadJobKind.YOUTUBE -> Route.YOUTUBE
        DownloadJobKind.DIRECT_FLAC -> Route.DIRECT_FLAC
    }

    /**
     * After [route] ended in [reason]: the next way, or null for none. Only a
     * song Harmony chooses for ([DownloadJobKind.AUTO]) moves on, and only from
     * the lossless sources to Soulseek, when Soulseek is connected and the
     * lossless sources did not have the song. A check, a slow-down or a lost
     * network is waited out on the same route; YouTube is never chosen.
     */
    fun next(kind: DownloadJobKind, route: Route, reason: DownloadReason, soulseekConnected: Boolean): Route? {
        if (kind != DownloadJobKind.AUTO || route != Route.LOSSLESS || !soulseekConnected) return null
        val notFound = reason is DownloadReason.Failed && reason.problem == DownloadReason.Problem.NOT_FOUND
        return if (notFound) Route.SOULSEEK else null
    }

    /** The format the lossless sources are asked for: what the job asked, else the ceiling in Settings. */
    fun format(asked: SpotiFlacOutputFormat?, ceiling: SpotiFlacOutputFormat): SpotiFlacOutputFormat = asked ?: ceiling

    /** What Soulseek is asked for a song with no search of its own: "artist title". */
    fun soulseekQuery(artist: String, title: String): String =
        listOf(artist, title).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
}
