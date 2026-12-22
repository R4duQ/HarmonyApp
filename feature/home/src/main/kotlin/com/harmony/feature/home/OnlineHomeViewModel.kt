package com.harmony.feature.home

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MixSource
import com.harmony.core.model.Song
import com.harmony.core.ui.network.InternetMonitor
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaybackHistoryRepository
import com.harmony.domain.online.CandidatePreparer
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogFailure
import com.harmony.domain.online.CatalogResult
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.ListenedSong
import com.harmony.domain.online.OnlineCatalog
import com.harmony.domain.online.OnlineForYou
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.OnlineSongKeeper
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.shuffle.SmartQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject
import kotlin.random.Random

data class OnlineHomeState(
    /** Null until the setting is read: the page shows only its title. */
    val enabled: Boolean? = null,
    val query: String = "",
    /** What the search found; null while the recommendations are shown. */
    val results: List<CatalogTrack>? = null,
    val recommended: List<CatalogTrack> = emptyList(),
    /** The artist the recommendations start from. */
    val because: String? = null,
    /** Whether [because] was picked, not played. */
    val becausePicked: Boolean = false,
    /** Artists to pick from, when nothing was played or picked yet. */
    val artists: List<CatalogArtist>? = null,
    val picked: Set<String> = emptySet(),
    /** The last request found no connection: [ready] is what plays without one. */
    val offline: Boolean = false,
    val ready: List<Song> = emptyList(),
    val loading: Boolean = false,
    /** The song being prepared to play. */
    val preparing: String? = null,
    @StringRes val message: Int? = null,
    /** The song [message] is about; null when it is about the page. */
    val messageFor: String? = null,
)

/**
 * The Online page: songs YouTube Music suggests from what was
 * listened to lately (or, before that, from artists picked here), a search, and
 * playing any of them (which goes on as an online mix). With no connection,
 * the online songs still on the phone. Works with an empty library. Asks nothing online until online mixes are switched on.
 */
