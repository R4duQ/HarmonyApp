package com.harmony.feature.downloads

import android.net.Uri

data class IdentifiedTrack(
    val artist: String,
    val title: String,
    val sourceTitle: String,
    val thumbnailUrl: String? = null,
    val album: String = "",
    val durationMs: Long = 0L,
    val isrc: String? = null,
    /** Native Spotify id when the track came from Playlist Transfer. */
    val spotifyId: String? = null,
    /** Deezer metadata id used by the existing manual SpotiFLAC search. */
    val metadataId: String? = null,
    /** Album-level tags, for a track downloaded as part of an album. */
    val albumTags: AlbumTags? = null,
    /** Exact Tidal track id when known (preserves Tidal's separate Dolby Atmos track id). */
    val tidalId: String? = null,
    /** Qobuz's recording id, independent of the Deezer metadata id. */
    val qobuzId: String? = null,
) {
    val displayName: String
        get() = listOf(artist, title)
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .ifBlank { sourceTitle.ifBlank { "Harmony download" } }
}


/**
 * The album a track belongs to, written into its file by the download
 * engine (Mornye's and SpotiFLAC's request contract v1: track_number,
 * disc_number, total_tracks, total_discs, release_date, album_artist), so
 * the album's songs group and sort as one album everywhere.
 */
data class AlbumTags(
    val albumArtist: String,
    val trackNumber: Int,
    val discNumber: Int,
    val totalTracks: Int,
    val totalDiscs: Int,
    /** "2013-05-17", "2013" or "". */
    val releaseDate: String,
)

data class SpotiFlacSearchCandidate(
    val metadataId: String,
    val artist: String,
    val title: String,
    val album: String,
    val durationMs: Long,
    val thumbnailUrl: String?,
    val matchScore: Int,
    val rank: Long = 0L,
    /** Where the metadata came from: "Tidal", "Qobuz" (SpotiFLAC providers), "Deezer" or "Apple Music". */
    val source: String = "Deezer",
    /** The recording code when the source gave one; the download engine matches by it first. */
    val isrc: String? = null,
    /**
     * True when the source says this exact recording has a Dolby Atmos version
     * (Tidal's or Amazon's track-level audio mode). False also means "unknown":
     * Deezer and Apple Music do not say.
     */
    val dolbyAtmos: Boolean = false,
    /** Exact Tidal track id when the result came from Tidal search. */
    val tidalId: String? = null,
    /** True when a previous Atmos check confirmed no Atmos version exists for this recording. */
    val dolbyUnavailable: Boolean = false,
    val qobuzId: String? = null,
    val spotifyId: String? = null,
) {
    val displayName: String
        get() = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" - ")

    /** Only numeric Deezer ids belong in metadataId. Keep the provider's own ids separately. */
    internal fun toIdentifiedTrack() = IdentifiedTrack(
        artist = artist,
        title = title,
        sourceTitle = displayName,
        thumbnailUrl = thumbnailUrl,
        album = album,
        durationMs = durationMs,
        isrc = isrc,
        metadataId = metadataId.takeIf { it.isNotEmpty() && it.all(Char::isDigit) },
        tidalId = tidalId,
        qobuzId = qobuzId,
        spotifyId = spotifyId,
    )
}

data class ConvertedFlac(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
)

data class ValidatedFlac(
    val finalUrl: String,
    val suggestedFileName: String?,
    val contentType: String?,
)

enum class HarmonyDownloadStatus {
    PENDING,
    RUNNING,
    PAUSED,
    SUCCESSFUL,
    FAILED,
}

data class HarmonyDownloadProgress(
    val id: Long,
    val status: HarmonyDownloadStatus,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val reason: Int = 0,
    val localUri: Uri? = null,
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

class HarmonyDownloadException(
    val userMessage: String,
    val technicalDetails: String? = null,
    cause: Throwable? = null,
) : Exception(userMessage, cause)
