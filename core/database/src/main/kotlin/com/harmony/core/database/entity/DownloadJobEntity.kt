package com.harmony.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One song in the download queue (11-download-rules.md R7–R9): asked for on a
 * screen, downloaded by the queue's worker, so it carries on after the screen
 * is gone, the app is closed or the network drops (R8).
 *
 * The columns are the song as the screen knew it, what to fetch it with, and
 * where the job is. Names, not enums: the queue in feature/downloads owns the
 * values (DownloadJobState, DownloadJobKind, DownloadReason codes), so adding
 * one never needs a migration.
 */
@Entity(
    tableName = "download_jobs",
    indices = [Index("state"), Index("groupId")],
)
data class DownloadJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Who asked: Get music, the Spotify import, Recognize… */
    val origin: String,
    /** How the song is fetched: the lossless sources, Dolby Atmos, Soulseek, a link. */
    val kind: String,
    /** Queued, running, needs you, paused, done, in the library, failed, cancelled. */
    val state: String,
    /** The group the song belongs to (a Spotify playlist), if any. */
    val groupId: Long? = null,
    /** Its place in the group (the playlist's order); 0 for a song on its own. */
    val position: Int = 0,
    /** Its key in the group (a Spotify track's stable key). */
    val itemKey: String? = null,
    val title: String,
    val artist: String,
    val album: String = "",
    /** The title as the source wrote it, when it had no clean one. */
    val sourceTitle: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0,
    val isrc: String? = null,
    val spotifyId: String? = null,
    /** Deezer's id for the recording, when a search found it. */
    val metadataId: String? = null,
    /** The format asked for from the lossless sources. */
    val format: String? = null,
    /** What the kind needs beyond the song (a link, a Soulseek search or peer), as JSON. */
    val payload: String? = null,
    /** Download even when the library already has the song (Get anyway). */
    val evenIfOwned: Boolean = false,
    /** Why the job is where it is (needs a check, slowed down, no network…). */
    val reason: String? = null,
    /** The engine's own words, under the reason. */
    val message: String? = null,
    /** The source that asked for a check, or the one the song came from. */
    val provider: String? = null,
    /** The file in the music folder, once saved, or the library's copy. */
    val resultUri: String? = null,
    val resultSongId: Long? = null,
    val attempts: Int = 0,
    /** Not before this time (epoch ms): a source asked Harmony to slow down. */
    val notBefore: Long = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Songs asked for together (a Spotify playlist): its jobs download one by one,
 * and when the last one ends the group does what it was for (the playlist is
 * made from the songs in their order).
 */
@Entity(tableName = "download_groups")
data class DownloadGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** What the group is: a Spotify playlist. */
    val kind: String,
    val title: String,
    /** What the group finishes with (the playlist's tracks in order), as JSON. */
    val payload: String? = null,
    /** Running, done or cancelled. */
    val state: String,
    /** The Harmony playlist the group made. */
    val resultPlaylistId: Long? = null,
    val message: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)
