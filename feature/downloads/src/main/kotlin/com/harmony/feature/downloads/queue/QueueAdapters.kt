package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.HarmonyDownloadException

import com.harmony.feature.downloads.QualityCeiling


import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.Song
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaylistRepository
import com.harmony.feature.downloads.DownloadStatusCenter
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.WifiOnly
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SpotiFlacDownloadEngine
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacRequestOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The queue's routes, done with SongDownloader: the same engine calls the screens made. */
@Singleton
internal class RealQueueEngine @Inject constructor(
    private val songs: SongDownloader,
    private val spotiFlac: SpotiFlacDownloadEngine,
    private val soulseek: SoulseekClient,
    private val settings: SettingsRepository,
    private val bus: DownloadProgressBus,
    private val quality: QualityCeiling,
) : QueueEngine {
    override fun soulseekConnected() = soulseek.connectionState.value.status == SoulseekConnectionStatus.CONNECTED

    override fun ceiling(): SpotiFlacOutputFormat = quality.ceiling.value

    override suspend fun fetch(job: DownloadJob, route: DownloadPlanner.Route, onStep: (SongDownloader.Step) -> Unit): SongDownloader.Saved {
        val p = job.payload
        val record = SongDownloader.RecordAs(
            title = job.track.title.ifBlank { null },
            artist = job.track.artist,
            originalTrackId = job.track.spotifyId,
            isrc = job.track.isrc,
        )
        val scan = if (p.scanNow) DownloadRecorder.Scan.NOW else DownloadRecorder.Scan.LATER
        val owner = if (job.origin == DownloadOrigin.SPOTIFY_IMPORT) SpotiFlacRequestOwner.PLAYLIST_TRANSFER else SpotiFlacRequestOwner.DOWNLOADS
        return when (route) {
            DownloadPlanner.Route.LOSSLESS -> songs.spotiFlac(
                track = job.track,
                format = DownloadPlanner.format(job.format, ceiling()),
                owner = owner,
                record = record.copy(title = record.title ?: job.track.sourceTitle),
                checkIdentity = p.checkIdentity,
                scan = scan,
                inspect = p.inspect,
                onStep = onStep,
            )
            DownloadPlanner.Route.ATMOS -> songs.atmos(
                track = job.track,
                owner = owner,
                record = record.copy(title = record.title ?: job.track.sourceTitle),
                scan = scan,
                onStep = onStep,
            )
            DownloadPlanner.Route.SOULSEEK -> {
                val preference = SoulseekFormatPreference.fromName(p.soulseekPreference ?: settings.settings.first().soulseekFormatPreference)
                val results = bus.takeHandOff(job.id)
                    ?: songs.findOnSoulseek(p.query ?: DownloadPlanner.soulseekQuery(job.track.artist, job.title), preference)
                val chosen = results.firstOrNull { it.username == p.peerUsername && it.filename == p.peerPath }
                songs.soulseek(
                    results = results,
                    chosen = chosen,
                    maxSources = p.maxSources ?: SoulseekPick.MAX_SOURCES,
                    record = record,
                    scan = scan,
                    inspect = p.inspect,
                    onStep = onStep,
                )
            }
            DownloadPlanner.Route.YOUTUBE -> songs.youTube(
                // No link: "Try YouTube" after the lossless sources had nothing (R11). The video must be the same recording.
                url = p.url ?: songs.findOnYouTube(job.track)
                    ?: throw HarmonyDownloadException("YouTube has no video of this song that Harmony can be sure of."),
                baseName = p.baseName ?: job.track.displayName,
                record = record,
                scan = scan,
                onStep = onStep,
            )
            DownloadPlanner.Route.DIRECT_FLAC -> songs.directFlac(
                url = requireNotNull(p.url) { "This download has no link." },
                fallbackName = p.baseName ?: job.track.displayName,
                inspect = p.inspect,
                onStep = onStep,
            )
        }
    }

    override fun stop(route: DownloadPlanner.Route) {
        when (route) {
            DownloadPlanner.Route.LOSSLESS, DownloadPlanner.Route.ATMOS -> spotiFlac.cancelCurrentDownload()
            DownloadPlanner.Route.SOULSEEK -> soulseek.cancelActiveDownload()
            // The converter and a direct download stop with their coroutine.
            DownloadPlanner.Route.YOUTUBE, DownloadPlanner.Route.DIRECT_FLAC -> Unit
        }
    }
}

