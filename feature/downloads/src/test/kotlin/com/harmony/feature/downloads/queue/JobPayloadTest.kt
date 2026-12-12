package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A job written to the table reads back the same, so the worker can run it after a restart. */
class JobPayloadTest {
    @Test fun aFullPayloadRoundTrips() {
        val payload = JobPayload(
            url = "https://youtu.be/x", baseName = "Song", query = "Artist Song", soulseekPreference = "FLAC_ONLY",
            peerUsername = "peer", peerPath = "Music\\Song.flac", maxSources = 6,
            checkIdentity = false, inspect = true, scanNow = true,
        )
        assertEquals(payload, JobPayload.decode(payload.encode()))
    }

    @Test fun anEmptyPayloadIsNotWritten() {
        assertNull(JobPayload().encode())
        assertEquals(JobPayload(), JobPayload.decode(null))
    }

    @Test fun anUnreadablePayloadStillRunsTheSong() {
        assertEquals(JobPayload(), JobPayload.decode("{not json"))
    }

    @Test fun aRequestReadsBackAsTheSameJob() {
        val track = IdentifiedTrack(
            artist = "Daft Punk", title = "Get Lucky", sourceTitle = "Daft Punk - Get Lucky", thumbnailUrl = "https://art",
            album = "RAM", durationMs = 248_000, isrc = "USQX91300108", spotifyId = "sp", metadataId = "dz",
        )
        val request = DownloadRequest(
            track = track, kind = DownloadJobKind.LOSSLESS, origin = DownloadOrigin.GET_MUSIC,
            format = SpotiFlacOutputFormat.FLAC_HI_RES_96, payload = JobPayload(inspect = true), position = 3, itemKey = "k",
        )
        val job = DownloadJob.of(request.entity(DownloadJobState.QUEUED, nowMs = 42).copy(id = 7))
        assertEquals(7L, job.id)
        assertEquals(track, job.track)
        assertEquals(DownloadJobKind.LOSSLESS, job.kind)
        assertEquals(DownloadOrigin.GET_MUSIC, job.origin)
        assertEquals(DownloadJobState.QUEUED, job.state)
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, job.format)
        assertEquals(JobPayload(inspect = true), job.payload)
        assertEquals(3, job.position)
        assertEquals("k", job.itemKey)
        assertEquals(42L, job.createdAt)
    }

    @Test fun theExactSourceOfASelectedSongSurvivesTheWorkerHandoff() {
        val chosen = IdentifiedTrack("Artist", "Song", "Artist - Song", tidalId = "314", qobuzId = "152")
        val request = GetMusicRequests.lossless(chosen, SpotiFlacOutputFormat.FLAC_LOSSLESS)
        val saved = request.entity(DownloadJobState.QUEUED, nowMs = 42)
        val restored = DownloadJob.of(saved)
        assertEquals(chosen, restored.track)
        assertEquals(true, restored.payload.inspect)
    }

    @Test fun unknownNamesFromANewerVersionFallBackSafely() {
        assertEquals(DownloadJobState.FAILED, DownloadJobState.of("SOMETHING_NEW"))
        assertEquals(DownloadJobKind.AUTO, DownloadJobKind.of("SOMETHING_NEW"))
    }
}
