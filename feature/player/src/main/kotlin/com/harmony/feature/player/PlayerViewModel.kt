package com.harmony.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.domain.library.repository.FavoritesRepository
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.playback.usecase.TogglePlayPauseUseCase
import com.harmony.domain.shuffle.SmartQueueManager
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import com.harmony.domain.shuffle.usecase.StartJourneyToMoodUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * One ViewModel for now-playing, mini player, queue sheet, and the Smart
 * Shuffle sheet — they all observe the same PlayerState and it keeps their
 * interactions (e.g. energy slider while the queue sheet is open) trivially
 * consistent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playback: PlaybackController,
    private val togglePlayPause: TogglePlayPauseUseCase,
    private val queueManager: SmartQueueManager,
    private val startJourneyToMood: StartJourneyToMoodUseCase,
    private val favorites: FavoritesRepository,
    private val settings: SettingsRepository,
    private val connect: com.harmony.domain.playback.ConnectController,
    private val phoneLink: com.harmony.domain.playback.PhoneLinkController,
    private val dolby: com.harmony.domain.library.dolby.DolbyVersionRepository,
) : ViewModel() {

    /** Songs that play from their Dolby version on this phone, by song (see DolbyVersionRepository.playable). */
    val dolbyPlayable: StateFlow<Map<String, com.harmony.domain.library.dolby.DolbyVersion>> = dolby.playable

    val playerState: StateFlow<PlayerState> = playback.playerState

    /**
     * Player state with 500 ms [PlayerState.positionMs] ticks filtered out, so
     * screens that don't display elapsed time (like QueueSheet) don't recompose
     * twice a second during playback.
     */
    val queueSheetState: StateFlow<PlayerState> = playback.playerState
        .distinctUntilChanged { old, new ->
            old.copy(positionMs = 0L) == new.copy(positionMs = 0L)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), playback.playerState.value)

    val isCurrentFavorite: StateFlow<Boolean> = playback.playerState
        .map { it.currentSong?.id }
        .distinctUntilChanged()
        // A computer's song in the queue (below zero) isn't in the library, so it can't be a favourite.
        .flatMapLatest { id -> if (id == null || id < 0) flowOf(false) else favorites.observeIsFavorite(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Device kinds the listener picked, keyed by device name; see [OutputForms]. */
    val outputForms: StateFlow<Map<String, com.harmony.core.model.OutputForm>> = settings.outputForms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Harmony Connect: playing on a computer, the phone as the remote. */
    val connectState: StateFlow<com.harmony.domain.playback.ConnectState> = connect.state

    /** The phone link (a paired computer showing and steering what plays here). */
    val linkEnabled: StateFlow<Boolean> = phoneLink.enabled
    val linkStatus: StateFlow<com.harmony.domain.playback.PhoneLinkStatus> = phoneLink.status
    val linkVolumeFeedback: StateFlow<com.harmony.domain.playback.VolumeFeedback?> = phoneLink.volumeFeedback

    internal val playOnActions = PlayOnActions(
        search = connect::search,
        connect = connect::connect,
        pair = connect::pair,
        addByAddress = connect::addByAddress,
        playHere = connect::disconnect,
        forget = connect::forget,
        dismissError = connect::dismissError,
        saveDiagnostics = {
            viewModelScope.launch {
                val where = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { connect.exportDiagnostics() }
                _diagnosticsSaved.value = where ?: "nowhere (it couldn't be saved)"
            }
        },
        continueHere = connect::continueHere,
        dismissUnsure = connect::dismissUnsure,
        setCacheLimit = connect::setPhoneCacheLimit,
        emptyCache = connect::emptyPhoneCache,
        setLinkEnabled = phoneLink::setEnabled,
    )

    private val _diagnosticsSaved = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Where the Connect log was last saved, for the Play on sheet. */
    val diagnosticsSaved: StateFlow<String?> = _diagnosticsSaved

    /** Remembers what kind of device [name] is; null returns to the automatic guess. */
    fun setOutputForm(name: String, form: com.harmony.core.model.OutputForm?) {
        viewModelScope.launch { settings.setOutputForm(name, form) }
    }

    val journeyProgress: StateFlow<Float?> = queueManager.journey
        .map { it?.progress }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val energySliderValue: StateFlow<Float?> = queueManager.config
        .map { it.energyTarget }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val smartShuffleStyle: StateFlow<SmartShuffleStyle> = queueManager.config
        .map { it.style }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SmartShuffleStyle.BALANCED)

    val smartFamiliarity: StateFlow<Float> = queueManager.config
        .map { it.familiarity }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.55f)

    val smartDiscovery: StateFlow<Float> = queueManager.config
        .map { it.discovery }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.45f)

    val smartVariety: StateFlow<Float> = queueManager.config
        .map { it.variety }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0.45f)

    /** Live preview of what the actual playback queue will play next. */
    val smartQueuePreview: StateFlow<List<Song>> = playback.playerState
        .distinctUntilChanged { old, new ->
            old.shuffleMode == new.shuffleMode &&
                old.queueIndex == new.queueIndex &&
                old.queue == new.queue
        }
        .map { state ->
            if (state.shuffleMode == ShuffleMode.SMART || state.shuffleMode == ShuffleMode.JOURNEY) {
                val start = (state.queueIndex + 1).coerceAtLeast(0)
                if (start < state.queue.size) {
                    state.queue.subList(start, minOf(start + 4, state.queue.size)).toList()
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Persisted source of truth for the mood chips — survives the sheet closing/reopening. */
    val moodFilter: StateFlow<MoodFilter?> = queueManager.config
        .map { it.moodFilter }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Which mood the active journey (if any) is heading toward, for chip highlighting. */
    val activeJourneyMood: StateFlow<MoodFilter?> = queueManager.journeyMood
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // -- Smart Shuffle's Diagnostic Brain -------------------------------------

    /** S_t, the five audits and why each upcoming song was picked. */
    val brainTelemetry: StateFlow<com.harmony.core.model.ShuffleBrainTelemetry> = queueManager.telemetry

    val brainHudVisible: StateFlow<Boolean> = queueManager.debugOverlayVisible

    /** The equalizer's AUTO LIVE is calibrating to the music (the mini player says so). */
    val liveSpectralEq: StateFlow<Boolean> = settings.settings
        .map { it.eq.enabled && it.eq.auto }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setBrainHudVisible(visible: Boolean) = queueManager.setDebugOverlayVisible(visible)

    private val _selfTestRunning = kotlinx.coroutines.flow.MutableStateFlow(false)
    val brainSelfTestRunning: StateFlow<Boolean> = _selfTestRunning

    /** Runs the engine's synthetic 100-track self-test; the report lands in [brainTelemetry] and Logcat. */
    fun runBrainSelfTest() {
        if (_selfTestRunning.value) return
        _selfTestRunning.value = true
        viewModelScope.launch {
            try {
                queueManager.runBrainSelfTest()
            } finally {
                _selfTestRunning.value = false
            }
        }
    }

    // -- Transport ----------------------------------------------------------
    fun onPlayPause() = togglePlayPause()
    /**
     * Transport goes through SmartQueueManager, which owns the queue's order:
     * Next and Previous only move within it (seekToNextMediaItem /
     * seekToPrevious), never changing it; a fast skip only teaches the
     * brain, which shapes the songs appended at the end later.
     */
    fun onNext() = queueManager.skipToNext()
    fun onPrevious() = queueManager.skipToPrevious()
    fun onSeek(positionMs: Long) = playback.seekTo(positionMs)

    fun onToggleFavorite() {
        val id = playerState.value.currentSong?.id?.takeIf { it >= 0 } ?: return
        viewModelScope.launch { favorites.toggle(id) }
    }

    // -- Modes --------------------------------------------------------------
    fun cycleRepeatMode() {
        val next = when (playerState.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        playback.setRepeatMode(next)
    }

    /**
     * The shuffle button is a two-state toggle: OFF <-> SMART.
     *
     * It used to cycle OFF -> SMART -> RANDOM -> OFF, which made the second
     * press land on RANDOM instead of turning shuffle off. Worse, by that
     * point Smart Shuffle had trimmed the queue to a couple of tracks, so
     * RANDOM had nothing meaningful to shuffle and appeared to do nothing —
     * and the expected "restore my queue" only happened on the *third*
     * press. Plain random is still available, but as a deliberate choice in
     * the Smart Shuffle sheet rather than a surprise stop on the way to off.
     */
    fun cycleShuffleMode() = queueManager.toggleShuffle()

    /** Explicit mode selection from the Smart Shuffle sheet. */
    fun setShuffleMode(mode: ShuffleMode) = queueManager.chooseShuffleMode(mode)

    fun setPlaybackSpeed(speed: Float) = playback.setPlaybackSpeed(speed)
    fun setSleepTimerMinutes(minutes: Int?, finishTrack: Boolean) =
        playback.setSleepTimer(minutes?.let { it * 60_000L }, finishTrack)

    // -- Smart Shuffle sheet ------------------------------------------------
    fun onSmartStyleSelected(style: SmartShuffleStyle) {
        queueManager.setSmartStyle(style)
        val c = queueManager.config.value
        viewModelScope.launch {
            settings.setSmartShuffleProfile(
                style = style.name,
                familiarity = c.familiarity,
                discovery = c.discovery,
                variety = c.variety,
            )
        }
    }

    fun onSmartFamiliarityChange(value: Float) {
        queueManager.setFamiliarity(value)
        viewModelScope.launch { settings.setSmartShuffleFamiliarity(value) }
    }

    fun onSmartDiscoveryChange(value: Float) {
        queueManager.setDiscovery(value)
        viewModelScope.launch { settings.setSmartShuffleDiscovery(value) }
    }

    fun onSmartVarietyChange(value: Float) {
        queueManager.setVariety(value)
        viewModelScope.launch { settings.setSmartShuffleVariety(value) }
    }

    fun onRegenerateSmartQueue() = queueManager.regenerateSmartQueue()

    /** value null = slider "off"; persisted so it survives restarts. */
    fun onEnergySliderChange(value: Float?) {
        queueManager.setEnergyTarget(value)
        viewModelScope.launch { settings.setEnergySlider(value) }
    }

    /** Selecting a mood also turns Smart Shuffle on if it wasn't already active. */
    fun onMoodFilterSelected(mood: MoodFilter?) = queueManager.setMoodFilter(mood)

    fun onStartJourneyToMood(mood: MoodFilter, steps: Int) {
        viewModelScope.launch { startJourneyToMood(mood, steps) }
    }

    fun onCancelJourney() = queueManager.cancelJourney()

    // -- Mix din piesa asta ----------------------------------------------------

    /** The running mix (a radio from one song, local library only), or null. */
    val mix: StateFlow<com.harmony.core.model.MixState?> = queueManager.mix

    val mixAvailable: Boolean get() = queueManager.mixAvailable

    /** The online side of the mix (when online mixes are on): the seed's status and each recommendation's stage. */
    val onlineMix: StateFlow<com.harmony.domain.online.OnlineMixState> = queueManager.onlineMix

    /**
     * Where "Start mix" draws from, as Settings has it: null while online
     * mixes are off (then a mix is the library's only and there is nothing to
     * choose). The queue sheet shows it on the mix card and changes it there.
     */
    val mixSourceChoice: StateFlow<com.harmony.core.model.MixSource?> = settings.settings
        .map { s ->
            if (!s.onlineMixEnabled) null
            else runCatching { com.harmony.core.model.MixSource.valueOf(s.onlineMixSource) }
                .getOrDefault(com.harmony.core.model.MixSource.COMBINED)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** "Mix from this song": a radio from the song playing, from the source chosen on the card. */
    fun onStartMix() {
        queueManager.startMix(mixSourceChoice.value ?: com.harmony.core.model.MixSource.OFFLINE)
    }

    /**
     * The source chosen on the mix card: saved as the setting (so Settings and
     * the card agree), and a mix already running starts again from the song
     * playing with it.
     */
    fun onChooseMixSource(source: com.harmony.core.model.MixSource) {
        viewModelScope.launch { settings.setOnlineMixSource(source.name) }
        val running = queueManager.mix.value
        if (running != null && running.source != source) queueManager.startMix(source)
    }

    /** "Stop mix": back to the shuffle mode from before the mix. */
    fun onStopMix() = queueManager.stopMix()

    /** By video id: online songs being kept in the library, kept, or not. */
    val keepStatus: StateFlow<Map<String, com.harmony.domain.playback.KeepStatus>> = queueManager.keepStatus

    /** Shown once on Now Playing until the listener completes their first vinyl scrub. */
    val showVinylSeekHint: StateFlow<Boolean> = settings.settings
        .map { !it.vinylScrubHintSeen }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun onVinylScrubUsed() {
        viewModelScope.launch { settings.markVinylScrubHintSeen() }
    }

    /** "Save to library": an online mix's song is saved to the library (its file is already on the phone). */
    fun onKeep(song: com.harmony.core.model.Song) = queueManager.keep(listOf(song))

    /** "Save all to library": every online song in the queue. */
    fun onKeepAll() = queueManager.keepAllOnline()

    /** Retries a paused, held, or stopped online mix right away. */
    fun onRetryOnlineMix() = queueManager.retryOnlineMix()

    /** Skips an upcoming or currently preparing online candidate before it joins the queue. */
    fun onDropOnlineCandidate(videoId: String) = queueManager.dropOnlineCandidate(videoId)

    // -- Queue --------------------------------------------------------------
    /** A tap on a queued song: seekTo(index, 0), the queue unchanged. */
    fun onQueueItemClick(index: Int) = queueManager.playQueueItem(index)
    fun onRemoveQueueItem(index: Int) {
        viewModelScope.launch { playback.removeFromQueue(index) }
    }

    /**
     * Moves the queue entry at [from] (holding [expectedSongId]) to [to]; the
     * player checks both against its queue as it is now. [onDone] hears
     * whether it moved (false: the queue changed under the gesture).
     */
    fun onMoveQueueItem(from: Int, to: Int, expectedSongId: Long? = null, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch { onDone(playback.moveQueueItem(from, to, expectedSongId)) }
    }
}