/** The library, as the queue asks it: does it have the song, and where is the one just saved. */
@Singleton
internal class RealQueueLibrary @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
) : QueueLibrary {
    private data class LibraryIndex(
        val byUri: Map<String, Song>,
        val owned: OwnedSongs,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Shared library snapshot rebuilt only when Room emits a changed song list,
     * and released once downloads have been idle for [INDEX_KEEP_ALIVE_MS].
     */
    private val index: SharedFlow<LibraryIndex> = library.observeSongs()
        .distinctUntilChanged()
        .map { songs ->
            LibraryIndex(
                byUri = songs.associateBy { it.uri },
                owned = OwnedSongs(songs),
            )
        }
        .shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(
                stopTimeoutMillis = INDEX_KEEP_ALIVE_MS,
                replayExpirationMillis = 0L,
            ),
            replay = 1,
        )

    override suspend fun owned(job: DownloadJob): Song? {
        val lossless = when (job.kind) {
            // FLAC first or FLAC only: an MP3 in the library is not what was asked for.
            DownloadJobKind.SOULSEEK -> SoulseekFormatPreference.fromName(
                job.payload.soulseekPreference ?: settings.settings.first().soulseekFormatPreference,
            ).preferredExtension == "flac"
            else -> job.format?.isLosslessOutput ?: true
        }
        val song = index.first().owned.find(job.track, lossless) ?: return null
        // A song the library still lists but whose file is gone is not owned.
        return song.takeIf { exists(it.uri) }
    }

    override suspend fun songFor(saved: SongDownloader.Saved, job: DownloadJob): Song? =
        withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            index.mapNotNull { snapshot ->
                snapshot.byUri[saved.uri] ?: snapshot.owned.find(job.track)
            }.first()
        }

    private suspend fun exists(uri: String): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
        } catch (_: FileNotFoundException) {
            false
        } catch (_: SecurityException) {
            // Storage Harmony cannot read is no proof the file is gone: count it as there.
            true
        }
    }

    private companion object {
        const val LOOKUP_TIMEOUT_MS = 3_000L
        const val INDEX_KEEP_ALIVE_MS = 30_000L
    }
}

/** What a Spotify playlist group finishes with: the Harmony playlist, in Spotify's order. */
@Singleton
internal class SpotifyPlaylistGroups @Inject constructor(
    private val playlists: PlaylistRepository,
    private val spotiFlac: SpotiFlacDownloadEngine,
    private val statusCenter: DownloadStatusCenter,
) : GroupFinisher {
    override suspend fun finish(group: DownloadGroupEntity, jobs: List<DownloadJob>): GroupFinisher.Result {
        val payload = SpotifyGroupPayload.decode(group.payload)
            ?: return GroupFinisher.Result(null, "This playlist's songs are saved; the playlist itself could not be made.")
        val ids = payload.orderedSongIds(jobs)
        val playlistId = payload.existingPlaylistId
            ?: playlists.create(payload.playlistName.trim().take(120).ifBlank { "Spotify playlist" })
        playlists.replaceSongs(playlistId, ids)
        spotiFlac.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.PLAYLIST_TRANSFER)
        val failed = jobs.count { it.state == DownloadJobState.FAILED }
        val message = buildString {
            append("Created \"").append(payload.playlistName).append("\" in Harmony with ").append(ids.size)
            append(if (ids.size == 1) " song." else " songs.")
            if (failed > 0) append(" $failed track${if (failed == 1) "" else "s"} can be retried.")
        }
        statusCenter.publishOutcome(
            title = payload.playlistName,
            succeeded = failed == 0,
            message = if (failed == 0) "Spotify playlist transferred to Harmony." else "$failed track(s) need attention.",
        )
        return GroupFinisher.Result(playlistId, message)
    }
}

