package com.harmony.feature.downloads.queue

import com.harmony.core.database.dao.DownloadRecordDao
import com.harmony.core.database.entity.DownloadRecordEntity
import com.harmony.data.analysis.inspect.SpectralInspector
import com.harmony.domain.analysis.model.SpectralReport
import com.harmony.domain.library.usecase.ScanLibraryUseCase
import com.harmony.feature.downloads.DownloadSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What happens after a song is saved, whoever got it: the history row, the
 * library picking it up, and the spectral check.
 *
 * Moved from DownloadsViewModel (recordDownload, inspectDownloadedFile) and
 * the Spotify import (recordDownloadAndScan), which each wrote the row their
 * own way.
 */
@Singleton
class DownloadRecorder internal constructor(
    private val records: DownloadRecordDao,
    private val rescan: suspend () -> Unit,
    private val inspector: suspend (uriString: String, fileName: String, sizeBytes: Long) -> SpectralReport,
    private val background: CoroutineScope,
    private val clock: () -> Long,
) {
    @Inject constructor(
        records: DownloadRecordDao,
        scanLibrary: ScanLibraryUseCase,
        spectralInspector: SpectralInspector,
    ) : this(
        records = records,
        // force = false: the incremental scan compares file stats, so it picks
        // up the new file and leaves every unchanged song alone.
        rescan = { scanLibrary(force = false).collect { } },
        inspector = { uri, name, size ->
            withContext(Dispatchers.Default) {
                spectralInspector.inspect(uriString = uri, fileName = name, fileSizeBytes = size.coerceAtLeast(0L), durationMs = 0L)
            }
        },
        background = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        clock = System::currentTimeMillis,
    )

    /** One saved song, as the history shows it. */
    data class Entry(
        val uri: String,
        val title: String,
        val artist: String,
        val source: DownloadSource,
        val provider: String? = null,
        val format: String? = null,
        val bitDepth: Int? = null,
        val sampleRateHz: Int? = null,
        val fileSizeBytes: Long,
        val soulseekUsername: String? = null,
        val originalTrackId: String? = null,
        val isrc: String? = null,
    )

    enum class Scan {
        /**
         * Scan in the background and return at once. The download is complete
         * and its row written, so a scan failure must not look like a download
         * failure; the next scan picks the file up anyway.
         */
        LATER,

        /** Wait for the scan: the caller needs the song in the library next (a playlist). */
        NOW,
    }

    suspend fun record(entry: Entry, scan: Scan = Scan.LATER) {
        records.upsert(
            DownloadRecordEntity(
                uri = entry.uri,
                title = entry.title.ifBlank { "Unknown track" },
                artist = entry.artist,
                source = entry.source.name,
                provider = entry.provider,
                format = entry.format,
                bitDepth = entry.bitDepth,
                sampleRateHz = entry.sampleRateHz,
                fileSizeBytes = entry.fileSizeBytes,
                downloadedAt = clock(),
                soulseekUsername = entry.soulseekUsername,
                originalTrackId = entry.originalTrackId,
                isrc = entry.isrc,
            ),
        )
        when (scan) {
            Scan.NOW -> rescan()
            Scan.LATER -> background.launch { runCatching { rescan() } }
        }
    }

    /** Harmony's spectral check of a saved file. */
    suspend fun inspect(uriString: String, fileName: String, sizeBytes: Long): SpectralReport =
        inspector(uriString, fileName, sizeBytes)
}
