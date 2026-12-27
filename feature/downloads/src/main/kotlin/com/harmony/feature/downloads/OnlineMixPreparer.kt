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
import com.harmony.domain.playback.OnlineStreams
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

/**
 * Gets an online recommendation ready to play, through the download engine
 * the build ships (Mornye or SpotiFLAC) and its own routing, sign-in,
 * quality rules and staging, as for any track download:
 *
 *  1. A file prepared earlier for the same video, still whole and of the
 *     right length, is used again (the online cache).
 *  2. Rules first: Wi-Fi only unless mobile data is allowed, enough free
 *     space, the cache within [OnlineCache.LIMIT_BYTES].
 *  3. The providers' own search (the Downloads screen's), and only a result
 *     that is the same recording ([OnlineSourceMatch]).
 *  4. The engine's download as FLAC, in the background: a download the
 *     user starts takes the engine and this one is tried again later.
 *  5. The file is read, not trusted: real FLAC (`fLaC`, STREAMINFO), and a
 *     length within [OnlineSourceMatch.LENGTH_TOLERANCE_MS] of the catalog's.
 *     Then it moves into the online cache under its video id.
 *
 * Unless the user asks for lossless mixes, 2 to 4 are replaced by YouTube's own
 * audio of the recommended video ([fromYouTube]): lossy, but it needs neither
 * the engine nor a matching provider. It can also start playing while it
 * downloads ([start]), and a stopped download goes on where it was.
 *
 * Each failure keeps its meaning: nothing listed by the providers is
 * "not available"; a provider needing sign-in or verification is "not
 * verified" (nothing confirmed either way); the network, a busy engine or a
 * rate limit is "try later"; a file that is not lossless audio of this
 * recording is "rejected" and deleted.
 */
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
    private val fetches = OnlineFetches(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        workDir = { downloads.mixWorkDir(it) },
        source = { downloads.mixSource(it) },
        length = { downloads.mixDurationMs(it) },
        download = { fetch -> held() ?: fromYouTube(OnlineSongs.fileFor(context.cacheDir, fetch.track.videoId, "m4a"), fetch) },
    )
    private val inFlight = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val engine: SpotiFlacDownloadEngine get() = engineLazy.get()
    private val downloads: MusicDownloadRepository get() = downloadsLazy.get()

    override suspend fun prepare(track: CatalogTrack, onProgress: (Float?) -> Unit): PrepareOutcome =
        prepare(track, settings.settings.first().onlineMixLossless, onProgress)

    /** The same recording as real FLAC through the download engine, whatever the mix itself uses: for the library. */
    suspend fun prepareLossless(track: CatalogTrack): PrepareOutcome = prepare(track, lossless = true) {}

    private suspend fun prepare(track: CatalogTrack, lossless: Boolean, onProgress: (Float?) -> Unit): PrepareOutcome = withContext(Dispatchers.IO) {
        inFlight.add(track.videoId)
        try {
            prepareInternal(track, lossless, onProgress)
        } finally {
            inFlight.remove(track.videoId)
        }
    }

    private suspend fun prepareInternal(track: CatalogTrack, lossless: Boolean, onProgress: (Float?) -> Unit): PrepareOutcome = withContext(Dispatchers.IO) {
        val target = OnlineSongs.fileFor(context.cacheDir, track.videoId)
        cached(target, track)?.let { return@withContext PrepareOutcome.Ready(it) }

        val quick = OnlineSongs.fileFor(context.cacheDir, track.videoId, "m4a")
        if (!lossless) cachedM4a(quick, track)?.let { return@withContext PrepareOutcome.Ready(it) }

        held()?.let { return@withContext it }
        if (!lossless) return@withContext fetches.whole(track, onProgress)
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

    override suspend fun start(track: CatalogTrack, onProgress: (Float?) -> Unit): PrepareOutcome = withContext(Dispatchers.IO) {
        // A computer plays whole files only.
        val computer = playback.playerState.value.audioOutput.type == AudioOutputType.COMPUTER
        if (computer || settings.settings.first().onlineMixLossless) return@withContext prepare(track, onProgress)
        cached(OnlineSongs.fileFor(context.cacheDir, track.videoId), track)?.let { return@withContext PrepareOutcome.Ready(it) }
        val target = OnlineSongs.fileFor(context.cacheDir, track.videoId, "m4a")
        cachedM4a(target, track)?.let { return@withContext PrepareOutcome.Ready(it) }
        held()?.let { return@withContext it }
        val asked = SystemClock.elapsedRealtime()
        fetches.start(track, target.path, onProgress).also {
            DiagnosticsLog.line("ONLINE_MIX", "start video=${track.videoId} outcome=${it.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - asked}")
        }
    }

    override suspend fun prepareAhead(track: CatalogTrack) {
        if (context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false) return
        // A FLAC is ten times the size: not for a song that may never be played.
        if (settings.settings.first().onlineMixLossless) return
        prepare(track) {}
    }

    /** The song straight from YouTube: its own yt-dlp process, so the user's downloads and this one never wait for each other. */
    private suspend fun fromYouTube(target: File, fetch: OnlineFetches.Fetch): PrepareOutcome {
        val track = fetch.track
        val recommended = fromVideo(track.videoId, target, fetch)
        if (recommended !is PrepareOutcome.NotAvailable) return recommended
        // YouTube Music's own video can't be had: the same recording on ordinary YouTube.
        val other = try {
            OnlineSourceMatch.pickVideo(track, downloads.searchYouTube(track))
        } catch (e: HarmonyDownloadException) {
            return YouTubeAudio.mixOutcome(e.technicalDetails.orEmpty())
        } ?: return recommended
        return fromVideo(other.id, target, fetch)
    }

    private suspend fun fromVideo(videoId: String, target: File, fetch: OnlineFetches.Fetch): PrepareOutcome = try {
        val track = fetch.track
        fetch.workDir = downloads.mixWorkDir(videoId)
        downloads.prepareYouTubeM4a(
            track, videoId,
            onProgress = { p -> fetch.listeners.forEach { it(p) } },
            onWhole = { fetch.stream.whole = it },
            keepSource = { fetch.played },
        ) { file, durationMs ->
            if (!OnlineSourceMatch.lengthAgrees(durationMs, track.durationMs)) {
                return@prepareYouTubeM4a PrepareOutcome.RejectedAudio("length differs by ${abs(durationMs - (track.durationMs ?: 0)) / 1000} s")
            }
            if (!withContext(NonCancellable) { cache.store(file, target, inUse()) }) {
                return@prepareYouTubeM4a PrepareOutcome.Held("online cache is in use")
            }
            PrepareOutcome.Ready(m4a(target, durationMs))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HarmonyDownloadException) {
        YouTubeAudio.mixOutcome(e.technicalDetails.orEmpty())
    } catch (e: BundledFfmpeg.Failure) {
        YouTubeAudio.mixOutcome(e.details)
    } catch (_: IOException) {
        PrepareOutcome.Held("could not write the online cache")
    }

    private suspend fun cachedM4a(target: File, track: CatalogTrack): PreparedAudio? {
        if (!target.isFile) return null
        val durationMs = try {
            downloads.m4aDurationMs(target)
        } catch (_: HarmonyDownloadException) {
            null
        }
        if (durationMs == null || !OnlineSourceMatch.lengthAgrees(durationMs, track.durationMs)) {
            target.delete()
            return null
        }
        target.setLastModified(System.currentTimeMillis())
        return m4a(target, durationMs)
    }

    private fun m4a(file: File, durationMs: Long) = PreparedAudio(file.path, downloads.m4aCodec(file), null, null, durationMs, file.length(), null)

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

    /** A rule that says "not now", or null. */
    override suspend fun warmUp() {
        // Mornye needs none of it, and what holds a song back holds this too (Wi-Fi only, space).
        if (settings.settings.first().onlineMixLossless || held() != null) return
        downloads.warmUpYouTube()
    }

    private suspend fun held(): PrepareOutcome? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val caps = connectivity?.activeNetwork?.let(connectivity::getNetworkCapabilities)
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return PrepareOutcome.Held("no network")
        }
        val metered = connectivity.isActiveNetworkMetered
        if (metered && !settings.settings.first().onlineMixOnMobileData) return PrepareOutcome.Held("waiting for Wi-Fi")
        val free = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (free < MIN_FREE_BYTES) return PrepareOutcome.Held("not enough free space")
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
        /** Room for a hi-res download, its finalization and the move (as the album worker checks). */
        const val MIN_FREE_BYTES = 512L * 1024 * 1024
    }
}
