package com.harmony.feature.downloads.queue

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.PlaylistTransferTrack
import com.harmony.feature.downloads.PlaylistTransferTrackStatus
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotifyPlaylistTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Spotify import as a queue group: what is asked for, and how the rows read the group back. */
class SpotifyImportGroupsTest {
    private fun remote(id: String?, title: String, position: Int) = SpotifyPlaylistTrack(
        spotifyId = id, title = title, artists = "Artist", album = "Album", durationMs = 200_000,
        isrc = "ISRC$position", artworkUrl = null, spotifyUrl = null, position = position,
    )

    // 0 is in the library; 1 is missing; 2 is 1 again; 3 is 0 again; 4 is missing but unticked.
    private val rows = listOf(
        PlaylistTransferTrack(remote("a", "One", 0), localSongId = 10, status = PlaylistTransferTrackStatus.IN_LIBRARY, selected = false),
        PlaylistTransferTrack(remote("b", "Two", 1)),
        PlaylistTransferTrack(remote("b", "Two", 2)),
        PlaylistTransferTrack(remote("a", "One", 3)),
        PlaylistTransferTrack(remote("c", "Three", 4), selected = false),
    )
    private val keys = rows.map { it.remote.stableKey }

    private fun plan(source: DownloadSource = DownloadSource.SPOTIFLAC) = SpotifyImportGroups.plan(
        rows = rows, source = source, format = SpotiFlacOutputFormat.FLAC_HI_RES_96,
        preference = SoulseekFormatPreference.PREFER_FLAC, playlistName = "Road trip",
        spotifyPlaylistId = "37i9", existingPlaylistId = null,
    )

    private fun job(key: String, state: DownloadJobState, songId: Long? = null, reason: String? = null, message: String? = null, kind: DownloadJobKind = DownloadJobKind.LOSSLESS) = DownloadJob(
        id = key.hashCode().toLong(), origin = DownloadOrigin.SPOTIFY_IMPORT, kind = kind, state = state,
        track = remote("b", "Two", 1).toIdentifiedTrack(), format = null, payload = JobPayload(), groupId = 7, position = 0,
        itemKey = key, evenIfOwned = false, reason = reason, message = message, provider = "tidal", resultUri = null,
        resultSongId = songId, attempts = 0, notBefore = 0, createdAt = 0, updatedAt = 0,
    )

