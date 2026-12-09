package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SoulseekSearchCandidate
import com.harmony.feature.downloads.SpotiFlacOutputFormat

/**
 * What Get music puts in the download queue for each of its ways (problem 1):
 * the same song, source and format the page used to download itself, now
 * saved so the queue's worker carries on after the page is gone.
 */
object GetMusicRequests {
    /** The page that follows a job: one per way, as the page shows one of each. */
    enum class Slot { LOSSLESS, SOULSEEK, YOUTUBE, DIRECT_FLAC }

    fun slot(kind: DownloadJobKind): Slot = when (kind) {
        DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS, DownloadJobKind.ATMOS -> Slot.LOSSLESS
        DownloadJobKind.SOULSEEK -> Slot.SOULSEEK
        DownloadJobKind.YOUTUBE -> Slot.YOUTUBE
        DownloadJobKind.DIRECT_FLAC -> Slot.DIRECT_FLAC
    }

    /** The lossless sources, in [format], checked by Harmony's spectral check once saved. */
    fun lossless(track: IdentifiedTrack, format: SpotiFlacOutputFormat) = DownloadRequest(
        track = track,
        kind = DownloadJobKind.LOSSLESS,
        origin = DownloadOrigin.GET_MUSIC,
        format = format,
        payload = JobPayload(inspect = true),
    )

    /** Only the song's Dolby Atmos file. */
    fun atmos(track: IdentifiedTrack) = DownloadRequest(
        track = track,
        kind = DownloadJobKind.ATMOS,
        origin = DownloadOrigin.GET_MUSIC,
    )

    /**
     * The Soulseek file the listener tapped, asked first; then the page's other
     * close matches. With no song identified, the history is named after the file.
     */
    fun soulseek(
        candidate: SoulseekSearchCandidate,
        identified: IdentifiedTrack?,
        query: String,
        preference: SoulseekFormatPreference,
    ) = DownloadRequest(
        track = identified ?: IdentifiedTrack(
            artist = "",
            title = "",
            sourceTitle = candidate.fileNameOnly.substringBeforeLast('.').trim(),
        ),
        kind = DownloadJobKind.SOULSEEK,
        origin = DownloadOrigin.GET_MUSIC,
        payload = JobPayload(
            query = query.trim().ifBlank { null },
            soulseekPreference = preference.name,
            peerUsername = candidate.username,
            peerPath = candidate.filename,
            inspect = true,
        ),
    )

    /** A YouTube link, converted on the phone. */
    fun youTube(url: String, identified: IdentifiedTrack?) = DownloadRequest(
        track = identified ?: IdentifiedTrack(artist = "", title = "", sourceTitle = url.trim()),
        kind = DownloadJobKind.YOUTUBE,
        origin = DownloadOrigin.GET_MUSIC,
        payload = JobPayload(url = url.trim(), baseName = identified?.displayName ?: DEFAULT_NAME),
    )

    /** A link straight to a FLAC file. */
    fun directFlac(url: String, identified: IdentifiedTrack?) = DownloadRequest(
        track = identified ?: IdentifiedTrack(artist = "", title = "", sourceTitle = url.trim().substringAfterLast('/').ifBlank { url.trim() }),
        kind = DownloadJobKind.DIRECT_FLAC,
        origin = DownloadOrigin.GET_MUSIC,
        payload = JobPayload(url = url.trim(), baseName = identified?.displayName ?: DEFAULT_NAME, inspect = true),
    )

    /**
     * The songs Get music asked for that are still under way, for a page opened
     * again: the newest of each way. Paused songs wait for Resume, not the page.
     */
    fun reattach(jobs: List<DownloadJob>): List<DownloadJob> = jobs
        .filter { it.origin == DownloadOrigin.GET_MUSIC && it.groupId == null }
        .filter { !it.state.finished && it.state != DownloadJobState.PAUSED }
        .groupBy { slot(it.kind) }
        .map { (_, sameWay) -> sameWay.maxBy { it.createdAt } }
        .sortedBy { it.createdAt }

    private const val DEFAULT_NAME = "Harmony download"
}
