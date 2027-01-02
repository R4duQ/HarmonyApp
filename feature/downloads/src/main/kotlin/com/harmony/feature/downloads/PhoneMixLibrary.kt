package com.harmony.feature.downloads

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import com.harmony.core.media.metadata.TagParsers
import com.harmony.core.media.model.MediaCandidate
import com.harmony.core.media.scanner.SafTreeSource
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.online.CatalogTrack
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.abs

internal data class PhoneMixRecording(
    val file: MediaCandidate,
    val identity: TrackIdentity,
) {
    val cacheId: String get() {
        val key = "phone-mp3-v1|${file.uri}|${file.sizeBytes}|${file.lastModified}"
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8)
            .joinToString("") { "%02x".format(it) }
    }
}

/** Resolve only recordings in the on-device directory that the listener picked. */
internal class PhoneMixLibrary(private val context: Context) {
    private val lock = Mutex()
    private data class Index(
        val tree: Uri,
        val refreshAt: Long,
        val byFile: Map<MediaCandidate, PhoneMixRecording?>,
        val byIdentity: Map<String, List<PhoneMixRecording>>,
    )
    private var index: Index? = null

    suspend fun find(folder: String, track: CatalogTrack): PhoneMixRecording? = lock.withLock {
        val tree = Uri.parse(folder)
        val resolver = context.contentResolver
        if (tree.authority != LOCAL_DOCUMENTS || !DocumentsContract.isTreeUri(tree) ||
            resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }
        ) throw SecurityException("Music folder access is missing")

        val wanted = TrackIdentity.of(track.title, track.artist, track.durationMs ?: 0L)
        val now = SystemClock.elapsedRealtime()
        var remembered = index
        if (remembered == null || remembered.tree != tree || now >= remembered.refreshAt) {
            val previous = remembered?.takeIf { it.tree == tree }?.byFile.orEmpty()
            val files = try {
                SafTreeSource(context).queryAll(listOf(tree), includeVideo = true)
            } catch (e: IllegalStateException) {
                throw IOException("The music folder is unavailable", e)
            }
            val recordings = files.associateWith { file ->
                currentCoroutineContext().ensureActive()
                if (previous.containsKey(file)) previous[file] else identify(file)
            }
            remembered = Index(
                tree, SystemClock.elapsedRealtime() + 60_000L, recordings,
                recordings.values.filterNotNull().groupBy { it.identity.key },
            )
            index = remembered
        }
        remembered.byIdentity[wanted.key].orEmpty()
            .filter { TrackIdentity.same(wanted, it.identity) }
            .minByOrNull { abs(wanted.durationMs - it.identity.durationMs) }
    }

    private fun identify(file: MediaCandidate): PhoneMixRecording? {
        if (file.sizeBytes > MAX_SOURCE_BYTES) return null
        val uri = Uri.parse(file.uri)
        val mmr = MediaMetadataRetriever()
        val artist: String?
        val title: String?
        val duration: Long
        try {
            mmr.setDataSource(context, uri)
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()?.takeIf(String::isNotEmpty)
            title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf(String::isNotEmpty)
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
        } catch (_: RuntimeException) {
            return null
        } finally {
            runCatching { mmr.release() }
        }
        if (duration !in 1..1_600_000L) return null
        val name = file.displayName.substringBeforeLast('.')
        val tags = if (artist == null || title == null) TagParsers.parse(file.displayName) {
            context.contentResolver.openInputStream(uri)
        } else emptyMap()
        val lead = artist ?: tags["ARTIST"] ?: tags["TPE1"] ?: name.substringBefore(" - ", "")
        val label = title ?: tags["TITLE"] ?: tags["TIT2"] ?: name.substringAfter(" - ")
        val identity = TrackIdentity.of(label, lead, duration)
        if (identity.artist.isBlank() || identity.title.isBlank()) return null
        return PhoneMixRecording(file, identity)
    }

    companion object {
        const val LOCAL_DOCUMENTS = "com.android.externalstorage.documents"
        const val MAX_SOURCE_BYTES = 256L * 1024 * 1024
    }
}