    @Test fun onlyTheMissingTickedSongsAreAskedForOnceEach() {
        val p = plan()
        assertEquals("one song: Two, once", listOf(keys[1]), p.requests.map { it.itemKey })
        val r = p.requests.single()
        assertEquals(DownloadJobKind.LOSSLESS, r.kind)
        assertEquals(DownloadOrigin.SPOTIFY_IMPORT, r.origin)
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, r.format)
        assertEquals("Artist - Two", r.track.sourceTitle)
        assertEquals("b", r.track.spotifyId)
        assertFalse("the playlist matches by its own rules", r.payload.checkIdentity)
        assertTrue("the next song is looked up right after", r.payload.scanNow)
        assertNull(r.payload.query)
        // 2 follows 1's download; 3 is the song the library already has.
        assertEquals(mapOf(keys[2] to keys[1]), p.sameAs)
        assertEquals(mapOf(keys[3] to 10L), p.resolved)
    }

    @Test fun soulseekAsksForTheSongByNameWithSixPeers() {
        val r = plan(DownloadSource.SOULSEEK).requests.single()
        assertEquals(DownloadJobKind.SOULSEEK, r.kind)
        assertNull(r.format)
        assertEquals("Artist - Two", r.payload.query)
        assertEquals("PREFER_FLAC", r.payload.soulseekPreference)
        assertEquals(6, r.payload.maxSources)
    }

    @Test fun thePlaylistIsMadeInSpotifysOrderWithEveryRow() {
        val p = plan()
        assertEquals("Road trip", p.payload.playlistName)
        assertEquals("37i9", p.payload.spotifyPlaylistId)
        assertEquals(listOf(0, 1, 2, 3, 4), p.payload.entries.map { it.position })
        // The repeat points at the first copy's job; the library's song is known already.
        assertEquals(listOf(keys[0], keys[1], keys[1], keys[3], keys[4]), p.payload.entries.map { it.key })
        assertEquals(listOf(10L, null, null, 10L, null), p.payload.entries.map { it.songId })
        // Two is downloaded as song 30: the playlist is One, Two (the repeats once each).
        assertEquals(listOf(10L, 30L), p.payload.orderedSongIds(listOf(job(keys[1], DownloadJobState.DONE, songId = 30))))
    }

    @Test fun aPageOpenedAgainReadsTheRepeatsBackFromTheGroup() {
        val p = plan()
        assertEquals(p.sameAs, SpotifyImportGroups.sameAs(SpotifyGroupPayload.decode(p.payload.encode())!!, rows))
    }

    @Test fun theRowsFollowTheirSongs() {
        val p = plan()
        fun row(state: DownloadJobState, reason: String? = null, message: String? = null, songId: Long? = null) =
            SpotifyImportGroups.applyJobs(rows, listOf(job(keys[1], state, songId, reason, message)), p.sameAs)[1]

        assertEquals(PlaylistTransferTrackStatus.READY, row(DownloadJobState.QUEUED).status)
        assertEquals("Waiting in the queue", row(DownloadJobState.QUEUED).detail)
        assertEquals("Waiting for the network", row(DownloadJobState.QUEUED, DownloadWaits.OFFLINE).detail)
        assertEquals(PlaylistTransferTrackStatus.DOWNLOADING, row(DownloadJobState.RUNNING).status)
        assertEquals(PlaylistTransferTrackStatus.WAITING_FOR_VERIFICATION, row(DownloadJobState.NEEDS_YOU, DownloadWaits.VERIFY).status)
        assertEquals(PlaylistTransferTrackStatus.READY, row(DownloadJobState.NEEDS_YOU, DownloadWaits.SOULSEEK_OFFLINE).status)
        assertEquals("Boom", row(DownloadJobState.FAILED, message = "Boom").detail)
        assertEquals(PlaylistTransferTrackStatus.FAILED, row(DownloadJobState.FAILED).status)
        assertEquals("Cancelled", row(DownloadJobState.CANCELLED).detail)

        val done = row(DownloadJobState.DONE, songId = 30)
        assertEquals(PlaylistTransferTrackStatus.DOWNLOADED, done.status)
        assertEquals(30L, done.localSongId)
        assertFalse(done.selected)
        assertEquals("Downloaded with SpotiFLAC", done.detail)

        val owned = row(DownloadJobState.OWNED, songId = 11)
        assertEquals(PlaylistTransferTrackStatus.IN_LIBRARY, owned.status)
        assertEquals(11L, owned.localSongId)
    }

    @Test fun aRepeatWaitsForItsFirstCopyThenIsInTheLibraryToo() {
        val p = plan()
        val running = SpotifyImportGroups.applyJobs(rows, listOf(job(keys[1], DownloadJobState.RUNNING)), p.sameAs)
        assertEquals(rows[2], running[2])
        val done = SpotifyImportGroups.applyJobs(rows, listOf(job(keys[1], DownloadJobState.DONE, songId = 30)), p.sameAs)
        assertEquals(PlaylistTransferTrackStatus.IN_LIBRARY, done[2].status)
        assertEquals(30L, done[2].localSongId)
        assertEquals(SpotifyImportGroups.SAME_TRACK, done[2].detail)
        // Rows with no job stay as they were.
        assertEquals(rows[0], done[0])
        assertEquals(rows[4], done[4])
    }

    @Test fun progressCountsWhatEndedAndNamesTheSongNow() {
        val group = DownloadGroupEntity(id = 7, kind = SpotifyGroupPayload.KIND, title = "Road trip", state = DownloadQueueRunner.GROUP_RUNNING, createdAt = 0, updatedAt = 0)
        val jobs = listOf(
            job("x", DownloadJobState.DONE, songId = 1),
            job("y", DownloadJobState.FAILED),
            job("z", DownloadJobState.RUNNING),
            job("w", DownloadJobState.QUEUED),
        )
        val progress = SpotifyImportGroups.progress(group, jobs)
        assertEquals(2, progress.done)
        assertEquals(4, progress.total)
        assertEquals("z", progress.currentKey)
        assertNull(progress.waitingForCheck)
        assertFalse(progress.finished)

        val waiting = SpotifyImportGroups.progress(group, listOf(job("v", DownloadJobState.NEEDS_YOU, reason = DownloadWaits.VERIFY)))
        assertEquals("v", waiting.waitingForCheck?.itemKey)
        assertNull(waiting.currentKey)

        val made = SpotifyImportGroups.progress(group.copy(state = DownloadQueueRunner.GROUP_DONE), jobs)
        assertTrue(made.finished)
        assertTrue(SpotifyImportGroups.progress(group.copy(state = DownloadQueueRunner.GROUP_CANCELLED), jobs).cancelled)
    }
}
