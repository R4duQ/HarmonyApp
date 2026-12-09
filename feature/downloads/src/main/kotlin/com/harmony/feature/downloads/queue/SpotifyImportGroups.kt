package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.PlaylistTransferTrack
import com.harmony.feature.downloads.PlaylistTransferTrackStatus
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotifyPlaylistTrack

/** A Spotify playlist's song as the download engines look for it. */
fun SpotifyPlaylistTrack.toIdentifiedTrack(): IdentifiedTrack = IdentifiedTrack(
    artist = artists,
    title = title,
    sourceTitle = displayName,
    thumbnailUrl = artworkUrl,
    album = album,
    durationMs = durationMs,
    isrc = isrc,
    spotifyId = spotifyId,
)

/**
 * The Spotify import as a group in the download queue (problem 1): the songs
 * the library lacks are queued together and the playlist is made when the last
 * one ends (SpotifyPlaylistGroups), whether or not the page is still open.
 * No state here: the page asks, then queues, then reads the group back.
 */
object SpotifyImportGroups {
    /** How many Soulseek peers a playlist's song tries, as before. */
    const val MAX_SOULSEEK_SOURCES = 6

    data class Plan(
        val payload: SpotifyGroupPayload,
        /** One per song to get, in the playlist's order. */
        val requests: List<DownloadRequest>,
        /** A song listed twice: the later key follows the first one's download. */
        val sameAs: Map<String, String>,
        /** A song listed twice whose other copy the library already has: nothing to get. */
        val resolved: Map<String, Long>,
    )

    fun plan(
        rows: List<PlaylistTransferTrack>,
        source: DownloadSource,
        format: SpotiFlacOutputFormat,
        preference: SoulseekFormatPreference,
        playlistName: String,
        spotifyPlaylistId: String?,
        existingPlaylistId: Long?,
    ): Plan {
        val inLibrary = rows.mapNotNull { row ->
            val id = row.remote.spotifyId ?: return@mapNotNull null
            row.localSongId?.let { id to it }
        }.toMap()
        val firstKey = mutableMapOf<String, String>()
        val sameAs = mutableMapOf<String, String>()
        val resolved = mutableMapOf<String, Long>()
        val requests = mutableListOf<DownloadRequest>()
        for (row in rows.sortedBy { it.remote.position }) {
            if (row.localSongId != null || !row.selected) continue
            val key = row.remote.stableKey
            val spotifyId = row.remote.spotifyId
            if (spotifyId != null) {
                val owned = inLibrary[spotifyId]
                if (owned != null) {
                    resolved[key] = owned
                    continue
                }
                val first = firstKey[spotifyId]
                if (first != null) {
                    sameAs[key] = first
                    continue
                }
                firstKey[spotifyId] = key
            }
            requests += request(row, source, format, preference, requests.size)
        }
        val entries = rows.map { row ->
            val key = row.remote.stableKey
            SpotifyGroupPayload.Entry(
                key = sameAs[key] ?: key,
                position = row.remote.position,
                songId = row.localSongId ?: resolved[key],
            )
        }
        return Plan(
            payload = SpotifyGroupPayload(playlistName, spotifyPlaylistId, entries, existingPlaylistId),
            requests = requests,
            sameAs = sameAs,
            resolved = resolved,
        )
    }

    private fun request(
        row: PlaylistTransferTrack,
        source: DownloadSource,
        format: SpotiFlacOutputFormat,
        preference: SoulseekFormatPreference,
        position: Int,
    ): DownloadRequest {
        val soulseek = source == DownloadSource.SOULSEEK
        return DownloadRequest(
            track = row.remote.toIdentifiedTrack(),
            kind = if (soulseek) DownloadJobKind.SOULSEEK else DownloadJobKind.LOSSLESS,
            origin = DownloadOrigin.SPOTIFY_IMPORT,
            format = format.takeUnless { soulseek },
            payload = JobPayload(
                query = row.remote.displayName.takeIf { soulseek },
                soulseekPreference = preference.name.takeIf { soulseek },
                maxSources = MAX_SOULSEEK_SOURCES.takeIf { soulseek },
                // The playlist matches by its own rules once the song is in the library,
                checkIdentity = false,
                // which is why the scan must be done before the next song.
                scanNow = true,
            ),
            position = position,
            itemKey = row.remote.stableKey,
        )
    }

    /**
     * The repeats, read back from a group's playlist: a row whose entry points
     * at another row's key follows that row's download. So a page opened again
     * after the import started knows them too.
     */
    fun sameAs(payload: SpotifyGroupPayload, rows: List<PlaylistTransferTrack>): Map<String, String> {
        val keyAt = payload.entries.associate { it.position to it.key }
        return rows.mapNotNull { row ->
            val key = row.remote.stableKey
            keyAt[row.remote.position]?.takeIf { it != key }?.let { key to it }
        }.toMap()
    }

