package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.IdentifiedTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Spotify import's playlist, made by the queue once the last song ends (in Spotify's order). */
class SpotifyGroupPayloadTest {
    private val payload = SpotifyGroupPayload(
        playlistName = "Road trip",
        spotifyPlaylistId = "37i9",
        existingPlaylistId = 4,
        entries = listOf(
            SpotifyGroupPayload.Entry("c", position = 2, songId = null),
            SpotifyGroupPayload.Entry("a", position = 0, songId = 10),
            SpotifyGroupPayload.Entry("b", position = 1, songId = null),
            SpotifyGroupPayload.Entry("d", position = 3, songId = 10),
        ),
    )

    private fun job(key: String, songId: Long?) = DownloadJob(
        id = 1, origin = DownloadOrigin.SPOTIFY_IMPORT, kind = DownloadJobKind.LOSSLESS, state = DownloadJobState.DONE,
        track = IdentifiedTrack("A", key, key), format = null, payload = JobPayload(), groupId = 1, position = 0, itemKey = key,
        evenIfOwned = false, reason = null, message = null, provider = null, resultUri = null, resultSongId = songId,
        attempts = 0, notBefore = 0, createdAt = 0, updatedAt = 0,
    )

    @Test fun itRoundTrips() {
        assertEquals(payload, SpotifyGroupPayload.decode(payload.encode()))
        assertNull(SpotifyGroupPayload.decode("nope"))
    }

    @Test fun thePlaylistKeepsSpotifysOrderWithMatchedAndDownloadedSongs() {
        // b failed (no song), c was downloaded; the same song twice is in the playlist once.
        assertEquals(listOf(10L, 30L), payload.orderedSongIds(listOf(job("b", null), job("c", 30))))
    }
}
