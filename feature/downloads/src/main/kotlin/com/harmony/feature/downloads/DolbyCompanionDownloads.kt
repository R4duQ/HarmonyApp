package com.harmony.feature.downloads

import android.net.Uri
import android.util.Log
import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyVersion
import com.harmony.domain.library.dolby.DolbyVersionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * After a song's FLAC is in the library, gets its Dolby version as well, when
 * Dolby downloads are on, this phone can play one, and a source has it
 * (SpotiFlacDownloadEngine.downloadDolby). The FLAC stays the song's own
 * file; the Dolby file is linked to it as another version.
 *
 * Most songs have no Dolby version, so "none found" is a normal answer and
 * never fails the song's download.
 */
@Singleton
class DolbyCompanionDownloads @Inject constructor(
    private val engine: SpotiFlacDownloadEngine,
    private val downloads: MusicDownloadRepository,
    private val versions: DolbyVersionRepository,
    private val availability: DolbyAvailabilityCache,
) {
    /** What came of asking: the version kept, or none, with a line that says why. */
    /** [note] says why there is no Dolby version; null when Dolby was not asked for at all. */
    class Outcome(val version: DolbyVersion?, val note: String?)

    /** Whether this phone has a decoder for any Dolby format Harmony downloads. */
    fun phoneCanPlay(): Boolean = DolbyCodec.entries.any(versions::canDecode)

    /**
     * [songUri] is the FLAC just saved; [subfolders] mirror its folders. Never
     * throws but for cancellation: no Dolby version is a normal answer.
     * [asked]: the listener chose Dolby Atmos for this download (Downloads' own
     * mode), so the album and Discover setting does not apply.
     */
    suspend fun fetch(
        track: IdentifiedTrack,
        songUri: Uri,
        fileName: String,
        subfolders: List<String>,
        owner: SpotiFlacRequestOwner,
        asked: Boolean = false,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): Outcome {
        if (asked && !phoneCanPlay()) return Outcome(null, "No Dolby Atmos: this phone has no Dolby decoder.")
        // Not asked for and off in Settings: Dolby plays no part, so there is nothing to explain.
        if (!asked && !versions.downloadsWanted()) return Outcome(null, null)
        val downloaded = try {
            engine.downloadDolby(track, owner, versions::canDecode, onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val type = (e as? SpotiFlacException)?.errorType ?: e.javaClass.simpleName
            Log.i(TAG, "No Dolby version kept: $type")
            if (type == "no_atmos_version" || type == "no_dolby_version") {
                withContext(Dispatchers.IO) {
                    availability.markUnavailable(track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
                }
            }
            // A source wants a check: Downloads shows it, with its button, until it is done.
            (e as? SpotiFlacException)?.let(engine::setAside)
            return Outcome(null, noteFor(e as? SpotiFlacException, type))
        }
        val codec = downloaded.dolbyCodec ?: run {
            SpotiFlacStaging.discardHandedOff(downloaded.tempFile)
            return Outcome(null, "No Dolby Atmos: the file was not Dolby audio (no_dolby_version).")
        }
        return try {
            val importStartedAt = android.os.SystemClock.elapsedRealtime()
            val saved = downloads.publishStagedDolby(downloaded.tempFile, fileName.substringBeforeLast('.') + ".m4a", subfolders)
            val version = DolbyVersion(
                songUri = songUri.toString(),
                uri = saved.uri.toString(),
                codec = codec,
                channels = downloaded.channels,
                sampleRateHz = downloaded.sampleRateHz,
                provider = downloaded.provider,
                addedAt = System.currentTimeMillis(),
            )
            versions.record(version)
            if (codec.isAtmos) {
                withContext(Dispatchers.IO) {
                    availability.markAvailable(downloaded.isrc ?: track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
                }
            }
            engine.reportImported(downloaded, android.os.SystemClock.elapsedRealtime() - importStartedAt)
            Outcome(version, "${codec.label} kept, from ${providerName(downloaded.provider)}.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "The Dolby version could not be saved", e)
            Outcome(null, "No Dolby Atmos: it downloaded but could not be saved (${e.javaClass.simpleName}).")
        } finally {
            SpotiFlacStaging.discardHandedOff(downloaded.tempFile)
        }
    }

    /** A song saved as Dolby Atmos alone: the file, and the version that marks it as Atmos. */
    class AtmosSong(val saved: ConvertedFlac, val version: DolbyVersion, val provider: String?)

    /** Whether this phone decodes Dolby Atmos (Tidal's E-AC-3 with objects, or AC-4). */
    fun phonePlaysAtmos(): Boolean = DolbyCodec.entries.filter { it.isAtmos }.any(versions::canDecode)

    /**
     * Downloads Dolby Atmos alone, as the song itself (Downloads' Dolby Atmos
     * mode): no FLAC. Saved in the download folder, where the library lists it,
     * and recorded as its own Dolby version, so it is marked and played as Atmos.
     * Throws when no source has the song in Atmos, with a message that says why.
     */
    suspend fun downloadAtmos(
        track: IdentifiedTrack,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): AtmosSong {
        if (!phonePlaysAtmos()) {
            throw SpotiFlacException("This phone has no Dolby Atmos decoder, so Harmony does not download Atmos for it.", "no_playable_dolby")
        }
        val atmosDecoder: (DolbyCodec) -> Boolean = { it.isAtmos && versions.canDecode(it) }
        val downloaded = try {
            engine.downloadAtmos(track, owner, atmosDecoder, onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: SpotiFlacException) {
            if (e.errorType == "no_atmos_version" || e.errorType == "no_dolby_version") {
                withContext(Dispatchers.IO) {
                    availability.markUnavailable(track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
                }
            }
            // A source wants a check: Downloads shows it, with its button, and the error says so.
            engine.setAside(e)
            throw if (e.errorType in ATMOS_EXPLAINED) {
                SpotiFlacException(atmosMessage(e), e.errorType, provider = e.provider, technicalDetails = e.technicalDetails)
            } else e
        }
        val codec = downloaded.dolbyCodec?.takeIf { it.isAtmos } ?: run {
            SpotiFlacStaging.discardHandedOff(downloaded.tempFile)
            throw SpotiFlacException("The file was not Dolby Atmos, so Harmony did not keep it.", "no_atmos_version", provider = downloaded.provider)
        }
        try {
            val importStartedAt = android.os.SystemClock.elapsedRealtime()
            val saved = downloads.publishStagedAtmos(downloaded.tempFile, downloaded.suggestedFileName)
            val version = DolbyVersion(
                songUri = saved.uri.toString(),
                uri = saved.uri.toString(),
                codec = codec,
                channels = downloaded.channels,
                sampleRateHz = downloaded.sampleRateHz,
                provider = downloaded.provider,
                addedAt = System.currentTimeMillis(),
            )
            versions.record(version)
            withContext(Dispatchers.IO) {
                availability.markAvailable(downloaded.isrc ?: track.isrc, track.tidalId, track.artist, track.title.ifBlank { track.sourceTitle })
            }
            engine.reportImported(downloaded, android.os.SystemClock.elapsedRealtime() - importStartedAt)
            return AtmosSong(saved, version, downloaded.provider)
        } finally {
            SpotiFlacStaging.discardHandedOff(downloaded.tempFile)
        }
    }

    private fun atmosMessage(e: SpotiFlacException): String = when (e.errorType) {
        "no_atmos_version" -> "No Dolby Atmos for this song: ${e.message?.trim()?.removeSuffix(".") ?: "${providerName(e.provider)} has it only in Dolby Digital Plus surround"}. Nothing was saved; choose a FLAC format to get the song."
        "no_dolby_version" -> "No Dolby Atmos for this song: ${providerName(e.provider)} sent no Dolby audio for it. Nothing was saved."
        "no_dolby_source" -> "No Dolby Atmos: neither Tidal nor Amazon offers a Dolby quality in the installed packages. Nothing was saved."
        "no_playable_dolby" -> "No Dolby Atmos: Tidal or Amazon offers it, but this phone has no decoder for those formats. Nothing was saved."
        else -> e.message ?: "No Dolby Atmos for this song."
    }

    private fun noteFor(e: SpotiFlacException?, type: String): String = when (type) {
        "no_dolby_source" -> "No Dolby Atmos: Harmony found no Dolby quality in the installed Tidal or Amazon package (it may not have read their options). ($type)"
        "no_playable_dolby" -> "No Dolby Atmos: Tidal or Amazon offers it, but this phone has no decoder for those Dolby formats. ($type)"
        "no_dolby_version" -> "No Dolby Atmos: ${providerName(e?.provider)} sent no Dolby audio for this song. ($type)"
        "no_atmos_version" -> "No Dolby Atmos: ${providerName(e?.provider)} has this song only in Dolby Digital Plus surround. ($type)"
        "verification_required" -> "No Dolby Atmos: ${providerName(e?.provider)} wants a check first (above). Then download the song again. ($type)"
        "amazon_finalization_failed" -> {
            val stage = e?.technicalDetails?.let { STAGE.find(it)?.groupValues?.get(1) } ?: "unknown"
            "No Dolby Atmos: ${e?.message?.trim()?.removeSuffix(".") ?: "Amazon's file could not be finished"}. ($type, $stage)"
        }
        else -> "No Dolby Atmos: ${e?.message?.trim()?.removeSuffix(".") ?: "the request failed"}. ($type)"
    }

    private fun providerName(id: String?) = when (id) {
        "tidal-web", "tidal" -> "Tidal"
        "amazon" -> "Amazon"
        null, "" -> "the source"
        else -> id
    }

    private companion object {
        const val TAG = "HarmonyDolby"
        val STAGE = Regex("\"amazon_stage\"\\s*:\\s*\"([a-z0-9_]+)\"")
        val ATMOS_EXPLAINED = setOf("no_atmos_version", "no_dolby_version", "no_dolby_source", "no_playable_dolby")
    }
}
