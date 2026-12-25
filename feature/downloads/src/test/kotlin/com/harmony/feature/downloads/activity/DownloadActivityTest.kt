package com.harmony.feature.downloads.activity

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.feature.downloads.ActiveDownload
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatchState
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadOrigin
import com.harmony.feature.downloads.queue.DownloadQueueRunner
import com.harmony.feature.downloads.queue.DownloadReason
import com.harmony.feature.downloads.queue.DownloadWaits
import com.harmony.feature.downloads.queue.JobPayload
import com.harmony.feature.downloads.queue.SongDownloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadActivityTest {
    private val now = 1_000_000_000L
    private val today = now - 3_600_000L

    private fun job(
        id: Long,
        state: DownloadJobState,
        title: String = "Song $id",
        groupId: Long? = null,
        reason: String? = null,
        message: String? = null,
        provider: String? = "tidal",
        notBefore: Long = 0,
        attempts: Int = 0,
        songId: Long? = null,
        updatedAt: Long = now,
    ) = DownloadJob(
        id = id, origin = DownloadOrigin.GET_MUSIC, kind = DownloadJobKind.AUTO, state = state,
        track = IdentifiedTrack(artist = "Artist", title = title, sourceTitle = "Artist - $title"), format = null, payload = JobPayload(),
        groupId = groupId, position = 0, itemKey = "k$id", evenIfOwned = false, reason = reason, message = message,
        provider = provider, resultUri = null, resultSongId = songId, attempts = attempts, notBefore = notBefore,
        createdAt = 0, updatedAt = updatedAt,
    )

    private fun album(id: String, state: AlbumBatchState, completed: Int = 3, total: Int = 9, failed: Int = 0) = AlbumBatch(
        albumId = id, title = "Harbour Lights", artist = "Mira Sol", coverUrl = "", year = "", source = "SPOTIFLAC",
        format = "FLAC", state = state, completed = completed, total = total, failed = failed, fraction = completed / total.toFloat(),
        bytesPerSecond = 0, currentTrackId = null, tracks = emptyList(),
    )

    private fun group(id: Long, state: String = DownloadQueueRunner.GROUP_RUNNING, playlistId: Long? = null) =
        DownloadGroupEntity(id = id, kind = "SPOTIFY_PLAYLIST", title = "Late Ferries", state = state,
            resultPlaylistId = playlistId, createdAt = 0, updatedAt = now)

    private fun build(
        jobs: List<DownloadJob> = emptyList(),
        groups: List<DownloadGroupEntity> = emptyList(),
        live: Map<Long, SongDownloader.Step> = emptyMap(),
        albums: List<AlbumBatch> = emptyList(),
        others: List<ActiveDownload> = emptyList(),
    ) = DownloadActivity.build(jobs, groups, live, albums, others, now, today)

    private fun downloading(fraction: Float) =
        SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, fraction = fraction))

    @Test fun anAlbumNoLongerHidesTheSongNextToIt() {
        val a = build(
            jobs = listOf(job(1, DownloadJobState.RUNNING, "Night Ferry")),
            live = mapOf(1L to downloading(0.34f)),
            albums = listOf(album("a1", AlbumBatchState.DOWNLOADING)),
        )
        assertEquals(listOf("Night Ferry", "Harbour Lights"), a.gettingNow.map { it.title })
        assertEquals(ActivityState.Getting(34), a.gettingNow[0].state)
        assertEquals(ActivityState.GroupGetting(4, 9), a.gettingNow[1].state)
        assertEquals("both count in the pill", 2, a.running)
    }

    @Test fun eachJobStateLandsInItsGroup() {
        val a = build(jobs = listOf(
            job(1, DownloadJobState.QUEUED),
            job(2, DownloadJobState.NEEDS_YOU, reason = DownloadWaits.VERIFY, message = "https://check"),
            job(3, DownloadJobState.NEEDS_YOU, reason = DownloadWaits.SOULSEEK_OFFLINE),
            job(4, DownloadJobState.PAUSED),
            job(5, DownloadJobState.DONE, songId = 50),
            job(6, DownloadJobState.OWNED),
            job(7, DownloadJobState.FAILED, reason = DownloadReason.Problem.INTEGRITY.name),
            job(8, DownloadJobState.CANCELLED),
            job(9, DownloadJobState.DONE, updatedAt = today - 1),
        ))
        assertEquals(listOf(2L, 3L), a.needsYou.map { it.target.jobId })
        assertEquals(ActivityState.NeedsCheck("tidal", "https://check"), a.needsYou[0].state)
        assertEquals(ActivityAction.CHECK, a.needsYou[0].action)
        assertEquals(ActivityState.SoulseekOffline, a.needsYou[1].state)
        assertEquals(ActivityAction.CONNECT_SOULSEEK, a.needsYou[1].action)
        assertEquals(listOf(1L, 4L), a.upNext.map { it.target.jobId })
        assertEquals(ActivityAction.RESUME, a.upNext[1].action)
        assertEquals(listOf(5L, 6L), a.doneToday.mapNotNull { it.target.jobId }.sorted())
        assertEquals("a song that can play offers Play", ActivityAction.PLAY, a.doneToday.first { it.target.jobId == 5L }.action)
        assertEquals(ActivityState.Failed(DownloadReason.Problem.INTEGRITY), a.didntWork.single().state)
        assertTrue("cancelled and yesterday's are not shown", (a.needsYou + a.gettingNow + a.upNext + a.didntWork + a.doneToday).none {
            it.target.jobId == 8L || it.target.jobId == 9L
        })
    }

    @Test fun aSongAskedInTheBrowserGetsOneNoticePerSource() {
        val a = build(jobs = listOf(
            job(1, DownloadJobState.NEEDS_YOU, reason = DownloadWaits.VERIFY, provider = "Tidal"),
            job(2, DownloadJobState.NEEDS_YOU, reason = DownloadWaits.VERIFY, provider = "tidal"),
            job(3, DownloadJobState.QUEUED, provider = "Qobuz", notBefore = now + 60_000),
        ))
        assertEquals(
            listOf(ActivityNotice.Check("Tidal", null), ActivityNotice.Slowed("Qobuz", now + 60_000)),
            a.notices,
        )
        assertEquals(ActivityState.Slowed("Qobuz", now + 60_000), a.upNext.single().state)
        assertEquals(now + 60_000, a.slowedUntil)
    }

    @Test fun aSongSlowedWhileItWasGettingStaysInGettingNow() {
        val a = build(jobs = listOf(job(1, DownloadJobState.QUEUED, provider = "Tidal", notBefore = now + 60_000, reason = DownloadWaits.SLOWED)))
        val row = a.gettingNow.single()
        assertEquals(ActivityState.Slowed("Tidal", now + 60_000), row.state)
        assertEquals(ActivityAction.PAUSE, row.action)
        assertTrue(a.upNext.isEmpty())
    }

    @Test fun aSlowedSongCarriesOnOnceItsTimeIsUp() {
        val a = build(jobs = listOf(job(1, DownloadJobState.QUEUED, notBefore = now - 1)))
        assertEquals(ActivityState.Waiting, a.upNext.single().state)
    }

    @Test fun aLostFolderSaysSoOnceAboveTheList() {
        val a = build(jobs = listOf(
            job(1, DownloadJobState.FAILED, reason = DownloadReason.Problem.FOLDER_LOST.name),
            job(2, DownloadJobState.FAILED, reason = DownloadReason.Problem.FOLDER_LOST.name),
        ))
        assertEquals(listOf(ActivityNotice.FolderLost), a.notices)
        assertEquals(2, a.didntWork.size)
    }

    @Test fun lowerQualityIsAddedWithItsNote() {
        val a = build(jobs = listOf(job(1, DownloadJobState.DONE, reason = DownloadWaits.ADDED_LOWER, message = "CD/HI_RES")))
        assertEquals(ActivityState.Added(lower = "CD"), a.doneToday.single().state)
    }

    @Test fun aSpotifyGroupIsOneRowWithItsSongCount() {
        val running = build(
            jobs = listOf(
                job(1, DownloadJobState.DONE, groupId = 3),
                job(2, DownloadJobState.RUNNING, groupId = 3),
                job(3, DownloadJobState.QUEUED, groupId = 3),
                job(4, DownloadJobState.QUEUED, groupId = 3),
            ),
            groups = listOf(group(3)),
            live = mapOf(2L to downloading(0.5f)),
        )
        val row = running.gettingNow.single()
        assertEquals(ActivityKind.PLAYLIST, row.kind)
        assertEquals(ActivityState.GroupGetting(2, 4), row.state)
        assertEquals(1.5f / 4, row.fraction!!, 0.001f)
        assertTrue("its songs are not listed one by one", running.upNext.isEmpty())

        val waiting = build(jobs = (1L..30L).map { job(it, DownloadJobState.QUEUED, groupId = 3) }, groups = listOf(group(3)))
        assertEquals(ActivityState.Waiting, waiting.upNext.single().state)
        assertEquals(30, waiting.upNext.single().songs)

        val check = build(
            jobs = listOf(job(1, DownloadJobState.NEEDS_YOU, groupId = 3, reason = DownloadWaits.VERIFY), job(2, DownloadJobState.QUEUED, groupId = 3)),
            groups = listOf(group(3)),
        )
        assertEquals(ActivityState.NeedsCheck("tidal", null), check.needsYou.single().state)
    }

    @Test fun aFinishedGroupIsAddedOrPartlyAdded() {
        val done = build(
            jobs = listOf(job(1, DownloadJobState.DONE, groupId = 3), job(2, DownloadJobState.OWNED, groupId = 3)),
            groups = listOf(group(3, DownloadQueueRunner.GROUP_DONE, playlistId = 9)),
        )
        assertEquals(ActivityState.Added(), done.doneToday.single().state)
        assertEquals(ActivityAction.OPEN, done.doneToday.single().action)
        assertEquals(9L, done.doneToday.single().target.playlistId)

        val partly = build(
            jobs = listOf(job(1, DownloadJobState.DONE, groupId = 3), job(2, DownloadJobState.FAILED, groupId = 3)),
            groups = listOf(group(3, DownloadQueueRunner.GROUP_DONE)),
        )
        assertEquals(ActivityState.Partial(1, 2), partly.didntWork.single().state)
        assertEquals(ActivityAction.RETRY, partly.didntWork.single().action)

        val stopped = build(jobs = listOf(job(1, DownloadJobState.CANCELLED, groupId = 3)), groups = listOf(group(3, DownloadQueueRunner.GROUP_CANCELLED)))
        assertTrue(stopped.isEmpty)
    }

    @Test fun albumStatesFollowTheRules() {
        val a = build(albums = listOf(
            album("q", AlbumBatchState.QUEUED, completed = 0),
            album("p", AlbumBatchState.PAUSED),
            album("x", AlbumBatchState.PARTIAL, completed = 8, failed = 1),
            album("r", AlbumBatchState.READY),
            album("c", AlbumBatchState.COMPLETED),
        ))
        assertEquals(listOf("album:q", "album:p"), a.upNext.map { it.key })
        assertEquals(9, a.upNext[0].songs)
        assertEquals(ActivityState.Paused, a.upNext[1].state)
        assertEquals(ActivityState.Partial(8, 9), a.didntWork.single().state)
        assertEquals("ready and completed albums stay on their page", 3, a.upNext.size + a.didntWork.size)
    }

    @Test fun discoverShowsAsOneRunWithItsSongNumber() {
        val a = build(others = listOf(
            ActiveDownload("Sunday picks", "SPOTIFLAC", "Song", 0.5f, origin = ActiveDownload.ORIGIN_DISCOVER, index = 2, of = 9),
            ActiveDownload("Picked up song", "Soulseek", null, 0.62f),
        ))
        assertEquals(listOf(ActivityKind.DISCOVER, ActivityKind.SONG), a.gettingNow.map { it.kind })
        assertEquals(ActivityState.GroupGetting(2, 9), a.gettingNow[0].state)
        assertEquals(1.5f / 9, a.gettingNow[0].fraction!!, 0.001f)
        assertEquals(ActivityState.Getting(62, "Soulseek"), a.gettingNow[1].state)
    }

    @Test fun pauseAllAndResumeAllFollowWhatIsLeft() {
        val running = build(jobs = listOf(job(1, DownloadJobState.QUEUED)))
        assertTrue(running.canPauseAll)
        val paused = build(jobs = listOf(job(1, DownloadJobState.PAUSED)))
        assertTrue(!paused.canPauseAll && paused.canResumeAll)
        assertTrue(!build().canPauseAll && !build().canResumeAll)
    }

    @Test fun theHistoryCountsAMonthOfAddedSongsAndAWeekOfFailures() {
        val day = 24 * 60 * 60_000L
        val a = build(jobs = listOf(
            job(1, DownloadJobState.DONE, updatedAt = now - 29 * day),
            job(2, DownloadJobState.DONE, updatedAt = now - 31 * day),
            job(3, DownloadJobState.FAILED, updatedAt = now - 6 * day),
            job(4, DownloadJobState.FAILED, updatedAt = now - 8 * day),
            job(5, DownloadJobState.OWNED, updatedAt = now),
        ))
        assertEquals(1, a.addedLately)
        assertEquals(1, a.failedLately)
    }

    @Test fun aSongWithoutProgressYetIsBeingFound() {
        val a = build(jobs = listOf(job(1, DownloadJobState.RUNNING)))
        assertEquals(ActivityState.Finding, a.gettingNow.single().state)
        val peer = build(
            jobs = listOf(job(1, DownloadJobState.RUNNING)),
            live = mapOf(1L to SongDownloader.Step.PreparingPeers(4)),
        )
        assertEquals(ActivityState.Getting(null, "Soulseek"), peer.gettingNow.single().state)
    }

    @Test fun aLossyCopyWaitsUnderNeedsYouAndASongNowhereInLosslessOffersYouTube() {
        val a = build(
            listOf(
                job(1, DownloadJobState.NEEDS_YOU, "Low Tide", reason = DownloadWaits.ONLY_LOSSY, message = "320"),
                job(2, DownloadJobState.FAILED, "Night Ferry", reason = "NOTHING_ANYWHERE"),
                job(3, DownloadJobState.FAILED, "Last Boat Home", reason = "INTEGRITY"),
                job(4, DownloadJobState.FAILED, "Clip", reason = "NOT_FOUND").copy(kind = DownloadJobKind.YOUTUBE),
            ),
        )
        a.needsYou.single().let {
            assertEquals(ActivityState.OnlyLossy(320), it.state)
            assertEquals(ActivityAction.GET_ANYWAY, it.action)
        }
        assertEquals(
            mapOf("Night Ferry" to ActivityAction.TRY_YOUTUBE, "Last Boat Home" to ActivityAction.RETRY, "Clip" to ActivityAction.RETRY),
            a.didntWork.associate { it.title to it.action },
        )
        assertTrue("a lossy copy is not a check: no banner", a.notices.isEmpty())
    }
}
