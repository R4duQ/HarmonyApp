package com.harmony.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.harmony.core.database.entity.DolbyVersionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DolbyVersionDao {
    @Query("SELECT * FROM dolby_versions ORDER BY addedAt")
    fun observeAll(): Flow<List<DolbyVersionEntity>>

    @Query("SELECT * FROM dolby_versions")
    suspend fun getAll(): List<DolbyVersionEntity>

    /** One version per song: a newer download of the song replaces the older link. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(version: DolbyVersionEntity)

    @Query("DELETE FROM dolby_versions WHERE songUri = :songUri AND uri != :keep")
    suspend fun deleteOthersFor(songUri: String, keep: String)

    @Query("DELETE FROM dolby_versions WHERE uri IN (:uris)")
    suspend fun deleteByUris(uris: List<String>)

    @Query("DELETE FROM dolby_versions WHERE uri = :uri")
    suspend fun delete(uri: String)

    @Transaction
    suspend fun replaceVersion(version: DolbyVersionEntity, obsoleteUris: List<String>) {
        upsert(version)
        if (obsoleteUris.isNotEmpty()) {
            deleteByUris(obsoleteUris)
        }
        deleteOthersFor(version.songUri, keep = version.uri)
    }
}
