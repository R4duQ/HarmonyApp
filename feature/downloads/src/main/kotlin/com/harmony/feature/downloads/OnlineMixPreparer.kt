package com.harmony.feature.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.os.SystemClock
import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.AudioOutputType
import com.harmony.domain.online.CandidatePreparer
import com.harmony.domain.online.CandidateStage
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlaybackController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** The catalog selects recordings. Audio comes from YouTube, the paired library or the FLAC engine, as Settings say. */
@Singleton
class OnlineMixPreparer @Inject constructor(
    @ApplicationContext private val context: Context,
    // Lazy: created with the queue manager at start-up, but the engine is heavy and only needed
    // once an online mix prepares a song.
    private val engineLazy: dagger.Lazy<SpotiFlacDownloadEngine>,
    private val downloadsLazy: dagger.Lazy<MusicDownloadRepository>,
    private val settings: SettingsRepository,
    private val playback: PlaybackController,
    private val feed: dagger.Lazy<OnlineMixFeed>,
) : CandidatePreparer {
    private val cache = OnlineCache(File(context.cacheDir, OnlineSongs.CACHE_DIR))
    private val python = PythonMixClient(cache, ::inUse, ::transferBlocked)
    private val phoneLibrary = PhoneMixLibrary(context)
    private val embeddedPython = EmbeddedPythonMix(context, cache, ::inUse, ::transferBlocked, python::checked)
    private val youTube = YouTubeMix(cache, ::inUse, ::transferBlocked, { downloads.fetchMixAudio(it) })
    private val fetches = OnlineFetches(
        CoroutineScope(SupervisorJob() + Dispatchers.IO), playback.playerState,
    ) { fetch ->
        when {
            fetch.request.youTube -> youTube.download(fetch)
            fetch.request.phone == null -> python.download(fetch)
            else -> embeddedPython.prepare(fetch)
        }
    }
    private val inFlight = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val engine: SpotiFlacDownloadEngine get() = engineLazy.get()
    private val downloads: MusicDownloadRepository get() = downloadsLazy.get()

    override suspend fun prepare(track: CatalogTrack, onProgress: (Float?) -> Unit) =
        prepareFor(track, OnlineFetches.Purpose.NEXT, onProgress)

    override suspend fun start(track: CatalogTrack, onProgress: (Float?) -> Unit) =
        prepareFor(track, OnlineFetches.Purpose.PLAY, onProgress)

    override suspend fun prepareAhead(track: CatalogTrack) {
        if (playback.playerState.value.isPlaying || feed.get().state.value.session != null) return
        prepareFor(track, OnlineFetches.Purpose.PREVIEW) {}
    }

    private suspend fun prepareFor(
        track: CatalogTrack,
        purpose: OnlineFetches.Purpose,
        onProgress: (Float?) -> Unit,
    ): PrepareOutcome = withContext(Dispatchers.IO) {
        val config = settings.settings.first()
        if (config.onlineMixLossless) {
            if (purpose == OnlineFetches.Purpose.PREVIEW) return@withContext PrepareOutcome.Held("lossless")
            return@withContext prepareLossless(track, onProgress)
        }
        if (!config.onlineMixPython) return@withContext fromYouTube(track, purpose, config.onlineMixOnMobileData, onProgress)
        val folder = config.onlineMixFolder
        val recording = if (folder == null) null else {
            try {
                phoneLibrary.find(folder, track)
                    ?: return@withContext PrepareOutcome.NotAvailable(OnlineMixCoordinator.MISSING_RECORDING_DETAIL)
            } catch (_: SecurityException) {
                return@withContext PrepareOutcome.Held(OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL)
            } catch (_: IOException) {
                return@withContext PrepareOutcome.Held(OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL)
            }
        }
        val server = config.onlineMixServer.takeIf { recording == null }
        val sourceId = recording?.cacheId ?: server?.cacheId
            ?: return@withContext PrepareOutcome.Held(OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL)
        val allowMetered = config.onlineMixOnMobileData && purpose != OnlineFetches.Purpose.PREVIEW
        val target = OnlineSongs.mp3File(context.cacheDir, track.videoId, sourceId, config.onlineMixBitrate)
        val request = OnlineFetches.Request(track, server, config.onlineMixBitrate, target, recording, folder)
        python.cached(request)?.let { return@withContext PrepareOutcome.Ready(it) }
        if (server != null && !server.isOnThisDevice) networkBlock(allowMetered, local = true)?.let {
            return@withContext PrepareOutcome.Held(it)
        }
        checkFreeSpace(MP3_FREE_BYTES)?.let { return@withContext it }
        val progressive = server != null && purpose != OnlineFetches.Purpose.PREVIEW &&
            playback.playerState.value.audioOutput.type != AudioOutputType.COMPUTER
        val started = SystemClock.elapsedRealtime()
        fetches.get(request, purpose, progressive, onProgress).also {
            DiagnosticsLog.line("ONLINE_MIX", "python $purpose video=${track.videoId} outcome=${it.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - started}")
        }
    }

    private suspend fun fromYouTube(
        track: CatalogTrack,
        purpose: OnlineFetches.Purpose,
        mobileAllowed: Boolean,
        onProgress: (Float?) -> Unit,
    ): PrepareOutcome {
        cached(OnlineSongs.fileFor(context.cacheDir, track.videoId), track)?.let { return PrepareOutcome.Ready(it) }
        val target = OnlineSongs.fileFor(context.cacheDir, track.videoId, "m4a")
        cachedM4a(target, track)?.let { return PrepareOutcome.Ready(it) }
        networkBlock(mobileAllowed, local = false)?.let { return PrepareOutcome.Held(it) }
        checkFreeSpace(MP3_FREE_BYTES)?.let { return it }
        val request = OnlineFetches.Request(track, null, YouTubeMix.KBPS, target)
        val progressive = purpose != OnlineFetches.Purpose.PREVIEW &&
            playback.playerState.value.audioOutput.type != AudioOutputType.COMPUTER
        val started = SystemClock.elapsedRealtime()
        var outcome = fetches.get(request, purpose, progressive, onProgress)
        // Tapped in the moment its preview was finishing: the rest is still to come.
        if (purpose != OnlineFetches.Purpose.PREVIEW && outcome == YouTubeMix.START_READY) {
            outcome = fetches.get(request, purpose, progressive, onProgress)
        }
        DiagnosticsLog.line("ONLINE_MIX", "youtube $purpose video=${track.videoId} outcome=${outcome.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - started}")
        return outcome
    }

    private suspend fun cachedM4a(target: File, track: CatalogTrack): PreparedAudio? {
        if (!target.isFile) return null
        val durationMs = try { downloads.m4aDurationMs(target) } catch (_: HarmonyDownloadException) { null }
        if (durationMs == null || !OnlineSourceMatch.lengthAgrees(durationMs, track.durationMs)) {
            target.delete()
            return null
        }
        target.setLastModified(System.currentTimeMillis())
        return PreparedAudio(target.path, downloads.m4aCodec(target), null, null, durationMs, target.length(), "YouTube")
    }

    suspend fun prepareLossless(track: CatalogTrack, onProgress: (Float?) -> Unit = {}): PrepareOutcome = withContext(Dispatchers.IO) {
        inFlight.add(track.videoId)
        try {
            downloadLossless(track, onProgress)
        } finally {
            inFlight.remove(track.videoId)
        }
    }

    private suspend fun downloadLossless(track: CatalogTrack, onProgress: (Float?) -> Unit): PrepareOutcome = withContext(Dispatchers.IO) {
        val target = OnlineSongs.fileFor(context.cacheDir, track.videoId)
        cached(target, track)?.let { return@withContext PrepareOutcome.Ready(it) }
        networkBlock(settings.settings.first().onlineMixOnMobileData, local = false)?.let {
            return@withContext PrepareOutcome.Held(it)
        }
        checkFreeSpace(MIN_FREE_BYTES)?.let { return@withContext it }
        if (DownloadEngineGate.isBusyForBackground) {
            return@withContext PrepareOutcome.Held(OnlineMixCoordinator.ENGINE_BUSY_DETAIL, BUSY_RETRY_MS)
        }

        val lead = track.artists.firstOrNull().orEmpty()
        val listed = try {
            downloads.searchSpotiFlacTracks("$lead ${track.title}".trim(), target = track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotiFlacException) {
            engine.setAside(e)
            return@withContext OnlineSourceMatch.outcomeOf(e)
        } catch (e: Exception) {
            return@withContext PrepareOutcome.TemporaryError("search failed (${e.javaClass.simpleName})")
        }
        val chosen = listed.firstOrNull()
            ?: return@withContext PrepareOutcome.NotAvailable("no lossless source lists this recording")
        val identified = try {
            downloads.resolveSpotiFlacTrack(chosen)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext PrepareOutcome.TemporaryError("lookup failed (${e.javaClass.simpleName})")
        }

        val downloaded = try {
            engine.download(identified, SpotiFlacOutputFormat.FLAC_LOSSLESS, SpotiFlacRequestOwner.ONLINE_MIX) { p -> onProgress(p.fraction) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DownloadEngineBusyException) {
            return@withContext PrepareOutcome.Held(OnlineMixCoordinator.ENGINE_BUSY_DETAIL, BUSY_RETRY_MS)
        } catch (e: SpotiFlacException) {
            return@withContext OnlineSourceMatch.outcomeOf(e)
        } catch (e: IOException) {
            return@withContext PrepareOutcome.TemporaryError("network (${e.javaClass.simpleName})")
        }

        val started = SystemClock.elapsedRealtime()
        val staged = downloaded.tempFile
        try {
            val info = try {
                downloads.validateStagedFlac(staged)
            } catch (e: HarmonyDownloadException) {
                return@withContext PrepareOutcome.RejectedAudio("not lossless FLAC: ${e.userMessage}")
            }
            val expected = track.durationMs ?: identified.durationMs.takeIf { it > 0 }
            if (!OnlineSourceMatch.lengthAgrees(info.durationMs, expected)) {
                return@withContext PrepareOutcome.RejectedAudio("length differs by ${abs(info.durationMs - (expected ?: 0)) / 1000} s")
            }
            val stored = try {
                withContext(NonCancellable) { cache.store(staged, target, inUse()) }
            } catch (_: IOException) {
                return@withContext PrepareOutcome.Held("could not write the online cache")
            }
            if (!stored) return@withContext PrepareOutcome.Held("online cache is full")
            engine.reportImported(downloaded, SystemClock.elapsedRealtime() - started)
            PrepareOutcome.Ready(PreparedAudio(target.path, info.codec, info.bitDepth, info.sampleRateHz, info.durationMs, target.length(), downloaded.provider))
        } finally {
            SpotiFlacStaging.discardHandedOff(staged)
        }
    }

    /** A file prepared before for this video, still FLAC and of the right length. */
    private suspend fun cached(target: File, track: CatalogTrack): PreparedAudio? {
        if (!target.isFile) return null
        val info = try {
            downloads.validateStagedFlac(target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (info == null || !OnlineSourceMatch.lengthAgrees(info.durationMs, track.durationMs)) {
            target.delete()
            return null
        }
        target.setLastModified(System.currentTimeMillis())
        return PreparedAudio(target.path, info.codec, info.bitDepth, info.sampleRateHz, info.durationMs, target.length(), null)
    }

    /** Re-check after waiting for the current song, on reconnect and during long transfers. */
    private suspend fun transferBlocked(fetch: OnlineFetches.Fetch): PrepareOutcome? {
        val config = settings.settings.first()
        val youTube = fetch.request.youTube
        if (!youTube && config.onlineMixFolder != fetch.request.folder && !fetch.published) {
            return PrepareOutcome.Held("audio settings changed", retryAfterMs = 0)
        }
        val server = fetch.request.server
        if (server != null && config.onlineMixServer != server) {
            return PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL, retryAfterMs = 0)
        }
        if (!fetch.published) {
            if (!config.onlineMixEnabled) return PrepareOutcome.Held("online mix is off")
            if (config.onlineMixLossless || config.onlineMixPython == youTube ||
                !youTube && config.onlineMixBitrate != fetch.request.bitrate
            ) {
                return PrepareOutcome.Held("audio settings changed", retryAfterMs = 0)
            }
        }
        // Loopback stays on the device even without an active Wi-Fi or mobile network.
        if (!youTube && (server == null || server.isOnThisDevice)) return null
        val block = networkBlock(
            mobileAllowed = config.onlineMixOnMobileData && (youTube || fetch.purpose != OnlineFetches.Purpose.PREVIEW),
            local = !youTube,
        ) ?: return null
        // Keep the growing file alive for a brief Wi-Fi interruption. Each retry re-checks the network.
        return if (fetch.published) PrepareOutcome.TemporaryError(block) else PrepareOutcome.Held(block)
    }

    private fun networkBlock(mobileAllowed: Boolean, local: Boolean): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val caps = connectivity?.activeNetwork?.let(connectivity::getNetworkCapabilities)
            ?: return "no network"
        val lan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!(local && lan) && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "no network"
        if (connectivity.isActiveNetworkMetered && !mobileAllowed) return "waiting for Wi-Fi"
        return null
    }

    private fun checkFreeSpace(minimum: Long): PrepareOutcome? {
        val free = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (free < minimum) return PrepareOutcome.Held("not enough free space")
        return null
    }

    /** Clears cached online mix files not currently in the queue. Call off the main thread. */
    fun clearUnusedCache(): Int = cache.clearUnused(inUse())

    /** The online songs in the queue or currently being prepared: their files are never evicted. */
    private fun inUse(): Set<String> =
        playback.playerState.value.queue.mapNotNullTo(HashSet()) { OnlineSongs.keyOf(it.uri)?.let(OnlineSongs::videoIdOf) }
            .apply {
                addAll(inFlight)
                addAll(fetches.videoIds)
                // Ready tracks can wait outside the playback queue until the next top-up.
                for (candidate in feed.get().state.value.candidates) {
                    if (candidate.stage == CandidateStage.READY) add(candidate.videoId)
                }
            }

    private companion object {
        const val BUSY_RETRY_MS = 8_000L
        const val MP3_FREE_BYTES = 128L * 1024 * 1024
        /** Room for a hi-res download, its finalization and the move (as the album worker checks). */
        const val MIN_FREE_BYTES = 512L * 1024 * 1024
    }
}
