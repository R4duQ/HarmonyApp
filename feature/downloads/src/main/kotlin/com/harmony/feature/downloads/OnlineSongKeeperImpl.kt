package com.harmony.feature.downloads

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.database.dao.DownloadRecordDao
import com.harmony.core.database.entity.DownloadRecordEntity
import com.harmony.core.model.Song
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.usecase.ScanLibraryUseCase
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.KeepStatus
import com.harmony.domain.playback.OnlineSongKeeper
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the actual MP3 supplied by the paired computer. Legacy M4A songs
 * retain the FLAC lookup. The file in the online cache is copied, checked, and
 * published through the download folder like a download the user started;
 * the library scan then adds it, and it is analysed like any song.
 *
 * The cached file is copied, never moved: the player may be reading it.
 * Kept songs and the count of plays to the end are remembered in a small
 * preferences file, by video id.
 */
@Singleton
class OnlineSongKeeperImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadsLazy: dagger.Lazy<MusicDownloadRepository>,
    private val records: DownloadRecordDao,
    private val scan: ScanLibraryUseCase,
    private val library: LibraryRepository,
    private val preparer: dagger.Lazy<OnlineMixPreparer>,
    private val feed: dagger.Lazy<OnlineMixFeed>,
) : OnlineSongKeeper {
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val lock = Mutex()
    private val _status = MutableStateFlow<Map<String, KeepStatus>>(emptyMap())
    private var loaded = false

    override val status: StateFlow<Map<String, KeepStatus>> = _status.asStateFlow()

    init {
        // What was kept before is known by the time the queue is shown, read off the main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { load() } }
    }

    override suspend fun keep(song: Song): Song? = withContext(Dispatchers.IO) {
        val videoId = OnlineSongs.keyOf(song.uri)?.let(OnlineSongs::videoIdOf) ?: return@withContext null
        load()
        lock.withLock {
            // Kept before (by hand or by itself), or the library has this recording already.
            (_status.value[videoId] as? KeepStatus.Kept)?.let { kept ->
                librarySong(kept.uri, song)?.let { return@withContext it }
                // Saved, and the library hasn't listed it yet: not a second copy.
                if (stillThere(kept.uri)) return@withContext null
            }
            if (_status.value[videoId] == KeepStatus.Keeping) return@withContext null
            libraryCopyOf(song)?.let { existing ->
                remember(videoId, existing.uri)
                return@withContext existing
            }
            set(videoId, KeepStatus.Keeping)
        }
        // Outside the lock: a FLAC download takes a while, and plays to the end are counted under it.
        run {
            try {
                // Saved while it still downloads: the whole file.
                val file = OnlineSongs.preparedFile(context.cacheDir, videoId, song.uri.substringAfterLast('/'))
                OnlineStreams.settle(file.path)
                val source = if (file.extension == "mp3") file else {
                    findLossless(videoId, song)
                    OnlineSongs.preparedFile(context.cacheDir, videoId)
                }
                val saved = lock.withLock { copyIntoLibrary(videoId, song, source) }
                // Saved either way: a song the library hasn't listed yet is still kept, never copied twice.
                remember(videoId, saved.library?.uri ?: saved.fileUri)
                DiagnosticsLog.line("KEEP", "kept video=$videoId inLibrary=${saved.library != null}")
                saved.library
            } catch (e: CancellationException) {
                set(videoId, null)
                throw e
            } catch (e: KeepException) {
                set(videoId, KeepStatus.Failed(e.message ?: "Not saved"))
                DiagnosticsLog.line("KEEP", "failed video=$videoId ${e.message}")
                null
            } catch (e: HarmonyDownloadException) {
                set(videoId, KeepStatus.Failed(e.userMessage))
                DiagnosticsLog.error("KEEP", "keeping an online song failed: ${e.userMessage}", e)
                null
            } catch (e: Exception) {
                set(videoId, KeepStatus.Failed("Not saved (${e.javaClass.simpleName})"))
                DiagnosticsLog.error("KEEP", "keeping an online song failed", e)
                null
            }
        }
    }

    override suspend fun finished(song: Song): Int = withContext(Dispatchers.IO) {
        val videoId = OnlineSongs.keyOf(song.uri)?.let(OnlineSongs::videoIdOf) ?: return@withContext 0
        lock.withLock {
            val count = prefs.getInt(PLAYS + videoId, 0) + 1
            val recent = listOf(song) + readRecent().filter { it.id != song.id }
            val json = JSONArray(recent.take(RECENT_LIMIT).mapNotNull { s ->
                val id = OnlineSongs.keyOf(s.uri)?.let(OnlineSongs::videoIdOf) ?: return@mapNotNull null
                JSONObject().put("id", id).put("title", s.title).put("artist", s.artist).put("album", s.album).put("ms", s.durationMs)
                    .put("file", s.uri.substringAfterLast('/'))
            })
            prefs.edit().putInt(PLAYS + videoId, count).putString(RECENT, json.toString()).apply()
            count
        }
    }

    override suspend fun recentlyFinished(): List<Song> = withContext(Dispatchers.IO) { readRecent() }

    private fun readRecent(): List<Song> = runCatching {
        val json = JSONArray(prefs.getString(RECENT, null) ?: return emptyList())
        (0 until json.length()).map { json.getJSONObject(it) }.map { s ->
            val id = s.getString("id")
            val file = OnlineSongs.preparedFile(context.cacheDir, id, s.optString("file"))
            OnlineSongs.song(id, "file://" + file.path, s.getString("title"), s.getString("artist"), s.getString("album"), s.getLong("ms"))
        }
    }.getOrDefault(emptyList())

    /** Brings the real FLAC of [song] into the online cache. Returns without it only when no source has it. */
    private suspend fun findLossless(videoId: String, song: Song) {
        if (OnlineSongs.fileFor(context.cacheDir, videoId).isFile) return
        val track = feed.get().state.value.candidates.firstOrNull { it.videoId == videoId }?.track
            ?: CatalogTrack(videoId, song.title, listOf(song.artist), song.album, null, song.durationMs, CatalogKind.SONG, null, null)
        val outcome = preparer.get().prepareLossless(track)
        DiagnosticsLog.line("KEEP", "lossless video=$videoId outcome=${outcome.javaClass.simpleName}")
        throw KeepException(
            when (outcome) {
                is PrepareOutcome.Ready, is PrepareOutcome.NotAvailable, is PrepareOutcome.RejectedAudio -> return
                // The FLAC may well exist: not settled with a lossy copy, a tap tries again.
                is PrepareOutcome.NotVerified -> "FLAC: ${outcome.reason}"
                is PrepareOutcome.TemporaryError -> "FLAC: ${outcome.reason}"
                is PrepareOutcome.Held -> "FLAC: ${outcome.reason}"
            },
        )
    }

    /** A kept file: where it was saved, and the library's song for it once the library lists it. */
    private class Saved(val fileUri: String, val library: Song?)

    private suspend fun copyIntoLibrary(videoId: String, song: Song, source: File): Saved {
        val downloads = downloadsLazy.get()
        if (!source.isFile) throw KeepException("No longer on the phone: play it in a mix again to save it")
        val staging = File(context.cacheDir, STAGING).apply { mkdirs() }
        val copy = File(staging, source.name)
        try {
            source.copyTo(copy, overwrite = true)
            val info = try {
                when (copy.extension) {
                    "mp3" -> downloads.validateStagedMp3(copy)
                    "m4a" -> downloads.m4aDurationMs(copy).let { null }
                    else -> downloads.validateStagedFlac(copy)
                }
            } catch (e: HarmonyDownloadException) {
                throw KeepException("The file is not whole: ${e.userMessage}")
            }
            val name = listOf(song.artist, song.title).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { videoId }
            // From here on the file is the library's: no cancellation half-way through.
            val saved = withContext(NonCancellable) {
                val (published, origin) = when (copy.extension) {
                    "mp3" -> downloads.publishStagedMp3(copy, name) to ONLINE_MP3_SOURCE
                    "m4a" -> downloads.publishStagedM4a(copy, name) to DownloadSource.YTCONVERTER.name
                    else -> downloads.publishStagedFlac(copy, name) to DownloadSource.SPOTIFLAC.name
                }
                records.upsert(
                    DownloadRecordEntity(
                        uri = published.uri.toString(), title = song.title, artist = song.artist,
                        source = origin, provider = "online mix", format = info?.codec ?: downloads.m4aCodec(source),
                        bitDepth = info?.bitDepth, sampleRateHz = info?.sampleRateHz, fileSizeBytes = published.sizeBytes,
                        downloadedAt = System.currentTimeMillis(), soulseekUsername = null,
                        originalTrackId = OnlineSongs.keyFor(videoId), isrc = null,
                    ),
                )
                published
            }
            val fileUri = saved.uri.toString()
            // Android may list a new file a moment after it is saved: look again briefly.
            repeat(LIBRARY_LOOKS) { attempt ->
                if (attempt > 0) delay(LIBRARY_LOOK_GAP_MS)
                scan(force = false).collect { }
                librarySong(fileUri, song)?.let { return Saved(fileUri, it) }
            }
            return Saved(fileUri, null)
        } finally {
            if (copy.exists()) copy.delete()
        }
    }

    /** The library's song for the saved file at [uri] (by MediaStore row), or the library's copy of the same recording. */
    private suspend fun librarySong(uri: String, song: Song): Song? {
        val songs = library.observeSongs().first()
        return KeptFileMatch.librarySong(songs, uri, mediaRowIdOf(uri)) ?: libraryCopyOf(song, songs)
    }

    /** Whether the file saved at [uri] is still there (the person may have deleted it since). */
    private fun stillThere(uri: String): Boolean = runCatching {
        context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
    }.getOrDefault(false)

    /** The MediaStore row of a saved file: in its address, or (a chosen folder's document) asked of Android. */
    private fun mediaRowIdOf(uri: String): Long? = KeptFileMatch.mediaRowId(uri) ?: runCatching {
        MediaStore.getMediaUri(context, Uri.parse(uri))?.let { KeptFileMatch.mediaRowId(it.toString()) }
    }.getOrNull()

    /** The library's song of the same recording as [song] (artist, title, version, length), or null. */
    private suspend fun libraryCopyOf(song: Song, songs: List<Song>? = null): Song? {
        val probe = TrackIdentity.of(song.title, song.artist, song.durationMs)
        return (songs ?: library.observeSongs().first()).firstOrNull {
            it.id >= 0 && TrackIdentity.same(probe, TrackIdentity.of(it.title, it.artist, it.durationMs))
        }
    }

    private fun remember(videoId: String, uri: String) {
        prefs.edit().putString(KEPT + videoId, uri).apply()
        set(videoId, KeepStatus.Kept(uri))
    }

    private fun set(videoId: String, status: KeepStatus?) =
        _status.update { if (status == null) it - videoId else it + (videoId to status) }

    /** The songs kept before, read once. */
    @Synchronized
    private fun load() {
        if (loaded) return
        loaded = true
        val kept = prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(KEPT) && value is String) key.removePrefix(KEPT) to KeepStatus.Kept(value) else null
        }
        _status.update { current -> kept.toMap() + current }
    }

    private class KeepException(message: String) : Exception(message)

    private companion object {
        const val PREFS = "online_keep"
        const val KEPT = "kept:"
        const val PLAYS = "plays:"
        const val RECENT = "recent"
        const val RECENT_LIMIT = 30
        const val STAGING = "keep-staging"
        const val LIBRARY_LOOKS = 3
        const val LIBRARY_LOOK_GAP_MS = 1_500L
    }
}
