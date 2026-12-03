package com.harmony.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A Dolby file (Atmos or Dolby Digital Plus) kept as another version of a
 * song. It is linked by the song's own file URI rather than its row id, so a
 * rescan that rebuilds the songs table keeps the link; the Dolby file itself is
 * not a song in the library (the scanner leaves its folder out).
 */
@Entity(
    tableName = "dolby_versions",
    indices = [Index("songUri")],
)
data class DolbyVersionEntity(
    @PrimaryKey val uri: String,
    val songUri: String,
    /** A DolbyCodec name. */
    val codec: String,
    val channels: Int?,
    val sampleRateHz: Int?,
    val bitrateKbps: Int?,
    val provider: String?,
    val addedAt: Long,
)
