package com.harmony.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.harmony.core.database.entity.AnalysisResultEntity
import com.harmony.core.database.entity.SongEntity
import kotlinx.coroutines.flow.Flow

/**
 * Ready for Phase 5 (analysis pipeline) and Phase 6 (similarity index load).
 * Declared now so the energy-based smart playlists compile against it.
 */
@Dao
interface AnalysisDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(result: AnalysisResultEntity)

    @Query("SELECT * FROM analysis_results WHERE songId = :songId")
    suspend fun bySongId(songId: Long): AnalysisResultEntity?

    @Query("SELECT songId, analyzedAtFileHash, analysisVersion FROM analysis_results")
    suspend fun analysisKeys(): List<AnalysisKeyRow>

    data class AnalysisKeyRow(val songId: Long, val analyzedAtFileHash: String, val analysisVersion: Int)

    @Query("SELECT songId, embeddingBlob FROM analysis_results")
    suspend fun allEmbeddings(): List<EmbeddingRow>

    data class EmbeddingRow(val songId: Long, val embeddingBlob: ByteArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EmbeddingRow) return false
            return songId == other.songId && embeddingBlob.contentEquals(other.embeddingBlob)
        }

        override fun hashCode(): Int {
            var result = songId.hashCode()
            result = 31 * result + embeddingBlob.contentHashCode()
            return result
        }
    }

    /**
     * Everything the similarity index needs, as one observable query: it
     * re-emits whenever analysis writes a row or a song is deleted, which is
     * what keeps the in-memory index in sync with zero explicit signaling.
     *
     * Carries the full perceptual profile (not just energy) so mood-filtered
     * Smart Shuffle can score real mood fit via MoodProfiles.score, instead
     * of the energy-only proxy the index originally shipped with.
     */
    @Query(
        """
        SELECT r.songId, r.embeddingBlob, r.energy, r.bpm, s.albumId,
               r.danceability, r.acousticness, r.instrumentalness, r.brightness,
               r.warmth, r.aggressiveness, r.calmness, r.happiness, r.sadness, r.tension
        FROM analysis_results r JOIN songs s ON s.id = r.songId
        """
    )
    fun observeIndexRows(): Flow<List<IndexRow>>

    data class IndexRow(
        val songId: Long,
        val embeddingBlob: ByteArray,
        val energy: Float,
        val bpm: Float?,
        val albumId: Long,
        val danceability: Float,
        val acousticness: Float,
        val instrumentalness: Float,
        val brightness: Float,
        val warmth: Float,
        val aggressiveness: Float,
        val calmness: Float,
        val happiness: Float,
        val sadness: Float,
        val tension: Float,
    ) {
        fun perceptualArray(): FloatArray = floatArrayOf(
            energy, danceability, acousticness, instrumentalness, brightness,
            warmth, aggressiveness, calmness, happiness, sadness, tension,
        )

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is IndexRow) return false
            return songId == other.songId &&
                embeddingBlob.contentEquals(other.embeddingBlob) &&
                energy == other.energy &&
                bpm == other.bpm &&
                albumId == other.albumId &&
                danceability == other.danceability &&
                acousticness == other.acousticness &&
                instrumentalness == other.instrumentalness &&
                brightness == other.brightness &&
                warmth == other.warmth &&
                aggressiveness == other.aggressiveness &&
                calmness == other.calmness &&
                happiness == other.happiness &&
                sadness == other.sadness &&
                tension == other.tension
        }

        override fun hashCode(): Int {
            var result = songId.hashCode()
            result = 31 * result + embeddingBlob.contentHashCode()
            result = 31 * result + energy.hashCode()
            result = 31 * result + (bpm?.hashCode() ?: 0)
            result = 31 * result + albumId.hashCode()
            result = 31 * result + danceability.hashCode()
            result = 31 * result + acousticness.hashCode()
            result = 31 * result + instrumentalness.hashCode()
            result = 31 * result + brightness.hashCode()
            result = 31 * result + warmth.hashCode()
            result = 31 * result + aggressiveness.hashCode()
            result = 31 * result + calmness.hashCode()
            result = 31 * result + happiness.hashCode()
            result = 31 * result + sadness.hashCode()
            result = 31 * result + tension.hashCode()
            return result
        }
    }

    @Query(
        """
        SELECT songId, energy, danceability, acousticness, instrumentalness,
               brightness, warmth, aggressiveness, calmness, happiness, sadness, tension
        FROM analysis_results
        """
    )
    fun observePerceptualRows(): Flow<List<PerceptualRow>>

    /** [observePerceptualRows], once: Smart Shuffle's energy and mood steering. */
    @Query(
        """
        SELECT songId, energy, danceability, acousticness, instrumentalness,
               brightness, warmth, aggressiveness, calmness, happiness, sadness, tension
        FROM analysis_results
        """
    )
    suspend fun perceptualRows(): List<PerceptualRow>

    /**
     * What Smart Shuffle's cold start can borrow from this analysis for a song
     * not yet measured in 24-D: the band split, the crest and the tempo.
     */
    @Query("SELECT songId, bassEnergy, midEnergy, trebleEnergy, rms, peakLevel, bpm, beatConfidence FROM analysis_results")
    suspend fun coldStartRows(): List<ColdStartRow>

    /** [coldStartRows] for some songs only (at most 900 ids a call: SQLite's variable limit). */
    @Query(
        "SELECT songId, bassEnergy, midEnergy, trebleEnergy, rms, peakLevel, bpm, beatConfidence " +
            "FROM analysis_results WHERE songId IN (:songIds)"
    )
    suspend fun coldStartRowsFor(songIds: List<Long>): List<ColdStartRow>

    /** [perceptualRows] for some songs only (at most 900 ids a call). */
    @Query(
        """
        SELECT songId, energy, danceability, acousticness, instrumentalness,
               brightness, warmth, aggressiveness, calmness, happiness, sadness, tension
        FROM analysis_results WHERE songId IN (:songIds)
        """
    )
    suspend fun perceptualRowsFor(songIds: List<Long>): List<PerceptualRow>

    data class ColdStartRow(
        val songId: Long,
        val bassEnergy: Float,
        val midEnergy: Float,
        val trebleEnergy: Float,
        val rms: Float,
        val peakLevel: Float,
        val bpm: Float?,
        val beatConfidence: Float?,
    )

    @Query("SELECT COUNT(*) FROM analysis_results")
    suspend fun count(): Int

    data class PerceptualRow(
        val songId: Long,
        val energy: Float, val danceability: Float, val acousticness: Float,
        val instrumentalness: Float, val brightness: Float, val warmth: Float,
        val aggressiveness: Float, val calmness: Float, val happiness: Float,
        val sadness: Float, val tension: Float,
    )

    @Query(
        """
        SELECT s.* FROM songs_effective s JOIN analysis_results r ON r.songId = s.id
        ORDER BY r.energy DESC LIMIT :limit
        """
    )
    fun observeHighestEnergy(limit: Int): Flow<List<SongEntity>>

    @Query(
        """
        SELECT s.* FROM songs_effective s JOIN analysis_results r ON r.songId = s.id
        ORDER BY r.energy ASC LIMIT :limit
        """
    )
    fun observeLowestEnergy(limit: Int): Flow<List<SongEntity>>
}
