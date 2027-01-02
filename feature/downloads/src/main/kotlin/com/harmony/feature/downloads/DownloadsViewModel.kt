package com.harmony.feature.downloads

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.database.dao.DownloadRecordDao
import com.harmony.domain.analysis.model.SpectralReport
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.harmony.core.datastore.SettingsRepository
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobRepository
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadProgressBus
import com.harmony.feature.downloads.queue.DownloadReason
import com.harmony.feature.downloads.queue.DownloadReasons
import com.harmony.feature.downloads.queue.DownloadRequest
import com.harmony.feature.downloads.queue.DownloadWaits
import com.harmony.feature.downloads.queue.FollowedJobs
import com.harmony.feature.downloads.queue.GetMusicRequests
import com.harmony.feature.downloads.queue.SongDownloader
import com.harmony.feature.downloads.queue.SoulseekPick
import java.util.Locale
import javax.inject.Inject

/** Why a song Get music queued is waiting: Harmony carries on by itself. */
sealed interface QueueWait {
    /** A source asked Harmony to slow down until [untilMs]. */
    data class Slowed(val provider: String?, val untilMs: Long) : QueueWait

    /** No network: it carries on when the network is back. */
    data object Offline : QueueWait

    /** The file arrived damaged: Harmony gets it once more. */
    data object Retrying : QueueWait
}

