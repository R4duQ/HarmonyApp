package com.harmony.feature.downloads.get

import com.harmony.core.model.Song
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import com.harmony.feature.downloads.activity.ActivityAction
import com.harmony.feature.downloads.activity.ActivitySamples
import com.harmony.feature.downloads.activity.ActivityState
import com.harmony.feature.downloads.activity.DownloadActivity
import com.harmony.feature.downloads.queue.MusicLink

/** The states of Figma's Add frames (design/figma/downloads/add_*), for the comparisons and the design shots. */
internal object AddSamples {
    private fun candidate(id: String, title: String, artist: String = "Mira Sol", durationMs: Long = 0) =
        SpotiFlacSearchCandidate(
            metadataId = id, artist = artist, title = title, album = "Harbour Lights",
            durationMs = durationMs, thumbnailUrl = null, matchScore = 0,
        )

    private fun mine(id: Long, title: String) = Song(
        id = id, uri = "content://library/$id", title = title, artist = "Mira Sol", album = "Harbour Lights", albumId = 0,
        albumArtist = null, composer = null, year = null, genre = null, discNumber = null, trackNumber = null,
        durationMs = 168_000, bitrateKbps = null, sampleRateHz = 96_000, bitDepth = 24, channels = 2,
        artworkUri = null, embeddedLyrics = null, replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    private fun edition(id: String, title: String, tracks: Int = 9) =
        AlbumEdition(id = id, title = title, artist = "Mira Sol", cover = "", trackCount = tracks)

    val nightFerry = SongHit(candidate("1", "Night Ferry", durationMs = 168_000))
    /** options_song: the sheet for a song the library already has. */
    val nightFerryOwned = nightFerry.copy(owned = mine(1, "Night Ferry"))
    val nightFerryLive = SongHit(candidate("2", "Night Ferry (Live)"), owned = mine(2, "Night Ferry (Live)"))
    val nightFerries = SongHit(candidate("3", "Night Ferries", "The Paper Coast", 190_000))
    val ferryLights = SongHit(candidate("4", "Ferry Lights", "Orchard Lane", 222_000))
    val harbourLights = AlbumHit(edition("10", "Harbour Lights"))
    val softMachines = AlbumHit(edition("11", "Soft Machines"), owned = 7)

    private val results = GetResults(
        query = "night ferry",
        top = TopHit.OfSong(nightFerry),
        songs = listOf(nightFerryLive, nightFerries, ferryLights),
        albums = listOf(harbourLights, softMachines),
        moreSongs = 4, moreAlbums = 2,
    )

    /** add_empty: the field empty, two coming in, one waiting, one added in CD quality. */
    val startActivity = DownloadActivity(
        gettingNow = ActivitySamples.running.gettingNow.take(2),
        upNext = listOf(ActivitySamples.waiting("Blue Hour Radio")),
        doneToday = ActivitySamples.running.doneToday.take(1),
    )
    val empty = GetUiState()

    /** add_typing: "harb", still searching. */
    val typing = GetUiState(text = "harb", searching = true)

    /** add_results: a song on top, three songs, two albums, more of each. */
    val found = GetUiState(text = "night ferry", results = results)

    /** add_results_owned: the library already has three of them. */
    val owned = GetUiState(
        text = "night ferry live",
        results = GetResults(
            query = "night ferry live",
            top = TopHit.OfSong(nightFerryLive),
            songs = listOf(
                SongHit(candidate("1", "Night Ferry"), owned = mine(1, "Night Ferry")),
                SongHit(candidate("5", "Night Ferry (Live, Acoustic)", durationMs = 185_000)),
                SongHit(candidate("6", "Night Ferry (Radio Edit)"), owned = mine(6, "Night Ferry (Radio Edit)")),
            ),
            albums = listOf(AlbumHit(edition("12", "Live at the Pier", 12), owned = 12)),
        ),
    )

    /** add_link_youtube: found in lossless, and two more from the video's page. */
    val youTube = GetUiState(
        text = "https://youtu.be/night-ferry-live",
        link = LinkCard.Song(MusicLink.YouTube("https://youtu.be/night-ferry-live"), SongHit(candidate("1", "Night Ferry"))),
        results = GetResults(
            query = "https://youtu.be/night-ferry-live",
            songs = listOf(
                SongHit(candidate("7", "Night Ferry (Live)", durationMs = 252_000)),
                SongHit(candidate("8", "Blue Hour Radio"), owned = mine(8, "Blue Hour Radio")),
            ),
        ),
    )

    /** add_link_spotify_playlist: sent to Playlist import. */
    val playlist = GetUiState(
        text = "https://open.spotify.com/playlist/late-ferries",
        link = LinkCard.Playlist(MusicLink.SpotifyPlaylist("https://open.spotify.com/playlist/late-ferries", "late-ferries")),
    )

    /** add_nothing_found. */
    val nothing = GetUiState(text = "nite fery mira", results = GetResults(query = "nite fery mira"))

    /** add_offline: the field empty, no network, the queue waiting. */
    val offline = GetUiState(online = false)
    val offlineActivity = DownloadActivity(
        upNext = listOf(
            ActivitySamples.running.gettingNow[0].copy(state = ActivityState.Offline, action = ActivityAction.CANCEL, fraction = null),
            ActivitySamples.running.gettingNow[1].copy(state = ActivityState.Offline, action = ActivityAction.CANCEL, fraction = null, songs = 5),
            ActivitySamples.waiting("Blue Hour Radio"),
        ),
    )

    /** add_getting: Get pressed on the top result, Night Ferries waiting behind it. */
    val getting = found.copy(
        results = results.copy(albums = listOf(harbourLights), moreAlbums = 0),
        rows = mapOf(nightFerry.key to RowState.Getting(0.34f), nightFerries.key to RowState.Waiting),
    )

    /** add_added: the top result came in, Night Ferries is coming in, the note says so. */
    val added = found.copy(
        rows = mapOf(nightFerry.key to RowState.Added, nightFerries.key to RowState.Getting(0.34f)),
        added = AddedNote("Night Ferry", SpotiFlacOutputFormat.FLAC_HI_RES_96, id = 1),
    )
}
