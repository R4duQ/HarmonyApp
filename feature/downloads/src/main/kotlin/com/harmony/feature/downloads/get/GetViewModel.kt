package com.harmony.feature.downloads.get

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.model.Song
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumEditionMatcher
import com.harmony.feature.downloads.album.AlbumEditions
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadOrigin
import com.harmony.feature.downloads.queue.DownloadRequest
import com.harmony.feature.downloads.queue.GetMusicRequests
import com.harmony.feature.downloads.queue.JobPayload
import com.harmony.feature.downloads.queue.MusicLink
import com.harmony.feature.downloads.queue.MusicLinks
import com.harmony.feature.downloads.queue.QueueBanner
import com.harmony.feature.downloads.queue.SongDownloader
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What Add needs from the rest of Harmony: searches, the library, the queue. Faked in tests. */
interface GetBackend {
    suspend fun searchSongs(query: String): List<SpotiFlacSearchCandidate>
    suspend fun searchAlbums(query: String): List<AlbumEdition>
    /** The edition behind a Deezer album link. */
    suspend fun albumEdition(deezerId: String): AlbumEdition?
    /** "Artist Title" behind a Deezer song link. */
    suspend fun songName(deezerTrackId: String): String?
    val library: Flow<List<Song>>
    val jobs: Flow<List<DownloadJob>>
    val live: StateFlow<Map<Long, SongDownloader.Step>>
    val online: StateFlow<Boolean>
    val ceiling: StateFlow<SpotiFlacOutputFormat>
    /** Settings › Adding music › Only on Wi-Fi: where an album's Wi-Fi only starts. */
    val wifiOnly: StateFlow<Boolean> get() = NoWifiRule
    suspend fun enqueue(request: DownloadRequest): Long
    /** The whole edition, the songs the library lacks; how many joined the queue. */
    suspend fun queueAlbum(edition: AlbumEdition, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int
}

/** Same recording list, another release: what Get options offers under Edition (R7). */
internal fun editionsOf(hit: AlbumHit, found: List<AlbumEdition>, library: List<Song>): List<AlbumHit> =
    AlbumEditions.closestFirst(
        listOf(hit.edition) + AlbumEditionMatcher.matching(found, hit.edition.title, hit.edition.artist), hit.edition.title,
    ).map { AlbumHit(it, GetSearch.ownedOf(it, library)) }

private val NoWifiRule = kotlinx.coroutines.flow.MutableStateFlow(false)

/** Where a song comes from when the listener picks it in Get options (R7). */
enum class GetSource { AUTOMATIC, SOULSEEK, YOUTUBE }

/** Get options for one download (R7); the defaults are Settings › Adding music. */
data class GetChoice(
    /** Null: the quality ceiling. */
    val format: SpotiFlacOutputFormat? = null,
    val atmosOnly: Boolean = false,
    val source: GetSource = GetSource.AUTOMATIC,
    /** Get it anyway: download even what the library has (R6). */
    val evenIfOwned: Boolean = false,
    val wifiOnly: Boolean = false,
)

/** How a result's Get button reads once asked (R5: the row says it, no page changes). */
sealed interface RowState {
    data object Waiting : RowState
    data class Getting(val fraction: Float?) : RowState
    data object Added : RowState
    data object NeedsYou : RowState
    data object Failed : RowState
    /** An album: its songs joined the queue; Activity follows them. */
    data class Queued(val songs: Int) : RowState
}

/** The card a pasted link shows above everything (R5). */
sealed interface LinkCard {
    val link: MusicLink

