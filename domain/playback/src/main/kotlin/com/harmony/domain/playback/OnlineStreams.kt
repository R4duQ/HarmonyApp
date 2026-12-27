package com.harmony.domain.playback

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import kotlinx.coroutines.delay

/**
 * Online songs that play while they are still downloading, by the path their
 * finished file will have. The player reads the download as it grows, and goes
 * on with that same download to the song's end: the finished file is laid out
 * differently, so it is only for whoever opens the song later.
 */
object OnlineStreams {
    /** A download, in whatever file it is now ([find]): a `.part` until all of it came. */
    class Stream(private val find: () -> File?) {
        /** The whole download, once it came. */
        @Volatile var whole: File? = null

        /** Nothing more happens to it: the finished file is in its place, or it won't be. */
        @Volatile var over = false

        fun file(): File? = whole ?: find()
    }

    // The song playing, and the one before it: that may still be fading out.
    private const val KEPT = 2
    private val streams = LinkedHashMap<String, Stream>()

    fun get(path: String): Stream? = synchronized(streams) { streams[path] }

    /** Makes [stream] what plays for [path]; returns the ones no longer needed. */
    fun put(path: String, stream: Stream): List<Stream> = synchronized(streams) {
        val gone = listOfNotNull(streams.remove(path)).filter { it !== stream }.toMutableList()
        streams[path] = stream
        while (streams.size > KEPT) gone += streams.remove(streams.keys.first())!!
        gone
    }

    /** Waits until the song at [path] is no longer downloading. */
    suspend fun settle(path: String) {
        while (get(path)?.over == false) delay(100)
    }
}

/** Reads a [OnlineStreams.Stream] from any place, waiting for what hasn't come yet. For one thread at a time. */
class StreamReader(private val stream: OnlineStreams.Stream) {
    /** The download being read, without `.part`: always the same one, or places in it would mean something else. */
    private var source: File? = null
    private var open: RandomAccessFile? = null
    private var position = 0L

    /** The length, once the whole song came; null before. */
    val length: Long? get() = stream.whole?.length()

    fun open(at: Long) {
        close()
        position = at
    }

    /** Up to [size] bytes into [into]; -1 at the end of the song. */
    @Throws(IOException::class)
    fun read(into: ByteArray, offset: Int, size: Int): Int {
        while (true) {
            // Looked at before the bytes, and in this order: what came in between is read, not missed.
            val over = stream.over
            val whole = stream.whole
            val file = open ?: find()?.also { open = it }
            if (file != null && position < file.length()) {
                file.seek(position)
                val read = file.read(into, offset, size)
                if (read > 0) { position += read; return read }
            }
            if (whole != null) {
                if (whole != source) throw IOException("the song came as another file")
                return -1
            }
            if (over) throw IOException("the song did not finish downloading")
            try {
                Thread.sleep(POLL_MS)
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
        }
    }

    private fun find(): RandomAccessFile? {
        val now = source ?: stream.file()?.let { File(it.path.removeSuffix(PART)) }?.also { source = it } ?: return null
        // Renamed when it is whole, perhaps between the two looks.
        for (name in listOf(now, File(now.path + PART), now)) {
            try { return RandomAccessFile(name, "r") } catch (_: java.io.FileNotFoundException) { }
        }
        return null
    }

    fun close() {
        open?.close()
        open = null
    }

    private companion object {
        const val PART = ".part"
        const val POLL_MS = 50L
    }
}
