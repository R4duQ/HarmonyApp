package com.harmony.feature.downloads.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLinksTest {
    private val spotifyId = "37i9dQZF1DXcBWIGoYBM5M"

    @Test fun `plain words are a search, not a link`() {
        assertNull(MusicLinks.parse(""))
        assertNull(MusicLinks.parse("   "))
        assertNull(MusicLinks.parse("Miles Davis - So What"))
        assertNull(MusicLinks.parse("youtube.com without a scheme is still a search"))
    }

    @Test fun `YouTube in every shape the converter accepts`() {
        listOf(
            "https://www.youtube.com/watch?v=zqNTltOGh5c",
            "https://youtu.be/zqNTltOGh5c",
            "https://music.youtube.com/watch?v=zqNTltOGh5c&si=x",
            "https://m.youtube.com/watch?v=zqNTltOGh5c",
            "http://www.youtube-nocookie.com/embed/zqNTltOGh5c",
        ).forEach { url ->
            assertEquals(url, MusicLink.YouTube(url), MusicLinks.parse(url))
        }
    }

    @Test fun `Spotify track, album and playlist, with and without intl`() {
        assertEquals(
            MusicLink.SpotifyTrack("https://open.spotify.com/track/$spotifyId?si=abc", spotifyId),
            MusicLinks.parse("https://open.spotify.com/track/$spotifyId?si=abc"),
        )
        assertEquals(
            MusicLink.SpotifyAlbum("https://open.spotify.com/intl-ro/album/$spotifyId", spotifyId),
            MusicLinks.parse("https://open.spotify.com/intl-ro/album/$spotifyId"),
        )
        assertEquals(
            MusicLink.SpotifyPlaylist("https://open.spotify.com/playlist/$spotifyId", spotifyId),
            MusicLinks.parse("https://open.spotify.com/playlist/$spotifyId"),
        )
    }

    @Test fun `Spotify URIs`() {
        assertEquals(MusicLink.SpotifyTrack("spotify:track:$spotifyId", spotifyId), MusicLinks.parse("spotify:track:$spotifyId"))
        assertEquals(MusicLink.SpotifyPlaylist("spotify:playlist:$spotifyId", spotifyId), MusicLinks.parse("spotify:playlist:$spotifyId"))
    }

    @Test fun `the playlist id agrees with the playlist import`() {
        val link = "https://open.spotify.com/playlist/$spotifyId?si=abc"
        val parsed = MusicLinks.parse(link) as MusicLink.SpotifyPlaylist
        assertEquals(com.harmony.feature.downloads.SpotifyPlaylistClient.extractPlaylistId(link), parsed.id)
    }

    @Test fun `Deezer with and without a country`() {
        assertEquals(MusicLink.DeezerTrack("https://www.deezer.com/ro/track/3135556", "3135556"), MusicLinks.parse("https://www.deezer.com/ro/track/3135556"))
        assertEquals(MusicLink.DeezerAlbum("https://deezer.com/album/302127", "302127"), MusicLinks.parse("https://deezer.com/album/302127"))
        assertEquals(MusicLink.DeezerPlaylist("https://www.deezer.com/en/playlist/908622995", "908622995"), MusicLinks.parse("https://www.deezer.com/en/playlist/908622995"))
    }

    @Test fun `Tidal browse, plain and listen`() {
        assertEquals(MusicLink.TidalTrack("https://tidal.com/browse/track/77646169", "77646169"), MusicLinks.parse("https://tidal.com/browse/track/77646169"))
        assertEquals(MusicLink.TidalTrack("https://tidal.com/track/77646169/u", "77646169"), MusicLinks.parse("https://tidal.com/track/77646169/u"))
        assertEquals(MusicLink.TidalAlbum("https://listen.tidal.com/album/77646168", "77646168"), MusicLinks.parse("https://listen.tidal.com/album/77646168"))
    }

    @Test fun `a file ending in flac, query or not`() {
        assertEquals(MusicLink.DirectFlac("https://example.org/a/song.flac"), MusicLinks.parse("https://example.org/a/song.flac"))
        assertEquals(MusicLink.DirectFlac("https://example.org/a/SONG.FLAC?token=1"), MusicLinks.parse("https://example.org/a/SONG.FLAC?token=1"))
    }

    @Test fun `a link inside shared words, and the sentence's full stop left out`() {
        val shared = "Listen to So What on Spotify: https://open.spotify.com/track/$spotifyId."
        assertEquals(
            MusicLink.SpotifyTrack("https://open.spotify.com/track/$spotifyId", spotifyId),
            MusicLinks.parse(shared),
        )
    }

    @Test fun `links Harmony cannot get music from are Other`() {
        assertEquals(MusicLink.Other("https://example.org/page"), MusicLinks.parse("https://example.org/page"))
        assertEquals(MusicLink.Other("https://open.spotify.com/artist/$spotifyId"), MusicLinks.parse("https://open.spotify.com/artist/$spotifyId"))
        assertEquals(MusicLink.Other("https://www.deezer.com/ro/artist/27"), MusicLinks.parse("https://www.deezer.com/ro/artist/27"))
        assertEquals(MusicLink.Other("https://tidal.com/browse/playlist/abc"), MusicLinks.parse("https://tidal.com/browse/playlist/abc"))
    }
}
