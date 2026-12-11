package com.harmony.feature.downloads

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.datastore.SettingsRepository
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaylistRepository
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobRepository
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadQueueRunner
import com.harmony.feature.downloads.queue.DownloadWaits
import com.harmony.feature.downloads.queue.SongDownloader
import com.harmony.feature.downloads.queue.SpotifyGroupPayload
import com.harmony.feature.downloads.queue.SpotifyImportGroups
import com.harmony.feature.downloads.queue.toIdentifiedTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SpotifyPlaylistTransferState(
    val clientId: String = "",
    val connected: Boolean = false,
    val playlistLink: String = "",
    val playlists: List<SpotifyPlaylistSummary> = emptyList(),
    val selectedPlaylist: SpotifyPlaylistSummary? = null,
    val tracks: List<PlaylistTransferTrack> = emptyList(),
    val isLoadingPlaylists: Boolean = false,
    val isImportingPlaylist: Boolean = false,
    val source: DownloadSource = DownloadSource.SPOTIFLAC,
    val spotiFlacOutputFormat: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_LOSSLESS,
    val soulseekFormatPreference: SoulseekFormatPreference = SoulseekFormatPreference.FLAC_ONLY,
    val soulseekConnection: SoulseekConnectionState = SoulseekConnectionState(),
    val isTransferring: Boolean = false,
    val showTransferConfirmation: Boolean = false,
    val currentTrackKey: String? = null,
    val activeDetail: String? = null,
    val activeProgress: Float? = null,
    val completedDownloads: Int = 0,
    val attemptedDownloads: Int = 0,
    val pausedForVerification: Boolean = false,
    val isCheckingVerification: Boolean = false,
    val verificationChallenge: SpotiFlacVerificationChallenge? = null,
    val resultPlaylistId: Long? = null,
    val message: String? = null,
    val error: String? = null,
    /** A playlist still downloading in the queue while another (or none) is on the page. */
    val backgroundImport: BackgroundImport? = null,
) {
    val localMatchCount: Int get() = tracks.count { it.localSongId != null }
    val missingCount: Int get() = tracks.count { it.localSongId == null }
    val selectedMissingCount: Int get() = tracks.count { it.localSongId == null && it.selected }
    val failedCount: Int get() = tracks.count { it.status == PlaylistTransferTrackStatus.FAILED }
}

/** A Spotify import the queue carries on with, seen from the playlist list. */
data class BackgroundImport(
    val name: String,
    val spotifyPlaylistId: String?,
    val done: Int,
    val total: Int,
    /** The playlist is made. */
    val finished: Boolean,
    val playlistId: Long?,
    /** The source that wants a check before the rest of the songs come; null: none. */
    val checkProvider: String?,
)

/**
 * The Spotify import. The missing songs go to the download queue as one group
 * (problem 1): they carry on after this page is gone, and the queue makes the
 * playlist when the last one ends (SpotifyPlaylistGroups). The page follows the
 * group, and finds it again when it is opened again.
 */
