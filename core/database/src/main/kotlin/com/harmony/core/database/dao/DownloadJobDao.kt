package com.harmony.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.database.entity.DownloadJobEntity
import kotlinx.coroutines.flow.Flow

/** The download queue's songs and groups. States are passed in: the queue owns their names. */
@Dao
interface DownloadJobDao {
    /** Every job, in the order it was asked for. */
    @Query("SELECT * FROM download_jobs ORDER BY createdAt, id")
    fun observeJobs(): Flow<List<DownloadJobEntity>>

    @Query("SELECT * FROM download_jobs WHERE id = :id")
    fun observeJob(id: Long): Flow<DownloadJobEntity?>

    @Query("SELECT * FROM download_jobs WHERE id = :id")
    suspend fun job(id: Long): DownloadJobEntity?

    @Query("SELECT * FROM download_jobs WHERE state IN (:states) ORDER BY createdAt, id")
    suspend fun jobsIn(states: List<String>): List<DownloadJobEntity>

    @Query("SELECT * FROM download_jobs WHERE groupId = :groupId ORDER BY position, id")
    suspend fun jobsInGroup(groupId: Long): List<DownloadJobEntity>

    @Insert
    suspend fun insert(job: DownloadJobEntity): Long

    @Insert
    suspend fun insertAll(jobs: List<DownloadJobEntity>): List<Long>

    @Update
    suspend fun update(job: DownloadJobEntity)

    /** Moves every job in [from] to [to]: running ones back to the queue after a restart, everything to paused. */
    @Query("UPDATE download_jobs SET state = :to, updatedAt = :now WHERE state IN (:from)")
    suspend fun moveAll(from: List<String>, to: String, now: Long): Int

    /** The jobs that waited for [reason] (a check, Soulseek) go back to the queue. */
    @Query(
        "UPDATE download_jobs SET state = :queued, reason = NULL, message = NULL, updatedAt = :now " +
            "WHERE state = :waiting AND reason = :reason",
    )
    suspend fun requeue(waiting: String, reason: String, queued: String, now: Long): Int

    /** Forgets finished songs on their own that ended in [states] before [before]. */
    @Query("DELETE FROM download_jobs WHERE groupId IS NULL AND state IN (:states) AND updatedAt < :before")
    suspend fun forget(states: List<String>, before: Long): Int

    @Query("SELECT * FROM download_groups ORDER BY createdAt, id")
    fun observeGroups(): Flow<List<DownloadGroupEntity>>

    @Query("SELECT * FROM download_groups WHERE id = :id")
    suspend fun group(id: Long): DownloadGroupEntity?

    @Insert
    suspend fun insertGroup(group: DownloadGroupEntity): Long

    @Update
    suspend fun updateGroup(group: DownloadGroupEntity)

    /** A group and its songs, in one go: the worker never sees a group without its songs. */
    @Transaction
    suspend fun insertGroupWithJobs(group: DownloadGroupEntity, jobs: List<DownloadJobEntity>): Long {
        val id = insertGroup(group)
        insertAll(jobs.map { it.copy(groupId = id) })
        return id
    }
}