/**
 * Starts the queue's worker: unique work [DownloadQueueWorker.WORK], so one
 * runs at a time. A song queued while it runs is picked up by that run, and a
 * follow-up run is queued behind it in case it was just finishing. It never
 * replaces a running worker. It also puts Soulseek songs back in the queue
 * when Soulseek connects.
 */
@Singleton
internal class RealQueueStarter @Inject constructor(
    @ApplicationContext context: Context,
    private val dao: DownloadJobDao,
    private val bus: DownloadProgressBus,
    soulseek: SoulseekClient,
    spotiFlac: SpotiFlacDownloadEngine,
    private val wifiOnly: WifiOnly,
) : QueueStarter {
    private val work = WorkManager.getInstance(context)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // Only on Wi-Fi changed: a run waiting for the network gets the new rule
        // at once. A running one is stopped (its song goes back to the queue)
        // only when it now may not go on, on mobile data.
        scope.launch {
            wifiOnly.on.drop(1).distinctUntilChanged().collect { on -> applyNetworkRule(on) }
        }
        scope.launch {
            soulseek.connectionState.map { it.status == SoulseekConnectionStatus.CONNECTED }.distinctUntilChanged().collect { connected ->
                if (!connected) return@collect
                val moved = dao.requeue(DownloadJobState.NEEDS_YOU.name, DownloadWaits.SOULSEEK_OFFLINE, DownloadJobState.QUEUED.name, System.currentTimeMillis())
                if (moved > 0) wakeQueue()
            }
        }
        // Any accepted provider verification (from Downloads, Albums, Discover, or deep link)
        // automatically resumes queued jobs that were waiting on a browser check.
        scope.launch {
            spotiFlac.verificationEvents.collect { result ->
                if (!result.accepted) return@collect
                val moved = dao.requeue(DownloadJobState.NEEDS_YOU.name, DownloadWaits.VERIFY, DownloadJobState.QUEUED.name, System.currentTimeMillis())
                if (moved > 0) wakeQueue()
            }
        }
    }

    private suspend fun wakeQueue() {
        bus.poke()
        start()
    }

    override suspend fun start() = withContext(Dispatchers.IO) {
        val unfinished = work.getWorkInfosForUniqueWork(DownloadQueueWorker.WORK).get().filterNot { it.state.isFinished }
        val policy = when {
            unfinished.isEmpty() -> ExistingWorkPolicy.REPLACE
            unfinished.any { it.state == WorkInfo.State.RUNNING } ->
                if (unfinished.none { it.state == WorkInfo.State.BLOCKED }) ExistingWorkPolicy.APPEND_OR_REPLACE else null
            // Waiting to start (a slow-down's later run, or the network): start now instead.
            else -> ExistingWorkPolicy.REPLACE
        } ?: return@withContext
        work.enqueueUniqueWork(DownloadQueueWorker.WORK, policy, DownloadQueueWorker.request(wifiOnly = wifiOnly.on.value))
        Unit
    }

    override suspend fun startAt(atMs: Long) = withContext(Dispatchers.IO) {
        val delayMs = (atMs - System.currentTimeMillis()).coerceAtLeast(0)
        work.enqueueUniqueWork(
            DownloadQueueWorker.WORK, ExistingWorkPolicy.APPEND_OR_REPLACE,
            DownloadQueueWorker.request(delayMs, wifiOnly = wifiOnly.on.value),
        )
        Unit
    }

    private suspend fun applyNetworkRule(on: Boolean) = withContext(Dispatchers.IO) {
        val unfinished = work.getWorkInfosForUniqueWork(DownloadQueueWorker.WORK).get().filterNot { it.state.isFinished }
        if (unfinished.isEmpty()) return@withContext
        val running = unfinished.any { it.state == WorkInfo.State.RUNNING }
        val metered = runCatching { connectivity?.isActiveNetworkMetered ?: false }.getOrDefault(false)
        if (running && !(on && metered)) return@withContext
        work.enqueueUniqueWork(DownloadQueueWorker.WORK, ExistingWorkPolicy.REPLACE, DownloadQueueWorker.request(wifiOnly = on))
        Unit
    }
}