@HiltViewModel
class SpotifyPlaylistTransferViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val spotify: SpotifyPlaylistClient,
    private val libraryRepository: LibraryRepository,
    private val playlistRepository: PlaylistRepository,
    private val downloadRepository: MusicDownloadRepository,
    private val spotiFlacEngine: SpotiFlacDownloadEngine,
    private val soulseekClient: SoulseekClient,
    private val queue: DownloadJobRepository,
    private val settings: SettingsRepository,
    downloadStatusCenter: DownloadStatusCenter,
) : ViewModel() {
    private val statusCenter = downloadStatusCenter.forOwner()
    private val spotiFlacUiPrefs =
        context.getSharedPreferences(SPOTIFLAC_UI_PREFERENCES, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        SpotifyPlaylistTransferState(
            clientId = spotify.savedClientId(),
            connected = spotify.hasSession(),
            source = downloadRepository.lastDownloadSource(),
            spotiFlacOutputFormat = SpotiFlacOutputFormat.fromName(
                spotiFlacUiPrefs.getString(KEY_SPOTIFLAC_OUTPUT_FORMAT, null),
            ),
            soulseekConnection = soulseekClient.connectionState.value,
        ),
    )
    val state: StateFlow<SpotifyPlaylistTransferState> = _state.asStateFlow()

    private var transferJob: Job? = null

    /** The queue group this page follows: the selected playlist's, or one carrying on in the background. */
    private var followed: Long? = null
    private var followedKind: DownloadJobKind? = null
    private var watch: Job? = null
    private var latest: GroupSnapshot? = null

    private data class GroupSnapshot(
        val id: Long,
        val group: DownloadGroupEntity?,
        val jobs: List<DownloadJob>,
        val live: Map<Long, SongDownloader.Step>,
    )

    init {
        viewModelScope.launch {
            spotify.authorizationEvents.collect { event ->
                when (event) {
                    is SpotifyAuthorizationEvent.Connected -> {
                        _state.update { it.copy(connected = true, message = event.message, error = null) }
                        refreshPlaylists()
                    }
                    is SpotifyAuthorizationEvent.Failed -> {
                        _state.update { it.copy(error = event.message, message = null) }
                    }
                }
            }
        }
        viewModelScope.launch {
            spotiFlacEngine.verificationEvents.collect { result ->
                val ownerMatches = spotiFlacEngine.pendingVerificationOwner() ==
                    SpotiFlacRequestOwner.PLAYLIST_TRANSFER
                if (!ownerMatches && !_state.value.pausedForVerification) return@collect
                if (result.accepted) {
                    resumeAfterProviderVerification()
                } else if (_state.value.pausedForVerification) {
                    _state.update { it.copy(error = result.message, isCheckingVerification = false) }
                }
            }
        }
        viewModelScope.launch {
            soulseekClient.connectionState.collect { connection ->
                _state.update { it.copy(soulseekConnection = connection) }
            }
        }
        viewModelScope.launch {
            soulseekClient.transferProgress.collect { progress ->
                val current = _state.value
                if (progress == null || !current.isTransferring || followedKind != DownloadJobKind.SOULSEEK) {
                    return@collect
                }
                val remote = current.tracks
                    .firstOrNull { it.remote.stableKey == current.currentTrackKey }
                    ?.remote ?: return@collect
                val detail = progress.queuePlace?.let { "Queue position $it" } ?: progress.status
                _state.update { it.copy(activeDetail = detail, activeProgress = progress.fraction) }
                publishActive(remote.displayName, DownloadSource.SOULSEEK, detail, progress.fraction)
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
        // An import started earlier carries on in the queue: show it again.
        viewModelScope.launch {
            val running = queue.groups.first()
                .filter { it.kind == SpotifyGroupPayload.KIND && it.state == DownloadQueueRunner.GROUP_RUNNING }
                .maxByOrNull { it.createdAt } ?: return@launch
            if (followed == null) watchGroup(running.id)
        }
        if (spotify.hasSession()) refreshPlaylists()
    }

    fun setClientId(value: String) {
        val normalized = value.trim()
        if (_state.value.clientId != normalized) spotify.cancelAuthorization()
        _state.update { it.copy(clientId = normalized, error = null, message = null) }
    }

    fun createSpotifyAuthorizationUri(): Uri? = runCatching {
        spotify.createAuthorizationUri(_state.value.clientId)
    }.onSuccess {
        _state.update {
            it.copy(
                clientId = spotify.savedClientId(),
                error = null,
                message = "Finish signing in with Spotify in your browser. " +
                    "If Spotify shows an error, return here and tap Connection help.",
            )
        }
    }.onFailure { failure ->
        _state.update { it.copy(error = failure.message, message = null) }
    }.getOrNull()

    /** Offloads synchronous SharedPreferences.commit() in Spotify OAuth state setup onto Dispatchers.IO. */
    internal suspend fun prepareSpotifyAuthorizationUri(): Uri? = try {
        val clientId = _state.value.clientId
        val (uri, savedId) = withContext(Dispatchers.IO) {
            spotify.createAuthorizationUri(clientId) to spotify.savedClientId()
        }
        _state.update {
            it.copy(
                clientId = savedId,
                error = null,
                message = "Finish signing in with Spotify in your browser. " +
                    "If Spotify shows an error, return here and tap Connection help.",
            )
        }
        uri
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        _state.update { it.copy(error = failure.message, message = null) }
        null
    }

    fun showSpotifyConnectionHelp() {
        spotify.cancelAuthorization()
        _state.update {
            it.copy(
                message = null,
                error = "If Spotify says 'client_id: Invalid', it does not recognize the app ID. " +
                    "Open Developer Dashboard and copy Client ID from an active app's Settings / Basic Information. " +
                    "Replace the ID above and tap Connect. Harmony cannot generate or verify an app ID locally. " +
                    "For a redirect error, copy and save the exact Redirect URI shown below in that same Spotify app.",
            )
        }
    }

    fun spotifyBrowserLaunchFailed() {
        spotify.cancelAuthorization()
        _state.update {
            it.copy(error = "Harmony could not open a browser. Enable a browser and tap Connect again.", message = null)
        }
    }

    fun refreshPlaylists() {
        if (_state.value.isLoadingPlaylists) return
        _state.update { it.copy(isLoadingPlaylists = true, error = null) }
        viewModelScope.launch {
            try {
                val playlists = spotify.loadPlaylists()
                _state.update {
                    it.copy(
                        connected = true,
                        isLoadingPlaylists = false,
                        playlists = playlists,
                        message = if (playlists.isEmpty()) {
                            "Spotify returned no playlists for this account."
                        } else {
                            "Choose one of your Spotify playlists."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isLoadingPlaylists = false) }
                throw cancelled
            } catch (failure: Exception) {
                _state.update {
                    it.copy(
                        isLoadingPlaylists = false,
                        error = failure.message ?: "Spotify playlists could not be loaded.",
                    )
                }
            }
        }
    }

    fun disconnectSpotify() {
        val current = _state.value
        if (current.isTransferring || current.isCheckingVerification ||
            current.isLoadingPlaylists || current.isImportingPlaylist
        ) return
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        spotify.disconnect()
        _state.update {
            SpotifyPlaylistTransferState(
                clientId = it.clientId,
                source = it.source,
                soulseekFormatPreference = it.soulseekFormatPreference,
                soulseekConnection = it.soulseekConnection,
                message = "Spotify disconnected from Playlist Transfer.",
            )
        }
    }

    fun setPlaylistLink(value: String) {
        _state.update { it.copy(playlistLink = value, error = null) }
    }

    fun importPlaylistLink() {
        val id = SpotifyPlaylistClient.extractPlaylistId(_state.value.playlistLink)
        if (id == null) {
            _state.update { it.copy(error = "Paste a complete Spotify playlist link.") }
            return
        }
        importPlaylist(id)
    }

    fun importPlaylist(summary: SpotifyPlaylistSummary) {
        if (!summary.canImportItems) {
            _state.update {
                it.copy(
                    error = "Spotify currently allows item import only for playlists you own or collaborate on.",
                )
            }
            return
        }
        importPlaylist(summary.id)
    }

    private fun importPlaylist(playlistId: String) {
        if (_state.value.isImportingPlaylist || _state.value.isTransferring) return
        _state.update {
            it.copy(
                isImportingPlaylist = true,
                selectedPlaylist = null,
                tracks = emptyList(),
                resultPlaylistId = null,
                message = "Reading Spotify playlist metadata…",
                error = null,
            )
        }
        viewModelScope.launch {
            try {
                val (summary, remoteTracks) = spotify.loadPlaylist(playlistId)
                val library = libraryRepository.observeSongs().first()
                val tracks = withContext(Dispatchers.Default) {
                    val matches = SpotifyPlaylistMatcher.matchAll(remoteTracks, library)
                    remoteTracks.mapIndexed { index, remote ->
                        val match = matches[index]
                        if (match == null) {
                            PlaylistTransferTrack(remote = remote)
                        } else {
                            PlaylistTransferTrack(
                                remote = remote,
                                localSongId = match.song.id,
                                confidence = match.confidence,
                                status = PlaylistTransferTrackStatus.IN_LIBRARY,
                                selected = false,
                                detail = match.confidence.label,
                            )
                        }
                    }
                }
                _state.update {
                    it.copy(
                        isImportingPlaylist = false,
                        selectedPlaylist = summary,
                        tracks = tracks,
                        playlistLink = "",
                        completedDownloads = 0,
                        attemptedDownloads = 0,
                        message = "${tracks.count { row -> row.localSongId != null }} already in Harmony · " +
                            "${tracks.count { row -> row.localSongId == null }} available to locate.",
                    )
                }
                // The playlist downloading in the queue: its rows show where its songs are.
                latest?.let(::applyGroup)
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isImportingPlaylist = false) }
                throw cancelled
            } catch (failure: Exception) {
                _state.update {
                    it.copy(
                        isImportingPlaylist = false,
                        error = failure.message ?: "The Spotify playlist could not be imported.",
                        message = null,
                    )
                }
            }
        }
    }

    /** Back to the list; a playlist downloading carries on in the queue and shows there. */
    fun clearSelectedPlaylist() {
        if (_state.value.isCheckingVerification) return
        if (transferJob?.isActive == true && followed == null) return
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        _state.update {
            it.copy(
                selectedPlaylist = null,
                tracks = emptyList(),
                resultPlaylistId = null,
                isTransferring = false,
                currentTrackKey = null,
                activeDetail = null,
                activeProgress = null,
                verificationChallenge = null,
                pausedForVerification = false,
                message = "Choose another Spotify playlist.",
                error = null,
            )
        }
        latest?.let(::applyGroup)
    }

    fun selectSource(source: DownloadSource) {
        if (_state.value.isTransferring || _state.value.isCheckingVerification) return
        if (_state.value.pausedForVerification || source != _state.value.source) {
            spotiFlacEngine.clearPendingVerificationTrackFor(
                SpotiFlacRequestOwner.PLAYLIST_TRANSFER,
            )
        }
        downloadRepository.rememberDownloadSource(source)
        _state.update {
            it.copy(
                source = source,
                verificationChallenge = null,
                pausedForVerification = false,
                error = null,
            )
        }
    }

    fun setSpotiFlacOutputFormat(format: SpotiFlacOutputFormat) {
        if (_state.value.isTransferring || _state.value.isCheckingVerification) return
        _state.update { it.copy(spotiFlacOutputFormat = format) }
        spotiFlacUiPrefs.edit().putString(KEY_SPOTIFLAC_OUTPUT_FORMAT, format.name).apply()
    }

    fun toggleTrack(key: String) {
        if (_state.value.isTransferring || _state.value.isCheckingVerification) return
        _state.update { current ->
            current.copy(
                tracks = current.tracks.map { row ->
                    if (row.remote.stableKey == key && row.localSongId == null) {
                        row.copy(selected = !row.selected)
                    } else {
                        row
                    }
                },
            )
        }
    }

    fun selectAllMissing(selected: Boolean) {
        if (_state.value.isTransferring || _state.value.isCheckingVerification) return
        _state.update { current ->
            current.copy(
                tracks = current.tracks.map { row ->
                    if (row.localSongId == null) row.copy(selected = selected) else row
                },
            )
        }
    }

    fun retryFailedTracks() {
        if (_state.value.isTransferring || _state.value.isCheckingVerification) return
        _state.update { current ->
            current.copy(
                tracks = current.tracks.map { row ->
                    if (row.status == PlaylistTransferTrackStatus.FAILED) {
                        row.copy(status = PlaylistTransferTrackStatus.READY, selected = true, detail = null)
                    } else {
                        row
                    }
                },
                error = null,
                message = "Failed tracks are selected for another attempt.",
            )
        }
    }

    fun requestTransfer() {
        val current = _state.value
        if (current.isTransferring || current.isCheckingVerification) return
        if (current.selectedPlaylist == null) {
            _state.update { it.copy(error = "Import a Spotify playlist first.") }
            return
        }
        if (followingSelected()) {
            // This playlist is in the queue already: carry it on, never a second time.
            when {
                current.pausedForVerification -> resumeAfterProviderVerification()
                followedKind == DownloadJobKind.SOULSEEK &&
                    current.soulseekConnection.status != SoulseekConnectionStatus.CONNECTED ->
                    _state.update { it.copy(error = "Connect Soulseek in Downloads before starting this batch.") }
                else -> viewModelScope.launch { queue.resume(DownloadWaits.SOULSEEK_OFFLINE) }
            }
            return
        }
        if (current.source == DownloadSource.SOULSEEK &&
            current.selectedMissingCount > 0 &&
            current.soulseekConnection.status != SoulseekConnectionStatus.CONNECTED
        ) {
            _state.update { it.copy(error = "Connect Soulseek in Downloads before starting this batch.") }
            return
        }
        // The button already names what happens ("Download 12 missing songs with
        // SpotiFLAC"), so it starts; a dialog repeating the same sentence was a
        // second tap for nothing. Cancel stays on the progress card.
        _state.update { it.copy(showTransferConfirmation = false, error = null) }
        startTransfer(checkSpotiFlacPreflight = true)
    }

    fun dismissTransferConfirmation() {
        _state.update { it.copy(showTransferConfirmation = false) }
    }

    fun confirmTransfer() {
        _state.update { it.copy(showTransferConfirmation = false) }
        startTransfer(checkSpotiFlacPreflight = true)
    }

    /**
     * Puts the missing ticked songs in the download queue as one group, after the
     * source's check if it wants one first. The queue makes the playlist when the
     * last one ends; with nothing to download it is made here and now.
     */
    private fun startTransfer(checkSpotiFlacPreflight: Boolean) {
        if (transferJob?.isActive == true || _state.value.isTransferring) return
        transferJob = viewModelScope.launch {
            val starting = _state.value
            if (starting.source == DownloadSource.SPOTIFLAC &&
                starting.selectedMissingCount > 0 &&
                checkSpotiFlacPreflight && pauseForSpotiFlacVerificationIfNeeded()
            ) {
                return@launch
            }
            val current = _state.value
            val playlist = current.selectedPlaylist ?: return@launch
            val plan = SpotifyImportGroups.plan(
                rows = current.tracks,
                source = current.source,
                format = current.spotiFlacOutputFormat,
                preference = current.soulseekFormatPreference,
                playlistName = playlist.name,
                spotifyPlaylistId = playlist.id,
                existingPlaylistId = current.resultPlaylistId,
            )
            val asked = plan.requests.mapNotNull { it.itemKey }.toSet()
            _state.update { state ->
                state.copy(
                    isTransferring = true,
                    pausedForVerification = false,
                    verificationChallenge = null,
                    attemptedDownloads = plan.requests.size,
                    completedDownloads = 0,
                    currentTrackKey = null,
                    activeDetail = null,
                    activeProgress = null,
                    tracks = state.tracks.map { row ->
                        val key = row.remote.stableKey
                        val songId = plan.resolved[key]
                        when {
                            songId != null -> row.copy(
                                status = PlaylistTransferTrackStatus.IN_LIBRARY,
                                localSongId = songId,
                                selected = false,
                                detail = SpotifyImportGroups.SAME_TRACK,
                            )
                            key in asked -> row.copy(status = PlaylistTransferTrackStatus.READY, detail = "Waiting in the queue")
                            else -> row
                        }
                    },
                    message = if (plan.requests.isEmpty()) {
                        "Creating the Harmony playlist from local matches…"
                    } else {
                        "Starting ${plan.requests.size} selected track${if (plan.requests.size == 1) "" else "s"} with ${state.source.displayName}…"
                    },
                    error = null,
                )
            }
            if (plan.requests.isEmpty()) {
                saveHarmonyPlaylist()
                return@launch
            }
            // Queued even if the page goes while it is being written.
            val id = withContext(NonCancellable) {
                queue.enqueueGroup(SpotifyGroupPayload.KIND, playlist.name, plan.payload.encode(), plan.requests)
            }
            watchGroup(id)
        }
    }

    /** Follows the queue group [id]: its songs' states and the running song's steps. */
    private fun watchGroup(id: Long) {
        if (followed == id && watch?.isActive == true) return
        watch?.cancel()
        followed = id
        latest = null
        watch = viewModelScope.launch {
            combine(queue.observeGroup(id), queue.live) { (group, jobs), live -> GroupSnapshot(id, group, jobs, live) }
                .collect { snapshot ->
                    latest = snapshot
                    applyGroup(snapshot)
                }
        }
    }

    private fun followingSelected(): Boolean {
        val payload = latest?.takeIf { it.id == followed }?.group?.payload?.let(SpotifyGroupPayload::decode) ?: return false
        return payload.spotifyPlaylistId != null && payload.spotifyPlaylistId == _state.value.selectedPlaylist?.id
    }

    private fun applyGroup(snapshot: GroupSnapshot) {
        if (snapshot.id != followed) return
        val group = snapshot.group
        val payload = SpotifyGroupPayload.decode(group?.payload)
        val progress = SpotifyImportGroups.progress(group, snapshot.jobs)
        val ended = group == null || progress.finished || progress.cancelled
        val running = snapshot.jobs.firstOrNull { it.id == progress.currentJobId }
        val live = running?.let { snapshot.live[it.id] }?.let(SpotifyImportGroups::liveDetail)
        val waiting = progress.waitingForCheck.takeIf { !ended }
        val moving = !ended && (running != null || (waiting == null && snapshot.jobs.any { it.state == DownloadJobState.QUEUED }))
        followedKind = snapshot.jobs.firstOrNull()?.kind
        val selected = _state.value.selectedPlaylist
        val mine = payload?.spotifyPlaylistId != null && payload.spotifyPlaylistId == selected?.id
        if (mine && payload != null) {
            // The check, when it is done in the browser, comes back to this page.
            if (waiting != null && spotiFlacEngine.pendingVerificationOwner() == null) {
                spotiFlacEngine.rememberPendingVerificationTrackFor(waiting.track, SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
            }
            _state.update { state ->
                val sameAs = SpotifyImportGroups.sameAs(payload, state.tracks)
                val tracks = SpotifyImportGroups.applyJobs(state.tracks, snapshot.jobs, sameAs).map { row ->
                    if (live != null && row.remote.stableKey == progress.currentKey) row.copy(detail = live.first) else row
                }
                state.copy(
                    tracks = tracks,
                    isTransferring = moving,
                    pausedForVerification = waiting != null,
                    verificationChallenge = waiting?.let {
                        state.verificationChallenge ?: SpotiFlacVerificationChallenge(
                            providerId = it.provider ?: SPOTIFLAC_PREFLIGHT_PROVIDER,
                            pending = true,
                            verificationUrl = it.message,
                        )
                    },
                    currentTrackKey = progress.currentKey,
                    activeDetail = live?.first ?: state.activeDetail.takeIf { running != null },
                    activeProgress = live?.second ?: state.activeProgress.takeIf { running != null },
                    attemptedDownloads = progress.total,
                    completedDownloads = progress.done,
                    resultPlaylistId = group?.resultPlaylistId ?: state.resultPlaylistId,
                    backgroundImport = null,
                    message = when {
                        progress.finished -> group?.message ?: state.message
                        progress.cancelled -> "Playlist transfer stopped. Songs already downloaded stay in your library."
                        waiting != null -> "Complete provider verification, then Harmony will resume this playlist."
                        else -> state.message
                    },
                )
            }
        } else {
            _state.update { state ->
                state.copy(
                    backgroundImport = if (group == null || progress.cancelled) null else BackgroundImport(
                        name = group.title,
                        spotifyPlaylistId = payload?.spotifyPlaylistId,
                        done = progress.done,
                        total = progress.total,
                        finished = progress.finished,
                        playlistId = group.resultPlaylistId,
                        checkProvider = waiting?.let { it.provider ?: SPOTIFLAC_PREFLIGHT_PROVIDER },
                    ),
                )
            }
        }
        if (running != null && !ended) {
            publishActive(
                running.track.sourceTitle.ifBlank { running.title },
                if (running.kind == DownloadJobKind.SOULSEEK) DownloadSource.SOULSEEK else DownloadSource.SPOTIFLAC,
                live?.first ?: "Preparing…",
                live?.second,
            )
        } else {
            statusCenter.clear()
        }
        if (ended) {
            // The queue made the playlist (or the import was stopped): nothing more to follow.
            followed = null
            followedKind = null
            watch?.cancel()
        }
    }

    /** Opens the playlist downloading in the background, to see its songs. */
    fun openBackgroundImport() {
        val id = _state.value.backgroundImport?.spotifyPlaylistId ?: return
        importPlaylist(id)
    }

    private suspend fun pauseForSpotiFlacVerificationIfNeeded(): Boolean {
        _state.update { it.copy(isCheckingVerification = true, message = "Verifying lossless sources automatically…") }
        return try {
            val results = spotiFlacEngine.verifyAllProviders(forceRefresh = false)
            val anyReady = results.isEmpty() || results.any { it.usable }
            val challenge = if (anyReady) null else {
                results.firstOrNull { it.verificationUrl != null } ?: results.firstOrNull()
            }
            val mustVerify = !anyReady && challenge != null
            if (mustVerify) {
                _state.value.tracks
                    .firstOrNull { it.localSongId == null && it.selected }
                    ?.remote
                    ?.let { pending ->
                        spotiFlacEngine.rememberPendingVerificationTrackFor(
                            pending.toIdentifiedTrack(),
                            SpotiFlacRequestOwner.PLAYLIST_TRANSFER,
                        )
                    }
            }
            _state.update {
                it.copy(
                    isCheckingVerification = false,
                    pausedForVerification = mustVerify,
                    verificationChallenge = challenge.takeIf { mustVerify },
                    message = if (mustVerify) {
                        "All lossless sources need verification once, then Harmony will start the selected playlist tracks."
                    } else {
                        "SpotiFLAC sources are ready."
                    },
                )
            }
            mustVerify
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(isCheckingVerification = false) }
            throw cancelled
        } catch (failure: Exception) {
            _state.update {
                it.copy(
                    isCheckingVerification = false,
                    error = failure.message ?: "Provider verification could not be checked.",
                )
            }
            true
        }
    }

    fun resumeAfterProviderVerification() {
        val current = _state.value
        if (!current.pausedForVerification || current.isCheckingVerification) return
        _state.update { it.copy(isCheckingVerification = true, error = null) }
        viewModelScope.launch {
            try {
                val provider = current.verificationChallenge?.providerId ?: SPOTIFLAC_PREFLIGHT_PROVIDER
                val challenge = spotiFlacEngine.getVerificationChallenge(provider)
                if (challenge.authenticated || !challenge.pending) {
                    _state.update { state ->
                        state.copy(
                            isCheckingVerification = false,
                            pausedForVerification = false,
                            verificationChallenge = null,
                            tracks = state.tracks.map { row ->
                                if (row.status == PlaylistTransferTrackStatus.WAITING_FOR_VERIFICATION) {
                                    row.copy(status = PlaylistTransferTrackStatus.READY, detail = null)
                                } else row
                            },
                            message = "Provider verified. Resuming Playlist Transfer…",
                        )
                    }
                    if (followed != null) {
                        // The songs that waited for the check go back to the queue: this
                        // playlist's and any other's (R13).
                        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
                        queue.resume(DownloadWaits.VERIFY)
                    } else {
                        startTransfer(checkSpotiFlacPreflight = false)
                    }
                } else {
                    _state.update {
                        it.copy(
                            isCheckingVerification = false,
                            verificationChallenge = challenge,
                            message = "Provider verification is still pending.",
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(isCheckingVerification = false) }
                throw cancelled
            } catch (failure: Exception) {
                _state.update {
                    it.copy(
                        isCheckingVerification = false,
                        error = failure.message ?: "Verification status could not be refreshed.",
                    )
                }
            }
        }
    }

    /** Stops the import: the songs not downloaded yet leave the queue; those saved stay in the library. */
    fun cancelTransfer() {
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        transferJob?.cancel()
        val id = followed
        if (id != null) {
            viewModelScope.launch { withContext(NonCancellable) { queue.cancelGroup(id) } }
        } else {
            _state.update {
                it.copy(
                    isTransferring = false,
                    pausedForVerification = false,
                    verificationChallenge = null,
                    message = "Playlist transfer stopped.",
                )
            }
        }
    }

    private suspend fun saveHarmonyPlaylist() {
        val current = _state.value
        val playlist = current.selectedPlaylist ?: run {
            _state.update {
                it.copy(isTransferring = false, error = "The Spotify playlist is no longer selected.")
            }
            return
        }
        val orderedSongIds = current.tracks
            .sortedBy { it.remote.position }
            .mapNotNull { it.localSongId }
            .distinct()
        val playlistId = current.resultPlaylistId
            ?: playlistRepository.create(playlist.name.trim().take(120).ifBlank { "Spotify playlist" })
        playlistRepository.replaceSongs(playlistId, orderedSongIds)
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        val failed = _state.value.failedCount
        _state.update {
            it.copy(
                isTransferring = false,
                currentTrackKey = null,
                activeDetail = null,
                activeProgress = null,
                completedDownloads = it.attemptedDownloads,
                resultPlaylistId = playlistId,
                message = buildString {
                    append("Created \"")
                    append(playlist.name)
                    append("\" in Harmony with ")
                    append(orderedSongIds.size)
                    append(if (orderedSongIds.size == 1) " song." else " songs.")
                    if (failed > 0) append(" $failed track${if (failed == 1) "" else "s"} can be retried.")
                },
                error = null,
            )
        }
        statusCenter.clear()
        statusCenter.publishOutcome(
            title = playlist.name,
            succeeded = failed == 0,
            message = if (failed == 0) "Spotify playlist transferred to Harmony." else "$failed track(s) need attention.",
        )
    }

    private fun publishActive(title: String, source: DownloadSource, detail: String, fraction: Float?) {
        statusCenter.publishActive(
            ActiveDownload(
                title = title,
                source = source.displayName,
                detail = detail,
                fraction = fraction,
            ),
        )
    }

    override fun onCleared() {
        // Nothing stops: the songs carry on in the queue and the playlist is made
        // when the last one ends (problem 1). A check done from another page now
        // resumes them too (R13); this page claims it again when it is opened.
        spotiFlacEngine.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        statusCenter.clear()
        super.onCleared()
    }

    private companion object {
        const val SPOTIFLAC_PREFLIGHT_PROVIDER = "tidal-web"
        const val SPOTIFLAC_UI_PREFERENCES = "harmony_spotiflac_ui"
        const val KEY_SPOTIFLAC_OUTPUT_FORMAT = "spotiflac_output_format"
    }
}
