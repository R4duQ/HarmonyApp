package com.harmony.feature.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MixSource
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaybackHistoryRepository
import com.harmony.domain.online.CandidatePreparer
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class OnlineHomeState(
    /** Null until the setting is read: the section is not drawn. */
    val enabled: Boolean? = null,
    val query: String = "",
    /** What the search found; null while the recommendations are shown. */
    val results: List<CatalogTrack>? = null,
    val recommended: List<CatalogTrack> = emptyList(),
    val loading: Boolean = false,
    /** The song being prepared to play. */
    val preparing: String? = null,
    @StringRes val message: Int? = null,
)

/**
 * Listen's online section: songs YouTube Music suggests from what was
 * listened to lately, a search to start from when there is nothing yet, and
 * playing any of them (which goes on as an online mix). Works with an empty
 * library. Asks nothing online until online mixes are switched on.
 */
@HiltViewModel
class OnlineHomeViewModel @Inject constructor(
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
    }

    fun enable() { viewModelScope.launch { settings.setOnlineMixEnabled(true) } }

    /** Asked each time Listen is shown; the same listening is answered from memory. */
    fun refresh() {
        val s = _state.value
        if (s.enabled != true || s.results != null || asking?.isActive == true) return
        ask {
            val online = keeper.recentlyFinished().map { ListenedSong(it.title, it.artist, OnlineSongs.keyOf(it.uri)?.let(OnlineSongs::videoIdOf)) }
            val local = history.observeRecentlyPlayed(HISTORY).first().map { ListenedSong(it.title, it.artist) }
            // In turns, online first: the two histories don't share a clock.
            val listened = (0 until maxOf(online.size, local.size)).flatMap { listOfNotNull(online.getOrNull(it), local.getOrNull(it)) }
            val answer = forYou.recommend(listened)
            _state.update { st -> st.copy(recommended = answer.valueOrNull() ?: st.recommended, message = answer.message()) }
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
            val found = answer.valueOrNull()?.filter { it.playable != false }
            _state.update { it.copy(results = found, message = answer.message() ?: R.string.online_nothing_found.takeIf { found.isNullOrEmpty() }) }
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
            _state.update { it.copy(preparing = null, message = outcome.message()) }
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
            "no network" -> R.string.online_offline
            else -> R.string.online_try_later
        }
        is PrepareOutcome.NotVerified, is PrepareOutcome.TemporaryError -> R.string.online_try_later
    }

    private companion object {
        const val HISTORY = 10
        const val SEARCH_LIMIT = 20
        const val START_TIMEOUT_MS = 5_000L
    }
}
