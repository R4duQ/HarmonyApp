package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SoulseekSearchCandidate
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Get music queues for each of its ways: the same song, source and format the page used to download itself. */
class GetMusicRequestsTest {
    private val track = IdentifiedTrack(artist = "Daft Punk", title = "Get Lucky", sourceTitle = "Get Lucky", isrc = "USQX91300108")

    private fun peer(name: String = "Music\\Daft Punk\\03 Get Lucky.flac") = SoulseekSearchCandidate(
        id = "u1:$name", username = "u1", filename = name, sizeBytes = 1, extension = "flac",
        freeUploadSlot = true, averageSpeedBytesPerSecond = 1, queueLength = 0, score = 1, recommendation = "",
    )

    @Test fun aLosslessSongKeepsItsFormatAndIsChecked() {
        val r = GetMusicRequests.lossless(track, SpotiFlacOutputFormat.FLAC_HI_RES_96)
        assertEquals(DownloadJobKind.LOSSLESS, r.kind)
        assertEquals(DownloadOrigin.GET_MUSIC, r.origin)
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, r.format)
        assertTrue("the spectral check runs, as on the page", r.payload.inspect)
        assertTrue("Get music compares the file with the song", r.payload.checkIdentity)
        assertEquals(track, r.track)
    }

    @Test fun anAtmosSongAsksForNoFormat() {
        val r = GetMusicRequests.atmos(track)
        assertEquals(DownloadJobKind.ATMOS, r.kind)
        assertNull(r.format)
        assertEquals(GetMusicRequests.Slot.LOSSLESS, GetMusicRequests.slot(r.kind))
    }

    @Test fun aTappedSoulseekFileIsAskedFirstAfterARestartToo() {
        val r = GetMusicRequests.soulseek(peer(), identified = track, query = " daft punk get lucky ", preference = SoulseekFormatPreference.PREFER_FLAC)
        assertEquals(DownloadJobKind.SOULSEEK, r.kind)
        assertEquals("u1", r.payload.peerUsername)
        assertEquals("Music\\Daft Punk\\03 Get Lucky.flac", r.payload.peerPath)
        assertEquals("daft punk get lucky", r.payload.query)
        assertEquals("PREFER_FLAC", r.payload.soulseekPreference)
        assertTrue(r.payload.inspect)
        // The payload survives the table: the worker reads it back after a restart.
        assertEquals(r.payload, JobPayload.decode(r.payload.encode()))
    }

    @Test fun aSoulseekFileWithNoSongIsNamedAfterTheFile() {
        val r = GetMusicRequests.soulseek(peer(), identified = null, query = "", preference = SoulseekFormatPreference.FLAC_ONLY)
        assertEquals("", r.track.title)
        assertEquals("", r.track.artist)
        assertEquals("03 Get Lucky", r.track.sourceTitle)
        assertNull("an empty search is not saved", r.payload.query)
    }

    @Test fun aLinkKeepsItsUrlAndName() {
        val yt = GetMusicRequests.youTube(" https://youtu.be/abc ", identified = null)
        assertEquals(DownloadJobKind.YOUTUBE, yt.kind)
        assertEquals("https://youtu.be/abc", yt.payload.url)
        assertEquals("Harmony download", yt.payload.baseName)
        assertEquals("https://youtu.be/abc", yt.track.sourceTitle)

        val named = GetMusicRequests.youTube("https://youtu.be/abc", identified = track)
        assertEquals("Daft Punk - Get Lucky", named.payload.baseName)

        val flac = GetMusicRequests.directFlac("https://example.org/music/song.flac", identified = null)
        assertEquals(DownloadJobKind.DIRECT_FLAC, flac.kind)
        assertEquals("song.flac", flac.track.sourceTitle)
        assertTrue(flac.payload.inspect)
    }

    private fun job(id: Long, kind: DownloadJobKind, state: DownloadJobState, at: Long, origin: DownloadOrigin = DownloadOrigin.GET_MUSIC, group: Long? = null) =
        DownloadJob.of(
            DownloadRequest(track = track, kind = kind, origin = origin).entity(state, at).copy(id = id, groupId = group),
        )

    @Test fun aPageOpenedAgainFollowsTheNewestSongOfEachWayStillUnderWay() {
        val jobs = listOf(
            job(1, DownloadJobKind.LOSSLESS, DownloadJobState.DONE, at = 1),
            job(2, DownloadJobKind.LOSSLESS, DownloadJobState.QUEUED, at = 2),
            job(3, DownloadJobKind.ATMOS, DownloadJobState.RUNNING, at = 3),
            job(4, DownloadJobKind.SOULSEEK, DownloadJobState.NEEDS_YOU, at = 4),
            job(5, DownloadJobKind.YOUTUBE, DownloadJobState.PAUSED, at = 5),
            job(6, DownloadJobKind.LOSSLESS, DownloadJobState.RUNNING, at = 6, origin = DownloadOrigin.SPOTIFY_IMPORT, group = 9),
            job(7, DownloadJobKind.DIRECT_FLAC, DownloadJobState.FAILED, at = 7),
        )
        assertEquals(listOf(3L, 4L), GetMusicRequests.reattach(jobs).map { it.id })
    }
}