@HiltViewModel
class OnlineHomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val catalog: OnlineCatalog,
    private val forYou: OnlineForYou,
    private val preparer: CandidatePreparer,
    private val keeper: OnlineSongKeeper,
    private val history: PlaybackHistoryRepository,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val queueManager: SmartQueueManager,
) : ViewModel() {
    private val _state = MutableStateFlow(OnlineHomeState())
    val state: StateFlow<OnlineHomeState> = _state.asStateFlow()
    private var asking: Job? = null
    private var playing: Job? = null

    init {
        viewModelScope.launch {
            settings.settings.map { it.onlineMixEnabled }.distinctUntilChanged().collect { on ->
                if (!on) { asking?.cancel(); playing?.cancel() }
                _state.value = OnlineHomeState(enabled = on)
                if (on) {
                    refresh()
                    launch { preparer.warmUp() }
                }
            }
        }
        viewModelScope.launch {
            InternetMonitor.get(context).state.collect { if (it.ready && _state.value.offline) retry() }
        }
    }

    fun enable() { viewModelScope.launch { settings.setOnlineMixEnabled(true) } }

    /** Asked each time the page is shown; the same listening is answered from memory. */
    fun refresh() {
        val s = _state.value
        if (s.enabled != true || s.results != null || asking?.isActive == true) return
        ask {
            val online = keeper.recentlyFinished().map { ListenedSong(it.title, it.artist, OnlineSongs.keyOf(it.uri)?.let(OnlineSongs::videoIdOf)) }
            val local = history.observeRecentlyPlayed(HISTORY).first().map { ListenedSong(it.title, it.artist) }
            // In turns, online first: the two histories don't share a clock.
            val listened = (0 until maxOf(online.size, local.size)).flatMap { listOfNotNull(online.getOrNull(it), local.getOrNull(it)) }
            val picked = settings.settings.first().onlineArtists
            if (picked.isEmpty() && listened.none { it.title.isNotBlank() }) {
                if (_state.value.artists == null || _state.value.offline) {
                    val answer = catalog.topArtists()
                    settle(answer) { it.copy(artists = answer.valueOrNull()?.takeIf(List<CatalogArtist>::isNotEmpty)) }
                }
                return@ask
            }
            // Another few of the picked artists each day; what was played comes first.
            val today = Random(System.currentTimeMillis() / DAY_MS)
            val answer = forYou.recommend(listened + picked.shuffled(today).map { ListenedSong("", it) })
            val picks = answer.valueOrNull()
            settle(answer) { st ->
                if (picks == null) st
                else st.copy(recommended = picks.tracks, because = picks.because, becausePicked = listened.none { it.artist == picks.because }, artists = null)
            }
        }
    }

    /** Shows what [answer] brought, or that there is no connection and what plays without one. */
    private suspend fun settle(answer: CatalogResult<*>, @StringRes message: Int? = answer.message(), change: (OnlineHomeState) -> OnlineHomeState) {
        if ((answer as? CatalogResult.Failed)?.failure == CatalogFailure.Offline) return goOffline()
        _state.update { change(it).copy(offline = false, ready = emptyList(), message = message, messageFor = null) }
    }

    private suspend fun goOffline() {
        val ready = withContext(Dispatchers.IO) { keeper.recentlyFinished().filter { File(it.uri.removePrefix("file://")).isFile } }
        _state.update { it.copy(offline = true, ready = ready, message = null, messageFor = null) }
    }

    fun retry() { if (_state.value.query.isBlank()) refresh() else search() }

    fun playReady(song: Song) {
        val songs = _state.value.ready
        viewModelScope.launch { playback.setQueue(songs, songs.indexOf(song).coerceAtLeast(0), playWhenReady = true) }
    }

    fun toggleArtist(name: String) = _state.update { it.copy(picked = if (name in it.picked) it.picked - name else it.picked + name) }

    fun startWithArtists() {
        val names = _state.value.picked.toList()
        if (names.isEmpty()) return
        viewModelScope.launch {
            settings.setOnlineArtists(names)
            _state.update { it.copy(artists = null, picked = emptySet()) }
            refresh()
        }
    }

    fun onQuery(text: String) {
        _state.update { it.copy(query = text, results = if (text.isBlank()) null else it.results, message = null) }
        if (text.isBlank()) { asking?.cancel(); refresh() }
    }

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty() || _state.value.enabled != true) return
        asking?.cancel()
        ask {
            val answer = catalog.searchSongs(query, SEARCH_LIMIT)
            val found = answer.valueOrNull()?.filter { it.playable != false }?.distinctBy { it.videoId }
            settle(answer, answer.message() ?: R.string.online_nothing_found.takeIf { found.isNullOrEmpty() }) { it.copy(results = found) }
        }
    }

    private fun ask(block: suspend () -> Unit) {
        val job = viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null) }
            block()
        }
        asking = job
        // A replaced request must not end the newer one's progress.
        job.invokeOnCompletion { if (asking === job) _state.update { it.copy(loading = false) } }
    }

    /** Plays [track] as soon as it is prepared, then goes on with songs like it. Another tap takes its place. */
    fun play(track: CatalogTrack) {
        if (_state.value.preparing == track.videoId) return
        playing?.cancel()
        _state.update { it.copy(preparing = track.videoId, message = null) }
        playing = viewModelScope.launch {
            val outcome = preparer.prepare(track) {}
            if ((outcome as? PrepareOutcome.Held)?.reason == NO_NETWORK) {
                _state.update { it.copy(preparing = null) }
                return@launch goOffline()
            }
            _state.update { it.copy(preparing = null, message = outcome.message(), messageFor = track.videoId) }
            val audio = (outcome as? PrepareOutcome.Ready)?.audio ?: return@launch
            val song = OnlineSongs.song(
                track.videoId, "file://" + audio.path, track.title, track.artist, track.album.orEmpty(), audio.durationMs, audio.sampleRateHz, audio.bitDepth,
            )
            playback.setQueue(listOf(song), 0, playWhenReady = true)
            withTimeoutOrNull(START_TIMEOUT_MS) { playback.playerState.first { it.currentSong?.id == song.id } } ?: return@launch
            val chosen = runCatching { MixSource.valueOf(settings.settings.first().onlineMixSource) }.getOrDefault(MixSource.COMBINED)
            // The song was picked online: its mix is too, and there is nothing to combine with an empty library.
            val source = if (chosen == MixSource.OFFLINE || library.observeSongCount().first() == 0) MixSource.ONLINE else chosen
            queueManager.startMix(source)
        }
    }

    private fun CatalogResult<*>.message(): Int? = (this as? CatalogResult.Failed)?.let {
        if (it.failure == CatalogFailure.Offline || it.failure == CatalogFailure.Timeout) R.string.online_offline else R.string.online_unavailable
    }

    private fun PrepareOutcome.message(): Int? = when (this) {
        is PrepareOutcome.Ready -> null
        is PrepareOutcome.NotAvailable, is PrepareOutcome.RejectedAudio -> R.string.online_song_unavailable
        is PrepareOutcome.Held -> when (reason) {
            "waiting for Wi-Fi" -> R.string.online_needs_wifi
            else -> R.string.online_try_later
        }
        is PrepareOutcome.NotVerified, is PrepareOutcome.TemporaryError -> R.string.online_try_later
    }

    private companion object {
        const val HISTORY = 10
        const val DAY_MS = 86_400_000L
        /** What the preparer answers with no connection. */
        const val NO_NETWORK = "no network"
        const val SEARCH_LIMIT = 20
        const val START_TIMEOUT_MS = 5_000L
    }
}
