package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The banner the queue worker publishes: the song, where it comes from, and how far it got. */
class QueueBannerTest {
    private fun job(kind: DownloadJobKind = DownloadJobKind.LOSSLESS, title: String = "Night Ferry") = DownloadJob(
        id = 1, origin = DownloadOrigin.GET_MUSIC, kind = kind, state = DownloadJobState.RUNNING,
        track = IdentifiedTrack("Mira Sol", title, title), format = null, payload = JobPayload(), groupId = null,
        position = 0, itemKey = null, evenIfOwned = false, reason = null, message = null, provider = null,
        resultUri = null, resultSongId = null, attempts = 0, notBefore = 0, createdAt = 0, updatedAt = 0,
    )

    @Test
    fun aSongThatHasNotReportedYetIsStarting() {
        val banner = QueueBanner.active(job(), null)
        assertEquals("Night Ferry", banner.title)
        assertEquals("SpotiFLAC", banner.source)
        assertEquals("Starting…", banner.detail)
        assertNull(banner.fraction)
    }

    @Test
    fun theEnginesOwnProgressIsShown() {
        val step = SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, fraction = 0.4f, detail = "Tidal · 4 MB of 10 MB"))
        val banner = QueueBanner.active(job(), step)
        assertEquals("Tidal · 4 MB of 10 MB", banner.detail)
        assertEquals(0.4f, banner.fraction)
    }

    @Test
    fun anEngineStepWithoutADetailFallsBackToItsStage() {
        val banner = QueueBanner.active(job(), SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, detail = " ")))
        assertEquals(SpotiFlacStage.DOWNLOADING.label, banner.detail)
    }

    @Test
    fun anAutoSongThatFellBackToSoulseekSaysSo() {
        val banner = QueueBanner.active(job(DownloadJobKind.AUTO), SongDownloader.Step.PreparingPeers(3))
        assertEquals("Soulseek", banner.source)
        assertEquals("Asking 3 peers…", banner.detail)
    }

    @Test
    fun aConversionsPercentBecomesAFraction() {
        val banner = QueueBanner.active(job(DownloadJobKind.YOUTUBE), SongDownloader.Step.Converting(150f, ""))
        assertEquals("YouTube", banner.source)
        assertEquals("Converting…", banner.detail)
        assertEquals(1f, banner.fraction)
    }

    @Test
    fun aLinkAndTheFinalStepsAreNamed() {
        assertEquals("File", QueueBanner.active(job(DownloadJobKind.DIRECT_FLAC), SongDownloader.Step.LinkChecked).source)
        assertEquals("Saving to your library…",
            QueueBanner.active(job(), SongDownloader.Step.Importing("tidal", SpotiFlacOutputFormat.FLAC_LOSSLESS)).detail)
        assertEquals("Track", QueueBanner.active(job(title = ""), null).title)
    }
}