/**
 * Get music. Every download it starts goes into the download queue
 * (DownloadJobRepository) and is followed here through the queue's events, so
 * leaving the page, or closing the app, no longer stops it (problem 1): the
 * queue's worker does the downloading.
 */
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: MusicDownloadRepository,
    private val queue: DownloadJobRepository,
    private val soulseekClient: SoulseekClient,
    private val spotiFlacEngine: SpotiFlacDownloadEngine,
    private val dolby: DolbyCompanionDownloads,
    private val dolbyAvailability: DolbyAvailabilityCache,
    private val downloadRecordDao: DownloadRecordDao,
    private val settings: SettingsRepository,
    downloadStatusCenter: DownloadStatusCenter,
    @ApplicationContext private val context: Context,
    private val recognitionHandoff: RecognitionHandoff,
) : ViewModel() {
    private val statusCenter = downloadStatusCenter.forOwner()

    data class State(
        val query: String = "",
        val identifiedTrack: IdentifiedTrack? = null,
        val isIdentifying: Boolean = false,
        val isConverting: Boolean = false,
        val conversionProgress: Float = 0f,
        val conversionStatus: String = "",
        val directFlacUrl: String = "",
        val isValidating: Boolean = false,
        val download: HarmonyDownloadProgress? = null,
        val report: SpectralReport? = null,
        val error: String? = null,
        val errorDetails: String? = null,
        val showErrorDetails: Boolean = false,
        val canRetryYouTube: Boolean = false,
        val message: String? = null,
        val downloadFolderLabel: String = "Music/Harmony/Downloads",
        val soulseekUsername: String = "",
        val soulseekPassword: String = "",
        val soulseekConnection: SoulseekConnectionState = SoulseekConnectionState(),
        val soulseekQuery: String = "",
        val soulseekSearchMode: SoulseekSearchMode = SoulseekSearchMode.BALANCED,
        val soulseekFormatPreference: SoulseekFormatPreference = SoulseekFormatPreference.FLAC_ONLY,
        val soulseekOnlyFreeSlots: Boolean = false,
        val isSoulseekSearching: Boolean = false,
        val soulseekResults: List<SoulseekSearchCandidate> = emptyList(),
        val soulseekDiagnostics: SoulseekSearchDiagnostics = SoulseekSearchDiagnostics(),
        val showSoulseekDiagnostics: Boolean = false,
        val soulseekTransfer: SoulseekTransferProgress? = null,
        val soulseekDownloadingId: String? = null,
        val soulseekSourceAttempt: Int = 0,
        val soulseekSourceTotal: Int = 0,
        val spotiFlacTransfer: SpotiFlacTransferProgress? = null,
        /** What came of the last song's Dolby Atmos version: kept, or why not. */
        val dolbyNote: String? = null,
        val dolbyKept: Boolean = false,
        val isSpotiFlacDownloading: Boolean = false,
        /** True only while the just-downloaded SpotiFLAC file is being quality-checked. */
        val isSpotiFlacQualityChecking: Boolean = false,
        val spotiFlacSearchResults: List<SpotiFlacSearchCandidate> = emptyList(),
        val selectedSpotiFlacMetadataId: String? = null,
        val spotiFlacOutputFormat: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_LOSSLESS,
        /**
         * Save as Dolby Atmos: the song's FLAC (up to 24/96, played wherever Atmos
         * cannot be) and its Dolby Atmos version. The other formats never ask for Atmos.
         */
        val dolbyAtmosMode: Boolean = false,
        val phonePlaysDolby: Boolean = false,
        val preferredDownloadSource: DownloadSource = DownloadSource.SPOTIFLAC,
        val selectedDownloadSource: DownloadSource = DownloadSource.SPOTIFLAC,
        val showDownloadSourceSelector: Boolean = false,
        val failedDownloadSource: DownloadSource? = null,
        val spotiFlacVerificationProvider: String? = null,
        val spotiFlacVerificationUrl: String? = null,
        val spotiFlacVerificationChallenge: SpotiFlacVerificationChallenge? = null,
        val isCheckingSpotiFlacVerification: Boolean = false,
        /** True when the primary SpotiFLAC provider can start a download without a browser challenge. */
        val spotiFlacPreflightReady: Boolean = false,
        /**
         * The download failed because a source wants its check. Otherwise a check shown
         * next to an error belongs to a source that was passed over, and stays shown.
         */
        val failureNeedsCheck: Boolean = false,
        val downloadHistory: List<DownloadHistoryItem> = emptyList(),
        /** A song not downloaded because the library has it (R6); Get anyway is one tap. */
        val ownedSong: String? = null,
        /** Why the queued song waits; it carries on by itself. */
        val queueWait: QueueWait? = null,
        /** Confirmation message after running the emergency "Verify all sources" check. */
        val verifyAllSummary: String? = null,
        /** How many providers still need browser verification during a manual check. */
        val verifyAllPendingCount: Int = 0,
        /** Active 30-minute key windows per provider (providerId -> expiry wall clock ms). */
        val activeProviderKeyExpiries: Map<String, Long> = emptyMap(),
    )

    private val spotiFlacUiPrefs by lazy {
        context.getSharedPreferences("harmony_spotiflac_ui", Context.MODE_PRIVATE)
    }

    private data class InitialPrefs(
        val folderLabel: String,
        val savedUsername: String,
        val lastSource: DownloadSource,
        val outputFormat: SpotiFlacOutputFormat,
        val playsAtmos: Boolean,
        val atmosMode: Boolean,
    )

    private var userSetSource = false
    private var userSetFormat = false
    private var userSetUsername = false

    private val _state = MutableStateFlow(
        State(
            soulseekConnection = soulseekClient.connectionState.value,
        )
    )
    val state: StateFlow<State> = _state.asStateFlow()

    /** A song this page queued: how it is fetched, so its events update the right part of the page. */
    private data class Followed(val kind: DownloadJobKind, val format: SpotiFlacOutputFormat?, val title: String) {
        val slot get() = GetMusicRequests.slot(kind)
    }

    private val followed = FollowedJobs<Followed>()

    /** The song each part of the page shows: one lossless, one Soulseek, one YouTube, one link. */
    private val slots = mutableMapOf<GetMusicRequests.Slot, Long>()
    /** Guards against cancelling a slot before queue.enqueue() returns its database job id. */
    private val slotTokens = mutableMapOf<GetMusicRequests.Slot, Long>()
    private var nextSlotToken = 0L

    /** Followed songs waiting for the listener: a check, or Soulseek to connect. */
    private val needsYou = mutableSetOf<Long>()

    /** The song the library already had, for Get anyway. */
    private var owned: Pair<Long, Followed>? = null
    private var spotiFlacSearchJob: Job? = null
    private var spotiFlacResolveJob: Job? = null
    /** Tracks the single in-flight network search so typing pauses never pile up calls on Mornye. */
    private var activeProviderSearch: Job? = null
    private var lastSoulseekCandidate: SoulseekSearchCandidate? = null
    private var lastSpotiFlacTrack: IdentifiedTrack? = null
    private var pendingDownload: PendingDownload? = null
    private var verificationBrowserWasOpened = false
    private var verificationResumeCheckJob: Job? = null
    private var lastHandledVerificationEventId: Long = 0L
    private var manualVerifyQueue: List<SpotiFlacVerificationChallenge> = emptyList()

    private sealed interface PendingDownload {
        data class Identified(val track: IdentifiedTrack) : PendingDownload
        data class SoulseekCandidate(val candidate: com.harmony.feature.downloads.SoulseekSearchCandidate) : PendingDownload
    }

    init {
        // Load persisted preferences and device Dolby capability off the main thread.
        viewModelScope.launch {
            val initial = withContext(Dispatchers.IO) {
                val folderLabel = repository.downloadFolderLabel()
                val savedUsername = soulseekClient.savedUsername()
                val lastSource = repository.lastDownloadSource()
                val outputFormat = SpotiFlacOutputFormat.fromName(
                    spotiFlacUiPrefs.getString(KEY_SPOTIFLAC_OUTPUT_FORMAT, null),
                )
                val playsAtmos = dolby.phonePlaysAtmos()
                val atmosMode = playsAtmos && spotiFlacUiPrefs.getBoolean(KEY_DOLBY_ATMOS_MODE, false)
                InitialPrefs(folderLabel, savedUsername, lastSource, outputFormat, playsAtmos, atmosMode)
            }
            _state.update { current ->
                current.copy(
                    downloadFolderLabel = initial.folderLabel,
                    soulseekUsername = if (userSetUsername || current.soulseekUsername.isNotBlank()) current.soulseekUsername else initial.savedUsername,
                    preferredDownloadSource = if (userSetSource) current.preferredDownloadSource else initial.lastSource,
                    selectedDownloadSource = if (userSetSource) current.selectedDownloadSource else initial.lastSource,
                    spotiFlacOutputFormat = if (userSetFormat) current.spotiFlacOutputFormat else initial.outputFormat,
                    phonePlaysDolby = initial.playsAtmos,
                    dolbyAtmosMode = if (userSetFormat) current.dolbyAtmosMode && initial.playsAtmos else initial.atmosMode,
                )
            }
        }
        // What the queue's worker does with the songs this page asked for. Collected
        // before anything is queued, so no song can end unseen.
        viewModelScope.launch {
            queue.events.collect { event -> followed.route(event)?.let { handle(event, it) } }
        }
        // A song asked for on an earlier visit and still under way: show it again.
        viewModelScope.launch { reattach() }
        // A song recognised on the Recognize screen arrives here as a search:
        // switch to SpotiFLAC and look it up, so its Download button is one
        // tap away.
        viewModelScope.launch {
            recognitionHandoff.pending.collect { pending ->
                if (pending == null) return@collect
                val query = recognitionHandoff.take() ?: return@collect
                selectPreferredDownloadSource(DownloadSource.SPOTIFLAC)
                setQuery(query)
                searchSelectedSource()
            }
        }
        // Mirror download activity into the app-scoped status centre so the
        // shell can show a banner on other screens. Derived from `state`
        // rather than hooked into each transfer call site: there are three
        // download routes (Soulseek, SpotiFLAC, direct file) and a dozen
        // places they update progress, and a single projection cannot drift
        // out of sync with the state the Downloads screen itself renders.
        viewModelScope.launch {
            var lastActiveTitle: String? = null
            var completionJob: Job? = null
            state.collect { current ->
                val active = current.toActiveDownload()
                // Progress is published immediately and undebounced, so the
                // bar stays live.
                statusCenter.publishActive(active)

                if (active != null) {
                    lastActiveTitle = active.title
                    // A download reappearing means the previous gap was the
                    // fallback moving between sources, not a finished job.
                    completionJob?.cancel()
                    completionJob = null
                    return@collect
                }

                val finished = lastActiveTitle
                if (finished == null || completionJob != null) return@collect

                // The Soulseek multi-source fallback clears its downloading id
                // between attempts, so "no active download" is not by itself
                // proof that anything finished. Wait for it to settle before
                // announcing an outcome; a retry cancels this job above.
                completionJob = viewModelScope.launch {
                    delay(COMPLETION_SETTLE_MS)
                    val settled = _state.value
                    if (settled.toActiveDownload() != null) return@launch
                    statusCenter.publishOutcome(
                        title = finished,
                        succeeded = settled.error == null,
                        message = settled.error,
                    )
                    lastActiveTitle = null
                    completionJob = null
                }
            }
        }
        viewModelScope.launch {
            settings.settings.collect { saved ->
                _state.update {
                    it.copy(
                        soulseekFormatPreference =
                            SoulseekFormatPreference.fromName(saved.soulseekFormatPreference),
                    )
                }
            }
        }
        viewModelScope.launch {
            soulseekClient.connectionState.collect { connection ->
                _state.update { it.copy(soulseekConnection = connection) }
            }
        }
        viewModelScope.launch {
            soulseekClient.searchResults.collect { results ->
                _state.update { it.copy(soulseekResults = results) }
            }
        }
        viewModelScope.launch {
            soulseekClient.searchDiagnostics.collect { diagnostics ->
                _state.update { it.copy(soulseekDiagnostics = diagnostics) }
            }
        }
        viewModelScope.launch {
            soulseekClient.transferProgress.collect { progress ->
                _state.update { it.copy(soulseekTransfer = progress) }
            }
        }
        viewModelScope.launch {
            downloadRecordDao.observeRecent(20).collect { records ->
                _state.update { current ->
                    current.copy(
                        downloadHistory = records.mapNotNull { record ->
                            val label = if (record.source == ONLINE_MP3_SOURCE) "Online Mix"
                            else runCatching { DownloadSource.valueOf(record.source).displayName }.getOrNull()
                                ?: return@mapNotNull null
                            DownloadHistoryItem(
                                title = record.title,
                                artist = record.artist,
                                sourceLabel = label,
                                provider = record.provider,
                                format = record.format,
                                bitDepth = record.bitDepth,
                                sampleRateHz = record.sampleRateHz,
                                fileSizeBytes = record.fileSizeBytes,
                                downloadedAt = record.downloadedAt,
                                soulseekUsername = record.soulseekUsername,
                            )
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            spotiFlacEngine.verificationEvents.collect { result ->
                if (result.eventId != 0L && result.eventId == lastHandledVerificationEventId) return@collect
                val owner = spotiFlacEngine.pendingVerificationOwner()
                val matchesActivePrompt = _state.value.spotiFlacVerificationProvider != null &&
                    (result.providerId.isBlank() || _state.value.spotiFlacVerificationProvider.equals(result.providerId, ignoreCase = true))
                if (owner != null && owner != SpotiFlacRequestOwner.DOWNLOADS && !matchesActivePrompt) return@collect
                val fresh = result.receivedAtElapsedMs == 0L ||
                    (android.os.SystemClock.elapsedRealtime() - result.receivedAtElapsedMs) in 0L..60_000L
                if (!fresh && !matchesActivePrompt && waitingForCheck().isEmpty()) return@collect
                if (result.eventId != 0L) lastHandledVerificationEventId = result.eventId
                handleSpotiFlacVerificationResult(result)
            }
        }
        // Mirror live 30-minute active provider keys into the Downloads UI.
        viewModelScope.launch {
            spotiFlacEngine.activeKeyExpiries.collect { expiries ->
                _state.update { it.copy(activeProviderKeyExpiries = expiries) }
            }
        }
        // A mix can need one source even when another has a valid session.
        // Never replace a check the listener is already completing.
        viewModelScope.launch {
            spotiFlacEngine.setAsideVerification.collect { challenge ->
                val current = _state.value
                if (challenge != null && !current.failureNeedsCheck && manualVerifyQueue.isEmpty() &&
                    (current.spotiFlacVerificationProvider == null || current.spotiFlacVerificationProvider == challenge.providerId)
                ) {
                    applyVerificationChallenge(challenge)
                }
            }
        }
    }

    /** Open the required source selector for the currently identified track. */
    fun requestDownloadForIdentifiedTrack() {
        val track = _state.value.identifiedTrack
        if (track == null) {
            _state.update { it.copy(error = "Find a song first, then choose a download source.") }
            return
        }
        pendingDownload = PendingDownload.Identified(track)
        // No dialog. The engine was already chosen under Download method, so
        // asking again on every download is a confirmation of a decision the
        // user already made explicitly. Go straight to it.
        _state.update {
            it.copy(
                selectedDownloadSource = it.preferredDownloadSource,
                error = null,
                errorDetails = null,
            )
        }
        confirmDownloadSource()
    }

    fun selectPreferredDownloadSource(source: DownloadSource) {
        userSetSource = true
        _state.update { current ->
            val sourceChanged = source != current.preferredDownloadSource
            current.copy(
                preferredDownloadSource = source,
                selectedDownloadSource = source,
                soulseekQuery = if (source == DownloadSource.SOULSEEK && current.query.isNotBlank()) {
                    current.query
                } else {
                    current.soulseekQuery
                },
                error = null,
                errorDetails = null,
                report = if (!sourceChanged) current.report else null,
                // Entering SpotiFLAC rechecks the provider session, but metadata
                // search remains independent from provider authentication.
                spotiFlacPreflightReady = if (source == DownloadSource.SPOTIFLAC && sourceChanged) false else current.spotiFlacPreflightReady,
                spotiFlacSearchResults = if (source == DownloadSource.SPOTIFLAC && sourceChanged) emptyList() else current.spotiFlacSearchResults,
                selectedSpotiFlacMetadataId = if (source == DownloadSource.SPOTIFLAC && sourceChanged) null else current.selectedSpotiFlacMetadataId,
                identifiedTrack = if (source == DownloadSource.SPOTIFLAC && sourceChanged) null else current.identifiedTrack,
            )
        }
    }

    fun selectPendingDownloadSource(source: DownloadSource) {
        _state.update { it.copy(selectedDownloadSource = source) }
    }

    fun dismissDownloadSourceSelector() {
        pendingDownload = null
        _state.update { it.copy(showDownloadSourceSelector = false) }
    }

    fun confirmDownloadSource() {
        val pending = pendingDownload ?: return
        val source = _state.value.selectedDownloadSource
        pendingDownload = null
        userSetSource = true
        viewModelScope.launch(Dispatchers.IO) { repository.rememberDownloadSource(source) }
        _state.update {
            it.copy(
                showDownloadSourceSelector = false,
                preferredDownloadSource = source,
                failedDownloadSource = null,
                error = null,
                errorDetails = null,
            )
        }

        when (source) {
            DownloadSource.SPOTIFLAC -> {
                val track = when (pending) {
                    is PendingDownload.Identified -> pending.track
                    is PendingDownload.SoulseekCandidate -> identifiedTrackForCandidate(pending.candidate)
                }
                startSpotiFlacDownload(track)
            }
            DownloadSource.SOULSEEK -> when (pending) {
                is PendingDownload.Identified -> findSoulseekSourcesForTrack(pending.track)
                is PendingDownload.SoulseekCandidate -> startSoulseekDownload(pending.candidate)
            }
            // The converter has no source-resolution step: the URL in the
            // query box IS the source, so confirming goes straight to
            // conversion regardless of how `pending` was produced.
            DownloadSource.YTCONVERTER -> downloadYouTubeAsFlac()
        }
    }

    fun findSoulseekSourcesForIdentifiedTrack() {
        val track = _state.value.identifiedTrack
        if (track == null) {
            _state.update { it.copy(error = "Find a song first, then search Soulseek for a peer source.") }
            return
        }
        findSoulseekSourcesForTrack(track)
    }

    private fun findSoulseekSourcesForTrack(track: IdentifiedTrack) {
        val connected = _state.value.soulseekConnection.status == SoulseekConnectionStatus.CONNECTED
        _state.update {
            it.copy(
                soulseekQuery = track.displayName.ifBlank { it.soulseekQuery },
                error = null,
                errorDetails = null,
                failedDownloadSource = null,
                message = if (connected) {
                    "Soulseek selected. Searching the P2P network for peer sources…"
                } else {
                    "Soulseek selected. Connect your Soulseek account, then search for a peer source."
                },
            )
        }
        if (connected) searchSoulseek()
    }

    fun retryFailedEngineDownload() {
        when (_state.value.failedDownloadSource) {
            DownloadSource.SOULSEEK -> lastSoulseekCandidate?.let(::startSoulseekDownload)
                ?: slots[GetMusicRequests.Slot.SOULSEEK]?.let(::retryJob)
            DownloadSource.SPOTIFLAC -> {
                // Only a download that stopped for a check waits for it; any other is asked again
                // (a source passed over for its check does not hold the others back).
                if (_state.value.failureNeedsCheck) {
                    checkProviderVerificationAndRetry()
                } else {
                    lastSpotiFlacTrack?.let(::startSpotiFlacDownload)
                }
            }
            DownloadSource.YTCONVERTER -> downloadYouTubeAsFlac()
            null -> Unit
        }
    }

    /**
     * Automatic multi-provider warm-up across all Mornye download sources
     * (Tidal, Qobuz, Deezer, Amazon). As long as at least one source is ready,
     * downloads proceed silently without forcing per-provider checks. A browser
     * check is surfaced automatically only if every source is blocked.
     */
    fun prepareSpotiFlacVerification() {
        val current = _state.value
        if (current.preferredDownloadSource != DownloadSource.SPOTIFLAC) return
        if (current.isCheckingSpotiFlacVerification) return
        if (current.isSpotiFlacDownloading || waitingForCheck().isNotEmpty()) return

        _state.update { state ->
            state.copy(
                isCheckingSpotiFlacVerification = true,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                verifyAllSummary = null,
                message = "Verifying lossless sources automatically…",
            )
        }
        viewModelScope.launch {
            try {
                val results = spotiFlacEngine.verifyAllProviders(forceRefresh = false)
                val latest = _state.value
                if (latest.isSpotiFlacDownloading) {
                    _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                    return@launch
                }
                val ready = results.filter { it.usable }
                val pending = results.filter { it.pending && !it.authenticated }
                    .sortedByDescending { it.verificationUrl != null }
                val currentPrompt = latest.spotiFlacVerificationProvider?.takeIf { latest.failureNeedsCheck }
                val needed = pending.firstOrNull { it.providerId == currentPrompt }

                if (results.isEmpty()) {
                    // Never treat an empty check result as confirmed ready or resume VERIFY jobs.
                    _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                } else if (currentPrompt != null && results.any { it.providerId == currentPrompt && it.checkFailed }) {
                    // A failed refresh cannot dismiss an outstanding browser challenge.
                    _state.update { it.copy(isCheckingSpotiFlacVerification = false, message = null) }
                } else if (ready.isNotEmpty() && needed == null) {
                    manualVerifyQueue = emptyList()
                    if (waitingForCheck().isNotEmpty() || pending.isEmpty()) {
                        viewModelScope.launch { withContext(NonCancellable) { queue.resume(DownloadWaits.VERIFY) } }
                    }
                    _state.update { state ->
                        state.copy(
                            spotiFlacPreflightReady = true,
                            isCheckingSpotiFlacVerification = false,
                            spotiFlacVerificationProvider = null,
                            spotiFlacVerificationUrl = null,
                            spotiFlacVerificationChallenge = null,
                            verifyAllPendingCount = pending.size,
                            error = null,
                            message = if (state.identifiedTrack == null && state.spotiFlacSearchResults.isEmpty()) {
                                "Lossless sources ready (${ready.joinToString { providerDisplayName(it.providerId) }})."
                            } else state.message,
                        )
                    }
                } else {
                    val first = needed ?: pending.firstOrNull()
                    if (first == null) {
                        _state.update { it.copy(isCheckingSpotiFlacVerification = false, spotiFlacPreflightReady = ready.isNotEmpty()) }
                        return@launch
                    }
                    applyVerificationChallenge(first)
                    _state.update { state ->
                        state.copy(
                            spotiFlacPreflightReady = ready.isNotEmpty(),
                            isCheckingSpotiFlacVerification = false,
                            verifyAllPendingCount = pending.size,
                            error = null,
                            message = if (ready.isNotEmpty()) {
                                "${providerDisplayName(first.providerId)} needs a check. Other sources are available."
                            } else if (first.verificationUrl != null) {
                                "All lossless sources currently require verification (${providerDisplayName(first.providerId)})."
                            } else {
                                "All lossless sources are waiting for verification."
                            },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false, spotiFlacPreflightReady = false) }
                fail(e, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    /**
     * Emergency manual action: force-verifies every Mornye provider at once
     * (Tidal, Qobuz, Deezer, Amazon) without waiting for cache TTL, and queues
     * only the sources that still demand a browser challenge.
     */
    fun verifyAllProvidersManually() {
        if (_state.value.isCheckingSpotiFlacVerification) return
        _state.update { state ->
            state.copy(
                isCheckingSpotiFlacVerification = true,
                spotiFlacVerificationProvider = null,
                spotiFlacVerificationUrl = null,
                spotiFlacVerificationChallenge = null,
                verifyAllSummary = null,
                verifyAllPendingCount = 0,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                failureNeedsCheck = false,
                message = "Verifying all lossless sources (Tidal, Qobuz, Deezer, Amazon)…",
            )
        }
        viewModelScope.launch {
            try {
                val results = spotiFlacEngine.verifyAllProviders(forceRefresh = true)
                val ready = results.filter { it.usable }
                val failed = results.filter { it.checkFailed }
                val pending = results.filter { it.pending && !it.authenticated }
                    .sortedByDescending { it.verificationUrl != null }

                if (pending.isEmpty()) {
                    manualVerifyQueue = emptyList()
                    val waiting = waitingForCheck()
                    _state.update { state ->
                        state.copy(
                            spotiFlacPreflightReady = true,
                            isCheckingSpotiFlacVerification = false,
                            spotiFlacVerificationProvider = null,
                            spotiFlacVerificationUrl = null,
                            spotiFlacVerificationChallenge = null,
                            verifyAllPendingCount = 0,
                            verifyAllSummary = if (failed.isEmpty()) {
                                "All ${ready.size} sources verified (${ready.joinToString { providerDisplayName(it.providerId) }})."
                            } else {
                                "${ready.size}/${results.size} sources verified (${ready.joinToString { providerDisplayName(it.providerId) }}). " +
                                    "Could not check ${failed.joinToString { providerDisplayName(it.providerId) }}."
                            },
                            message = if (waiting.isNotEmpty()) {
                                "Sources verified. Resuming pending downloads…"
                            } else if (failed.isEmpty()) {
                                "All ${ready.size} sources verified."
                            } else {
                                "${ready.size}/${results.size} sources verified."
                            },
                        )
                    }
                    resumeAfterCheck(waiting)
                } else {
                    manualVerifyQueue = pending
                    val first = pending.first()
                    applyVerificationChallenge(first)
                    _state.update { state ->
                        state.copy(
                            isCheckingSpotiFlacVerification = false,
                            spotiFlacPreflightReady = ready.isNotEmpty(),
                            verifyAllPendingCount = pending.size,
                            verifyAllSummary = null,
                            message = "${ready.size}/${results.size} sources ready. Complete browser check for ${pending.joinToString { providerDisplayName(it.providerId) }}.",
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                fail(e, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    fun providerVerificationOpened() {
        val provider = _state.value.spotiFlacVerificationProvider.orEmpty()
        verificationBrowserWasOpened = true
        spotiFlacEngine.claimVerificationOwner(SpotiFlacRequestOwner.DOWNLOADS)
        _state.update {
            it.copy(
                message = if (provider.isBlank()) {
                    "Complete the provider verification. Android will return the signed callback to Harmony automatically."
                } else {
                    "Complete $provider verification. Android will return the signed callback to Harmony automatically."
                },
            )
        }
    }

    /**
     * Some browsers return to Harmony with Back instead of dispatching the
     * custom-scheme callback. Wait for any incoming callback to settle first,
     * then recheck once when the Downloads screen resumes; the signed callback
     * still remains the authoritative completion path.
     */
    fun downloadsHostResumed() {
        // The folder is chosen in Settings now; this page may have been behind it.
        viewModelScope.launch {
            val label = withContext(Dispatchers.IO) { repository.downloadFolderLabel() }
            _state.update { it.copy(downloadFolderLabel = label) }
        }
        if (!verificationBrowserWasOpened) return
        verificationBrowserWasOpened = false
        verificationResumeCheckJob?.cancel()
        val eventIdBefore = lastHandledVerificationEventId
        verificationResumeCheckJob = viewModelScope.launch {
            // Give Custom Tabs / browser redirects up to 1.2 s after ON_RESUME to deliver
            // onNewIntent and register the incoming callback before falling back to a recheck.
            repeat(8) {
                if (spotiFlacEngine.isVerificationCallbackInFlight || lastHandledVerificationEventId != eventIdBefore) {
                    return@repeat
                }
                delay(150)
            }
            // Wait for any in-flight mornye:// callback (including completeGrant) to finish
            // before deciding whether a manual fallback check is still needed.
            spotiFlacEngine.awaitPendingVerificationCallbacks()
            // Let the verificationEvents collector process the callback result on Main.
            delay(120)
            if (lastHandledVerificationEventId == eventIdBefore &&
                !spotiFlacEngine.isVerificationCallbackInFlight &&
                !_state.value.isCheckingSpotiFlacVerification &&
                _state.value.spotiFlacVerificationProvider != null
            ) {
                checkProviderVerificationAndRetry()
            }
        }
    }

    fun providerVerificationLaunchFailed() {
        _state.update {
            it.copy(message = "Harmony could not open the provider verification page. Refresh the challenge and try again.")
        }
    }

    private fun handleSpotiFlacVerificationResult(result: SpotiFlacVerificationCallbackResult) {
        val activeProvider = _state.value.spotiFlacVerificationProvider
        if (activeProvider != null && result.providerId.isNotBlank() &&
            !activeProvider.equals(result.providerId, ignoreCase = true)
        ) {
            return
        }

        if (!result.accepted) {
            _state.update { current ->
                current.copy(
                    isCheckingSpotiFlacVerification = false,
                    message = result.message,
                )
            }
            return
        }

        verificationResumeCheckJob?.cancel()
        verificationBrowserWasOpened = false
        val waiting = waitingForCheck()
        val wasManualVerify = manualVerifyQueue.isNotEmpty()
        val completedProvider = result.providerId.ifBlank { _state.value.spotiFlacVerificationProvider.orEmpty() }
        manualVerifyQueue = if (waiting.isNotEmpty()) {
            emptyList()
        } else {
            manualVerifyQueue.filterNot { it.providerId.equals(completedProvider, ignoreCase = true) }
        }
        val nextManual = manualVerifyQueue.firstOrNull()

        if (nextManual != null) {
            _state.update { current ->
                current.copy(
                    isCheckingSpotiFlacVerification = false,
                    spotiFlacPreflightReady = true,
                    verifyAllPendingCount = manualVerifyQueue.size,
                    message = "${providerDisplayName(completedProvider)} verified. Next pending source: ${providerDisplayName(nextManual.providerId)}.",
                )
            }
            applyVerificationChallenge(nextManual)
            return
        }

        _state.update { current ->
            current.copy(
                isCheckingSpotiFlacVerification = false,
                spotiFlacVerificationProvider = null,
                spotiFlacVerificationUrl = null,
                spotiFlacVerificationChallenge = null,
                spotiFlacPreflightReady = true,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                failedDownloadSource = null,
                failureNeedsCheck = false,
                verifyAllPendingCount = 0,
                verifyAllSummary = if (wasManualVerify) {
                    "All sources verified. Downloads are unlocked."
                } else {
                    current.verifyAllSummary
                },
                message = result.message,
            )
        }

        // Every queued song that waited for this check carries on (R13), this page's
        // and any other's; a playlist's songs keep their places in their group.
        resumeAfterCheck(waiting)
        if (waiting.isNotEmpty()) {
            _state.update { current ->
                current.copy(message = "Provider verification completed. Resuming the pending SpotiFLAC track…")
            }
        } else {
            _state.update { current ->
                current.copy(
                    spotiFlacPreflightReady = true,
                    message = "Provider verification completed. Metadata search is now unlocked.",
                )
            }
        }
    }

    // "Ask again" can itself renew a session, without a new browser callback.
    // It must resume waiting songs just like the check after a browser return.
    fun checkProviderVerificationAndRetry() {
        val provider = _state.value.spotiFlacVerificationProvider ?: return
        if (_state.value.isCheckingSpotiFlacVerification) return
        viewModelScope.launch {
            _state.update { it.copy(isCheckingSpotiFlacVerification = true, message = "Checking ${providerDisplayName(provider)} verification…") }
            try {
                val challenge = spotiFlacEngine.getVerificationChallenge(provider)
                if (challenge.authenticated || !challenge.pending) {
                    val waiting = waitingForCheck()
                    val wasManualVerify = manualVerifyQueue.isNotEmpty()
                    manualVerifyQueue = if (waiting.isNotEmpty()) {
                        emptyList()
                    } else {
                        manualVerifyQueue.filterNot { it.providerId.equals(provider, ignoreCase = true) }
                    }
                    val nextManual = manualVerifyQueue.firstOrNull()
                    if (nextManual != null) {
                        _state.update { current ->
                            current.copy(
                                isCheckingSpotiFlacVerification = false,
                                spotiFlacPreflightReady = true,
                                verifyAllPendingCount = manualVerifyQueue.size,
                                message = "${providerDisplayName(provider)} verified. Next pending source: ${providerDisplayName(nextManual.providerId)}.",
                            )
                        }
                        applyVerificationChallenge(nextManual)
                    } else {
                        _state.update { current ->
                            current.copy(
                                isCheckingSpotiFlacVerification = false,
                                spotiFlacPreflightReady = true,
                                spotiFlacVerificationProvider = null,
                                spotiFlacVerificationUrl = null,
                                spotiFlacVerificationChallenge = null,
                                error = null,
                                errorDetails = null,
                                showErrorDetails = false,
                                failedDownloadSource = null,
                                failureNeedsCheck = false,
                                verifyAllPendingCount = 0,
                                verifyAllSummary = if (wasManualVerify) {
                                    "All sources verified. Downloads are unlocked."
                                } else {
                                    current.verifyAllSummary
                                },
                                message = if (waiting.isNotEmpty()) {
                                    "Provider verification is ready. Retrying SpotiFLAC…"
                                } else {
                                    "Provider verification is ready. Downloads are unlocked."
                                },
                            )
                        }
                    }
                    resumeAfterCheck(waiting)
                } else {
                    applyVerificationChallenge(challenge)
                    _state.update {
                        it.copy(
                            isCheckingSpotiFlacVerification = false,
                            message = if (challenge.verificationUrl != null) {
                                "Verification is still pending. Reopen Verify ${providerDisplayName(provider)}; Android should return the signed callback to Harmony automatically when the provider finishes."
                            } else {
                                "Verification is still pending and no browser challenge is currently exposed. Refresh the challenge and try again."
                            },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                fail(e, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    private fun applyVerificationChallenge(challenge: SpotiFlacVerificationChallenge) {
        _state.update { current ->
            current.copy(
                spotiFlacVerificationProvider = challenge.providerId,
                spotiFlacVerificationUrl = challenge.verificationUrl,
                spotiFlacVerificationChallenge = challenge,
                spotiFlacPreflightReady = if (challenge.providerId.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true)) {
                    challenge.authenticated || !challenge.pending
                } else {
                    current.spotiFlacPreflightReady
                },
                errorDetails = listOfNotNull(
                    current.errorDetails,
                    challenge.safeDetails?.let { "Pending auth summary:\n$it" },
                ).joinToString("\n\n").take(8_000),
            )
        }
    }

    private fun providerDisplayName(provider: String): String = provider
        .substringBefore('-')
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    fun requestAlternativeDownloadSource() {
        val failed = _state.value.failedDownloadSource ?: return
        val track = _state.value.identifiedTrack ?: lastSpotiFlacTrack
        if (track == null) {
            _state.update { it.copy(error = "Find the song again before switching download source.") }
            return
        }
        pendingDownload = PendingDownload.Identified(track)
        val alternative = failed.alternative()
        _state.update {
            it.copy(
                showDownloadSourceSelector = true,
                selectedDownloadSource = alternative,
                error = null,
                errorDetails = null,
                spotiFlacVerificationProvider = null,
                spotiFlacVerificationUrl = null,
                spotiFlacVerificationChallenge = null,
                isCheckingSpotiFlacVerification = false,
            )
        }
    }

    fun setSoulseekUsername(value: String) {
        userSetUsername = true
        _state.update { it.copy(soulseekUsername = value, error = null, errorDetails = null) }
    }

    fun setSoulseekPassword(value: String) {
        _state.update { it.copy(soulseekPassword = value, error = null, errorDetails = null) }
    }

    fun setSoulseekQuery(value: String) {
        _state.update { it.copy(soulseekQuery = value, error = null, errorDetails = null) }
    }

    /**
     * FLAC is a lot of storage on a phone. This lets the person trade it away.
     * Persisted rather than per-search: someone who wants MP3 wants it for the
     * next download too, not just this one.
     */
    fun setSoulseekFormatPreference(preference: SoulseekFormatPreference) {
        _state.update { it.copy(soulseekFormatPreference = preference) }
        viewModelScope.launch { settings.setSoulseekFormatPreference(preference.name) }
    }

    fun setSpotiFlacOutputFormat(format: SpotiFlacOutputFormat) {
        if (_state.value.isSpotiFlacDownloading) return
        userSetFormat = true
        val leftAtmos = _state.value.dolbyAtmosMode
        _state.update {
            it.copy(
                spotiFlacOutputFormat = format,
                dolbyAtmosMode = false,
                report = null,
                error = null,
                errorDetails = null,
                message = when (format) {
                    SpotiFlacOutputFormat.FLAC_LOSSLESS -> "SpotiFLAC output set to FLAC up to 16-bit / 44.1 kHz."
                    SpotiFlacOutputFormat.FLAC_HI_RES_96 -> "SpotiFLAC will request the best available lossless quality, up to 24-bit / 96 kHz per track."
                    SpotiFlacOutputFormat.MP3_320 -> "SpotiFLAC output set to MP3 320 kbps. Harmony will encode it locally from the verified lossless source."
                },
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            spotiFlacUiPrefs.edit().putString(KEY_SPOTIFLAC_OUTPUT_FORMAT, format.name).putBoolean(KEY_DOLBY_ATMOS_MODE, false).apply()
        }
        refreshResultsForMode(leftAtmos)
    }

    /**
     * Results on screen were matched for the other mode (the Tidal id of the stereo
     * or the Atmos recording): ask again so a download uses the right one.
     */
    private fun refreshResultsForMode(modeChanged: Boolean) {
        if (modeChanged && _state.value.spotiFlacSearchResults.isNotEmpty()) searchSpotiFlac()
    }

    /** Save as Dolby Atmos: its own request, made only when chosen here. */
    fun selectDolbyAtmosMode() {
        if (_state.value.isSpotiFlacDownloading || !_state.value.phonePlaysDolby) return
        userSetFormat = true
        val enteredAtmos = !_state.value.dolbyAtmosMode
        _state.update {
            it.copy(
                dolbyAtmosMode = true,
                spotiFlacSearchResults = orderResultsForMode(it.spotiFlacSearchResults, dolbyAtmosMode = true),
                report = null,
                error = null,
                errorDetails = null,
                message = "Downloads will save only the Dolby Atmos file, with no FLAC. A song with no Atmos version saves nothing.",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            spotiFlacUiPrefs.edit().putBoolean(KEY_DOLBY_ATMOS_MODE, true).apply()
        }
        refreshResultsForMode(enteredAtmos)
    }

    fun setSoulseekSearchMode(mode: SoulseekSearchMode) {
        _state.update {
            it.copy(
                soulseekSearchMode = mode,
                error = null,
                errorDetails = null,
            )
        }
    }

    fun setSoulseekOnlyFreeSlots(value: Boolean) {
        _state.update {
            it.copy(
                soulseekOnlyFreeSlots = value,
                error = null,
                errorDetails = null,
            )
        }
    }

    fun connectSoulseek() {
        val current = _state.value
        if (current.soulseekConnection.status == SoulseekConnectionStatus.CONNECTING) return
        if (current.soulseekUsername.isBlank() || current.soulseekPassword.isBlank()) {
            _state.update { it.copy(error = "Enter your Soulseek username and password first.") }
            return
        }
        viewModelScope.launch {
            try {
                soulseekClient.connect(current.soulseekUsername, current.soulseekPassword)
                _state.update {
                    it.copy(
                        message = "Connected to Soulseek as ${current.soulseekUsername}.",
                        error = null,
                        errorDetails = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun disconnectSoulseek() {
        viewModelScope.launch {
            soulseekClient.disconnect()
            _state.update {
                it.copy(
                    soulseekPassword = "",
                    soulseekResults = emptyList(),
                    soulseekTransfer = null,
                    soulseekDownloadingId = null,
                    soulseekSourceAttempt = 0,
                    soulseekSourceTotal = 0,
                    message = "Disconnected from Soulseek.",
                )
            }
        }
    }

    fun searchSoulseek() {
        val current = _state.value
        if (current.isSoulseekSearching) return
        if (current.soulseekConnection.status != SoulseekConnectionStatus.CONNECTED) {
            // Prefer the real reason the session ended (relogged elsewhere,
            // dropped connection) over the generic prompt — otherwise a
            // taken-over account just looks like search being broken.
            val reason = current.soulseekConnection.message
                .takeIf {
                    current.soulseekConnection.status == SoulseekConnectionStatus.ERROR &&
                        it.isNotBlank()
                }
                ?: "Connect to Soulseek before searching the peer network."
            _state.update { it.copy(error = reason) }
            return
        }
        val searchText = current.soulseekQuery.trim().ifBlank {
            current.identifiedTrack?.displayName?.takeIf { it.isNotBlank() }
                ?: current.query.takeUnless(repository::isYouTubeUrl).orEmpty()
        }
        if (searchText.isBlank()) {
            _state.update { it.copy(error = "Enter an artist, album or song in Peer Search.") }
            return
        }
        _state.update {
            it.copy(
                soulseekQuery = searchText,
                isSoulseekSearching = true,
                soulseekResults = emptyList(),
                soulseekDiagnostics = SoulseekSearchDiagnostics(),
                showSoulseekDiagnostics = false,
                report = null,
                error = null,
                errorDetails = null,
                message = when (current.soulseekSearchMode) {
                    SoulseekSearchMode.QUICK -> "Quick Soulseek search…"
                    SoulseekSearchMode.BALANCED -> "Smart Soulseek search…"
                    SoulseekSearchMode.DEEP -> "Deep Soulseek search across query variants…"
                },
            )
        }
        viewModelScope.launch {
            try {
                val results = soulseekClient.searchFlac(
                    query = searchText,
                    mode = current.soulseekSearchMode,
                    onlyFreeSlots = current.soulseekOnlyFreeSlots,
                    formatPreference = current.soulseekFormatPreference,
                )
                _state.update {
                    it.copy(
                        isSoulseekSearching = false,
                        soulseekResults = results,
                        // An empty list is now explained rather than guessed
                        // at: the counters say whether nobody answered, or
                        // everyone answered with MP3.
                        showSoulseekDiagnostics = results.isEmpty(),
                        message = if (results.isEmpty()) {
                            val diagnostics = soulseekClient.searchDiagnostics.value
                            diagnostics.diagnosis
                                ?: "No matching ${current.soulseekFormatPreference.label} sources " +
                                    "arrived. Try Deep mode, a simpler artist - title query, or a " +
                                    "wider format filter."
                        } else {
                            "Harmony ranked the best ${results.size} FLAC source${if (results.size == 1) "" else "s"}."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isSoulseekSearching = false) }
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(isSoulseekSearching = false) }
                fail(e)
            }
        }
    }

    fun toggleSoulseekDiagnostics() {
        _state.update { it.copy(showSoulseekDiagnostics = !it.showSoulseekDiagnostics) }
    }

    fun downloadBestSoulseek() {
        val results = _state.value.soulseekResults
        val best = chooseFastTransferSource(results)
        if (best == null) {
            _state.update {
                it.copy(error = "No Soulseek sources are loaded. Run a Peer Search first.")
            }
            return
        }
        downloadSoulseek(best)
    }

    /** The fastest close match (SoulseekPick): it usually starts sooner and finishes faster. */
    private fun chooseFastTransferSource(
        results: List<SoulseekSearchCandidate>,
    ): SoulseekSearchCandidate? = SoulseekPick.fastest(results).firstOrNull()

    fun downloadSoulseek(candidate: SoulseekSearchCandidate) {
        lastSoulseekCandidate = candidate
        pendingDownload = PendingDownload.SoulseekCandidate(candidate)
        // Tapping a specific Soulseek peer is already an unambiguous choice of
        // engine; a dialog asking "SpotiFLAC or Soulseek?" at that point is
        // pure friction.
        _state.update {
            it.copy(
                selectedDownloadSource = DownloadSource.SOULSEEK,
                error = null,
                errorDetails = null,
                failedDownloadSource = null,
            )
        }
        // The dialog used to be what actually started the download, via its
        // confirm button. Removing it without this call would leave the peer
        // selected and nothing happening.
        confirmDownloadSource()
    }

    private fun startSoulseekDownload(candidate: SoulseekSearchCandidate) {
        lastSoulseekCandidate = candidate
        val current = _state.value
        // Both guards below used to return silently, so a stuck flag or an
        // empty result list made the button do literally nothing with no
        // explanation. Say why instead.
        if (current.soulseekDownloadingId != null) {
            _state.update {
                it.copy(error = "A Soulseek download is already running. Wait for it to finish first.")
            }
            return
        }

        val cellular = soulseekClient.isCellularNetwork()
        // Never let one slow peer hold the download hostage: the tapped source
        // first, then the other close matches, one per peer (SongDownloader).
        val attempts = SoulseekPick.attemptOrder(current.soulseekResults, chosen = candidate)
        _state.update {
            it.copy(
                soulseekDownloadingId = candidate.id,
                soulseekSourceAttempt = 1,
                soulseekSourceTotal = attempts.size,
                report = null,
                failedDownloadSource = null,
                error = null,
                errorDetails = null,
                message = if (cellular) {
                    "Mobile data: requesting ${candidate.fileNameOnly} from ${candidate.username}…"
                } else {
                    "Requesting ${candidate.fileNameOnly} from ${candidate.username}…"
                },
            )
        }
        // The page's results go with it, so the worker does not search again.
        enqueueAndFollow(
            GetMusicRequests.soulseek(candidate, _state.value.identifiedTrack, current.soulseekQuery, current.soulseekFormatPreference),
            soulseekResults = current.soulseekResults,
        )
    }

    /** Each Soulseek step, in the words Get music has always used. */
    private fun showSoulseekStep(step: SongDownloader.Step) {
        when (step) {
            is SongDownloader.Step.PreparingPeers -> _state.update {
                it.copy(message = "Preparing ${step.count} Soulseek sources in parallel…")
            }
            is SongDownloader.Step.TryingPeer -> {
                if (step.attempt == 1) {
                    android.util.Log.i(SoulseekClient.SLSK_TAG, "DL source 1/${step.of} user=${step.peer.username}")
                }
                _state.update {
                    it.copy(
                        soulseekDownloadingId = step.peer.id,
                        soulseekSourceAttempt = step.attempt,
                        soulseekSourceTotal = step.of,
                        message = if (step.attempt == 1) {
                            "Connecting to ${step.peer.username}…"
                        } else {
                            "Source ${step.attempt}/${step.of}: trying ${step.peer.username}…"
                        },
                    )
                }
            }
            is SongDownloader.Step.PeerFailed -> _state.update {
                val t = step.failure
                it.copy(
                    message = if (t is SoulseekQueuedException) {
                        if (t.queuePlace > 0) {
                            "${step.peer.username} is queued at #${t.queuePlace}. Checking for a free source…"
                        } else {
                            "${step.peer.username} hasn't answered yet. Checking for a free source…"
                        }
                    } else {
                        "${step.peer.username} did not start the transfer. Trying another recommended source…"
                    },
                    error = null,
                    errorDetails = null,
                )
            }
            is SongDownloader.Step.WaitingForPeer -> _state.update {
                it.copy(
                    soulseekDownloadingId = step.peer.id,
                    soulseekSourceAttempt = 0,
                    soulseekSourceTotal = 0,
                    message = when {
                        step.again -> "Queue wait ended — asking ${step.peer.username} once more…"
                        step.place > 0 -> "No free source right now. Waiting in ${step.peer.username}'s queue (#${step.place})…"
                        else -> "No free source right now. Waiting in ${step.peer.username}'s queue…"
                    },
                    error = null,
                    errorDetails = null,
                )
            }
            is SongDownloader.Step.SavingPeerFile -> _state.update { currentState ->
                currentState.copy(
                    soulseekTransfer = currentState.soulseekTransfer?.let { transfer ->
                        transfer.copy(status = "Saving to library…", downloadedBytes = transfer.totalBytes)
                    },
                    message = "Transfer complete. Saving to ${currentState.downloadFolderLabel}…",
                )
            }
            is SongDownloader.Step.Inspecting -> _state.update { currentState ->
                currentState.copy(
                    soulseekDownloadingId = null,
                    soulseekSourceAttempt = 0,
                    soulseekSourceTotal = 0,
                    soulseekTransfer = currentState.soulseekTransfer?.let { transfer ->
                        transfer.copy(status = "Checking FLAC spectrum…", downloadedBytes = transfer.totalBytes)
                    },
                    message = "Running Harmony's spectral check…",
                )
            }
            else -> Unit
        }
    }

    private fun identifiedTrackForCandidate(candidate: SoulseekSearchCandidate): IdentifiedTrack {
        _state.value.identifiedTrack?.let { return it }
        val title = candidate.fileNameOnly.substringBeforeLast('.').trim()
        return IdentifiedTrack(
            artist = "",
            title = title,
            sourceTitle = title,
        )
    }

    private fun startSpotiFlacDownload(track: IdentifiedTrack) {
        if (_state.value.isSpotiFlacDownloading) {
            _state.update { it.copy(error = "A SpotiFLAC download is already running.") }
            return
        }
        lastSpotiFlacTrack = track
        // Atmos mode: the Dolby Atmos file alone, no FLAC.
        if (_state.value.dolbyAtmosMode) {
            startAtmosDownload(track)
            return
        }
        val requestedFormat = _state.value.spotiFlacOutputFormat
        _state.update {
            it.copy(
                isSpotiFlacDownloading = true,
                isSpotiFlacQualityChecking = false,
                spotiFlacTransfer = SpotiFlacTransferProgress(SpotiFlacStage.PREPARING),
                report = null,
                failedDownloadSource = null,
                error = null,
                errorDetails = null,
                failureNeedsCheck = false,
                spotiFlacVerificationProvider = null,
                spotiFlacVerificationUrl = null,
                spotiFlacVerificationChallenge = null,
                isCheckingSpotiFlacVerification = false,
                dolbyNote = null,
                dolbyKept = false,
                message = when (requestedFormat) {
                    SpotiFlacOutputFormat.FLAC_LOSSLESS, SpotiFlacOutputFormat.FLAC_HI_RES_96 -> "SpotiFLAC selected. Preparing ${requestedFormat.label}…"
                    SpotiFlacOutputFormat.MP3_320 -> "SpotiFLAC selected. Preparing a lossless source for local MP3 320 kbps encoding…"
                },
            )
        }
        enqueueAndFollow(GetMusicRequests.lossless(track, requestedFormat))
    }

    /** Each SpotiFLAC step, in the words Get music has always used. */
    private fun showSpotiFlacStep(step: SongDownloader.Step, format: SpotiFlacOutputFormat) {
        when (step) {
            is SongDownloader.Step.Engine -> _state.update { current ->
                current.copy(
                    spotiFlacTransfer = step.progress,
                    message = step.progress.detail ?: step.progress.stage.label,
                )
            }
            is SongDownloader.Step.Validating -> _state.update {
                it.copy(
                    spotiFlacTransfer = (it.spotiFlacTransfer ?: SpotiFlacTransferProgress(SpotiFlacStage.VALIDATING))
                        .copy(stage = SpotiFlacStage.VALIDATING, fraction = 1f, provider = step.provider),
                    message = when (step.format) {
                        SpotiFlacOutputFormat.FLAC_LOSSLESS, SpotiFlacOutputFormat.FLAC_HI_RES_96 -> "SpotiFLAC download complete. Validating the FLAC before import…"
                        SpotiFlacOutputFormat.MP3_320 -> "MP3 encoding complete. Validating the MPEG audio before import…"
                    },
                )
            }
            is SongDownloader.Step.Importing -> _state.update {
                it.copy(
                    spotiFlacTransfer = (it.spotiFlacTransfer ?: SpotiFlacTransferProgress(SpotiFlacStage.IMPORTING))
                        .copy(stage = SpotiFlacStage.IMPORTING, fraction = 1f, provider = step.provider),
                    message = "Validated ${step.format.label}. Importing into ${it.downloadFolderLabel}…",
                )
            }
            is SongDownloader.Step.Inspecting -> {
                _state.update {
                    it.copy(
                        isSpotiFlacDownloading = false,
                        isSpotiFlacQualityChecking = true,
                        spotiFlacTransfer = it.spotiFlacTransfer?.copy(
                            stage = SpotiFlacStage.FINALIZING,
                            fraction = 1f,
                            detail = "Saved · starting ${format.label} quality check",
                        ),
                        message = "Running Harmony's spectral check…",
                    )
                }
            }
            else -> Unit
        }
    }

    /**
     * Downloads' Dolby Atmos mode: only the song's Dolby Atmos file is saved, as
     * the song itself (DolbyCompanionDownloads.downloadAtmos). No FLAC; a song
     * that has no Atmos saves nothing and says why.
     */
    private fun startAtmosDownload(track: IdentifiedTrack) {
        _state.update {
            it.copy(
                isSpotiFlacDownloading = true,
                isSpotiFlacQualityChecking = false,
                spotiFlacTransfer = SpotiFlacTransferProgress(SpotiFlacStage.PREPARING),
                report = null,
                failedDownloadSource = null,
                error = null,
                errorDetails = null,
                failureNeedsCheck = false,
                spotiFlacVerificationProvider = null,
                spotiFlacVerificationUrl = null,
                spotiFlacVerificationChallenge = null,
                isCheckingSpotiFlacVerification = false,
                dolbyNote = null,
                dolbyKept = false,
                message = "Looking for the Dolby Atmos version…",
            )
        }
        enqueueAndFollow(GetMusicRequests.atmos(track))
    }

    /** The Dolby Atmos file is saved: where from, and that it is the only file kept. */
    private fun atmosSaved(song: SongDownloader.Saved) {
        lastSpotiFlacTrack?.let { track ->
            viewModelScope.launch(Dispatchers.IO) {
                dolbyAvailability.markAvailable(track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
            }
            _state.update { current ->
                current.copy(
                    spotiFlacSearchResults = orderResultsForMode(
                        current.spotiFlacSearchResults.map { item ->
                            if (item.metadataId == current.selectedSpotiFlacMetadataId) {
                                item.copy(dolbyAtmos = true, dolbyUnavailable = false)
                            } else item
                        },
                        current.dolbyAtmosMode,
                    ),
                )
            }
        }
        val from = when (song.provider) {
            "tidal-web", "tidal" -> "Tidal"
            "amazon" -> "Amazon"
            null, "" -> "the source"
            else -> song.provider
        }
        val channels = song.atmosChannels?.let { " · $it channels" }.orEmpty()
        _state.update {
            it.copy(
                isSpotiFlacDownloading = false,
                isSpotiFlacQualityChecking = false,
                dolbyNote = "Dolby Atmos saved, from $from$channels. Only the Atmos file was kept.",
                dolbyKept = true,
                spotiFlacTransfer = (it.spotiFlacTransfer ?: SpotiFlacTransferProgress(SpotiFlacStage.COMPLETED)).copy(
                    stage = SpotiFlacStage.COMPLETED,
                    fraction = 1f,
                    provider = song.provider,
                    detail = "Complete · Dolby Atmos saved",
                ),
                message = "Dolby Atmos saved to ${it.downloadFolderLabel}. Updating your library…",
            )
        }
    }

    fun cancelSpotiFlacDownload() {
        cancelSlot(GetMusicRequests.Slot.LOSSLESS)
        _state.update {
            it.copy(
                isSpotiFlacDownloading = false,
                isSpotiFlacQualityChecking = false,
                spotiFlacTransfer = null,
                message = "SpotiFLAC download cancelled.",
            )
        }
    }

    fun cancelSoulseekDownload() {
        cancelSlot(GetMusicRequests.Slot.SOULSEEK)
        _state.update {
            it.copy(
                soulseekDownloadingId = null,
                soulseekSourceAttempt = 0,
                soulseekSourceTotal = 0,
                soulseekTransfer = null,
                message = "Soulseek download cancelled.",
            )
        }
    }

    private fun searchSpotiFlac(live: Boolean = false) {
        val query = _state.value.query.trim()
        if (query.isBlank()) return
        if (!live && _state.value.isIdentifying && activeProviderSearch?.isActive == true) return
        spotiFlacSearchJob?.cancel()
        spotiFlacSearchJob = viewModelScope.launch {
            if (live) {
                delay(LIVE_SEARCH_DEBOUNCE_MS)
                // Wait for any in-flight native search to finish before starting a new one,
                // so pauses while typing never pile up calls on Mornye or trigger rate limits.
                activeProviderSearch?.join()
                if (_state.value.query.trim() != query ||
                    _state.value.preferredDownloadSource != DownloadSource.SPOTIFLAC ||
                    _state.value.isSpotiFlacDownloading
                ) {
                    return@launch
                }
            }
            _state.update {
                it.copy(
                    isIdentifying = true,
                    identifiedTrack = null,
                    spotiFlacSearchResults = if (live) it.spotiFlacSearchResults else emptyList(),
                    selectedSpotiFlacMetadataId = null,
                    spotiFlacTransfer = if (live) it.spotiFlacTransfer else null,
                    isSpotiFlacQualityChecking = false,
                    report = null,
                    error = if (live) it.error else null,
                    errorDetails = if (live) it.errorDetails else null,
                    showErrorDetails = false,
                    canRetryYouTube = false,
                    failedDownloadSource = if (live) it.failedDownloadSource else null,
                    message = if (it.dolbyAtmosMode) "Checking songs and Dolby Atmos availability…" else "Searching real track metadata…",
                )
            }
            val fetchJob = viewModelScope.launch {
                try {
                    val rawResults = repository.searchSpotiFlacTracks(query, preferAtmosIds = _state.value.dolbyAtmosMode)
                    val enriched = withContext(Dispatchers.IO) {
                        rawResults.map { candidate ->
                            if (candidate.dolbyAtmos) {
                                dolbyAvailability.markAvailable(candidate.isrc, candidate.tidalId, candidate.artist, candidate.title)
                                candidate.copy(dolbyUnavailable = false)
                            } else {
                                when (dolbyAvailability.statusFor(candidate.isrc, candidate.tidalId, candidate.artist, candidate.title)) {
                                    DolbyAvailabilityCache.Status.AVAILABLE -> candidate.copy(dolbyAtmos = true, dolbyUnavailable = false)
                                    DolbyAvailabilityCache.Status.UNAVAILABLE -> candidate.copy(dolbyUnavailable = true)
                                    null -> candidate
                                }
                            }
                        }
                    }
                    if (_state.value.query.trim() != query) return@launch
                    val ordered = orderResultsForMode(enriched, _state.value.dolbyAtmosMode)
                    val atmosCount = ordered.count { it.dolbyAtmos }
                    _state.update {
                        it.copy(
                            isIdentifying = false,
                            spotiFlacSearchResults = ordered,
                            identifiedTrack = null,
                            error = if (live) null else it.error,
                            message = when {
                                ordered.isEmpty() && live -> null
                                ordered.isEmpty() ->
                                    "No close match on Tidal (SpotiFLAC), Deezer or Apple Music. Check the spelling, or try \"artist - song\" or just the song title."
                                it.dolbyAtmosMode && atmosCount > 0 ->
                                    "Found ${ordered.size} match${if (ordered.size == 1) "" else "es"} · $atmosCount confirmed in Dolby Atmos."
                                else ->
                                    "Found ${ordered.size} verified metadata match${if (ordered.size == 1) "" else "es"}. Select the correct track before downloading."
                            },
                        )
                    }
                } catch (cancelled: CancellationException) {
                    if (_state.value.query.trim() == query) _state.update { it.copy(isIdentifying = false) }
                    throw cancelled
                } catch (e: Exception) {
                    if (_state.value.query.trim() != query) return@launch
                    if (live) {
                        _state.update { it.copy(isIdentifying = false) }
                    } else {
                        _state.update { it.copy(isIdentifying = false, spotiFlacSearchResults = emptyList()) }
                        fail(e, identifying = true)
                    }
                }
            }
            activeProviderSearch = fetchJob
            fetchJob.join()
        }
    }

    private fun orderResultsForMode(
        results: List<SpotiFlacSearchCandidate>,
        dolbyAtmosMode: Boolean,
    ): List<SpotiFlacSearchCandidate> {
        if (!dolbyAtmosMode || results.size <= 1) return results
        return results.sortedWith(
            compareByDescending<SpotiFlacSearchCandidate> { it.dolbyAtmos }
                .thenBy { it.dolbyUnavailable }
                .thenByDescending { it.matchScore }
                .thenByDescending { it.rank },
        )
    }

    fun selectSpotiFlacSearchResult(candidate: SpotiFlacSearchCandidate) = resolveSpotiFlacResult(candidate, thenDownload = false)

    /**
     * One tap from a result to a download: the same verification Select runs
     * (the exact provider track, its ISRC), then the download starts by itself
     * if the result is still the one chosen. A failed verification stops
     * there with its error, as Select's would.
     */
    fun downloadSpotiFlacSearchResult(candidate: SpotiFlacSearchCandidate) = resolveSpotiFlacResult(candidate, thenDownload = true)

    private fun resolveSpotiFlacResult(candidate: SpotiFlacSearchCandidate, thenDownload: Boolean) {
        if (_state.value.isSpotiFlacDownloading) return
        // Cancel any in-flight live search or previous selection resolve so an explicit
        // user tap on a result or Download button is never silently ignored.
        spotiFlacSearchJob?.cancel()
        spotiFlacResolveJob?.cancel()
        _state.update {
            it.copy(
                isIdentifying = true,
                selectedSpotiFlacMetadataId = candidate.metadataId,
                identifiedTrack = null,
                error = null,
                errorDetails = null,
                message = "Verifying ${candidate.displayName}…",
            )
        }
        spotiFlacResolveJob = viewModelScope.launch {
            try {
                val track = repository.resolveSpotiFlacTrack(candidate)
                if (_state.value.selectedSpotiFlacMetadataId != candidate.metadataId) return@launch
                _state.update {
                    it.copy(
                        isIdentifying = false,
                        identifiedTrack = track,
                        selectedSpotiFlacMetadataId = candidate.metadataId,
                        message = buildString {
                            append("Track verified")
                            track.isrc?.let { code -> append(" · ISRC $code") }
                            append(if (thenDownload) ". Starting the download." else ". Tap Get below to start downloading.")
                        },
                    )
                }
                if (thenDownload && _state.value.selectedSpotiFlacMetadataId == candidate.metadataId) {
                    requestDownloadForIdentifiedTrack()
                }
            } catch (cancelled: CancellationException) {
                if (_state.value.selectedSpotiFlacMetadataId == candidate.metadataId) {
                    _state.update { it.copy(isIdentifying = false) }
                }
                throw cancelled
            } catch (e: Exception) {
                if (_state.value.selectedSpotiFlacMetadataId != candidate.metadataId) return@launch
                _state.update { it.copy(isIdentifying = false, identifiedTrack = null) }
                fail(e, identifying = true)
            }
        }
    }

    fun searchSelectedSource() {
        val current = _state.value
        val searchText = current.query.trim()
        if (searchText.isBlank()) {
            _state.update {
                it.copy(
                    error = when (current.preferredDownloadSource) {
                        DownloadSource.SPOTIFLAC ->
                            "Enter an artist and song first, for example: The Weeknd - Blinding Lights."
                        DownloadSource.YTCONVERTER ->
                            "Paste a YouTube link first."
                        DownloadSource.SOULSEEK ->
                            "Enter an artist, album or song first."
                    },
                )
            }
            return
        }

        when (current.preferredDownloadSource) {
            DownloadSource.SPOTIFLAC -> searchSpotiFlac()
            DownloadSource.SOULSEEK -> {
                _state.update {
                    it.copy(
                        soulseekQuery = searchText,
                        identifiedTrack = null,
                        error = null,
                        errorDetails = null,
                    )
                }
                searchSoulseek()
            }
            // "Searching" for the converter means resolving the pasted link
            // to a title/artist via oEmbed — there is no result list to
            // choose from, so identify() is the whole step.
            DownloadSource.YTCONVERTER -> {
                if (!repository.isYouTubeUrl(searchText)) {
                    _state.update {
                        it.copy(error = "That doesn't look like a YouTube link. Paste the full URL.")
                    }
                    return
                }
                identify()
            }
        }
    }

    fun setQuery(value: String) {
        val changed = value != _state.value.query
        if (changed) spotiFlacSearchJob?.cancel()
        _state.update {
            it.copy(
                query = value,
                soulseekQuery = if (it.preferredDownloadSource == DownloadSource.SOULSEEK) value else it.soulseekQuery,
                isIdentifying = if (changed) false else it.isIdentifying,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                failedDownloadSource = null,
                message = null,
                ownedSong = null,
                spotiFlacSearchResults = if (changed) emptyList() else it.spotiFlacSearchResults,
                selectedSpotiFlacMetadataId = if (changed) null else it.selectedSpotiFlacMetadataId,
                identifiedTrack = if (changed) null else it.identifiedTrack,
                report = if (changed) null else it.report,
            )
        }
        val trimmed = value.trim()
        val current = _state.value
        if (changed &&
            current.preferredDownloadSource == DownloadSource.SPOTIFLAC &&
            !current.isSpotiFlacDownloading &&
            trimmed.count(Char::isLetterOrDigit) >= LIVE_SEARCH_MIN_CHARS &&
            !repository.isYouTubeUrl(trimmed)
        ) {
            searchSpotiFlac(live = true)
        }
    }

    fun identify() {
        if (_state.value.isIdentifying || _state.value.query.isBlank()) return
        _state.update {
            it.copy(
                isIdentifying = true,
                identifiedTrack = null,
                report = null,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                message = null,
            )
        }
        viewModelScope.launch {
            try {
                val track = repository.identify(_state.value.query)
                _state.update {
                    it.copy(
                        isIdentifying = false,
                        identifiedTrack = track,
                        message = when (it.preferredDownloadSource) {
                            DownloadSource.SPOTIFLAC ->
                                "Track ready. Tap Download with SpotiFLAC, confirm the source, and Harmony will resolve it through the enabled lossless providers."
                            DownloadSource.SOULSEEK ->
                                "Track identified. Continue with Soulseek to search the peer network."
                            DownloadSource.YTCONVERTER ->
                                "Link identified. Tap Convert and save to run yt-dlp and FFmpeg on your phone."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isIdentifying = false) }
                throw cancelled
            } catch (e: Exception) {
                fail(e, identifying = true)
            }
        }
    }

    fun downloadYouTubeAsFlac() {
        val state = _state.value
        if (state.isConverting || state.query.isBlank()) return
        if (!repository.isYouTubeUrl(state.query)) {
            _state.update { it.copy(error = "The free converter needs a YouTube URL in the main search box.") }
            return
        }

        _state.update {
            it.copy(
                isConverting = true,
                conversionProgress = 0f,
                conversionStatus = "Starting yt-dlp + FFmpeg…",
                download = null,
                report = null,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                message = null,
            )
        }

        // The oEmbed title when the link was identified; else the saved file's name.
        enqueueAndFollow(GetMusicRequests.youTube(state.query, _state.value.identifiedTrack))
    }

    /** Each step of a YouTube conversion, as the page has always shown it. */
    private fun showYouTubeStep(step: SongDownloader.Step) {
        when (step) {
            is SongDownloader.Step.Converting -> _state.update {
                it.copy(
                    isConverting = true,
                    conversionProgress = (step.percent / 100f).coerceIn(0f, 1f),
                    conversionStatus = step.line.take(120),
                )
            }
            is SongDownloader.Step.Inspecting -> _state.update {
                it.copy(
                    isConverting = false,
                    conversionProgress = 1f,
                    conversionStatus = "Saved ${step.displayName}",
                    message = "Running Harmony's spectral check…",
                )
            }
            else -> Unit
        }
    }

    private fun youTubeFailed(t: Throwable) {
        val known = t as? HarmonyDownloadException
        _state.update {
            it.copy(
                isConverting = false,
                conversionStatus = "Download failed",
                error = known?.userMessage
                    ?: "The YouTube conversion stopped unexpectedly (${t.javaClass.simpleName}). Tap Details for the log.",
                errorDetails = known?.technicalDetails
                    ?: t.stackTraceToString().take(8_000),
                showErrorDetails = false,
                canRetryYouTube = true,
                failedDownloadSource = null,
                message = null,
            )
        }
    }

    fun setDirectFlacUrl(value: String) {
        _state.update {
            it.copy(
                directFlacUrl = value,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                message = null,
            )
        }
    }

    fun downloadFlac() {
        val state = _state.value
        if (state.isValidating || state.directFlacUrl.isBlank()) return
        _state.update {
            it.copy(
                isValidating = true,
                download = null,
                report = null,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                message = "Checking that the link really returns FLAC audio…",
            )
        }

        enqueueAndFollow(GetMusicRequests.directFlac(state.directFlacUrl, state.identifiedTrack))
    }

    /** Each step of a direct FLAC download, as the page has always shown it. */
    private fun showDirectFlacStep(step: SongDownloader.Step) {
        when (step) {
            SongDownloader.Step.LinkChecked -> _state.update {
                it.copy(
                    isValidating = false,
                    isConverting = true,
                    conversionProgress = 0f,
                    conversionStatus = "Downloading FLAC…",
                    message = "Downloading direct FLAC to ${it.downloadFolderLabel}…",
                )
            }
            is SongDownloader.Step.Converting -> _state.update {
                it.copy(
                    conversionProgress = (step.percent / 100f).coerceIn(0f, 1f),
                    conversionStatus = step.line.take(120),
                )
            }
            is SongDownloader.Step.Inspecting -> _state.update {
                it.copy(
                    isConverting = false,
                    conversionProgress = 1f,
                    conversionStatus = "Saved ${step.displayName}",
                    message = "Running Harmony's spectral check…",
                )
            }
            else -> Unit
        }
    }

    fun toggleErrorDetails() {
        _state.update { it.copy(showErrorDetails = !it.showErrorDetails) }
    }

    fun retryYouTubeDownload() {
        _state.update {
            it.copy(
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
            )
        }
        downloadYouTubeAsFlac()
    }

    /**
     * Shows what Harmony's spectral check found on a saved song (SongDownloader
     * ran it and wrote the history row). A check that could not run leaves the
     * song saved and says so.
     */
    private fun applyInspection(
        saved: SongDownloader.Saved,
        source: DownloadSource?,
        convertedFromYouTube: Boolean = false,
    ) {
        val fileName = saved.displayName
        val report = saved.report
        if (report == null) {
            _state.update {
                it.copy(
                    isSpotiFlacQualityChecking = if (source == DownloadSource.SPOTIFLAC) false else it.isSpotiFlacQualityChecking,
                    spotiFlacTransfer = if (source == DownloadSource.SPOTIFLAC) {
                        it.spotiFlacTransfer?.copy(
                            stage = SpotiFlacStage.COMPLETED,
                            fraction = 1f,
                            detail = "Complete · saved (quality check unavailable)",
                        )
                    } else {
                        it.spotiFlacTransfer
                    },
                    soulseekTransfer = if (source == DownloadSource.SOULSEEK) {
                        it.soulseekTransfer?.let { transfer ->
                            transfer.copy(
                                status = "Complete · saved (spectrum check unavailable)",
                                downloadedBytes = transfer.totalBytes,
                            )
                        }
                    } else {
                        it.soulseekTransfer
                    },
                    message = "The file is saved; the automatic spectrum check couldn't run.",
                    error = saved.inspectionFailure?.message,
                )
            }
            return
        }
        _state.update {
            it.copy(
                report = report,
                isSpotiFlacQualityChecking = if (source == DownloadSource.SPOTIFLAC) false else it.isSpotiFlacQualityChecking,
                spotiFlacTransfer = if (source == DownloadSource.SPOTIFLAC) {
                    it.spotiFlacTransfer?.copy(
                        stage = SpotiFlacStage.COMPLETED,
                        fraction = 1f,
                        detail = "Complete · ${fileName.substringAfterLast('.', "audio").uppercase(Locale.ROOT)} saved and checked",
                    )
                } else {
                    it.spotiFlacTransfer
                },
                soulseekTransfer = if (source == DownloadSource.SOULSEEK) {
                    it.soulseekTransfer?.let { transfer ->
                        transfer.copy(
                            status = "Complete · ${
                                fileName.substringAfterLast('.', "audio").uppercase(Locale.ROOT)
                            } saved and checked",
                            downloadedBytes = transfer.totalBytes,
                        )
                    }
                } else {
                    it.soulseekTransfer
                },
                message = when {
                    convertedFromYouTube -> "FLAC created successfully. Remember: the file is losslessly encoded, but YouTube's original stream is still a lossy source."
                    source == DownloadSource.SOULSEEK && !report.claimsLossless ->
                        // For MP3 the verdict is always LOSSY_AS_LABELLED, which is
                        // correct but says nothing about quality. The cutoff is the
                        // number that separates a real 320 from a 128 re-encoded up
                        // to 320, so surface it.
                        "Soulseek file saved to ${it.downloadFolderLabel}. Lossy as labelled, " +
                            "content up to ${report.cutoffHz / 1000} kHz — a genuine 320 kbps " +
                            "MP3 reaches about 20 kHz."
                    source == DownloadSource.SOULSEEK -> "Soulseek file validated and saved to ${it.downloadFolderLabel}. It is ready for the library scanner."
                    source == DownloadSource.SPOTIFLAC && !report.claimsLossless ->
                        "SpotiFLAC MP3 saved to ${it.downloadFolderLabel}. Lossy as selected; Harmony also checked the spectral content."
                    source == DownloadSource.SPOTIFLAC -> "SpotiFLAC FLAC validated and saved to ${it.downloadFolderLabel}. It is ready for the library scanner."
                    else -> "Saved to ${it.downloadFolderLabel} and ready for the library scanner."
                },
            )
        }
    }

    private fun fail(
        throwable: Throwable,
        identifying: Boolean = false,
        validating: Boolean = false,
        failedSource: DownloadSource? = null,
    ) {
        val spotiFlac = throwable as? SpotiFlacException
        val errType = spotiFlac?.errorType
        if (errType == "no_atmos_version" || errType == "no_dolby_version") {
            lastSpotiFlacTrack?.let { track ->
                viewModelScope.launch(Dispatchers.IO) {
                    dolbyAvailability.markUnavailable(track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
                }
            }
            _state.update { current ->
                current.copy(
                    spotiFlacSearchResults = orderResultsForMode(
                        current.spotiFlacSearchResults.map { item ->
                            if (item.metadataId == current.selectedSpotiFlacMetadataId) {
                                item.copy(dolbyAtmos = false, dolbyUnavailable = true)
                            } else item
                        },
                        current.dolbyAtmosMode,
                    ),
                )
            }
        }
        val verificationRequired = spotiFlac?.errorType.equals("verification_required", ignoreCase = true)
        // A source passed over for its check stays on screen next to the error.
        val setAside = if (verificationRequired) null else spotiFlacEngine.setAsideVerification.value
        _state.update {
            it.copy(
                isIdentifying = if (identifying) false else it.isIdentifying,
                isValidating = if (validating) false else it.isValidating,
                isConverting = false,
                error = throwable.message ?: "Something went wrong.",
                errorDetails = (spotiFlac?.technicalDetails
                    ?: throwable.stackTraceToString()).take(8_000),
                showErrorDetails = false,
                canRetryYouTube = false,
                failedDownloadSource = failedSource ?: it.failedDownloadSource,
                failureNeedsCheck = verificationRequired,
                spotiFlacVerificationProvider = if (verificationRequired) spotiFlac?.provider else setAside?.providerId,
                spotiFlacVerificationUrl = if (verificationRequired) {
                    spotiFlac?.verificationChallenge?.verificationUrl ?: spotiFlac?.verificationUrl
                } else setAside?.verificationUrl,
                spotiFlacVerificationChallenge = if (verificationRequired) spotiFlac?.verificationChallenge else setAside,
                spotiFlacPreflightReady = if (verificationRequired &&
                    spotiFlac?.provider.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true)
                ) false else it.spotiFlacPreflightReady,
                isCheckingSpotiFlacVerification = false,
                message = null,
            )
        }
    }

    /** Get anyway: the song the library had is downloaded all the same (R6). */
    fun getAnyway() {
        val (id, f) = owned ?: return
        owned = null
        followed.follow(id, f)
        slots[f.slot] = id
        showStarting(f)
        viewModelScope.launch { withContext(NonCancellable) { queue.retry(id, evenIfOwned = true) } }
    }

    // ── The download queue ──

    /**
     * Puts [request] in the queue and follows it. Queued even if the page closes
     * this instant: the listener asked for it, and the worker does the rest.
     */
    private fun enqueueAndFollow(request: DownloadRequest, soulseekResults: List<SoulseekSearchCandidate> = emptyList()) {
        val f = Followed(request.kind, request.format, request.track.title.ifBlank { request.track.sourceTitle })
        val token = ++nextSlotToken
        slotTokens[f.slot] = token
        viewModelScope.launch {
            val mark = followed.mark()
            val id = try {
                withContext(NonCancellable) { queue.enqueue(request, soulseekResults) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (slotTokens[f.slot] == token) {
                    clearProgress(f)
                    fail(e, failedSource = sourceOf(f.kind))
                }
                return@launch
            }
            if (slotTokens[f.slot] != token) {
                // User cancelled or replaced this slot while enqueue() was still writing to Room.
                withContext(NonCancellable) { queue.cancel(id) }
                return@launch
            }
            slots[f.slot] = id
            needsYou.remove(id)
            // The worker may have ended it already (a song the library has ends at once).
            followed.follow(id, f, since = mark)?.let { handle(it, f) }
        }
    }

    private suspend fun handle(event: DownloadProgressBus.Event, f: Followed) {
        when (event) {
            is DownloadProgressBus.Event.Step -> onStep(event.jobId, f, event.step)
            is DownloadProgressBus.Event.Saved -> onSaved(event.jobId, f, event.saved)
            is DownloadProgressBus.Event.Owned -> onOwned(event.jobId, f)
            is DownloadProgressBus.Event.Stopped -> onStopped(event.jobId, f, event.failure, event.reason)
            is DownloadProgressBus.Event.Cancelled -> onCancelled(event.jobId, f)
        }
    }

    private fun onStep(id: Long, f: Followed, step: SongDownloader.Step) {
        // A song that waited for the listener (a check, Soulseek) is under way again.
        if (needsYou.remove(id)) showStarting(f)
        if (_state.value.queueWait != null) _state.update { it.copy(queueWait = null) }
        when (f.kind) {
            DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS -> {
                if (step is SongDownloader.Step.Engine && !_state.value.isSpotiFlacDownloading) {
                    _state.update { it.copy(isSpotiFlacDownloading = true) }
                }
                showSpotiFlacStep(step, f.format ?: _state.value.spotiFlacOutputFormat)
            }
            DownloadJobKind.ATMOS -> if (step is SongDownloader.Step.Engine) {
                _state.update { it.copy(isSpotiFlacDownloading = true, spotiFlacTransfer = step.progress, message = step.progress.detail ?: step.progress.stage.label) }
            }
            DownloadJobKind.SOULSEEK -> showSoulseekStep(step)
            DownloadJobKind.YOUTUBE -> showYouTubeStep(step)
            DownloadJobKind.DIRECT_FLAC -> showDirectFlacStep(step)
        }
    }

    private fun onSaved(id: Long, f: Followed, saved: SongDownloader.Saved) {
        followed.forget(id)
        needsYou.remove(id)
        _state.update { it.copy(queueWait = null) }
        when (f.kind) {
            DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS -> {
                _state.update { it.copy(isSpotiFlacDownloading = false) }
                applyInspection(saved, DownloadSource.SPOTIFLAC)
            }
            DownloadJobKind.ATMOS -> atmosSaved(saved)
            DownloadJobKind.SOULSEEK -> {
                _state.update { it.copy(soulseekDownloadingId = null, soulseekSourceAttempt = 0, soulseekSourceTotal = 0) }
                applyInspection(saved, DownloadSource.SOULSEEK)
            }
            DownloadJobKind.YOUTUBE -> {
                _state.update { it.copy(isConverting = false) }
                applyInspection(saved, DownloadSource.YTCONVERTER, convertedFromYouTube = true)
            }
            DownloadJobKind.DIRECT_FLAC -> {
                _state.update { it.copy(isValidating = false, isConverting = false) }
                applyInspection(saved, source = null)
            }
        }
    }

    /** Not downloaded: the library has it (R6). Get anyway is one tap. */
    private fun onOwned(id: Long, f: Followed) {
        followed.forget(id)
        needsYou.remove(id)
        clearProgress(f)
        owned = id to f
        _state.update { it.copy(ownedSong = f.title, error = null, errorDetails = null, message = null) }
    }

    /**
     * The song stopped. A slow-down, a lost network or a damaged file is waited
     * out by the queue itself: the page says so and keeps the song shown. A
     * check or Soulseek waits for the listener; anything else failed.
     */
    private suspend fun onStopped(id: Long, f: Followed, failure: Throwable, reason: DownloadReason) {
        val wait = when (reason) {
            is DownloadReason.Slowed -> QueueWait.Slowed(reason.provider, reason.resumeAtMs)
            DownloadReason.Offline -> QueueWait.Offline
            // Tried once more by the queue, unless it already was.
            is DownloadReason.Failed -> QueueWait.Retrying.takeIf {
                if (!DownloadReasons.retriesOnce(reason)) return@takeIf false
                val jobState = try {
                    queue.job(id)?.state
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                jobState != null && jobState != DownloadJobState.FAILED
            }
            else -> null
        }
        if (wait != null) {
            _state.update { it.copy(queueWait = wait) }
            return
        }
        val waitsForYou = reason is DownloadReason.NeedsCheck ||
            (reason is DownloadReason.Failed && reason.problem == DownloadReason.Problem.SOULSEEK_NOT_CONNECTED)
        if (waitsForYou) needsYou += id else followed.forget(id)
        clearProgress(f)
        when (f.kind) {
            DownloadJobKind.YOUTUBE -> youTubeFailed(failure)
            DownloadJobKind.DIRECT_FLAC -> fail(failure, validating = true)
            else -> fail(failure, failedSource = sourceOf(f.kind))
        }
    }

    private fun onCancelled(id: Long, f: Followed) {
        followed.forget(id)
        needsYou.remove(id)
        clearProgress(f)
        _state.update {
            it.copy(
                message = when (f.kind) {
                    DownloadJobKind.SOULSEEK -> "Soulseek download cancelled."
                    DownloadJobKind.ATMOS -> "Dolby Atmos download cancelled."
                    DownloadJobKind.YOUTUBE, DownloadJobKind.DIRECT_FLAC -> "Download cancelled."
                    DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS -> "SpotiFLAC download cancelled."
                },
            )
        }
    }

    /** The page's songs still in the queue from an earlier visit: shown again where they were. */
    private suspend fun reattach() {
        val jobs = try {
            queue.jobs.first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        for (job in GetMusicRequests.reattach(jobs)) {
            val f = Followed(job.kind, job.format, job.title)
            // Something asked for since this page opened has the place.
            if (slots.containsKey(f.slot)) continue
            followed.follow(job.id, f)
            slots[f.slot] = job.id
            if (f.slot == GetMusicRequests.Slot.LOSSLESS && job.track.title.isNotBlank()) {
                lastSpotiFlacTrack = job.track
                _state.update { it.copy(identifiedTrack = it.identifiedTrack ?: job.track) }
            }
            if (job.state == DownloadJobState.NEEDS_YOU) {
                needsYou += job.id
                showWaitingForYou(job, f)
            } else {
                showStarting(f)
                val wait = when (job.reason) {
                    DownloadWaits.SLOWED -> QueueWait.Slowed(job.provider, job.notBefore).takeIf { it.untilMs > System.currentTimeMillis() }
                    DownloadWaits.OFFLINE -> QueueWait.Offline
                    else -> null
                }
                if (wait != null) _state.update { it.copy(queueWait = wait) }
                queue.live.value[job.id]?.let { onStep(job.id, f, it) }
            }
        }
    }

    /** A song that waits for a check or for Soulseek, as the page shows it after a failure of that kind. */
    private fun showWaitingForYou(job: DownloadJob, f: Followed) {
        if (job.reason == DownloadWaits.VERIFY) {
            _state.update {
                it.copy(
                    error = "${providerDisplayName(job.provider.orEmpty()).ifBlank { "The source" }} needs a quick check before ${job.title} can download.",
                    failedDownloadSource = DownloadSource.SPOTIFLAC,
                    failureNeedsCheck = true,
                    spotiFlacVerificationProvider = job.provider,
                    spotiFlacVerificationUrl = job.message,
                )
            }
        } else {
            _state.update {
                it.copy(
                    error = job.message ?: "Connect to Soulseek; Harmony carries on with ${job.title} once it is connected.",
                    failedDownloadSource = sourceOf(f.kind),
                    failureNeedsCheck = false,
                )
            }
        }
    }

    /** The followed songs that wait for a lossless source's check. */
    private fun waitingForCheck(): List<Long> =
        needsYou.filter { followed.tag(it)?.slot == GetMusicRequests.Slot.LOSSLESS }

    /** After a check: [ids] show as under way again, and every song that waited for a check is queued again. */
    private fun resumeAfterCheck(ids: List<Long>) {
        ids.forEach { id ->
            needsYou.remove(id)
            followed.tag(id)?.let(::showStarting)
        }
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.DOWNLOADS)
        viewModelScope.launch { withContext(NonCancellable) { queue.resume(DownloadWaits.VERIFY) } }
    }

    private fun retryJob(id: Long) {
        val f = followed.tag(id) ?: return
        needsYou.remove(id)
        showStarting(f)
        viewModelScope.launch { withContext(NonCancellable) { queue.retry(id) } }
    }

    /** Stops the song shown in [slot]: the queue stops its transfer and tidies its files. */
    private fun cancelSlot(slot: GetMusicRequests.Slot) {
        // Invalidate any in-flight enqueueAndFollow for this slot even before its DB id is known.
        slotTokens[slot] = ++nextSlotToken
        val id = slots.remove(slot) ?: return
        followed.forget(id)
        needsYou.remove(id)
        viewModelScope.launch { withContext(NonCancellable) { queue.cancel(id) } }
    }

    /** [f]'s part of the page as a download under way. */
    private fun showStarting(f: Followed) {
        _state.update {
            val base = it.copy(
                error = null,
                errorDetails = null,
                failedDownloadSource = null,
                failureNeedsCheck = false,
                queueWait = null,
                ownedSong = null,
            )
            when (f.slot) {
                GetMusicRequests.Slot.LOSSLESS -> base.copy(
                    isSpotiFlacDownloading = true,
                    isSpotiFlacQualityChecking = false,
                    spotiFlacTransfer = it.spotiFlacTransfer?.takeIf { t -> t.stage != SpotiFlacStage.COMPLETED }
                        ?: SpotiFlacTransferProgress(SpotiFlacStage.PREPARING),
                )
                GetMusicRequests.Slot.SOULSEEK -> base.copy(soulseekDownloadingId = it.soulseekDownloadingId ?: QUEUED_PEER)
                GetMusicRequests.Slot.YOUTUBE -> base.copy(isConverting = true, conversionStatus = "Starting yt-dlp + FFmpeg…")
                GetMusicRequests.Slot.DIRECT_FLAC -> base.copy(isValidating = true)
            }
        }
    }

    /** [f]'s part of the page with nothing under way. */
    private fun clearProgress(f: Followed) {
        _state.update {
            when (f.slot) {
                GetMusicRequests.Slot.LOSSLESS -> it.copy(isSpotiFlacDownloading = false, isSpotiFlacQualityChecking = false, spotiFlacTransfer = null)
                GetMusicRequests.Slot.SOULSEEK -> it.copy(soulseekDownloadingId = null, soulseekSourceAttempt = 0, soulseekSourceTotal = 0)
                GetMusicRequests.Slot.YOUTUBE, GetMusicRequests.Slot.DIRECT_FLAC -> it.copy(isConverting = false, isValidating = false)
            }.copy(queueWait = null)
        }
    }

    private fun sourceOf(kind: DownloadJobKind): DownloadSource? = when (kind) {
        DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS, DownloadJobKind.ATMOS -> DownloadSource.SPOTIFLAC
        DownloadJobKind.SOULSEEK -> DownloadSource.SOULSEEK
        DownloadJobKind.YOUTUBE -> DownloadSource.YTCONVERTER
        DownloadJobKind.DIRECT_FLAC -> null
    }

    override fun onCleared() {
        // The queue's worker carries on with what this page asked for (problem 1),
        // with its own notification. Only this page's banner, made from its own
        // state, goes with it.
        statusCenter.clear()
        super.onCleared()
    }

    companion object {
        private const val KEY_SPOTIFLAC_OUTPUT_FORMAT = "spotiflac_output_format"
        private const val KEY_DOLBY_ATMOS_MODE = "spotiflac_dolby_atmos_mode"
        /** Primary provider in the existing isolated SpotiFLAC route. */
        private const val SPOTIFLAC_PREFLIGHT_PROVIDER = "tidal-web"
        /** Grace period before a gap in activity counts as a finished download. */
        private const val COMPLETION_SETTLE_MS = 900L
        /** Wait after the last keystroke before running live search + Atmos detection. */
        private const val LIVE_SEARCH_DEBOUNCE_MS = 1_100L
        private const val LIVE_SEARCH_MIN_CHARS = 4
        /** A Soulseek song in the queue whose peer is not chosen yet. */
        private const val QUEUED_PEER = "queued"
    }
}

/**
 * Reduces the Downloads screen's full state to the one line a banner shows,
 * or null when nothing is running.
 *
 * Order matters: SpotiFLAC and Soulseek are checked before the plain file
 * download because a SpotiFLAC transfer also populates `download` during its
 * fetch stage, and the richer stage label is the more useful of the two.
 */
internal fun DownloadsViewModel.State.toActiveDownload(): ActiveDownload? {
    // displayName already falls back through artist/title/sourceTitle.
    val trackTitle = identifiedTrack?.displayName

    spotiFlacTransfer?.let { transfer ->
        if (!isSpotiFlacDownloading && transfer.stage == SpotiFlacStage.COMPLETED) return@let
        return ActiveDownload(
            title = trackTitle ?: "Track",
            source = "SpotiFLAC",
            detail = transfer.detail?.takeIf { it.isNotBlank() } ?: transfer.stage.label,
            fraction = transfer.fraction,
        )
    }

    // Soulseek deliberately KEEPS its transfer object after the download ends,
    // rewriting the status to "Complete · … saved and checked" so the Downloads
    // screen can still show the result. So a non-null transfer does not mean a
    // running download — reading it that way pinned the banner at 100% forever.
    // `soulseekDownloadingId` is the field the ViewModel actually clears when
    // the transfer finishes, so that is the signal to gate on.
    if (soulseekDownloadingId != null) {
        val transfer = soulseekTransfer
        if (transfer != null) {
            val queueDetail = transfer.queuePlace?.let { "Queue position $it" }
            return ActiveDownload(
                // The Soulseek filename is the honest label here; it is what
                // the peer is actually sending, which may differ from the
                // search text.
                title = transfer.filename.substringAfterLast('\\').substringAfterLast('/')
                    .ifBlank { trackTitle ?: "Track" },
                source = "Soulseek",
                detail = queueDetail ?: transfer.status.takeIf { it.isNotBlank() },
                fraction = transfer.fraction,
            )
        }
        // A peer has been chosen but no bytes have been reported yet. The
        // chosen candidate still names the file, which beats a generic label.
        val pending = soulseekResults.firstOrNull { it.id == soulseekDownloadingId }
        return ActiveDownload(
            title = pending?.filename?.substringAfterLast('\\')?.substringAfterLast('/')
                ?.takeIf { it.isNotBlank() }
                ?: trackTitle
                ?: "Track",
            source = "Soulseek",
            detail = "Connecting to peer…",
        )
    }

    download?.let { progress ->
        if (progress.status != HarmonyDownloadStatus.RUNNING &&
            progress.status != HarmonyDownloadStatus.PENDING
        ) {
            return null
        }
        return ActiveDownload(
            title = trackTitle ?: "Track",
            source = "Download",
            detail = if (progress.status == HarmonyDownloadStatus.PENDING) "Starting…" else null,
            fraction = progress.fraction,
        )
    }

    if (isConverting) {
        return ActiveDownload(
            title = trackTitle ?: "Track",
            source = "Download",
            detail = conversionStatus.takeIf { it.isNotBlank() } ?: "Converting…",
            fraction = conversionProgress.takeIf { it > 0f },
        )
    }
    return null
}
