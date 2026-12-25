package com.harmony.feature.downloads.album

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.model.Song
import com.harmony.domain.library.repository.AlbumJourney
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatches
import com.harmony.feature.downloads.AlbumBatchState
import com.harmony.feature.downloads.AlbumDownloadPolicy
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackMatcher
import com.harmony.feature.downloads.AlbumTrackPhase
import com.harmony.feature.downloads.AlbumTrackStatus
import com.harmony.feature.downloads.AlbumWork
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.downloadsAlbumId
import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.GetSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the album page needs from the rest of Harmony. Faked in tests. */
interface AlbumBackend {
    val online: StateFlow<Boolean>
    val journeys: StateFlow<List<AlbumJourney>>
    val batches: StateFlow<List<AlbumBatch>>
    val library: Flow<List<Song>>
    /** Files marked favourite. */
    val favourites: Flow<Set<String>>
    val soulseek: Flow<SoulseekConnectionStatus>
    val ceiling: StateFlow<SpotiFlacOutputFormat>
    val wifiOnly: StateFlow<Boolean>
    /** A source accepted its browser check. */
    val checksPassed: Flow<Unit>

    suspend fun search(title: String, artist: String, aliases: Set<String>): List<AlbumEdition>
    suspend fun edition(deezerId: String): AlbumEdition?
    suspend fun load(albumId: String, edition: AlbumEdition): AlbumJourney
    suspend fun save(album: AlbumJourney)
    suspend fun queue(albumId: String, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int
    suspend fun pause(albumId: String)
    suspend fun resume(albumId: String)
    suspend fun cancel(albumId: String)
    suspend fun retryTrack(albumId: String, trackId: String)
    suspend fun skipTrack(albumId: String, trackId: String)
    suspend fun select(albumId: String, trackId: String?, selected: Boolean)
    /** Plays the album's songs that are here, in album order; false when none is indexed yet. */
    suspend fun play(album: AlbumJourney, shuffle: Boolean): Boolean
    suspend fun toggleFavourite(uri: String)
    /** The page a source wants opened before it serves more; null when every source is ready. */
    suspend fun check(album: AlbumJourney): String?
}

/** What the page opens on. Get options on Add hands over what was chosen there. */
data class AlbumPageArgs(
    val id: String,
    val title: String,
    val artist: String,
    val aliases: Set<String> = emptySet(),
    /** Open with the songs' checkboxes ("Choose songs"). */
    val choosing: Boolean = false,
    /** Quality, source and Wi-Fi for this download; null: Settings › Adding music. */
    val choice: GetChoice? = null,
)

/** Which face the page shows (Figma DL · Album). */
enum class AlbumHead { FINDING, READY, CHOOSING, GETTING, PAUSED, NEEDS_CHECK, PARTIAL, DONE }

/** A line the page says once, above everything. */
enum class AlbumMessage { FAILED, SOULSEEK_OFF, NOT_INDEXED, STOPPED, NO_BROWSER, BAD_LINK }

data class AlbumPageState(
    val title: String = "",
    val artist: String = "",
    /** Null until the edition's songs are known. */
    val album: AlbumBatch? = null,
    val editionId: String? = null,
    /** False while it is only looked up. */
    val saved: Boolean = false,
    /** Closest first; more than one: the listener can pick (R7). */
    val editions: List<AlbumEdition> = emptyList(),
    val choosing: Boolean = false,
    val busy: Boolean = false,
    val online: Boolean = true,
    /** The search ended with no such album. */
    val notFound: Boolean = false,
    val format: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_HI_RES_96,
    val source: DownloadSource = DownloadSource.SPOTIFLAC,
    val wifiOnly: Boolean = false,
    val ceiling: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_HI_RES_96,
    val soulseek: SoulseekConnectionStatus = SoulseekConnectionStatus.CONNECTED,
    /** Another album is downloading. */
    val behindAnother: Boolean = false,
    val favourites: Set<String> = emptySet(),
    val message: AlbumMessage? = null,
    /** The check page to open in the browser. */
    val checkUrl: String? = null,
) {
    val head: AlbumHead = when {
        album == null -> AlbumHead.FINDING
        album.active -> AlbumHead.GETTING
        choosing && missing > 0 -> AlbumHead.CHOOSING
        album.tracks.any { it.phase == AlbumTrackPhase.VERIFY } -> AlbumHead.NEEDS_CHECK
        album.state == AlbumBatchState.PAUSED -> AlbumHead.PAUSED
        album.failed > 0 -> AlbumHead.PARTIAL
        chosen > 0 -> AlbumHead.READY
        owned > 0 -> AlbumHead.DONE
        else -> AlbumHead.CHOOSING
    }
    val songs: Int get() = album?.tracks?.size ?: 0
    /** Songs already on the phone. */
    val owned: Int get() = album?.tracks?.count { it.track.uri != null } ?: 0
    val missing: Int get() = songs - owned
    /** Songs a Get would fetch. */
    val chosen: Int get() = album?.tracks?.count { it.track.uri == null && it.track.selectedForDownload } ?: 0
    val totalMs: Long get() = album?.tracks?.sumOf { it.track.durationMs } ?: 0L
    /** Soulseek asked for, but not signed in: Get has to wait. */
    val soulseekBlocked: Boolean
        get() = source == DownloadSource.SOULSEEK && soulseek != SoulseekConnectionStatus.CONNECTED &&
            (head == AlbumHead.READY || head == AlbumHead.CHOOSING)
    /** The edition can change until the first song of this one came in. */
    val canPickEdition: Boolean
        get() = editions.size > 1 && (head == AlbumHead.READY || head == AlbumHead.CHOOSING) &&
            album?.tracks?.none { it.track.downloaded } == true
}

/**
 * The album page (R6, R7, R11): Harmony picks the closest edition by itself
 * and shows its songs; Get fetches the ones the library lacks. Choosing
 * songs or another edition is one tap deep. The album is saved only when
 * the listener asks for something, so looking leaves nothing behind.
 */
@HiltViewModel
class AlbumPageViewModel internal constructor(
    private val backend: AlbumBackend,
    scope: CoroutineScope?,
) : ViewModel() {
    @Inject constructor(backend: RealAlbumBackend) : this(backend, null)

    private val work: CoroutineScope = scope ?: viewModelScope

    private data class Page(
        val args: AlbumPageArgs? = null,
        /** The album shown; another one when the listener picks another edition of a Downloads album. */
        val id: String = "",
        /** Looked up, not saved yet. */
        val draft: AlbumJourney? = null,
        val editions: List<AlbumEdition> = emptyList(),
        val searched: Boolean = false,
        val choosing: Boolean = false,
        val choice: GetChoice? = null,
        val busy: Boolean = false,
        val message: AlbumMessage? = null,
        val checkUrl: String? = null,
        /** The album waits for a browser check to pass, then continues. */
        val checking: Boolean = false,
    )

    private val page = MutableStateFlow(Page())

    private data class Outside(val soulseek: SoulseekConnectionStatus, val favourites: Set<String>, val ceiling: SpotiFlacOutputFormat, val wifi: Boolean)
    private val outside = combine(backend.soulseek, backend.favourites, backend.ceiling, backend.wifiOnly, ::Outside)

    val state: StateFlow<AlbumPageState> = combine(page, backend.journeys, backend.batches, backend.online, outside) { p, journeys, batches, online, o ->
        val saved = journeys.firstOrNull { it.id == p.id }
        val draft = p.draft?.takeIf { saved == null || saved.queuedAt == 0L }
        val shown = draft ?: saved
        AlbumPageState(
            title = shown?.title ?: p.args?.title.orEmpty(),
            artist = shown?.artist ?: p.args?.artist.orEmpty(),
            album = when {
                draft != null -> AlbumBatches.of(draft, AlbumWork.NONE, processing = false, live = null)
                saved != null -> batches.firstOrNull { it.albumId == p.id } ?: AlbumBatches.of(saved, AlbumWork.NONE, processing = false, live = null)
                else -> null
            },
            editionId = shown?.editionId,
            saved = shown != null && draft == null,
            editions = p.editions,
            choosing = p.choosing,
            busy = p.busy,
            online = online,
            notFound = shown == null && p.searched && !p.busy && p.editions.isEmpty() && p.message == null,
            format = AlbumDownloadPolicy.formatFor(source(p.choice), p.choice?.format ?: o.ceiling),
            source = source(p.choice),
            wifiOnly = p.choice?.wifiOnly ?: o.wifi,
            ceiling = o.ceiling,
            soulseek = o.soulseek,
            behindAnother = batches.any { it.albumId != p.id && it.active },
            favourites = o.favourites,
            message = p.message,
            checkUrl = p.checkUrl,
        )
    }.stateIn(work, SharingStarted.Eagerly, AlbumPageState())

    init {
        // Offline when it opened: look again when the network returns.
        work.launch { backend.online.collect { if (it) find() } }
        work.launch {
            backend.checksPassed.collect {
                val p = page.value
                if (!p.checking) return@collect
                page.update { it.copy(checking = false, checkUrl = null) }
                act { backend.resume(p.id) }
            }
        }
    }

    fun open(args: AlbumPageArgs) {
        if (page.value.args == args) return
        page.value = Page(args = args, id = args.id, choosing = args.choosing, choice = args.choice)
        find()
    }

    fun searchAgain() {
        page.update { it.copy(searched = false, message = null) }
        find()
    }

    /** The editions, and the closest one's songs unless the album is already saved. */
    private fun find() {
        val p = page.value
        val args = p.args ?: return
        if (p.searched || p.busy || !backend.online.value) return
        val saved = backend.journeys.value.firstOrNull { it.id == p.id }
        // Only an album nothing was got from can still change edition.
        if (saved != null && (saved.queuedAt > 0L || saved.tracks.any { it.downloaded } || saved.tracks.all { it.uri != null })) return
        page.update { it.copy(searched = true, busy = saved == null) }
        work.launch {
            try {
                val exact = if (saved == null) deezerId(p.id)?.let { quietly { backend.edition(it) } } else null
                val title = saved?.title ?: exact?.title ?: args.title
                val artist = saved?.artist ?: exact?.artist ?: args.artist
                val found = quietly { backend.search(title, artist, args.aliases) }
                // No answer is not "no such album": say it failed, unless the edition itself came through.
                if (found == null && saved == null && exact == null) error("search failed")
                val editions = AlbumEditions.closestFirst(listOfNotNull(exact) + found.orEmpty(), title)
                if (page.value.args != args) return@launch
                page.update { it.copy(editions = editions) }
                val pick = exact ?: editions.firstOrNull()
                if (saved == null && pick != null) {
                    val draft = loaded(p.id, pick)
                    page.update { if (it.args == args) it.copy(draft = draft) else it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                page.update { if (it.args == args) it.copy(message = AlbumMessage.FAILED) else it }
            } finally {
                page.update { if (it.args == args) it.copy(busy = false) else it }
            }
        }
    }

    fun pickEdition(edition: AlbumEdition) {
        if (state.value.editionId == edition.id) return
        act {
            // An album from Add is known by its edition; one from Discover keeps its own id.
            val id = if (deezerId(page.value.id) != null) downloadsAlbumId(edition.id) else page.value.id
            val saved = backend.journeys.value.firstOrNull { it.id == id && it.editionId == edition.id }
            val draft = if (saved == null) loaded(id, edition) else null
            page.update { it.copy(id = id, draft = draft) }
        }
    }

    private suspend fun loaded(id: String, edition: AlbumEdition): AlbumJourney {
        val album = backend.load(id, edition)
        val index = AlbumTrackMatcher.index(backend.library.first())
        return album.copy(tracks = album.tracks.map { track ->
            index.match(track, album.title)?.let { track.copy(uri = it.uri, status = AlbumTrackStatus.IN_LIBRARY) } ?: track
        })
    }

    fun setChoosing(on: Boolean) = page.update { it.copy(choosing = on) }
    /** What Get options chose, for this download only (R4). */
    fun setChoice(choice: GetChoice) = page.update { it.copy(choice = choice) }
    fun dismissMessage() = page.update { it.copy(message = null) }
    /** The browser has the page, or [problem] says why not. */
    fun checkOpened(problem: AlbumMessage? = null) = page.update { it.copy(checkUrl = null, checking = it.checking && problem == null, message = problem ?: it.message) }

    /** [trackId] null: every song that can still be got. */
    fun select(trackId: String?, selected: Boolean) {
        val draft = page.value.draft
        if (draft != null) {
            page.update { p ->
                val d = p.draft ?: return@update p
                val ids = AlbumDownloadPolicy.selectedIds(d, trackId, selected)
                p.copy(draft = d.copy(tracks = d.tracks.map { it.copy(selectedForDownload = it.id in ids) }))
            }
        } else {
            // Quick taps queue up behind each other, none is dropped.
            work.launch { attempt { backend.select(page.value.id, trackId, selected) } }
        }
    }

    fun get(choice: GetChoice? = page.value.choice) {
        page.update { it.copy(choice = choice) }
        act {
            val source = source(choice)
            if (source == DownloadSource.SOULSEEK && backend.soulseek.first() != SoulseekConnectionStatus.CONNECTED) {
                page.update { it.copy(message = AlbumMessage.SOULSEEK_OFF) }
                return@act
            }
            keep()
            backend.queue(page.value.id, source, choice?.format ?: backend.ceiling.value, choice?.wifiOnly ?: backend.wifiOnly.value)
            page.update { it.copy(choosing = false) }
        }
    }

    fun pause() = act { backend.pause(page.value.id) }
    fun resume() = act { backend.resume(page.value.id) }
    fun stop() = act {
        backend.cancel(page.value.id)
        page.update { it.copy(message = AlbumMessage.STOPPED) }
    }
    fun retry(trackId: String) = act { backend.retryTrack(page.value.id, trackId) }
    fun skip(trackId: String) = act { backend.skipTrack(page.value.id, trackId) }
    fun toggleFavourite(uri: String) = act { backend.toggleFavourite(uri) }

    fun play(shuffle: Boolean) = act {
        val album = page.value.draft ?: backend.journeys.value.first { it.id == page.value.id }
        if (!backend.play(album, shuffle)) page.update { it.copy(message = AlbumMessage.NOT_INDEXED) }
    }

    /** The source's check, in the browser; the album goes on by itself after it. */
    fun check() = act {
        val url = backend.check(backend.journeys.value.first { it.id == page.value.id })
        if (url == null) backend.resume(page.value.id)
        else page.update { it.copy(checkUrl = url, checking = true) }
    }

    /** The looked-up album becomes a saved one. */
    private suspend fun keep() {
        val draft = page.value.draft ?: return
        backend.save(draft)
        page.update { it.copy(draft = null) }
    }

    private fun source(choice: GetChoice?): DownloadSource =
        if (choice?.source == GetSource.SOULSEEK) DownloadSource.SOULSEEK else DownloadSource.SPOTIFLAC

    private fun deezerId(albumId: String): String? =
        albumId.removePrefix(DOWNLOADS_PREFIX).takeIf { albumId.startsWith(DOWNLOADS_PREFIX) && it.isNotEmpty() && it.all(Char::isDigit) }

    /** One action at a time; a failure is said once, in plain words. */
    private fun act(block: suspend () -> Unit) {
        if (page.value.busy) return
        page.update { it.copy(busy = true, message = null) }
        work.launch {
            try { attempt(block) } finally { page.update { it.copy(busy = false) } }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            page.update { it.copy(message = AlbumMessage.FAILED) }
        }
    }

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object { const val DOWNLOADS_PREFIX = "downloads-deezer-" }
}
