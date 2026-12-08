package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import org.junit.Assert.assertEquals
import org.junit.Test

/** R9: songs on their own first, in the order asked; a group's songs in the group's order. */
class QueueOrderTest {
    private fun job(
        id: Long,
        at: Long = id,
        group: Long? = null,
        position: Int = 0,
        kind: DownloadJobKind = DownloadJobKind.LOSSLESS,
        notBefore: Long = 0,
        state: DownloadJobState = DownloadJobState.QUEUED,
    ) = DownloadJob(
        id = id, origin = DownloadOrigin.GET_MUSIC, kind = kind, state = state,
        track = IdentifiedTrack("A", "Song $id", "Song $id"), format = null, payload = JobPayload(), groupId = group,
        position = position, itemKey = null, evenIfOwned = false, reason = null, message = null, provider = null,
        resultUri = null, resultSongId = null, attempts = 0, notBefore = notBefore, createdAt = at, updatedAt = at,
    )

    private fun next(jobs: List<DownloadJob>, now: Long = 100, check: Boolean = false, offline: Set<Long> = emptySet()) =
        QueueOrder.next(jobs, now, check, offline)

    @Test fun aSongOnItsOwnGoesBeforeAPlaylistAskedEarlier() {
        val playlist = listOf(job(1, at = 1, group = 9, position = 0), job(2, at = 1, group = 9, position = 1))
        val song = job(3, at = 50)
        assertEquals(QueueOrder.Next.Run(song), next(playlist + song))
    }

    @Test fun songsOnTheirOwnGoInTheOrderAsked() {
        assertEquals(1L, (next(listOf(job(2, at = 20), job(1, at = 10))) as QueueOrder.Next.Run).job.id)
    }

    @Test fun aPlaylistKeepsItsOrderAndPlaylistsTakeTurnsInTheOrderAsked() {
        val jobs = listOf(job(5, group = 2, position = 0), job(4, group = 1, position = 1), job(3, group = 1, position = 0))
        assertEquals(3L, (next(jobs) as QueueOrder.Next.Run).job.id)
    }

    @Test fun aSlowedSongWaitsAndTheOthersGoAhead() {
        assertEquals(2L, (next(listOf(job(1, notBefore = 500), job(2, at = 5))) as QueueOrder.Next.Run).job.id)
        assertEquals(QueueOrder.Next.Wait(500), next(listOf(job(1, notBefore = 500), job(2, notBefore = 900))))
    }

    @Test fun whileACheckIsPendingOnlyOtherSourcesRun() {
        val lossless = job(1)
        val atmos = job(2, kind = DownloadJobKind.ATMOS)
        val soulseek = job(3, kind = DownloadJobKind.SOULSEEK)
        assertEquals(QueueOrder.Next.Run(soulseek), next(listOf(lossless, atmos, soulseek), check = true))
        assertEquals(QueueOrder.Next.Nothing, next(listOf(lossless, atmos), check = true))
    }

    @Test fun songsThatFoundNoNetworkWaitForTheNextRun() {
        assertEquals(QueueOrder.Next.Offline, next(listOf(job(1)), offline = setOf(1)))
        assertEquals(QueueOrder.Next.Run(job(2)), next(listOf(job(1), job(2)), offline = setOf(1)))
    }

    @Test fun onlyQueuedSongsCount() {
        assertEquals(QueueOrder.Next.Nothing, next(listOf(job(1, state = DownloadJobState.PAUSED), job(2, state = DownloadJobState.NEEDS_YOU))))
    }
}
