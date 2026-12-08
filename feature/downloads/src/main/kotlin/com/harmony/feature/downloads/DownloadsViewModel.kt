package com.harmony.feature.downloads

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.database.dao.DownloadRecordDao
import com.harmony.domain.analysis.model.SpectralReport
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.harmony.core.datastore.SettingsRepository
import com.harmony.feature.downloads.queue.SongDownloader
import com.harmony.feature.downloads.queue.SoulseekPick
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: MusicDownloadRepository,
    private val songs: SongDownloader,
    private val soulseekClient: SoulseekClient,
    private val spotiFlacEngine: SpotiFlacDownloadEngine,
    private val dolby: DolbyCompanionDownloads,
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
        val usingCustomDownloadFolder: Boolean = false,
        val soulseekUsername: String = "",
        val soulseekPassword: String = "",
        val soulseekConnection: SoulseekConnectionState = SoulseekConnectionState(),
        val soulseekSharedFolder: SoulseekSharedFolder? = null,
        val isIndexingShare: Boolean = false,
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
    )

    private val spotiFlacUiPrefs = context.getSharedPreferences("harmony_spotiflac_ui", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        State(
            downloadFolderLabel = repository.downloadFolderLabel(),
            usingCustomDownloadFolder = repository.hasCustomDownloadFolder(),
            soulseekUsername = soulseekClient.savedUsername(),
            soulseekConnection = soulseekClient.connectionState.value,
            soulseekSharedFolder = soulseekClient.sharedFolder.value,
            preferredDownloadSource = repository.lastDownloadSource(),
            selectedDownloadSource = repository.lastDownloadSource(),
            spotiFlacOutputFormat = SpotiFlacOutputFormat.fromName(
                spotiFlacUiPrefs.getString(KEY_SPOTIFLAC_OUTPUT_FORMAT, null),
            ),
            phonePlaysDolby = dolby.phonePlaysAtmos(),
            dolbyAtmosMode = dolby.phonePlaysAtmos() && spotiFlacUiPrefs.getBoolean(KEY_DOLBY_ATMOS_MODE, false),
        )
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private var soulseekDownloadJob: Job? = null
    private var spotiFlacDownloadJob: Job? = null
    private var lastSoulseekCandidate: SoulseekSearchCandidate? = null
    private var lastSpotiFlacTrack: IdentifiedTrack? = null
    private var pendingDownload: PendingDownload? = null
    private var verificationBrowserWasOpened = false

    private sealed interface PendingDownload {
        data class Identified(val track: IdentifiedTrack) : PendingDownload
        data class SoulseekCandidate(val candidate: com.harmony.feature.downloads.SoulseekSearchCandidate) : PendingDownload
    }

    init {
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
            soulseekClient.sharedFolder.collect { folder ->
                _state.update { it.copy(soulseekSharedFolder = folder) }
            }
        }
        viewModelScope.launch {
            soulseekClient.indexingShare.collect { indexing ->
                _state.update { it.copy(isIndexingShare = indexing) }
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
                            val source = runCatching { DownloadSource.valueOf(record.source) }.getOrNull()
                                ?: return@mapNotNull null
                            DownloadHistoryItem(
                                title = record.title,
                                artist = record.artist,
                                source = source,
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
                if (spotiFlacEngine.pendingVerificationOwner()?.let { it != SpotiFlacRequestOwner.DOWNLOADS } == true) return@collect
                handleSpotiFlacVerificationResult(result)
            }
        }
        // A source (Tidal, usually) asked for a check while another one delivered a
        // song: show the check, or that source stays unused.
        viewModelScope.launch {
            spotiFlacEngine.setAsideVerification.collect { challenge ->
                if (challenge != null) applyVerificationChallenge(challenge)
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
        repository.rememberDownloadSource(source)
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
     * SpotiFLAC verification gate. The official v4.9.5
     * getExtensionPendingAuthJSON path bootstraps the provider signed-session
     * challenge when one is required. Metadata search is public and remains
     * available while this check runs; the provider session is required only
     * when the user starts a download.
     */
    fun prepareSpotiFlacVerification() {
        val current = _state.value
        if (current.preferredDownloadSource != DownloadSource.SPOTIFLAC) return
        if (current.isCheckingSpotiFlacVerification) return

        // Claim the check synchronously so screen recreation + callback routing
        // cannot start two signed-session preflights at the same time.
        _state.update { state ->
            state.copy(
                spotiFlacPreflightReady = false,
                isCheckingSpotiFlacVerification = true,
                spotiFlacVerificationProvider = SPOTIFLAC_PREFLIGHT_PROVIDER,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                message = "Checking ${providerDisplayName(SPOTIFLAC_PREFLIGHT_PROVIDER)} verification for downloading…",
            )
        }
        viewModelScope.launch {
            try {
                val challenge = spotiFlacEngine.getVerificationChallenge(SPOTIFLAC_PREFLIGHT_PROVIDER)
                applyVerificationChallenge(challenge)
                val ready = challenge.authenticated || !challenge.pending
                // Tidal needs no check: ask the other sources too, so a check any of them
                // wants (Qobuz's, Amazon's) is shown before the download, not after it.
                val other = if (ready) firstOtherCheck() else null
                if (other != null) {
                    applyVerificationChallenge(other)
                    _state.update { state ->
                        state.copy(
                            spotiFlacPreflightReady = true,
                            isCheckingSpotiFlacVerification = false,
                            error = null,
                            message = "${providerDisplayName(other.providerId)} wants a check before it can be used. Tidal is ready.",
                        )
                    }
                    return@launch
                }
                _state.update { state ->
                    state.copy(
                        spotiFlacPreflightReady = ready,
                        isCheckingSpotiFlacVerification = false,
                        error = null,
                        message = when {
                            challenge.authenticated -> "${providerDisplayName(challenge.providerId)} verification is complete. Downloads are ready."
                            challenge.pending && challenge.verificationUrl != null -> "${providerDisplayName(challenge.providerId)} verification is still pending for downloads. You can search metadata now."
                            challenge.pending -> "${providerDisplayName(challenge.providerId)} verification is required only before downloading. Metadata search remains available."
                            else -> "${providerDisplayName(challenge.providerId)} does not currently require interactive verification. Downloads are ready."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                throw cancelled
            } catch (t: Throwable) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false, spotiFlacPreflightReady = false) }
                fail(t, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    /**
     * The first source after Tidal that wants a check, preferring one with a page to
     * open; null when none does. A source that cannot be asked is skipped.
     */
    private suspend fun firstOtherCheck(): SpotiFlacVerificationChallenge? {
        val pending = spotiFlacEngine.downloadSources()
            .filterNot { it.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true) }
            .mapNotNull { provider ->
                try {
                    spotiFlacEngine.getVerificationChallenge(provider).takeIf { it.pending && !it.authenticated }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        return pending.firstOrNull { it.verificationUrl != null } ?: pending.firstOrNull()
    }

    fun providerVerificationOpened() {
        val provider = _state.value.spotiFlacVerificationProvider.orEmpty()
        verificationBrowserWasOpened = true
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
     * custom-scheme callback. Recheck once when the Downloads screen resumes;
     * the real signed callback still remains the authoritative completion path.
     */
    fun downloadsHostResumed() {
        if (!verificationBrowserWasOpened) return
        verificationBrowserWasOpened = false
        viewModelScope.launch {
            // Let the browser finish its Activity transition and let an
            // onNewIntent callback, when present, enter the engine first.
            delay(350)
            if (!_state.value.isCheckingSpotiFlacVerification &&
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

        _state.update { current ->
            val provider = result.providerId.ifBlank { current.spotiFlacVerificationProvider.orEmpty() }
            current.copy(
                isCheckingSpotiFlacVerification = false,
                spotiFlacVerificationProvider = provider.ifBlank { current.spotiFlacVerificationProvider },
                spotiFlacPreflightReady = current.spotiFlacPreflightReady ||
                    provider.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true),
                spotiFlacVerificationChallenge = current.spotiFlacVerificationChallenge?.let { challenge ->
                    if (challenge.providerId.equals(provider, ignoreCase = true)) {
                        challenge.copy(authenticated = true, pending = false)
                    } else {
                        challenge
                    }
                },
                message = result.message,
            )
        }

        // Only the workflow that initiated this provider challenge may resume
        // its track. Playlist Transfer has its own ordered queue and attaching
        // one of its files here would lose the playlist position.
        val track = spotiFlacEngine.pendingVerificationTrack(SpotiFlacRequestOwner.DOWNLOADS)
        if (track != null && !_state.value.isSpotiFlacDownloading) {
            lastSpotiFlacTrack = track
            _state.update { current ->
                current.copy(
                    identifiedTrack = current.identifiedTrack ?: track,
                    message = "Provider verification completed. Resuming the pending SpotiFLAC track…",
                )
            }
            startSpotiFlacDownload(track)
        } else if (track == null) {
            _state.update { current ->
                current.copy(
                    spotiFlacPreflightReady = true,
                    message = "Provider verification completed. Metadata search is now unlocked.",
                )
            }
            // Another source may want its own check: show it now rather than after a download.
            viewModelScope.launch {
                val next = runCatching { firstOtherCheck() }.getOrNull()
                    ?.takeUnless { it.providerId.equals(result.providerId, ignoreCase = true) }
                if (next != null && !_state.value.isSpotiFlacDownloading) applyVerificationChallenge(next)
            }
        }
    }

    fun refreshProviderVerification() {
        val provider = _state.value.spotiFlacVerificationProvider ?: return
        if (_state.value.isCheckingSpotiFlacVerification) return
        viewModelScope.launch {
            _state.update { it.copy(isCheckingSpotiFlacVerification = true, message = "Refreshing provider verification state…") }
            try {
                val challenge = spotiFlacEngine.getVerificationChallenge(provider)
                applyVerificationChallenge(challenge)
                _state.update { current ->
                    val preflightProvider = provider.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true)
                    val ready = challenge.authenticated || !challenge.pending
                    current.copy(
                        isCheckingSpotiFlacVerification = false,
                        spotiFlacPreflightReady = if (preflightProvider) ready else current.spotiFlacPreflightReady,
                        message = when {
                            challenge.authenticated && preflightProvider -> "${providerDisplayName(provider)} verification is complete. Downloads are ready."
                            challenge.authenticated -> "${providerDisplayName(provider)} verification is complete. Tap Check & continue."
                            challenge.verificationUrl != null -> "Verification challenge refreshed. Open the provider page and complete it."
                            challenge.pending -> "The provider still has a pending verification request."
                            preflightProvider -> "No interactive verification is required right now. Downloads are ready."
                            else -> "No pending verification request is currently exposed. You can continue the current SpotiFLAC flow."
                        },
                    )
                }
            } catch (t: Throwable) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false, message = null) }
                fail(t, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    fun checkProviderVerificationAndRetry() {
        val provider = _state.value.spotiFlacVerificationProvider ?: return
        if (_state.value.isCheckingSpotiFlacVerification) return
        viewModelScope.launch {
            _state.update { it.copy(isCheckingSpotiFlacVerification = true, message = "Checking ${providerDisplayName(provider)} verification…") }
            try {
                val challenge = spotiFlacEngine.getVerificationChallenge(provider)
                applyVerificationChallenge(challenge)
                _state.update { current -> current.copy(isCheckingSpotiFlacVerification = false) }
                if (challenge.authenticated || !challenge.pending) {
                    val preflightProvider = provider.equals(SPOTIFLAC_PREFLIGHT_PROVIDER, ignoreCase = true)
                    val track = spotiFlacEngine.pendingVerificationTrack(SpotiFlacRequestOwner.DOWNLOADS)
                    _state.update { current ->
                        current.copy(
                            spotiFlacPreflightReady = if (preflightProvider) true else current.spotiFlacPreflightReady,
                            message = if (track != null) {
                                "Provider verification is ready. Retrying SpotiFLAC…"
                            } else {
                                "Provider verification is ready. Downloads are unlocked."
                            },
                        )
                    }
                    track?.let {
                        lastSpotiFlacTrack = it
                        startSpotiFlacDownload(it)
                    }
                } else {
                    _state.update {
                        it.copy(
                            message = if (challenge.verificationUrl != null) {
                                "Verification is still pending. Reopen Verify ${providerDisplayName(provider)}; Android should return the signed callback to Harmony automatically when the provider finishes."
                            } else {
                                "Verification is still pending and no browser challenge is currently exposed. Refresh the challenge and try again."
                            },
                        )
                    }
                }
            } catch (t: Throwable) {
                _state.update { it.copy(isCheckingSpotiFlacVerification = false) }
                fail(t, failedSource = DownloadSource.SPOTIFLAC)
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
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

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

    fun selectDownloadFolder(uri: Uri) {
        runCatching { repository.selectDownloadFolder(uri) }
            .onSuccess {
                _state.update {
                    it.copy(
                        downloadFolderLabel = repository.downloadFolderLabel(),
                        usingCustomDownloadFolder = true,
                        message = "Download folder changed to ${repository.downloadFolderLabel()}.",
                        error = null,
                        errorDetails = null,
                    )
                }
            }
            .onFailure { fail(it) }
    }

    fun useDefaultDownloadFolder() {
        repository.useDefaultDownloadFolder()
        _state.update {
            it.copy(
                downloadFolderLabel = repository.downloadFolderLabel(),
                usingCustomDownloadFolder = false,
                message = "Downloads will use Music/Harmony/Downloads.",
                error = null,
                errorDetails = null,
            )
        }
    }

    fun setSoulseekUsername(value: String) {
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
        spotiFlacUiPrefs.edit().putString(KEY_SPOTIFLAC_OUTPUT_FORMAT, format.name).putBoolean(KEY_DOLBY_ATMOS_MODE, false).apply()
    }

    /** Save as Dolby Atmos: its own request, made only when chosen here. */
    fun selectDolbyAtmosMode() {
        if (_state.value.isSpotiFlacDownloading || !_state.value.phonePlaysDolby) return
        _state.update {
            it.copy(
                dolbyAtmosMode = true,
                report = null,
                error = null,
                errorDetails = null,
                message = "Downloads will save only the Dolby Atmos file, with no FLAC. A song with no Atmos version saves nothing.",
            )
        }
        spotiFlacUiPrefs.edit().putBoolean(KEY_DOLBY_ATMOS_MODE, true).apply()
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
            } catch (t: Throwable) {
                fail(t)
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

    /**
     * Called once the system folder picker returns a tree.
     *
     * The persistable grant must be taken here, before anything else touches
     * the URI: it is only valid to take from the exact Intent the picker
     * returned, and without it the grant dies with the Activity — the share
     * would stop working on the next app start with no visible cause.
     */
    fun setSharedFolder(treeUri: Uri) {
        viewModelScope.launch {
            val taken = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            if (taken.isFailure) {
                _state.update { it.copy(error = "Couldn't keep access to that folder. Try another one.") }
                return@launch
            }
            soulseekClient.setSharedFolder(treeUri, SoulseekShareIndexer.treeDisplayName(treeUri))
        }
    }

    fun refreshSharedFolder() {
        soulseekClient.refreshSharedFolder()
    }

    fun clearSharedFolder() {
        soulseekClient.clearSharedFolder()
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
            } catch (t: Throwable) {
                _state.update { it.copy(isSoulseekSearching = false) }
                fail(t)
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
        soulseekDownloadJob = viewModelScope.launch {
            try {
                val identified = _state.value.identifiedTrack
                val saved = songs.soulseek(
                    results = current.soulseekResults,
                    chosen = candidate,
                    record = SongDownloader.RecordAs(title = identified?.title, artist = identified?.artist.orEmpty()),
                    inspect = true,
                    onStep = ::showSoulseekStep,
                )
                applyInspection(saved, DownloadSource.SOULSEEK)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _state.update { it.copy(soulseekDownloadingId = null, failedDownloadSource = DownloadSource.SOULSEEK) }
                fail(t, failedSource = DownloadSource.SOULSEEK)
            }
        }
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
        spotiFlacDownloadJob = viewModelScope.launch {
            try {
                val saved = songs.spotiFlac(track, requestedFormat, inspect = true) { step ->
                    showSpotiFlacStep(step, requestedFormat)
                }
                applyInspection(saved, DownloadSource.SPOTIFLAC)
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(
                        isSpotiFlacDownloading = false,
                        isSpotiFlacQualityChecking = false,
                        spotiFlacTransfer = null,
                        message = "SpotiFLAC download cancelled.",
                    )
                }
            } catch (t: Throwable) {
                _state.update { it.copy(isSpotiFlacDownloading = false, isSpotiFlacQualityChecking = false, spotiFlacTransfer = null) }
                fail(t, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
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
                // The download started by clearing the last check; one still waiting comes back.
                spotiFlacEngine.setAsideVerification.value?.let(::applyVerificationChallenge)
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
        spotiFlacDownloadJob = viewModelScope.launch {
            try {
                val song = songs.atmos(track) { step ->
                    if (step is SongDownloader.Step.Engine) {
                        _state.update { it.copy(spotiFlacTransfer = step.progress, message = step.progress.detail ?: step.progress.stage.label) }
                    }
                }
                val from = when (song.provider) {
                    "tidal-web", "tidal" -> "Tidal"
                    "amazon" -> "Amazon"
                    null, "" -> "the source"
                    else -> song.provider
                }
                val channels = song.atmosChannels?.let { " · $it channels" }.orEmpty()
                // The download started by clearing the last check; one still waiting comes back.
                spotiFlacEngine.setAsideVerification.value?.let(::applyVerificationChallenge)
                _state.update {
                    it.copy(
                        isSpotiFlacDownloading = false,
                        dolbyNote = "Dolby Atmos saved, from $from$channels. Only the Atmos file was kept.",
                        dolbyKept = true,
                        spotiFlacTransfer = (it.spotiFlacTransfer ?: SpotiFlacTransferProgress(SpotiFlacStage.COMPLETED)).copy(
                            stage = SpotiFlacStage.COMPLETED,
                            fraction = 1f,
                            provider = song.provider,
                            detail = "Complete · Dolby Atmos saved",
                        ),
                        message = "Dolby Atmos saved to ${it.downloadFolderLabel}. It is ready for the library scanner.",
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(
                        isSpotiFlacDownloading = false,
                        isSpotiFlacQualityChecking = false,
                        spotiFlacTransfer = null,
                        message = "Dolby Atmos download cancelled.",
                    )
                }
            } catch (t: Throwable) {
                _state.update { it.copy(isSpotiFlacDownloading = false, isSpotiFlacQualityChecking = false, spotiFlacTransfer = null) }
                fail(t, failedSource = DownloadSource.SPOTIFLAC)
            }
        }
    }

    fun cancelSpotiFlacDownload() {
        spotiFlacEngine.cancelCurrentDownload()
        spotiFlacDownloadJob?.cancel()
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
        soulseekClient.cancelActiveDownload()
        soulseekDownloadJob?.cancel()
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

    private fun searchSpotiFlac() {
        val current = _state.value
        if (current.isIdentifying) return
        _state.update {
            it.copy(
                isIdentifying = true,
                identifiedTrack = null,
                spotiFlacSearchResults = emptyList(),
                selectedSpotiFlacMetadataId = null,
                spotiFlacTransfer = null,
                isSpotiFlacQualityChecking = false,
                report = null,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                failedDownloadSource = null,
                message = "Searching real track metadata…",
            )
        }
        viewModelScope.launch {
            try {
                val results = repository.searchSpotiFlacTracks(current.query)
                _state.update {
                    it.copy(
                        isIdentifying = false,
                        spotiFlacSearchResults = results,
                        identifiedTrack = null,
                        message = if (results.isEmpty()) {
                            "No close match on Tidal (SpotiFLAC), Deezer or Apple Music. Check the spelling, or try \"artist - song\" or just the song title."
                        } else {
                            "Found ${results.size} verified metadata match${if (results.size == 1) "" else "es"}. Select the correct track before downloading."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isIdentifying = false) }
                throw cancelled
            } catch (t: Throwable) {
                _state.update { it.copy(isIdentifying = false, spotiFlacSearchResults = emptyList()) }
                fail(t, identifying = true)
            }
        }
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
        if (_state.value.isIdentifying || _state.value.isSpotiFlacDownloading) return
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
        viewModelScope.launch {
            try {
                val track = repository.resolveSpotiFlacTrack(candidate)
                _state.update {
                    it.copy(
                        isIdentifying = false,
                        identifiedTrack = track,
                        selectedSpotiFlacMetadataId = candidate.metadataId,
                        message = buildString {
                            append("Track verified")
                            track.isrc?.let { code -> append(" · ISRC $code") }
                            append(if (thenDownload) ". Starting the download." else ". Press Download below to start the lossless-provider download.")
                        },
                    )
                }
                if (thenDownload && _state.value.selectedSpotiFlacMetadataId == candidate.metadataId) {
                    requestDownloadForIdentifiedTrack()
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isIdentifying = false) }
                throw cancelled
            } catch (t: Throwable) {
                _state.update { it.copy(isIdentifying = false, identifiedTrack = null) }
                fail(t, identifying = true)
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
        _state.update {
            it.copy(
                query = value,
                soulseekQuery = if (it.preferredDownloadSource == DownloadSource.SOULSEEK) value else it.soulseekQuery,
                error = null,
                errorDetails = null,
                showErrorDetails = false,
                canRetryYouTube = false,
                failedDownloadSource = null,
                message = null,
                spotiFlacSearchResults = if (value != it.query) emptyList() else it.spotiFlacSearchResults,
                selectedSpotiFlacMetadataId = if (value != it.query) null else it.selectedSpotiFlacMetadataId,
                identifiedTrack = if (value != it.query) null else it.identifiedTrack,
                report = if (value != it.query) null else it.report,
            )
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
            runCatching { repository.identify(_state.value.query) }
                .onSuccess { track ->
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
                }
                .onFailure { fail(it, identifying = true) }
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

        viewModelScope.launch {
            try {
                val identified = _state.value.identifiedTrack
                val saved = songs.youTube(
                    url = _state.value.query,
                    baseName = identified?.displayName ?: "Harmony download",
                    // The oEmbed title when the link was identified; else the saved file's name.
                    record = SongDownloader.RecordAs(title = identified?.title, artist = identified?.artist.orEmpty()),
                ) { step ->
                    when (step) {
                        is SongDownloader.Step.Converting -> _state.update {
                            it.copy(conversionProgress = step.percent, conversionStatus = step.line.take(120))
                        }
                        is SongDownloader.Step.Inspecting -> _state.update {
                            it.copy(
                                isConverting = false,
                                conversionProgress = 100f,
                                conversionStatus = "Saved ${step.displayName}",
                                message = "Running Harmony's spectral check…",
                            )
                        }
                        else -> Unit
                    }
                }
                applyInspection(saved, DownloadSource.YTCONVERTER, convertedFromYouTube = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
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
                        message = null,
                    )
                }
            }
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

        viewModelScope.launch {
            try {
                val saved = songs.directFlac(
                    url = _state.value.directFlacUrl,
                    fallbackName = _state.value.identifiedTrack?.displayName ?: "Harmony download",
                    inspect = true,
                ) { step ->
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
                            it.copy(conversionProgress = step.percent, conversionStatus = step.line.take(120))
                        }
                        is SongDownloader.Step.Inspecting -> _state.update {
                            it.copy(
                                isConverting = false,
                                conversionProgress = 100f,
                                conversionStatus = "Saved ${step.displayName}",
                                message = "Running Harmony's spectral check…",
                            )
                        }
                        else -> Unit
                    }
                }
                applyInspection(saved, source = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                fail(t, validating = true)
            }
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
                        detail = "Complete · ${fileName.substringAfterLast('.', "audio").uppercase()} saved and checked",
                    )
                } else {
                    it.spotiFlacTransfer
                },
                soulseekTransfer = if (source == DownloadSource.SOULSEEK) {
                    it.soulseekTransfer?.let { transfer ->
                        transfer.copy(
                            status = "Complete · ${
                                fileName.substringAfterLast('.', "audio").uppercase()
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

    override fun onCleared() {
        // viewModelScope is cancelled here, which kills any transfer in
        // flight. Leaving an "active download" banner up afterwards would be
        // advertising a download that no longer exists.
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
