package com.harmony.core.database

import androidx.room.Room
import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.database.entity.DownloadJobEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The download queue's table: what the worker and the screens read and write. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadJobDaoTest {
    private lateinit var db: HarmonyDatabase
    private lateinit var dao: DownloadJobDao

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HarmonyDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadJobDao()
    }

    @After fun close() = db.close()

    private fun job(title: String, state: String = "QUEUED", at: Long = 1, reason: String? = null) = DownloadJobEntity(
        origin = "GET_MUSIC", kind = "LOSSLESS", state = state, title = title, artist = "Artist",
        reason = reason, createdAt = at, updatedAt = at,
    )

    @Test
    fun jobsComeBackInTheOrderTheyWereAskedFor() = runBlocking {
        dao.insert(job("second", at = 20))
        val first = dao.insert(job("first", at = 10))
        assertEquals(listOf("first", "second"), dao.observeJobs().first().map { it.title })
        assertEquals("first", dao.job(first)?.title)
        assertEquals(listOf("first", "second"), dao.jobsIn(listOf("QUEUED")).map { it.title })
    }

    @Test
    fun anUpdateIsSeenByTheScreenFollowingTheJob() = runBlocking {
        val id = dao.insert(job("song"))
        dao.update(dao.job(id)!!.copy(state = "DONE", resultUri = "content://song", updatedAt = 5))
        val seen = dao.observeJob(id).first()!!
        assertEquals("DONE", seen.state)
        assertEquals("content://song", seen.resultUri)
        assertNull(dao.observeJob(id + 100).first())
    }

    @Test
    fun runningJobsGoBackToTheQueueAfterARestart() = runBlocking {
        val running = dao.insert(job("running", state = "RUNNING"))
        val done = dao.insert(job("done", state = "DONE"))
        assertEquals(1, dao.moveAll(listOf("RUNNING"), "QUEUED", now = 9))
        assertEquals("QUEUED", dao.job(running)?.state)
        assertEquals(9L, dao.job(running)?.updatedAt)
        assertEquals("DONE", dao.job(done)?.state)
    }

    @Test
    fun onlyTheJobsWaitingForThatReasonResume() = runBlocking {
        val check = dao.insert(job("check", state = "NEEDS_YOU", reason = "VERIFY").copy(message = "Open the page"))
        val soulseek = dao.insert(job("soulseek", state = "NEEDS_YOU", reason = "SOULSEEK_OFFLINE"))
        assertEquals(1, dao.requeue("NEEDS_YOU", "VERIFY", "QUEUED", now = 3))
        dao.job(check)!!.let {
            assertEquals("QUEUED", it.state)
            assertNull(it.reason)
            assertNull(it.message)
        }
        assertEquals("NEEDS_YOU", dao.job(soulseek)?.state)
    }

    @Test
    fun aGroupIsWrittenWithItsSongs() = runBlocking {
        val group = dao.insertGroupWithJobs(
            DownloadGroupEntity(kind = "SPOTIFY_PLAYLIST", title = "Road trip", state = "RUNNING", createdAt = 1, updatedAt = 1),
            listOf(job("b").copy(position = 2), job("a").copy(position = 1)),
        )
        assertEquals(listOf("a", "b"), dao.jobsInGroup(group).map { it.title })
        assertEquals("Road trip", dao.group(group)?.title)
        assertEquals(listOf("Road trip"), dao.observeGroups().first().map { it.title })
    }

    @Test
    fun forgettingKeepsGroupsAndRecentJobs() = runBlocking {
        dao.insert(job("old done", state = "DONE", at = 1))
        dao.insert(job("new done", state = "DONE", at = 100))
        dao.insert(job("old queued", state = "QUEUED", at = 1))
        dao.insertGroupWithJobs(
            DownloadGroupEntity(kind = "SPOTIFY_PLAYLIST", title = "g", state = "DONE", createdAt = 1, updatedAt = 1),
            listOf(job("old in group", state = "DONE", at = 1)),
        )
        assertEquals(1, dao.forget(listOf("DONE", "FAILED"), before = 50))
        assertEquals(listOf("new done", "old in group", "old queued"), dao.observeJobs().first().map { it.title }.sorted())
    }
}
