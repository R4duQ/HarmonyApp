package com.harmony.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.player.Art
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

private val SharedImageHttp: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(6))
    .followRedirects(HttpClient.Redirect.NORMAL)
    .build()

private fun defaultFetchUrl(url: String): ByteArray? {
    val req = HttpRequest.newBuilder(URI(url))
        .timeout(Duration.ofSeconds(8))
        .header("User-Agent", "Harmony/1.0 (https://github.com/R4duQ/HarmonyApp; desktop music player)")
        .header("Accept", "image/*,*/*;q=0.8")
        .GET()
        .build()
    val res = SharedImageHttp.send(req, HttpResponse.BodyHandlers.ofByteArray())
    return if (res.statusCode() in 200..299) res.body() else null
}

/** Covers, decoded once and kept while there's room: from the library's files, or from the phone. */
class ImageLoader(
    private val covers: CoverCache,
    private val fetchUrl: (String) -> ByteArray? = ::defaultFetchUrl,
) {
    private class KeyLock {
        val mutex = Mutex()
        var waiters = 0
    }

    private val lock = Any()
    private val memory = LinkedHashMap<String, ImageBitmap>(64, 0.75f, true)
    private var cachedBytes = 0L
    private val inFlight = HashMap<String, KeyLock>()
    private class Failure(val at: Long, val times: Int)
    private val failed = ConcurrentHashMap<String, Failure>()
    private val remotePermits = Semaphore(4)
    /** Each cover not seen before is an ffmpeg: a fast scroll through the albums mustn't start one for every cover it passes. */
    private val localPermits = Semaphore(4)

    /**
     * How long until [art], which didn't load, is worth another try: a phone
     * that was away is asked again soon, then ever later; a file whose cover
     * can't be read, only much later. 0: now.
     */
    fun retryInMs(art: Art): Long {
        val f = failed[key(art)] ?: return 0
        val wait = if (art is Art.Url) (FIRST_RETRY_MS shl (f.times - 1).coerceAtMost(10)).coerceAtMost(FAILED_TTL_MS) else FAILED_TTL_MS
        return (f.at + wait - System.currentTimeMillis()).coerceIn(0, wait)
    }

    fun key(art: Art): String = when (art) {
        is Art.Local -> if (!art.track.hasCover) {
            "f:none"
        } else if (art.track.album.isNotBlank() && !art.track.album.equals("Unknown album", true)) {
            "f:" + art.track.album + "|" + (art.track.albumArtist ?: art.track.artist)
        } else {
            "f:" + art.track.album + "|" + (art.track.albumArtist ?: art.track.artist) + "|" + art.track.path
        }
        is Art.Url -> "u:" + art.url
    }

    fun cached(art: Art): ImageBitmap? {
        if (art is Art.Local && !art.track.hasCover) return null
        val k = key(art)
        return synchronized(lock) { memory[k] }
    }

    suspend fun load(art: Art): ImageBitmap? {
        if (art is Art.Local && !art.track.hasCover) return null
        val k = key(art)
        val keyLock = synchronized(lock) {
            memory[k]?.let { return it }
            inFlight.getOrPut(k) { KeyLock() }.also { it.waiters++ }
        }
        try {
            return keyLock.mutex.withLock {
                synchronized(lock) { memory[k] }?.let { return@withLock it }
                if (retryInMs(art) > 0) return@withLock null
                val image = try {
                    when (art) {
                        is Art.Local -> localPermits.withPermit {
                            withContext(Dispatchers.IO) {
                                covers.coverFor(art.track)?.readBytes()?.let { decodeScaled(it) }
                            }
                        }
                        is Art.Url -> remotePermits.withPermit {
                            withContext(Dispatchers.IO) {
                                fetchUrl(art.url)?.let { decodeScaled(it) }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                if (image != null) {
                    failed.remove(k)
                    put(k, image)
                } else {
                    failed[k] = Failure(System.currentTimeMillis(), (failed[k]?.times ?: 0) + 1)
                }
                image
            }
        } finally {
            synchronized(lock) {
                keyLock.waiters--
                if (keyLock.waiters == 0) inFlight.remove(k)
            }
        }
    }

    private fun put(k: String, image: ImageBitmap) {
        val bytes = imageBytes(image)
        synchronized(lock) {
            memory.remove(k)?.let { cachedBytes -= imageBytes(it) }
            memory[k] = image
            cachedBytes += bytes
            val iter = memory.entries.iterator()
            while ((cachedBytes > MAX_CACHE_BYTES || memory.size > MAX_CACHE_ENTRIES) && memory.size > 1 && iter.hasNext()) {
                val eldest = iter.next()
                cachedBytes -= imageBytes(eldest.value)
                iter.remove()
            }
        }
    }

    private fun decodeScaled(bytes: ByteArray): ImageBitmap {
        val decoded = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
        val w = decoded.width
        val h = decoded.height
        val maxSide = maxOf(w, h)
        if (maxSide <= MAX_IMAGE_DIM || w <= 0 || h <= 0) return decoded
        val scale = MAX_IMAGE_DIM.toFloat() / maxSide
        val dstW = (w * scale).toInt().coerceAtLeast(1)
        val dstH = (h * scale).toInt().coerceAtLeast(1)
        val dst = ImageBitmap(dstW, dstH)
        val paint = Paint().apply { filterQuality = FilterQuality.Medium }
        Canvas(dst).drawImageRect(
            image = decoded,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(w, h),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(dstW, dstH),
            paint = paint,
        )
        return dst
    }

    private fun imageBytes(image: ImageBitmap): Long = image.width.toLong() * image.height.toLong() * 4L

    private companion object {
        const val MAX_IMAGE_DIM = 512
        const val MAX_CACHE_BYTES = 96L * 1024 * 1024
        const val MAX_CACHE_ENTRIES = 400
        const val FIRST_RETRY_MS = 5_000L
        const val FAILED_TTL_MS = 5L * 60_000L
    }
}

/** Gradients for songs without a cover: each album keeps its own, so a library without art still has colour. */
private val Placeholders = listOf(
    listOf(Color(0xFF6D4AFF), Color(0xFF2FB4D8)),
    listOf(Color(0xFFE0578F), Color(0xFF8A4DFF)),
    listOf(Color(0xFFF2994A), Color(0xFFE0578F)),
    listOf(Color(0xFF2BB59A), Color(0xFF3A7BD5)),
    listOf(Color(0xFF5B5FE8), Color(0xFFB26BFF)),
    listOf(Color(0xFFE4A23C), Color(0xFF4CAF7A)),
    listOf(Color(0xFF3A3F8F), Color(0xFF8E54E9)),
    listOf(Color(0xFFDB5A5A), Color(0xFFF2A65A)),
)

private fun placeholderFor(art: Art?): List<Color> {
    val seed = when (art) {
        is Art.Local -> art.track.album + "|" + (art.track.albumArtist ?: art.track.artist)
        is Art.Url -> art.url
        null -> ""
    }
    return Placeholders[(seed.hashCode() and Int.MAX_VALUE) % Placeholders.size]
}

private const val COVER_BEFORE_MS = 250L

/** A cover, or (while there's none) the album's own gradient with a note. */
@Composable
fun ArtImage(
    art: Art?,
    loader: ImageLoader,
    shape: Shape,
    modifier: Modifier = Modifier,
    fallback: Art? = null,
) {
    val artKey = art?.let { loader.key(it) }
    val fallbackKey = fallback?.let { loader.key(it) }
    val initial = art?.let { loader.cached(it) } ?: fallback?.let { loader.cached(it) }
    val image by produceState(initial, artKey, fallbackKey) {
        val ready = art?.let { loader.cached(it) }
        val standIn = fallback?.let { loader.cached(it) }
        if (ready != null || standIn != null) value = ready ?: standIn
        if (ready != null) return@produceState
        // The song before's cover stays a moment, so a quick load doesn't blink; no longer, or it would name the wrong song.
        val before = value.takeIf { standIn == null }
        val clear = launch {
            delay(COVER_BEFORE_MS)
            if (before != null && value === before) value = null
        }
        if (fallback != null && standIn == null) loader.load(fallback)?.let { value = it }
        val own = fallback?.let { loader.cached(it) }
        var primary = art?.let { loader.load(it) }
        clear.cancel()
        value = primary ?: own
        // One that didn't come (the phone was away) is asked for again while it is on screen.
        while (primary == null && art is Art.Url) {
            delay(loader.retryInMs(art).coerceAtLeast(1_000))
            primary = loader.load(art)
            if (primary != null) value = primary
        }
    }
    val colors = remember(art ?: fallback) { placeholderFor(art ?: fallback) }
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(colors.map { it.copy(alpha = 0.85f) })),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            // A soft light from the top-left, and the note.
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent), center = androidx.compose.ui.geometry.Offset.Zero)))
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size((minOf(maxWidth, maxHeight) * 0.34f).coerceIn(14.dp, 64.dp)))
        }
    }
}
