package com.harmony.playback.service.connect

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.harmony.core.remote.HttpResponse
import com.harmony.core.remote.RangeSource
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Covers kept for the computer: the song playing and the next few, with room to spare. */
private const val MAX_COVERS = 48

/**
 * Serves the songs (and their covers) the computer is told to play, while a
 * Connect session lasts. Every URL carries this session's secret, so only
 * the computer it was given to can fetch anything; nothing else of the
 * phone's is reachable.
 */
internal class PhoneFileServer(private val context: Context, private val listener: PhoneFileListener) {
    @Volatile private var secret = newSecret()
    private fun newSecret() = UUID.randomUUID().toString().replace("-", "")
    private val tracks = ConcurrentHashMap<String, Uri>()
    /** Each song's validator, worked out once (it needs a query), so a computer can resume or check a copy it kept. */
    private val etags = ConcurrentHashMap<String, String>()
    /** The covers last shared (the song playing and what's next), the oldest let go. */
    private val covers = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > MAX_COVERS
    })

    @Volatile private var port = -1

    val gone = GoneSongs()

    /** The phone link: the library for a linked computer, as JSON (null: none offered). */
    @Volatile var library: (() -> ByteArray?)? = null

    /** The phone link: any song's cover by its id, for a linked computer's library pages (null: none). */
    @Volatile var coverOf: ((Long) -> ByteArray?)? = null

    /** An address of this server as seen from the computer at [host] (this phone's address there), with the secret. */
    fun url(host: String, path: String): String = "http://$host:$port$path?t=$secret"

    @Synchronized
    fun start(host: String) {
        port = listener.open(secret, host, ::handle)
    }

    @Synchronized
    fun stop() {
        listener.close(secret)
        secret = newSecret()
        port = -1
        tracks.clear()
        etags.clear()
        covers.clear()
    }

    /** Makes [id] fetchable and returns its URL, as seen from the computer at [host] (this phone's address there). */
    fun share(id: String, uri: Uri, cover: ByteArray?, host: String): Pair<String, String?> {
        tracks[id] = uri
        if (cover != null && cover.isNotEmpty()) covers[id] = cover
        val base = "http://$host:$port"
        val key = Uri.encode(id)
        return "$base/track/$key?t=$secret" to (if (cover != null && cover.isNotEmpty()) "$base/art/$key?t=$secret" else null)
    }

    /** [id]'s cover if it was shared lately, so it isn't read out of its file again. */
    fun sharedCover(id: String): ByteArray? = covers[id]

    /** Makes only [id]'s cover fetchable (a song further down "up next"); null when it has none. */
    fun shareCover(id: String, cover: ByteArray?, host: String): String? {
        if (cover == null || cover.isEmpty()) return null
        covers[id] = cover
        return "http://$host:$port/art/${Uri.encode(id)}?t=$secret"
    }

    private fun handle(req: com.harmony.core.remote.HttpRequest): HttpResponse {
        if (req.query["t"] != secret) return HttpResponse.text(403, "no")
        if (req.path == "/library") {
            val bytes = library?.invoke() ?: return HttpResponse.text(404, "no")
            return HttpResponse.bytes(200, bytes, "application/json; charset=utf-8")
        }
        val parts = req.path.trim('/').split('/')
        if (parts.size != 2) return HttpResponse.text(404, "no")
        val id = parts[1]
        return when (parts[0]) {
            "track" -> {
                val uri = tracks[id] ?: return HttpResponse.text(404, "no")
                // An online song still downloading: the computer gets the finished file, within its own 15 s of patience.
                uri.path?.let { path -> kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(STREAM_WAIT_MS) { com.harmony.domain.playback.OnlineStreams.settle(path) } } }
                val source = runCatching { sourceFor(id, uri) }.getOrNull()
                if (source == null) {
                    gone.missing(id)
                    return HttpResponse.text(404, "gone")
                }
                gone.found(id)
                HttpResponse.ranged(source, req.header("Range"), contentType(uri), req.header("If-Range"), req.header("If-None-Match"))
            }
            "art" -> covers[id]?.let { HttpResponse.bytes(200, it, "image/jpeg") } ?: HttpResponse.text(404, "no")
            "libart" -> id.toLongOrNull()?.let { songId -> runCatching { coverOf?.invoke(songId) }.getOrNull() }
                ?.let { HttpResponse.bytes(200, it, "image/jpeg") } ?: HttpResponse.text(404, "no")
            else -> HttpResponse.text(404, "no")
        }
    }

    private fun sourceFor(id: String, uri: Uri): RangeSource = when (uri.scheme) {
        ContentResolver.SCHEME_FILE, null -> com.harmony.core.remote.FileRangeSource(File(uri.path ?: error("no path")).also { check(it.isFile) })
        else -> ContentRangeSource(context.contentResolver, uri) { length -> etags.getOrPut(id) { etagFor(uri, length) } }
    }

    /**
     * A validator for a content:// song: its size, when it last changed (when
     * the provider says) and which document it is. A re-tagged or replaced file
     * gets another one.
     */
    private fun etagFor(uri: Uri, length: Long): String {
        val modified = listOf(android.provider.MediaStore.MediaColumns.DATE_MODIFIED, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            .firstNotNullOfOrNull { column ->
                runCatching {
                    context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                    }
                }.getOrNull()
            } ?: 0L
        return "\"" + length.toString(16) + "-" + modified.toString(16) + "-" + uri.toString().hashCode().toUInt().toString(16) + "\""
    }

    private fun contentType(uri: Uri): String {
        context.contentResolver.getType(uri)?.let { return it }
        return when (uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "m4a", "aac", "alac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
    }
}

/** The cover inside an online song's prepared file (these have no artwork address); null for any other song. */
internal fun coverInside(uri: Uri): ByteArray? {
    if (com.harmony.domain.playback.OnlineSongs.keyOf(uri.toString()) == null) return null
    val retriever = android.media.MediaMetadataRetriever()
    return try {
        retriever.setDataSource(uri.path)
        retriever.embeddedPicture?.takeIf { it.size in 1..MAX_COVER_BYTES }
    } catch (_: Exception) {
        null // Gone from the cache, or not readable: the song plays without a picture.
    } finally {
        runCatching { retriever.release() }
    }
}

private const val MAX_COVER_BYTES = 2_000_000
private const val STREAM_WAIT_MS = 10_000L

/** A content:// document, readable from any offset. */
private class ContentRangeSource(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val validator: (Long) -> String,
) : RangeSource {
    override val length: Long = resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
        if (afd.length >= 0) afd.length else afd.parcelFileDescriptor.statSize
    } ?: error("can't open $uri")

    override val etag: String get() = validator(length)

    override fun open(offset: Long): InputStream {
        val afd = resolver.openAssetFileDescriptor(uri, "r") ?: error("can't open $uri")
        val stream = afd.createInputStream() as FileInputStream
        stream.channel.position(afd.startOffset.coerceAtLeast(0) + offset)
        return stream
    }
}
