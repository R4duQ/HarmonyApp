package com.harmony.feature.downloads.queue

import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.database.entity.DownloadJobEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** The queue's table in memory, with the DAO's own rules (DownloadJobDaoTest checks the real one). */
internal class FakeDownloadJobDao : DownloadJobDao {
    val rows = MutableStateFlow<List<DownloadJobEntity>>(emptyList())
    val groupRows = MutableStateFlow<List<DownloadGroupEntity>>(emptyList())
    private var nextId = 1L
    private var nextGroupId = 1L

    private val ordered get() = rows.value.sortedWith(compareBy({ it.createdAt }, { it.id }))

    override fun observeJobs(): Flow<List<DownloadJobEntity>> = rows.map { list -> list.sortedWith(compareBy({ it.createdAt }, { it.id })) }
    override fun observeJob(id: Long): Flow<DownloadJobEntity?> = rows.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun job(id: Long) = rows.value.firstOrNull { it.id == id }
    override suspend fun jobsIn(states: List<String>) = ordered.filter { it.state in states }
    override suspend fun jobsInGroup(groupId: Long) = rows.value.filter { it.groupId == groupId }.sortedWith(compareBy({ it.position }, { it.id }))

    override suspend fun insert(job: DownloadJobEntity): Long {
        val id = nextId++
        rows.value = rows.value + job.copy(id = id)
        return id
    }

    override suspend fun insertAll(jobs: List<DownloadJobEntity>): List<Long> = jobs.map { insert(it) }

    override suspend fun update(job: DownloadJobEntity) {
        rows.value = rows.value.map { if (it.id == job.id) job else it }
    }

    override suspend fun moveAll(from: List<String>, to: String, now: Long): Int {
        var n = 0
        rows.value = rows.value.map { if (it.state in from) { n++; it.copy(state = to, updatedAt = now) } else it }
        return n
    }

    override suspend fun requeue(waiting: String, reason: String, queued: String, now: Long): Int {
        var n = 0
        rows.value = rows.value.map {
            if (it.state == waiting && it.reason == reason) { n++; it.copy(state = queued, reason = null, message = null, updatedAt = now) } else it
        }
        return n
    }

    override suspend fun forget(states: List<String>, before: Long): Int {
        val gone = rows.value.filter { it.groupId == null && it.state in states && it.updatedAt < before }
        rows.value = rows.value - gone.toSet()
        return gone.size
    }

    override fun observeGroups(): Flow<List<DownloadGroupEntity>> = groupRows
    override suspend fun group(id: Long) = groupRows.value.firstOrNull { it.id == id }

    override suspend fun insertGroup(group: DownloadGroupEntity): Long {
        val id = nextGroupId++
        groupRows.value = groupRows.value + group.copy(id = id)
        return id
    }

    override suspend fun updateGroup(group: DownloadGroupEntity) {
        groupRows.value = groupRows.value.map { if (it.id == group.id) group else it }
    }

    override suspend fun insertGroupWithJobs(group: DownloadGroupEntity, jobs: List<DownloadJobEntity>): Long {
        val id = insertGroup(group)
        insertAll(jobs.map { it.copy(groupId = id) })
        return id
    }

    fun state(id: Long) = rows.value.first { it.id == id }.state
}