    /** The playlist's rows as the group's songs left them. */
    fun applyJobs(rows: List<PlaylistTransferTrack>, jobs: List<DownloadJob>, sameAs: Map<String, String>): List<PlaylistTransferTrack> {
        val byKey = jobs.filter { it.itemKey != null }.associateBy { it.itemKey!! }
        return rows.map { row ->
            val key = row.remote.stableKey
            val first = sameAs[key]
            val job = byKey[first ?: key] ?: return@map row
            if (first != null) {
                val got = job.resultSongId
                return@map if ((job.state == DownloadJobState.DONE || job.state == DownloadJobState.OWNED) && got != null) {
                    row.copy(status = PlaylistTransferTrackStatus.IN_LIBRARY, localSongId = got, selected = false, detail = SAME_TRACK)
                } else row
            }
            when (job.state) {
                DownloadJobState.QUEUED -> row.copy(
                    status = PlaylistTransferTrackStatus.READY,
                    detail = when (job.reason) {
                        DownloadWaits.SLOWED -> "Slowed by the source · carries on by itself"
                        DownloadWaits.OFFLINE -> "Waiting for the network"
                        else -> "Waiting in the queue"
                    },
                )
                DownloadJobState.RUNNING -> row.copy(
                    status = PlaylistTransferTrackStatus.DOWNLOADING,
                    detail = row.detail.takeIf { row.status == PlaylistTransferTrackStatus.DOWNLOADING } ?: "Downloading…",
                )
                DownloadJobState.NEEDS_YOU -> if (job.reason == DownloadWaits.VERIFY) {
                    row.copy(status = PlaylistTransferTrackStatus.WAITING_FOR_VERIFICATION, detail = "Provider verification required")
                } else {
                    row.copy(status = PlaylistTransferTrackStatus.READY, detail = job.message ?: "Waits for Soulseek to connect")
                }
                DownloadJobState.PAUSED -> row.copy(status = PlaylistTransferTrackStatus.READY, detail = "Paused")
                DownloadJobState.DONE -> row.copy(
                    status = PlaylistTransferTrackStatus.DOWNLOADED,
                    localSongId = job.resultSongId ?: row.localSongId,
                    selected = false,
                    detail = "Downloaded with ${sourceOf(job).displayName}",
                )
                DownloadJobState.OWNED -> row.copy(
                    status = PlaylistTransferTrackStatus.IN_LIBRARY,
                    localSongId = job.resultSongId ?: row.localSongId,
                    selected = false,
                    detail = "Already in your library",
                )
                DownloadJobState.FAILED -> row.copy(
                    status = PlaylistTransferTrackStatus.FAILED,
                    detail = job.message?.take(180) ?: "Download failed",
                )
                DownloadJobState.CANCELLED -> row.copy(status = PlaylistTransferTrackStatus.READY, detail = "Cancelled")
            }
        }
    }

    data class Progress(
        val done: Int,
        val total: Int,
        /** The song downloading now. */
        val currentKey: String?,
        val currentJobId: Long?,
        /** The song that stopped for a source's check; the rest of the lossless songs wait with it. */
        val waitingForCheck: DownloadJob?,
        /** The playlist is made. */
        val finished: Boolean,
        val cancelled: Boolean,
    )

    fun progress(group: DownloadGroupEntity?, jobs: List<DownloadJob>): Progress {
        val running = jobs.firstOrNull { it.state == DownloadJobState.RUNNING }
        return Progress(
            done = jobs.count { it.state.finished },
            total = jobs.size,
            currentKey = running?.itemKey,
            currentJobId = running?.id,
            waitingForCheck = jobs.firstOrNull { it.state == DownloadJobState.NEEDS_YOU && it.reason == DownloadWaits.VERIFY },
            finished = group?.state == DownloadQueueRunner.GROUP_DONE,
            cancelled = group?.state == DownloadQueueRunner.GROUP_CANCELLED,
        )
    }

    /** The running song's last step, as one line and a fraction. */
    fun liveDetail(step: SongDownloader.Step): Pair<String, Float?>? = when (step) {
        is SongDownloader.Step.Engine -> (step.progress.detail ?: step.progress.stage.label) to step.progress.fraction
        is SongDownloader.Step.TryingPeer -> "Source ${step.attempt}/${step.of} · ${step.peer.username}" to null
        is SongDownloader.Step.WaitingForPeer -> when {
            step.again -> "Queue wait ended · asking ${step.peer.username} once more…"
            step.place > 0 -> "Waiting in ${step.peer.username}'s queue (#${step.place})…"
            else -> "Waiting in ${step.peer.username}'s queue…"
        } to null
        is SongDownloader.Step.SavingPeerFile, is SongDownloader.Step.Importing -> "Saving to the library…" to 1f
        is SongDownloader.Step.Validating -> "Checking the file…" to 1f
        else -> null
    }

    private fun sourceOf(job: DownloadJob) =
        if (job.kind == DownloadJobKind.SOULSEEK) DownloadSource.SOULSEEK else DownloadSource.SPOTIFLAC

    const val SAME_TRACK = "Same track already resolved earlier in this playlist"
}
