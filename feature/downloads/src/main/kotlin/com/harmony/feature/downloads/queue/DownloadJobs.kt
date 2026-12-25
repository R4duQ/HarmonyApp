package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadJobEntity
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat

/** Where a song in the download queue is. Saved by name (download_jobs.state). */
enum class DownloadJobState {
    QUEUED,
    RUNNING,
    /** Stopped until the listener does something: a check in the browser, connecting Soulseek. */
    NEEDS_YOU,
    PAUSED,
    DONE,
    /** Not downloaded: the library already has it (R6). */
    OWNED,
    FAILED,
    CANCELLED;

    /** Nothing more will happen to it without the listener. */
    val finished: Boolean get() = this == DONE || this == OWNED || this == FAILED || this == CANCELLED

    companion object {
        fun of(name: String): DownloadJobState = entries.firstOrNull { it.name == name } ?: FAILED
    }
}

/** How a song is fetched. Saved by name (download_jobs.kind). */
enum class DownloadJobKind {
    /** Harmony chooses (R3): the lossless sources, then Soulseek when it is connected and they had nothing. */
    AUTO,
    /** The lossless sources only, in [DownloadJob.format]. */
    LOSSLESS,
    /** Only the song's Dolby Atmos file. */
    ATMOS,
    SOULSEEK,
    /** A YouTube link, converted (lossy). */
    YOUTUBE,
    /** A link straight to a FLAC file. */
    DIRECT_FLAC;

    companion object {
        fun of(name: String): DownloadJobKind = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Who asked. Saved by name (download_jobs.origin). */
enum class DownloadOrigin {
    GET_MUSIC,
    SPOTIFY_IMPORT,
    RECOGNIZE,
    LINK;

    companion object {
        fun of(name: String): DownloadOrigin = entries.firstOrNull { it.name == name } ?: GET_MUSIC
    }
}

/**
 * Why a job waits or stopped, saved with it (download_jobs.reason). A failed
 * job saves its [DownloadReason.Problem] name instead.
 */
object DownloadWaits {
    /** Needs a check in the browser; provider = the source, message = its page. */
    const val VERIFY = "VERIFY"
    /** A source asked Harmony to slow down; notBefore = when it carries on. */
    const val SLOWED = "SLOWED"
    /** No network; carries on when it is back. */
    const val OFFLINE = "OFFLINE"
    /** A Soulseek download with Soulseek not connected (after a restart, say). */
    const val SOULSEEK_OFFLINE = "SOULSEEK_OFFLINE"
    /** Added below the quality asked for; message = "CD/HI_RES" (got/wanted). */
    const val ADDED_LOWER = "ADDED_LOWER"
    /** Only a lossy copy came (R12); message = its bitrate in kbps; resultUri = the file, kept until the listener decides. */
    const val ONLY_LOSSY = "ONLY_LOSSY"
}

/** A song in the queue, as the app reads it. */
data class DownloadJob(
    val id: Long,
    val origin: DownloadOrigin,
    val kind: DownloadJobKind,
    val state: DownloadJobState,
    val track: IdentifiedTrack,
    val format: SpotiFlacOutputFormat?,
    val payload: JobPayload,
    val groupId: Long?,
    val position: Int,
    val itemKey: String?,
    val evenIfOwned: Boolean,
    val reason: String?,
    val message: String?,
    val provider: String?,
    val resultUri: String?,
    val resultSongId: Long?,
    val attempts: Int,
    val notBefore: Long,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val title: String get() = track.title.ifBlank { track.sourceTitle }

    companion object {
        fun of(e: DownloadJobEntity) = fromRow(e, JobPayload.decode(e.payload))

        private fun fromRow(e: DownloadJobEntity, payload: JobPayload) = DownloadJob(
            id = e.id,
            origin = DownloadOrigin.of(e.origin),
            kind = DownloadJobKind.of(e.kind),
            state = DownloadJobState.of(e.state),
            track = IdentifiedTrack(
                artist = e.artist,
                title = e.title,
                sourceTitle = e.sourceTitle,
                thumbnailUrl = e.artworkUrl,
                album = e.album,
                durationMs = e.durationMs,
                isrc = e.isrc,
                spotifyId = e.spotifyId,
                metadataId = e.metadataId,
                tidalId = payload.tidalId,
                qobuzId = payload.qobuzId,
            ),
            format = e.format?.let(SpotiFlacOutputFormat::fromName),
            payload = payload,
            groupId = e.groupId,
            position = e.position,
            itemKey = e.itemKey,
            evenIfOwned = e.evenIfOwned,
            reason = e.reason,
            message = e.message,
            provider = e.provider,
            resultUri = e.resultUri,
            resultSongId = e.resultSongId,
            attempts = e.attempts,
            notBefore = e.notBefore,
            createdAt = e.createdAt,
            updatedAt = e.updatedAt,
        )
    }
}

/** A song to put in the queue. */
data class DownloadRequest(
    val track: IdentifiedTrack,
    val kind: DownloadJobKind,
    val origin: DownloadOrigin,
    val format: SpotiFlacOutputFormat? = null,
    val payload: JobPayload = JobPayload(),
    val evenIfOwned: Boolean = false,
    val position: Int = 0,
    val itemKey: String? = null,
) {
    fun entity(state: DownloadJobState, nowMs: Long) = DownloadJobEntity(
        origin = origin.name,
        kind = kind.name,
        state = state.name,
        position = position,
        itemKey = itemKey,
        title = track.title,
        artist = track.artist,
        album = track.album,
        sourceTitle = track.sourceTitle,
        artworkUrl = track.thumbnailUrl,
        durationMs = track.durationMs,
        isrc = track.isrc,
        spotifyId = track.spotifyId,
        metadataId = track.metadataId,
        format = format?.name,
        payload = payload.copy(tidalId = track.tidalId, qobuzId = track.qobuzId).encode(),
        evenIfOwned = evenIfOwned,
        createdAt = nowMs,
        updatedAt = nowMs,
    )
}
