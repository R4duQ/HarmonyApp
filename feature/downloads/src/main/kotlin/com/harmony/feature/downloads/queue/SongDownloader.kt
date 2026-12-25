package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.OnlineSourceMatch

import com.harmony.domain.analysis.model.SpectralReport
import com.harmony.feature.downloads.ConvertedFlac
import com.harmony.feature.downloads.DolbyCompanionDownloads
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.MusicDownloadRepository
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SoulseekDownloadPatience
import com.harmony.feature.downloads.SoulseekDownloadedFile
import com.harmony.feature.downloads.SoulseekException
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SoulseekQueuedException
import com.harmony.feature.downloads.SoulseekSearchCandidate
import com.harmony.feature.downloads.SoulseekSearchMode
import com.harmony.feature.downloads.SpotiFlacDownloadEngine
import com.harmony.feature.downloads.SpotiFlacDownloadedFile
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacRequestOwner
import com.harmony.feature.downloads.SpotiFlacStaging
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.StagedAudioInfo
import com.harmony.feature.downloads.ValidatedFlac
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Gets one song, from any source, into the music folder and the history.
 *
 * The code each screen used to run itself (Get music in DownloadsViewModel,
 * the Spotify import), moved here so the download queue can run it after
 * the screen is gone (11-download-rules.md R8). It calls the same engine and
 * repository functions as before; the engine itself is unchanged.
 *
 * Every function throws what the engine threw. [DownloadReasons] turns that
 * into the words a row shows.
 */
