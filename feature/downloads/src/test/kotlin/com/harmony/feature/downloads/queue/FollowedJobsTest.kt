package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** A screen follows the songs it queued, even one the worker ended before the screen knew its id. */
class FollowedJobsTest {
    private val followed = FollowedJobs<String>(keep = 3)

    private fun step(id: Long) = DownloadProgressBus.Event.Step(id, SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.PREPARING)))
    private fun cancelled(id: Long) = DownloadProgressBus.Event.Cancelled(id)
    private fun stopped(id: Long) = DownloadProgressBus.Event.Stopped(id, IllegalStateException("x"), DownloadReason.Offline)

    @Test fun eventsGoToTheSongTheyAreAbout() {
        followed.follow(1, "song")
        assertEquals("song", followed.route(step(1)))
        assertNull(followed.route(step(2)))
    }

    @Test fun aSongThatEndsIsNoLongerFollowed() {
        followed.follow(1, "song")
        assertEquals("song", followed.route(cancelled(1)))
        assertNull(followed.route(step(1)))
        assertEquals(emptySet<Long>(), followed.ids())
    }

    @Test fun aSongThatStoppedIsStillFollowedForWhenItCarriesOn() {
        followed.follow(1, "song")
        followed.route(stopped(1))
        assertEquals("song", followed.route(step(1)))
    }

    @Test fun anEndThatCameBeforeTheScreenKnewTheIdIsHandedOver() {
        val mark = followed.mark()
        val ended = cancelled(7)
        followed.route(ended)
        assertSame(ended, followed.follow(7, "song", since = mark))
    }

    @Test fun anOldEndOfTheSameIdIsNotHandedOver() {
        val old = cancelled(7)
        followed.route(old)
        val mark = followed.mark()
        assertNull("it ended before this request", followed.follow(7, "song", since = mark))
    }

    @Test fun stepsAreNotKeptAndOnlyTheLastFewEndsAre() {
        val mark = followed.mark()
        followed.route(step(1))
        assertNull(followed.follow(1, "a", since = mark))
        listOf(2L, 3L, 4L, 5L).forEach { followed.route(cancelled(it)) }
        assertNull("the oldest was dropped", followed.follow(2, "b", since = mark))
        assertEquals(cancelled(5), followed.follow(5, "c", since = mark))
    }
}