    data class Looking(override val link: MusicLink) : LinkCard
    /** A song link (YouTube, Deezer): its lossless match, or null when there is none. */
    data class Song(override val link: MusicLink, val hit: SongHit?) : LinkCard {
        /** YouTube's own audio, lossy, is offered next to the match. */
        val youTube: Boolean get() = link is MusicLink.YouTube
    }
    data class Album(override val link: MusicLink, val hit: AlbumHit) : LinkCard
    /** A playlist goes to Playlist import, which reads it with the listener's account. */
    data class Playlist(override val link: MusicLink) : LinkCard
    data class FlacFile(override val link: MusicLink.DirectFlac) : LinkCard
    /** A link Harmony cannot read (yet): search by name instead. */
    data class Unreadable(override val link: MusicLink) : LinkCard
}

/** The snackbar after a Get: "Added Night Ferry · Hi-Res 24/96". */
data class AddedNote(val title: String, val format: SpotiFlacOutputFormat?, val songs: Int = 1, val id: Long = 0)

data class GetUiState(
    val text: String = "",
    val searching: Boolean = false,
    val results: GetResults? = null,
    val link: LinkCard? = null,
    val online: Boolean = true,
    /** The search itself failed (not "nothing found"). */
    val failed: Boolean = false,
    val rows: Map<String, RowState> = emptyMap(),
    val added: AddedNote? = null,
    val ceiling: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_HI_RES_96,
    val wifiOnly: Boolean = false,
    /** Every album found, for the editions of one. */
    val foundAlbums: List<AlbumEdition> = emptyList(),
    val library: List<Song> = emptyList(),
) {
    fun editionsOf(hit: AlbumHit): List<AlbumHit> = editionsOf(hit, foundAlbums, library)

    /** Text too short to search, and not a link. */
    val tooShort: Boolean get() = text.isNotBlank() && link == null && !GetSearch.searchable(text)
    val nothingFound: Boolean
        get() = !searching && !failed && link == null && results?.isEmpty == true && GetSearch.searchable(text)
}

/**
 * Add's search (R5-R7): one field for words and links. Words are searched
 * 350 ms after the last key, songs and albums together, each found song
 * checked against the library; a link is recognised at once. Get puts the
 * song in the queue (R8) and the row follows it.
 */
@HiltViewModel
class GetViewModel internal constructor(
    private val backend: GetBackend,
    scope: CoroutineScope?,
) : ViewModel() {
    @Inject constructor(backend: RealGetBackend) : this(backend, null)

    private val work: CoroutineScope = scope ?: viewModelScope

    private data class Raw(
        val text: String = "",
        val query: String = "",
        val searching: Boolean = false,
        val songs: List<SpotiFlacSearchCandidate> = emptyList(),
        val albums: List<AlbumEdition> = emptyList(),
        val searched: Boolean = false,
        val failed: Boolean = false,
        val link: MusicLink? = null,
        val linkSongs: List<SpotiFlacSearchCandidate>? = null,
        val linkAlbum: AlbumEdition? = null,
        val linkDone: Boolean = false,
        val allSongs: Boolean = false,
        val allAlbums: Boolean = false,
        val askedAlbums: Map<String, Int> = emptyMap(),
        val added: AddedNote? = null,
    )

    private val raw = MutableStateFlow(Raw())
    private var search: Job? = null

    val state: StateFlow<GetUiState> = combine(
        raw, backend.library, backend.jobs, backend.live, combine(backend.online, backend.ceiling, backend.wifiOnly, ::Triple),
    ) { r, library, jobs, live, (online, ceiling, wifiOnly) ->
        present(r, library, jobs, live, online, ceiling).copy(wifiOnly = wifiOnly)
    }.stateIn(work, SharingStarted.Eagerly, GetUiState())

    fun setText(text: String) {
        val link = MusicLinks.parse(text)
        raw.update { Raw(text = text, link = link, askedAlbums = it.askedAlbums, added = it.added) }
        search?.cancel()
        search = when {
            link != null -> work.launch { resolve(link) }
            GetSearch.searchable(text) -> work.launch {
                delay(DEBOUNCE_MS)
                run(text.trim())
            }
            else -> null
        }
    }

    /** Search now (the keyboard's search key), without waiting out the pause. */
    fun searchNow() {
        val text = raw.value.text
        if (raw.value.link != null || !GetSearch.searchable(text)) return
        search?.cancel()
        search = work.launch { run(text.trim()) }
    }

    fun clear() = setText("")

    fun showAllSongs() = raw.update { it.copy(allSongs = true) }
    fun showAllAlbums() = raw.update { it.copy(allAlbums = true) }
    fun dismissAdded() = raw.update { it.copy(added = null) }

    /** [Get] on a song, with Get options when the listener opened them. */
    fun get(hit: SongHit, choice: GetChoice = GetChoice()) {
        work.launch {
            val request = request(hit, choice)
            backend.enqueue(request)
            val format = when {
                choice.atmosOnly -> null
                choice.source == GetSource.YOUTUBE -> SpotiFlacOutputFormat.MP3_320
                else -> choice.format ?: backend.ceiling.value
            }
            raw.update { it.copy(added = AddedNote(hit.candidate.title, format, id = System.nanoTime())) }
        }
    }

    /** The YouTube video itself, lossy (R11), from a YouTube link card. */
    fun getYouTubeAudio(link: MusicLink.YouTube, hit: SongHit?) {
        work.launch {
            backend.enqueue(GetMusicRequests.youTube(link.url, hit?.track))
            raw.update { it.copy(added = AddedNote(hit?.candidate?.title ?: link.url, SpotiFlacOutputFormat.MP3_320, id = System.nanoTime())) }
        }
    }

    fun getFile(link: MusicLink.DirectFlac) {
        work.launch {
            backend.enqueue(GetMusicRequests.directFlac(link.url, null))
            raw.update { it.copy(added = AddedNote(link.url.substringAfterLast('/'), null, id = System.nanoTime())) }
        }
    }

    /** [Get] / [Get 2] on an album: the songs the library lacks join the queue. */
    fun get(hit: AlbumHit, choice: GetChoice = GetChoice()) {
        work.launch {
            val source = if (choice.source == GetSource.SOULSEEK) DownloadSource.SOULSEEK else DownloadSource.SPOTIFLAC
            val format = choice.format ?: backend.ceiling.value
            val queued = try {
                backend.queueAlbum(hit.edition, source, format, choice.wifiOnly)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                raw.update { it.copy(failed = true) }
                return@launch
            }
            raw.update {
                it.copy(
                    askedAlbums = it.askedAlbums + (hit.key to queued),
                    added = AddedNote(hit.edition.title, format, songs = queued, id = System.nanoTime()),
                )
            }
        }
    }

    private fun request(hit: SongHit, choice: GetChoice): DownloadRequest {
        val track = hit.track
        if (choice.atmosOnly) return GetMusicRequests.atmos(track).copy(evenIfOwned = choice.evenIfOwned)
        return when (choice.source) {
            GetSource.AUTOMATIC -> DownloadRequest(
                track = track, kind = DownloadJobKind.AUTO, origin = DownloadOrigin.GET_MUSIC,
                format = choice.format, payload = JobPayload(inspect = true), evenIfOwned = choice.evenIfOwned,
            )
            GetSource.SOULSEEK -> DownloadRequest(
                track = track, kind = DownloadJobKind.SOULSEEK, origin = DownloadOrigin.GET_MUSIC,
                payload = JobPayload(inspect = true), evenIfOwned = choice.evenIfOwned,
            )
            // No link: the queue finds the video that matches the song (R11).
            GetSource.YOUTUBE -> DownloadRequest(
                track = track, kind = DownloadJobKind.YOUTUBE, origin = DownloadOrigin.GET_MUSIC,
                format = SpotiFlacOutputFormat.MP3_320, payload = JobPayload(baseName = track.displayName),
                evenIfOwned = choice.evenIfOwned,
            )
        }
    }

    private suspend fun run(query: String) {
        raw.update { it.copy(query = query, searching = true, failed = false) }
        val (songs, albums) = coroutineScope {
            val songs = async { attempt { backend.searchSongs(query) } }
            val albums = async { attempt { backend.searchAlbums(query) } }
            songs.await() to albums.await()
        }
        raw.update {
            if (it.text.trim() != query) return@update it
            it.copy(
                searching = false,
                searched = true,
                songs = songs.orEmpty(),
                albums = albums.orEmpty(),
                // Both failed: say so, unless being offline already says it.
                failed = songs == null && albums == null,
            )
        }
    }

    private suspend fun resolve(link: MusicLink) {
        val songs: List<SpotiFlacSearchCandidate>? = when (link) {
            // The search reads the video's title itself.
            is MusicLink.YouTube -> attempt { backend.searchSongs(link.url) }
            is MusicLink.DeezerTrack -> attempt { backend.songName(link.id)?.let { backend.searchSongs(it) } }
            else -> null
        }
        val album = (link as? MusicLink.DeezerAlbum)?.let { attempt { backend.albumEdition(it.id) } }
        raw.update {
            if (it.link != link) return@update it
            it.copy(linkSongs = songs, linkAlbum = album, linkDone = true)
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun present(
        r: Raw,
        library: List<Song>,
        jobs: List<DownloadJob>,
        live: Map<Long, SongDownloader.Step>,
        online: Boolean,
        ceiling: SpotiFlacOutputFormat,
    ): GetUiState {
        val lossless = ceiling.isLosslessOutput
        val results = when {
            r.link != null -> r.linkSongs?.let { songs ->
                // The best match goes on the card; the others are listed under it.
                GetSearch.combine(r.text, songs.drop(1), emptyList(), library, lossless, r.allSongs)
                    .let { it.copy(top = null, songs = (listOfNotNull(it.top as? TopHit.OfSong).map { t -> t.hit } + it.songs)) }
            }
            r.searched -> GetSearch.combine(r.query, r.songs, r.albums, library, lossless, r.allSongs, r.allAlbums)
            else -> null
        }
        val card = r.link?.let { link -> card(link, r, library, lossless) }
        return GetUiState(
            text = r.text,
            searching = r.searching || (r.link != null && !r.linkDone && card is LinkCard.Looking),
            results = results,
            link = card,
            online = online,
            failed = r.failed && online,
            rows = rows(jobs, live) + r.askedAlbums.mapValues { (_, n) -> RowState.Queued(n) },
            added = r.added,
            ceiling = ceiling,
            foundAlbums = r.albums,
            library = library,
        )
    }

    private fun card(link: MusicLink, r: Raw, library: List<Song>, lossless: Boolean): LinkCard = when (link) {
        is MusicLink.YouTube, is MusicLink.DeezerTrack ->
            if (!r.linkDone) LinkCard.Looking(link)
            else LinkCard.Song(link, r.linkSongs?.firstOrNull()?.let { c ->
                GetSearch.combine(r.text, listOf(c), emptyList(), library, lossless).top.let { (it as? TopHit.OfSong)?.hit }
            })
        is MusicLink.DeezerAlbum -> when {
            !r.linkDone -> LinkCard.Looking(link)
            r.linkAlbum != null -> LinkCard.Album(link, AlbumHit(r.linkAlbum, GetSearch.ownedOf(r.linkAlbum, library)))
            else -> LinkCard.Unreadable(link)
        }
        is MusicLink.SpotifyPlaylist, is MusicLink.DeezerPlaylist -> LinkCard.Playlist(link)
        is MusicLink.DirectFlac -> LinkCard.FlacFile(link)
        else -> LinkCard.Unreadable(link)
    }

    private fun rows(jobs: List<DownloadJob>, live: Map<Long, SongDownloader.Step>): Map<String, RowState> {
        val out = mutableMapOf<String, RowState>()
        // Oldest first, so the newest ask for a song is the one shown.
        for (job in jobs.filter { it.groupId == null }.sortedBy { it.createdAt }) {
            val id = job.track.metadataId ?: continue
            val state = when (job.state) {
                DownloadJobState.QUEUED, DownloadJobState.PAUSED -> RowState.Waiting
                DownloadJobState.RUNNING -> RowState.Getting(live[job.id]?.let { QueueBanner.active(job, it).fraction })
                DownloadJobState.DONE, DownloadJobState.OWNED -> RowState.Added
                DownloadJobState.NEEDS_YOU -> RowState.NeedsYou
                DownloadJobState.FAILED -> RowState.Failed
                DownloadJobState.CANCELLED -> null
            }
            if (state == null) out.remove("song:$id") else out["song:$id"] = state
        }
        return out
    }

    companion object {
        const val DEBOUNCE_MS = 350L
    }
}