@Singleton
class SongDownloader @Inject internal constructor(
    private val engines: SongEngines,
    private val recorder: DownloadRecorder,
) {
    /** How the history row names the song; engine values win where they exist. */
    data class RecordAs(
        /** Null: the saved file's name (a Soulseek file with no known title). */
        val title: String?,
        val artist: String,
        val originalTrackId: String? = null,
        val isrc: String? = null,
    )

    /** A song in the music folder, with what is known about the file. */
    data class Saved(
        val uri: String,
        val displayName: String,
        val sizeBytes: Long,
        /** Null for a file from a direct link, which has no source of its own. */
        val source: DownloadSource?,
        val provider: String? = null,
        /** The history's format label: FLAC, MP3 320 kbps, MP3, Dolby Atmos… */
        val format: String? = null,
        val lossless: Boolean = true,
        val bitDepth: Int? = null,
        val sampleRateHz: Int? = null,
        val bitrateKbps: Int? = null,
        val soulseekUsername: String? = null,
        /** For a Dolby Atmos song: its channels. */
        val atmosChannels: Int? = null,
        /** Harmony's spectral check, when one was asked for and ran. */
        val report: SpectralReport? = null,
        /** Why the spectral check could not run; the song is saved all the same. */
        val inspectionFailure: Throwable? = null,
    )

    /** What a download is doing now, for a screen that shows each step. */
    sealed interface Step {
        /** The SpotiFLAC engine's own progress (also for Dolby Atmos). */
        data class Engine(val progress: SpotiFlacTransferProgress) : Step
        data class Validating(val provider: String?, val format: SpotiFlacOutputFormat) : Step
        data class Importing(val provider: String?, val format: SpotiFlacOutputFormat) : Step
        /** Connecting to the first few peers at once. */
        data class PreparingPeers(val count: Int) : Step
        /** Asking [peer], the [attempt]th of [of]. */
        data class TryingPeer(val peer: SoulseekSearchCandidate, val attempt: Int, val of: Int) : Step
        /** [peer] did not send the file; another one is next. */
        data class PeerFailed(val peer: SoulseekSearchCandidate, val failure: Throwable) : Step
        /** Nobody was free: waiting in [peer]'s queue ([again]: asking once more after the wait). */
        data class WaitingForPeer(val peer: SoulseekSearchCandidate, val place: Int, val again: Boolean) : Step
        /** The file arrived and is being saved. */
        data class SavingPeerFile(val peer: SoulseekSearchCandidate) : Step
        /** A link answered with FLAC audio; the download starts. */
        data object LinkChecked : Step
        /** The converter or a direct download: percent 0–100 and its last line. */
        data class Converting(val percent: Float, val line: String) : Step
        /** [displayName] is saved and in the history; the spectral check runs. */
        data class Inspecting(val displayName: String) : Step
    }

    /**
     * A song from the lossless sources, in [format]. [checkIdentity] compares
     * the file's tags and length with [track] before it is saved (Get music
     * does; the Spotify import matches by its own rules afterwards).
     */
    suspend fun spotiFlac(
        track: IdentifiedTrack,
        format: SpotiFlacOutputFormat,
        owner: SpotiFlacRequestOwner = SpotiFlacRequestOwner.DOWNLOADS,
        record: RecordAs = RecordAs(track.title.ifBlank { track.sourceTitle }, track.artist),
        checkIdentity: Boolean = true,
        scan: DownloadRecorder.Scan = DownloadRecorder.Scan.LATER,
        inspect: Boolean = false,
        onStep: (Step) -> Unit = {},
    ): Saved {
        var stagingDir: File? = null
        try {
            val downloaded = engines.spotiFlac(track, format, owner) { onStep(Step.Engine(it)) }
            stagingDir = downloaded.tempFile.parentFile
            val importStarted = System.nanoTime()
            onStep(Step.Validating(downloaded.provider, downloaded.outputFormat))
            val lossless = downloaded.outputFormat.isLosslessOutput
            val validation = if (lossless) engines.validateFlac(downloaded.tempFile) else engines.validateMp3(downloaded.tempFile)
            if (checkIdentity) engines.checkIdentity(downloaded.tempFile, track, validation.durationMs)
            onStep(Step.Importing(downloaded.provider, downloaded.outputFormat))
            val saved = if (lossless) {
                engines.publishFlac(downloaded.tempFile, downloaded.suggestedFileName)
            } else {
                engines.publishMp3(downloaded.tempFile, downloaded.suggestedFileName)
            }
            engines.imported(downloaded, (System.nanoTime() - importStarted) / 1_000_000L)
            val result = Saved(
                uri = saved.uri.toString(),
                displayName = saved.displayName,
                sizeBytes = saved.sizeBytes,
                source = DownloadSource.SPOTIFLAC,
                provider = downloaded.provider,
                format = downloaded.outputFormat.historyLabel,
                lossless = lossless,
                bitDepth = if (lossless) downloaded.bitDepth ?: validation.bitDepth else null,
                sampleRateHz = downloaded.sampleRateHz ?: validation.sampleRateHz,
                bitrateKbps = downloaded.bitrateKbps,
            )
            recorder.record(
                entryFor(result, record, originalTrackId = downloaded.originalTrackId, isrc = downloaded.isrc),
                scan,
            )
            return if (inspect) inspected(result) { onStep(it) } else result
        } finally {
            // The job's own staging folder (SpotiFlacStaging): the file left it when it was saved.
            stagingDir?.let { dir -> runCatching { dir.deleteRecursively() } }
        }
    }

    /** Only the song's Dolby Atmos file, saved as the song (Downloads' Atmos mode); no FLAC. */
    suspend fun atmos(
        track: IdentifiedTrack,
        owner: SpotiFlacRequestOwner = SpotiFlacRequestOwner.DOWNLOADS,
        record: RecordAs = RecordAs(track.title.ifBlank { track.sourceTitle }, track.artist, isrc = track.isrc),
        scan: DownloadRecorder.Scan = DownloadRecorder.Scan.LATER,
        onStep: (Step) -> Unit = {},
    ): Saved {
        val song = engines.atmos(track, owner) { onStep(Step.Engine(it)) }
        recorder.record(entryFor(song, record, originalTrackId = null, isrc = null), scan)
        return song
    }

    /** Asks Soulseek for [query]: the candidates [soulseek] then chooses from. */
    suspend fun findOnSoulseek(query: String, preference: SoulseekFormatPreference): List<SoulseekSearchCandidate> {
        check(engines.soulseekConnected()) { "Soulseek disconnected before this track could start." }
        return engines.soulseekSearch(query, preference)
    }

    /**
     * A song from Soulseek peers. [chosen] (a peer the listener tapped) is
     * always asked first; then the fastest close matches from [results], one
     * file per peer, up to [maxSources]. If every peer is busy, Harmony waits
     * in the shallowest queue and asks that peer once more when the wait ends.
     * A file that fails its container check counts as that peer failing.
     */
    suspend fun soulseek(
        results: List<SoulseekSearchCandidate>,
        chosen: SoulseekSearchCandidate? = null,
        maxSources: Int = SoulseekPick.MAX_SOURCES,
        record: RecordAs = RecordAs(title = null, artist = ""),
        scan: DownloadRecorder.Scan = DownloadRecorder.Scan.LATER,
        inspect: Boolean = false,
        onStep: (Step) -> Unit = {},
    ): Saved {
        val fallback = SoulseekPick.attemptOrder(results, chosen, maxSources, strict = chosen == null)
        if (fallback.isEmpty()) throw SoulseekException("No reachable Soulseek source was found.")

        // Connect to the best few at once. Only one is asked for the file, so
        // this saves the serial connection wait without a second download.
        val racePool = fallback.take(SoulseekPick.PRECONNECT)
        if (racePool.size > 1) onStep(Step.PreparingPeers(racePool.size))
        val winner = try {
            engines.soulseekRace(racePool, SoulseekPick.PRECONNECT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Preconnecting only saves time; the requests below decide.
            null
        }
        val attempts = SoulseekPick.withRaceWinner(fallback, winner)

        var lastFailure: Throwable? = null
        // Peers that answered and queued us: alive and willing, just busy.
        val queued = LinkedHashMap<String, Pair<SoulseekSearchCandidate, Int>>()
        for ((index, peer) in attempts.withIndex()) {
            onStep(Step.TryingPeer(peer, index + 1, attempts.size))
            try {
                val file = transfer(peer, SoulseekDownloadPatience.FAST)
                return save(peer, file, record, scan, inspect, onStep)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                lastFailure = failure
                if (failure is SoulseekQueuedException) queued[peer.id] = peer to failure.queuePlace
                if (index < attempts.lastIndex) {
                    onStep(Step.PeerFailed(peer, failure))
                    delay(50)
                }
            }
        }

        // Nobody was free. Wait in the shallowest queue; when the wait ends the
        // peer has often just reached our turn, so ask once more right away.
        SoulseekPick.patientTarget(queued.values)?.let { (peer, place) ->
            for ((again, patience) in listOf(false to SoulseekDownloadPatience.PATIENT, true to SoulseekDownloadPatience.FAST)) {
                onStep(Step.WaitingForPeer(peer, place, again))
                try {
                    val file = transfer(peer, patience)
                    return save(peer, file, record, scan, inspect, onStep)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    lastFailure = failure
                }
            }
        }
        throw lastFailure ?: SoulseekException("No reachable Soulseek source was found.")
    }

    /** The peer's file, checked as what its extension says; a broken one is deleted and counts as a failure. */
    private suspend fun transfer(peer: SoulseekSearchCandidate, patience: SoulseekDownloadPatience): Pair<SoulseekDownloadedFile, StagedAudioInfo> {
        val downloaded = engines.soulseekDownload(peer, patience)
        try {
            val info = if (peer.isMp3) engines.validateMp3(downloaded.tempFile) else engines.validateFlac(downloaded.tempFile)
            return downloaded to info
        } catch (failure: Throwable) {
            runCatching { SpotiFlacStaging.discardHandedOff(downloaded.tempFile) }
            throw failure
        }
    }

    private suspend fun save(
        peer: SoulseekSearchCandidate,
        file: Pair<SoulseekDownloadedFile, StagedAudioInfo>,
        record: RecordAs,
        scan: DownloadRecorder.Scan,
        inspect: Boolean,
        onStep: (Step) -> Unit,
    ): Saved {
        val (downloaded, info) = file
        onStep(Step.SavingPeerFile(peer))
        // An MP3 is saved as an MP3: the peer decides the format, not the app.
        val saved = try {
            if (peer.isMp3) {
                engines.publishMp3(downloaded.tempFile, downloaded.suggestedFileName)
            } else {
                engines.publishFlac(downloaded.tempFile, downloaded.suggestedFileName)
            }
        } finally {
            runCatching { SpotiFlacStaging.discardHandedOff(downloaded.tempFile) }
        }
        val result = Saved(
            uri = saved.uri.toString(),
            displayName = saved.displayName,
            sizeBytes = saved.sizeBytes,
            source = DownloadSource.SOULSEEK,
            format = peer.extension.uppercase(Locale.ROOT),
            lossless = peer.isLossless,
            bitDepth = peer.bitDepth ?: info.bitDepth,
            sampleRateHz = peer.sampleRate ?: info.sampleRateHz,
            bitrateKbps = peer.bitrateKbps,
            soulseekUsername = peer.username,
        )
        val named = record.copy(title = record.title ?: peer.fileNameOnly.substringBeforeLast('.'))
        recorder.record(entryFor(result, named, originalTrackId = null, isrc = null), scan)
        return if (inspect) inspected(result, onStep) else result
    }

    /** "Try YouTube" (R11): the video of [track]'s own recording, found by name and length. */
    suspend fun findOnYouTube(track: IdentifiedTrack): String? = engines.findOnYouTube(track)

    /**
     * A YouTube video converted on the phone. The history row is written after
     * the spectral check, the first point where the file's real bit depth and
     * rate are known (yt-dlp and FFmpeg report none of it).
     */
    suspend fun youTube(
        url: String,
        baseName: String,
        record: RecordAs,
        scan: DownloadRecorder.Scan = DownloadRecorder.Scan.LATER,
        onStep: (Step) -> Unit = {},
    ): Saved {
        val converted = engines.youTube(url, baseName) { percent, line -> onStep(Step.Converting(percent, line)) }
        onStep(Step.Inspecting(converted.displayName))
        val checked = inspected(
            Saved(
                uri = converted.uri.toString(),
                displayName = converted.displayName,
                sizeBytes = converted.sizeBytes,
                source = DownloadSource.YTCONVERTER,
                format = converted.displayName.substringAfterLast('.', "").uppercase(Locale.ROOT).takeIf { it.isNotBlank() },
                lossless = false,
            ),
            announce = false,
            onStep = onStep,
        )
        val result = checked.copy(
            bitDepth = checked.report?.bitDepth?.takeIf { it > 0 },
            sampleRateHz = checked.report?.sampleRate?.takeIf { it > 0 },
        )
        val named = record.copy(title = record.title?.takeIf { it.isNotBlank() } ?: converted.displayName.substringBeforeLast('.'))
        recorder.record(entryFor(result, named, originalTrackId = null, isrc = null), scan)
        return result
    }

    /** Checks that [url] really returns FLAC audio, then downloads it. Not written to the history, as before. */
    suspend fun directFlac(
        url: String,
        fallbackName: String,
        inspect: Boolean = false,
        onStep: (Step) -> Unit = {},
    ): Saved {
        val validated = engines.validateFlacUrl(url)
        val baseName = validated.suggestedFileName
            ?.removeSuffix(".flac")
            ?.removeSuffix(".FLAC")
            ?.takeIf { it.isNotBlank() }
            ?: fallbackName
        onStep(Step.LinkChecked)
        val saved = engines.directFlac(validated.finalUrl, baseName) { percent, line -> onStep(Step.Converting(percent, line)) }
        val result = Saved(
            uri = saved.uri.toString(),
            displayName = saved.displayName,
            sizeBytes = saved.sizeBytes,
            source = null,
            format = "FLAC",
        )
        return if (inspect) inspected(result, onStep) else result
    }

    private suspend fun inspected(saved: Saved, onStep: (Step) -> Unit): Saved = inspected(saved, announce = true, onStep = onStep)

    private suspend fun inspected(saved: Saved, announce: Boolean, onStep: (Step) -> Unit): Saved {
        if (announce) onStep(Step.Inspecting(saved.displayName))
        return try {
            saved.copy(report = recorder.inspect(saved.uri, saved.displayName, saved.sizeBytes))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            saved.copy(inspectionFailure = failure)
        }
    }

    private fun entryFor(saved: Saved, record: RecordAs, originalTrackId: String?, isrc: String?) = DownloadRecorder.Entry(
        uri = saved.uri,
        title = record.title.orEmpty(),
        artist = record.artist,
        source = requireNotNull(saved.source) { "A file without a source is not written to the history." },
        provider = saved.provider,
        format = saved.format,
        bitDepth = saved.bitDepth,
        sampleRateHz = saved.sampleRateHz,
        fileSizeBytes = saved.sizeBytes,
        soulseekUsername = saved.soulseekUsername,
        originalTrackId = originalTrackId ?: record.originalTrackId,
        isrc = isrc ?: record.isrc,
    )

    private val SoulseekSearchCandidate.isMp3: Boolean get() = extension.equals("mp3", ignoreCase = true)
}

/**
 * The engine and storage calls a song download makes. The real ones call
 * SpotiFlacDownloadEngine, SoulseekClient, DolbyCompanionDownloads and
 * MusicDownloadRepository unchanged; tests use a fake.
 */
internal interface SongEngines {
    suspend fun spotiFlac(
        track: IdentifiedTrack,
        format: SpotiFlacOutputFormat,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): SpotiFlacDownloadedFile

    fun imported(file: SpotiFlacDownloadedFile, elapsedMs: Long) = Unit

    /** Saved already, as DolbyCompanionDownloads.downloadAtmos does. */
    suspend fun atmos(
        track: IdentifiedTrack,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): SongDownloader.Saved

    fun soulseekConnected(): Boolean
    suspend fun soulseekSearch(query: String, preference: SoulseekFormatPreference): List<SoulseekSearchCandidate>
    suspend fun soulseekRace(candidates: List<SoulseekSearchCandidate>, maxPeers: Int): SoulseekSearchCandidate?
    suspend fun soulseekDownload(candidate: SoulseekSearchCandidate, patience: SoulseekDownloadPatience): SoulseekDownloadedFile

    suspend fun youTube(url: String, baseName: String, onProgress: (Float, String) -> Unit): ConvertedFlac

    /** The ordinary YouTube video that is [track]'s recording, or null when none can be told apart. */
    suspend fun findOnYouTube(track: IdentifiedTrack): String? = null
    suspend fun validateFlacUrl(url: String): ValidatedFlac
    suspend fun directFlac(url: String, baseName: String, onProgress: (Float, String) -> Unit): ConvertedFlac

    suspend fun validateFlac(file: File): StagedAudioInfo
    suspend fun validateMp3(file: File): StagedAudioInfo
    suspend fun checkIdentity(file: File, expected: IdentifiedTrack, durationMs: Long)
    suspend fun publishFlac(file: File, suggestedName: String): ConvertedFlac
    suspend fun publishMp3(file: File, suggestedName: String): ConvertedFlac
}

internal class RealSongEngines @Inject constructor(
    private val engine: SpotiFlacDownloadEngine,
    private val dolby: DolbyCompanionDownloads,
    private val soulseek: SoulseekClient,
    private val repository: MusicDownloadRepository,
) : SongEngines {
    override suspend fun spotiFlac(
        track: IdentifiedTrack,
        format: SpotiFlacOutputFormat,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ) = engine.download(track, format, owner, onProgress)

    override fun imported(file: SpotiFlacDownloadedFile, elapsedMs: Long) = engine.reportImported(file, elapsedMs)

    override suspend fun atmos(
        track: IdentifiedTrack,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): SongDownloader.Saved {
        val song = dolby.downloadAtmos(track, owner, onProgress)
        return SongDownloader.Saved(
            uri = song.saved.uri.toString(),
            displayName = song.saved.displayName,
            sizeBytes = song.saved.sizeBytes,
            source = DownloadSource.SPOTIFLAC,
            provider = song.provider,
            format = song.version.codec.label,
            lossless = false,
            sampleRateHz = song.version.sampleRateHz,
            atmosChannels = song.version.channels,
        )
    }

    override fun soulseekConnected() = soulseek.connectionState.value.status == SoulseekConnectionStatus.CONNECTED

    override suspend fun soulseekSearch(query: String, preference: SoulseekFormatPreference) =
        soulseek.searchFlac(query = query, mode = SoulseekSearchMode.BALANCED, onlyFreeSlots = false, formatPreference = preference)

    override suspend fun soulseekRace(candidates: List<SoulseekSearchCandidate>, maxPeers: Int) =
        soulseek.racePeerConnections(candidates, maxPeers)

    override suspend fun soulseekDownload(candidate: SoulseekSearchCandidate, patience: SoulseekDownloadPatience) =
        soulseek.download(candidate, patience = patience)

    override suspend fun youTube(url: String, baseName: String, onProgress: (Float, String) -> Unit) =
        repository.downloadYouTubeAsFlac(youtubeUrl = url, preferredBaseName = baseName, onProgress = onProgress)

    override suspend fun findOnYouTube(track: IdentifiedTrack): String? {
        val title = track.title.ifBlank { track.sourceTitle }
        if (title.isBlank() || track.artist.isBlank()) return null
        val wanted = com.harmony.domain.online.CatalogTrack(
            videoId = "",
            title = title,
            artists = listOf(track.artist),
            album = track.album.ifBlank { null },
            albumId = null,
            durationMs = track.durationMs.takeIf { it > 0 },
            kind = com.harmony.domain.online.CatalogKind.SONG,
            explicit = null,
            playable = null,
        )
        val video = OnlineSourceMatch.pickVideo(wanted, repository.searchYouTube(wanted)) ?: return null
        return "https://www.youtube.com/watch?v=${video.id}"
    }

    override suspend fun validateFlacUrl(url: String) = repository.validateFlacUrl(url)

    override suspend fun directFlac(url: String, baseName: String, onProgress: (Float, String) -> Unit) =
        repository.downloadDirectFlac(url = url, preferredBaseName = baseName, onProgress = onProgress)

    override suspend fun validateFlac(file: File) = repository.validateStagedFlac(file)
    override suspend fun validateMp3(file: File) = repository.validateStagedMp3(file)

    override suspend fun checkIdentity(file: File, expected: IdentifiedTrack, durationMs: Long) {
        repository.validateSpotiFlacIdentity(file = file, expected = expected, validatedDurationMs = durationMs)
    }

    override suspend fun publishFlac(file: File, suggestedName: String) = repository.publishStagedFlac(file, suggestedName)
    override suspend fun publishMp3(file: File, suggestedName: String) = repository.publishStagedMp3(file, suggestedName)
}
