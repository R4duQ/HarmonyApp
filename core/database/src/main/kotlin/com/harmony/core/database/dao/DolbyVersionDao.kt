package com.harmony.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.harmony.core.database.entity.DolbyVersionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DolbyVersionDao {
    @Query("SELECT * FROM dolby_versions ORDER BY addedAt")
    fun observeAll(): Flow<List<DolbyVersionEntity>>

    /** One version per song: a newer download of the song replaces the older link. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(version: DolbyVersionEntity)

    @Query("DELETE FROM dolby_versions WHERE songUri = :songUri AND uri != :keep")
    suspend fun deleteOthersFor(songUri: String, keep: String)

    @Query("DELETE FROM dolby_versions WHERE uri = :uri")
    suspend fun delete(uri: String)
}
