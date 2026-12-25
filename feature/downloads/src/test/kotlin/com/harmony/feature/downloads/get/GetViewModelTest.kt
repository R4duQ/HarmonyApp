package com.harmony.feature.downloads.get

import com.harmony.core.model.Song
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadOrigin
import com.harmony.feature.downloads.queue.DownloadRequest
import com.harmony.feature.downloads.queue.JobPayload
import com.harmony.feature.downloads.queue.MusicLink
import com.harmony.feature.downloads.queue.SongDownloader
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Add's search with the network, the library and the queue faked: the pause
 * after typing, both searches at once, links, the library, and Get.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GetViewModelTest {
    private val backend = FakeBackend()

    private fun TestScope.vm() = GetViewModel(backend, backgroundScope).also { runCurrent() }

    private fun song(id: String, title: String, artist: String = "Mira Sol") =
        SpotiFlacSearchCandidate(metadataId = id, artist = artist, title = title, album = "Harbour Lights",
            durationMs = 168_000, thumbnailUrl = null, matchScore = 0)

    private fun album(id: String, title: String, tracks: Int = 9) =
        AlbumEdition(id = id, title = title, artist = "Mira Sol", cover = "", trackCount = tracks)

    private fun mine(id: Long, title: String) = Song(
        id = id, uri = "content://library/$id", title = title, artist = "Mira Sol", album = "Harbour Lights", albumId = 0,
        albumArtist = null, composer = null, year = null, genre = null, discNumber = null, trackNumber = null,
        durationMs = 168_000, bitrateKbps = null, sampleRateHz = 96_000, bitDepth = 24, channels = 2,
        artworkUri = null, embeddedLyrics = null, replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    @Test fun theSearchWaitsForThePauseAfterTypingAndRunsOnce() = runTest {
        backend.songs["night"] = listOf(song("1", "Night Ferry"))
        val vm = vm()
        vm.setText("nig")
        advanceTimeBy(200)
        vm.setText("nigh")
        advanceTimeBy(200)
        vm.setText("night")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS - 1)
        runCurrent()
        assertTrue("nothing searched before the pause ends", backend.searched.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("songs:night", "albums:night"), backend.searched)
        assertEquals("1", (vm.state.value.results?.top as TopHit.OfSong).hit.candidate.metadataId)
    }

    @Test fun twoLettersDoNotSearchAndSayWhy() = runTest {
        val vm = vm()
        vm.setText("ni")
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(backend.searched.isEmpty())
        assertTrue(vm.state.value.tooShort)
    }

    @Test fun songsAndAlbumsAreSearchedTogetherNotOneAfterTheOther() = runTest {
        val songsGate = CompletableDeferred<Unit>()
        backend.songGate = songsGate
        backend.songs["harbour"] = listOf(song("1", "Harbour"))
        backend.albums["harbour"] = listOf(album("a", "Harbour Lights"))
        val vm = vm()
        vm.setText("harbour")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        assertEquals("albums were asked while songs were still on their way", listOf("songs:harbour", "albums:harbour"), backend.searched)
        assertTrue(vm.state.value.searching)
        songsGate.complete(Unit)
        runCurrent()
        assertFalse(vm.state.value.searching)
        assertEquals(1, vm.state.value.results!!.albums.size + vm.state.value.results!!.songs.size)
    }

    @Test fun anOldSearchNeverOverwritesTheNewOne() = runTest {
        val slow = CompletableDeferred<Unit>()
        backend.songGate = slow
        backend.songs["night"] = listOf(song("1", "Night Ferry"))
        backend.songs["harbour"] = listOf(song("2", "Harbour"))
        val vm = vm()
        vm.setText("night")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        backend.songGate = null
        vm.setText("harbour")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        slow.complete(Unit)
        runCurrent()
        assertEquals("2", (vm.state.value.results?.top as TopHit.OfSong).hit.candidate.metadataId)
    }

    @Test fun whenOneSearchFailsTheOtherIsStillShown() = runTest {
        backend.songs["harbour"] = listOf(song("1", "Harbour"))
        backend.albumsFail = true
        val vm = vm()
        vm.setText("harbour")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        assertFalse(vm.state.value.failed)
        assertTrue(vm.state.value.results?.top is TopHit.OfSong)
    }

    @Test fun nothingFoundIsSaidAndBothFailingIsAnErrorUnlessOffline() = runTest {
        val vm = vm()
        vm.setText("zzzz")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        assertTrue(vm.state.value.nothingFound)

        backend.songsFail = true
        backend.albumsFail = true
        vm.setText("zzzzz")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        assertTrue(vm.state.value.failed)
        assertFalse(vm.state.value.nothingFound)

        backend.online.value = false
        runCurrent()
        assertFalse("offline says it instead", vm.state.value.failed)
        assertFalse(vm.state.value.online)
    }

    @Test fun aSongTheLibraryHasIsMarkedAndUpdatesWhenTheLibraryChanges() = runTest {
        backend.songs["night"] = listOf(song("1", "Night Ferry"))
        val vm = vm()
        vm.setText("night")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        assertNull((vm.state.value.results?.top as TopHit.OfSong).hit.owned)
        backend.library.value = listOf(mine(7, "Night Ferry"))
        runCurrent()
        assertEquals(7L, (vm.state.value.results?.top as TopHit.OfSong).hit.owned?.id)
    }

    @Test fun getPutsTheSongInTheQueueAtTheCeilingAndTheRowFollowsIt() = runTest {
        backend.songs["night"] = listOf(song("1", "Night Ferry"))
        val vm = vm()
        vm.setText("night")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        val hit = (vm.state.value.results?.top as TopHit.OfSong).hit
        vm.get(hit)
        runCurrent()
        backend.enqueued.single().let {
            assertEquals(DownloadJobKind.AUTO, it.kind)
            assertNull("no format: the queue asks the ceiling when it runs", it.format)
            assertEquals("1", it.track.metadataId)
            assertFalse(it.evenIfOwned)
        }
        assertEquals("Night Ferry", vm.state.value.added?.title)
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, vm.state.value.added?.format)
        assertEquals(RowState.Waiting, vm.state.value.rows[hit.key])

        backend.setJob(1, DownloadJobState.RUNNING, "1")
        backend.live.value = mapOf(1L to SongDownloader.Step.Engine(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, fraction = 0.34f)))
        runCurrent()
        assertEquals(RowState.Getting(0.34f), vm.state.value.rows[hit.key])
        backend.setJob(1, DownloadJobState.DONE, "1")
        runCurrent()
        assertEquals(RowState.Added, vm.state.value.rows[hit.key])
    }

    @Test fun getOptionsChooseTheSourceTheQualityAndGetItAnyway() = runTest {
        val hit = SongHit(song("1", "Night Ferry"))
        val vm = vm()
        vm.get(hit, GetChoice(format = SpotiFlacOutputFormat.FLAC_LOSSLESS, evenIfOwned = true))
        vm.get(hit, GetChoice(source = GetSource.SOULSEEK))
        vm.get(hit, GetChoice(source = GetSource.YOUTUBE))
        vm.get(hit, GetChoice(atmosOnly = true))
        runCurrent()
        assertEquals(
            listOf(DownloadJobKind.AUTO, DownloadJobKind.SOULSEEK, DownloadJobKind.YOUTUBE, DownloadJobKind.ATMOS),
            backend.enqueued.map { it.kind },
        )
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, backend.enqueued[0].format)
        assertTrue(backend.enqueued[0].evenIfOwned)
        assertNull("YouTube finds the video itself", backend.enqueued[2].payload.url)
    }

    @Test fun anAlbumGetQueuesItsMissingSongs() = runTest {
        backend.albumQueued = 2
        val vm = vm()
        val hit = AlbumHit(album("a", "Harbour Lights"), owned = 7)
        vm.get(hit, GetChoice(wifiOnly = true))
        runCurrent()
        assertEquals(listOf(Triple("a", DownloadSource.SPOTIFLAC, true)), backend.albumCalls)
        assertEquals(RowState.Queued(2), vm.state.value.rows[hit.key])
        assertEquals(2, vm.state.value.added?.songs)
    }

    @Test fun aYouTubeLinkShowsItsLosslessMatchAndTheLossyAudio() = runTest {
        val url = "https://youtu.be/abc123"
        backend.songs[url] = listOf(song("1", "Night Ferry"), song("2", "Night Ferry (Live)"))
        val vm = vm()
        vm.setText(url)
        runCurrent()
        assertTrue("no pause for a link", backend.searched.contains("songs:$url"))
        val card = vm.state.value.link as LinkCard.Song
        assertEquals("1", card.hit?.candidate?.metadataId)
        assertTrue(card.youTube)
        assertEquals(listOf("2"), vm.state.value.results?.songs?.map { it.candidate.metadataId })
        vm.getYouTubeAudio(card.link as MusicLink.YouTube, card.hit)
        runCurrent()
        backend.enqueued.single().let {
            assertEquals(DownloadJobKind.YOUTUBE, it.kind)
            assertEquals(url, it.payload.url)
            assertEquals("Night Ferry", it.track.title)
        }
    }

    @Test fun aDeezerAlbumLinkShowsTheAlbumAndAPlaylistGoesToImport() = runTest {
        backend.editions["302127"] = album("302127", "Harbour Lights")
        val vm = vm()
        vm.setText("https://www.deezer.com/en/album/302127")
        runCurrent()
        assertEquals("302127", (vm.state.value.link as LinkCard.Album).hit.edition.id)

        vm.setText("Listen: https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=x")
        runCurrent()
        assertTrue(vm.state.value.link is LinkCard.Playlist)
        assertTrue("no search for a playlist link", backend.searched.none { it.contains("spotify") })

        vm.setText("https://example.com/page")
        runCurrent()
        assertTrue(vm.state.value.link is LinkCard.Unreadable)
    }

    @Test fun clearingTheFieldGoesBackToTheStart() = runTest {
        backend.songs["night"] = listOf(song("1", "Night Ferry"))
        val vm = vm()
        vm.setText("night")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        vm.clear()
        runCurrent()
        assertNull(vm.state.value.results)
        assertEquals("", vm.state.value.text)
    }

    @Test fun theOtherEditionsOfAnAlbumCountTheirOwnMissingSongs() = runTest {
        val plain = album("1", "Harbour Lights")
        val deluxe = album("2", "Harbour Lights (Deluxe Edition)", tracks = 12)
        backend.albums["harbour"] = listOf(plain, deluxe, album("9", "Another Album"))
        backend.library.value = listOf(mine(1, "Night Ferry"))
        val vm = vm()
        vm.setText("harbour")
        advanceTimeBy(GetViewModel.DEBOUNCE_MS + 1)
        runCurrent()
        val editions = vm.state.value.editionsOf(AlbumHit(plain, 1))
        assertEquals(listOf("1", "2"), editions.map { it.edition.id })
    }

    private class FakeBackend : GetBackend {
        val songs = mutableMapOf<String, List<SpotiFlacSearchCandidate>>()
        val albums = mutableMapOf<String, List<AlbumEdition>>()
        val editions = mutableMapOf<String, AlbumEdition>()
        val searched = mutableListOf<String>()
        val enqueued = mutableListOf<DownloadRequest>()
        val albumCalls = mutableListOf<Triple<String, DownloadSource, Boolean>>()
        var albumQueued = 0
        var songGate: CompletableDeferred<Unit>? = null
        var songsFail = false
        var albumsFail = false

        override val library = MutableStateFlow<List<Song>>(emptyList())
        override val jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
        override val live = MutableStateFlow<Map<Long, SongDownloader.Step>>(emptyMap())
        override val online = MutableStateFlow(true)
        override val ceiling = MutableStateFlow(SpotiFlacOutputFormat.FLAC_HI_RES_96)

        override suspend fun searchSongs(query: String): List<SpotiFlacSearchCandidate> {
            searched += "songs:$query"
            songGate?.await()
            if (songsFail) throw IOException("down")
            return songs[query].orEmpty()
        }

        override suspend fun searchAlbums(query: String): List<AlbumEdition> {
            searched += "albums:$query"
            if (albumsFail) throw IOException("down")
            return albums[query].orEmpty()
        }

        override suspend fun albumEdition(deezerId: String) = editions[deezerId]
        override suspend fun songName(deezerTrackId: String): String? = null

        override suspend fun enqueue(request: DownloadRequest): Long {
            enqueued += request
            val id = enqueued.size.toLong()
            jobs.value = jobs.value + job(id, DownloadJobState.QUEUED, request.track)
            return id
        }

        override suspend fun queueAlbum(edition: AlbumEdition, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int {
            albumCalls += Triple(edition.id, source, wifiOnly)
            return albumQueued
        }

        fun setJob(id: Long, state: DownloadJobState, metadataId: String) {
            jobs.value = jobs.value.map { if (it.id == id) it.copy(state = state) else it }
            check(jobs.value.any { it.id == id && it.track.metadataId == metadataId })
        }

        private fun job(id: Long, state: DownloadJobState, track: IdentifiedTrack) = DownloadJob(
            id = id, origin = DownloadOrigin.GET_MUSIC, kind = DownloadJobKind.AUTO, state = state, track = track,
            format = null, payload = JobPayload(), groupId = null, position = 0, itemKey = "k$id", evenIfOwned = false,
            reason = null, message = null, provider = null, resultUri = null, resultSongId = null, attempts = 0,
            notBefore = 0, createdAt = id, updatedAt = id,
        )
    }
}
