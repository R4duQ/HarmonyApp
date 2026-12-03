package com.harmony.feature.downloads

import android.net.Uri
import android.util.Log
import com.harmony.domain.library.dolby.DolbyVersion
import com.harmony.domain.library.dolby.DolbyVersionRepository
import kotlinx.coroutines.CancellationException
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
) {
    /**
     * Returns the version kept, or null when there is none (or it is not wanted).
     * [songUri] is the FLAC just saved; [subfolders] mirror its folders.
     */
    suspend fun fetch(
        track: IdentifiedTrack,
        songUri: Uri,
        fileName: String,
        subfolders: List<String>,
        owner: SpotiFlacRequestOwner,
        onProgress: (SpotiFlacTransferProgress) -> Unit,
    ): DolbyVersion? {
        if (!versions.downloadsWanted()) return null
        val downloaded = try {
            engine.downloadDolby(track, owner, versions::canDecode, onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.i(TAG, "No Dolby version kept: ${(e as? SpotiFlacException)?.errorType ?: e.javaClass.simpleName}")
            return null
        }
        val codec = downloaded.dolbyCodec ?: run { downloaded.tempFile.delete(); return null }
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
            engine.reportImported(downloaded, android.os.SystemClock.elapsedRealtime() - importStartedAt)
            version
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "The Dolby version could not be saved", e)
            null
        } finally {
            downloaded.tempFile.delete()
        }
    }

    private companion object {
        const val TAG = "HarmonyDolby"
    }
}
