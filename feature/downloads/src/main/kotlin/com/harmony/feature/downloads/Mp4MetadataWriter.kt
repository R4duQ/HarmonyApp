package com.harmony.feature.downloads

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * Writes a song's tags and cover into an MP4/M4A file (moov/udta/meta/ilst,
 * the iTunes-style items Android's MediaMetadataRetriever reads), for a Dolby
 * Atmos file saved as a song of its own. Amazon's Dolby files come untagged.
 *
 * Only the moov box changes; the audio is copied byte for byte. When moov comes
 * before the audio, every absolute offset that points past it moves by the
 * change in its size: the chunk offsets (stco, co64) and a fragment's explicit
 * base offset (tfhd). The fragment index (mfra) is dropped rather than rewritten;
 * players find fragments without it. A layout it cannot move safely (a segment
 * index before moov, an offset that no longer fits) is left alone: [rewrite]
 * returns false and the caller keeps the file as it came.
 */
internal object Mp4MetadataWriter {

    fun rewrite(
        source: File,
        output: File,
        tags: FlacMetadataWriter.Tags,
        artwork: FlacMetadataWriter.Artwork?,
    ): Boolean = runCatching {
        RandomAccessFile(source, "r").use { input ->
            val boxes = topLevel(input) ?: return false
            if (boxes.firstOrNull()?.type != "ftyp") return false
            val moovIndex = boxes.indexOfFirst { it.type == "moov" }
            if (moovIndex < 0 || boxes.count { it.type == "moov" } != 1) return false
            val moov = boxes[moovIndex]
            if (moov.size > MAX_MOOV_BYTES) return false
            // A segment index before moov measures distances across it.
            if (boxes.take(moovIndex).any { it.type == "sidx" }) return false

            val oldMoov = read(input, moov.offset, moov.size.toInt())
            val newMoov = rebuildMoov(oldMoov, moov.headerSize, tags, artwork) ?: return false
            val delta = newMoov.size.toLong() - moov.size
            val oldMoovEnd = moov.offset + moov.size
            val after = boxes.drop(moovIndex + 1)
            val shifts = delta != 0L && after.any { it.type == "mdat" || it.type == "moof" }
            if (shifts && !patchChunkOffsets(newMoov, 8, newMoov.size, oldMoovEnd, delta)) return false

            output.outputStream().buffered().use { out ->
                for (box in boxes) {
                    when {
                        box === moov -> out.write(newMoov)
                        shifts && box.type == "mfra" -> Unit
                        shifts && box.type == "moof" -> {
                            if (box.size > MAX_MOOV_BYTES) return false
                            val bytes = read(input, box.offset, box.size.toInt())
                            if (!patchFragmentBase(bytes, box.headerSize, bytes.size, oldMoovEnd, delta)) return false
                            out.write(bytes)
                        }
                        else -> copy(input, box.offset, box.size, out)
                    }
                }
            }
            true
        }
    }.getOrElse { false }.also { written -> if (!written) output.delete() }

    /** The text items in [file]'s ilst, by atom name ("©nam", "©ART"…); for checks and tests. */
    internal fun readTextTags(file: File): Map<String, String> = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val moov = topLevel(input)?.firstOrNull { it.type == "moov" } ?: return emptyMap()
            val bytes = read(input, moov.offset, moov.size.toInt())
            val udta = children(bytes, moov.headerSize, bytes.size)?.firstOrNull { it.type == "udta" } ?: return emptyMap()
            val meta = children(bytes, udta.bodyStart, udta.end)?.firstOrNull { it.type == "meta" } ?: return emptyMap()
            val ilst = children(bytes, metaBodyStart(bytes, meta), meta.end)?.firstOrNull { it.type == "ilst" } ?: return emptyMap()
            children(bytes, ilst.bodyStart, ilst.end).orEmpty().mapNotNull { item ->
                val data = children(bytes, item.bodyStart, item.end)?.firstOrNull { it.type == "data" } ?: return@mapNotNull null
                if (be32(bytes, data.bodyStart) != 1) return@mapNotNull null
                item.type to String(bytes, data.bodyStart + 8, data.end - data.bodyStart - 8, StandardCharsets.UTF_8)
            }.toMap()
        }
    }.getOrElse { emptyMap() }

    // --- moov --------------------------------------------------------------

    private fun rebuildMoov(
        moov: ByteArray,
        headerSize: Int,
        tags: FlacMetadataWriter.Tags,
        artwork: FlacMetadataWriter.Artwork?,
    ): ByteArray? {
        val kids = children(moov, headerSize, moov.size) ?: return null
        val oldUdta = kids.firstOrNull { it.type == "udta" }
        val udtaKids = oldUdta?.let { children(moov, it.bodyStart, it.end) ?: return null }.orEmpty()
        val oldMeta = udtaKids.firstOrNull { it.type == "meta" }

        // The items already there stay, unless Harmony writes the same one.
        val written = items(tags, artwork)
        val writtenTypes = written.filter { it.freeFormKey == null }.map { it.type }.toSet()
        val writtenFreeFormKeys = written.mapNotNull { it.freeFormKey }.toSet()
        val kept = ByteArrayOutputStream()
        if (oldMeta != null) {
            val metaKids = children(moov, metaBodyStart(moov, oldMeta), oldMeta.end) ?: return null
            val handler = metaKids.firstOrNull { it.type == "hdlr" && it.end - it.bodyStart >= 12 }
                ?.let { latin1(moov, it.bodyStart + 8, 4) }
            // Only an iTunes item list ("mdir") is kept; QuickTime's keyed lists are replaced.
            if (handler == "mdir") {
                metaKids.firstOrNull { it.type == "ilst" }?.let { ilst ->
                    for (item in children(moov, ilst.bodyStart, ilst.end) ?: return null) {
                        val replace = if (item.type == "----") {
                            writtenFreeFormKeys.isNotEmpty() && freeFormKey(moov, item) in writtenFreeFormKeys
                        } else {
                            item.type in writtenTypes
                        }
                        if (!replace) kept.write(moov, item.start, item.end - item.start)
                    }
                }
            }
        }
        if (written.isEmpty() && kept.size() == 0) return null

        val ilst = box("ilst", kept.toByteArray() + written.fold(ByteArray(0)) { acc, item -> acc + item.bytes })
        val hdlr = box("hdlr", ByteArray(8) + latin1Bytes("mdir") + latin1Bytes("appl") + ByteArray(9))
        val meta = box("meta", ByteArray(4) + hdlr + ilst)

        val udtaBody = ByteArrayOutputStream()
        udtaKids.filter { it.type != "meta" }.forEach { udtaBody.write(moov, it.start, it.end - it.start) }
        udtaBody.write(meta)
        val udta = box("udta", udtaBody.toByteArray())

        val body = ByteArrayOutputStream()
        kids.filter { it.type != "udta" }.forEach { body.write(moov, it.start, it.end - it.start) }
        body.write(udta)
        return box("moov", body.toByteArray())
    }

    private class WrittenItem(
        val type: String,
        val bytes: ByteArray,
        val freeFormKey: Pair<String, String>? = null,
    )

    /** Reads the `(mean, name)` key of an iTunes free-form `"----"` item, or null if absent/malformed. */
    private fun freeFormKey(bytes: ByteArray, item: Child): Pair<String, String>? {
        val kids = children(bytes, item.bodyStart, item.end) ?: return null
        val mean = kids.firstOrNull { it.type == "mean" && it.end - it.bodyStart >= 4 } ?: return null
        val name = kids.firstOrNull { it.type == "name" && it.end - it.bodyStart >= 4 } ?: return null
        val meanText = String(bytes, mean.bodyStart + 4, mean.end - mean.bodyStart - 4, StandardCharsets.UTF_8)
        val nameText = String(bytes, name.bodyStart + 4, name.end - name.bodyStart - 4, StandardCharsets.UTF_8)
        return meanText to nameText
    }

    private fun items(tags: FlacMetadataWriter.Tags, artwork: FlacMetadataWriter.Artwork?): List<WrittenItem> {
        val out = mutableListOf<WrittenItem>()
        fun text(type: String, value: String) {
            if (value.isNotBlank()) out += WrittenItem(type, box(type, data(1, value.trim().toByteArray(StandardCharsets.UTF_8))))
        }
        text("©nam", tags.title)
        text("©ART", tags.artist)
        text("©alb", tags.album)
        text("aART", tags.albumArtist)
        text("©day", tags.date)
        if (tags.trackNumber > 0) {
            out += WrittenItem("trkn", box("trkn", data(0, byteArrayOf(0, 0) + u16(tags.trackNumber) + u16(tags.totalTracks.coerceAtLeast(0)) + ByteArray(2))))
        }
        if (tags.discNumber > 0) {
            out += WrittenItem("disk", box("disk", data(0, byteArrayOf(0, 0) + u16(tags.discNumber) + u16(tags.totalDiscs.coerceAtLeast(0)))))
        }
        if (artwork != null && artwork.bytes.isNotEmpty()) {
            val type = if (artwork.mimeType == "image/png") 14 else 13
            out += WrittenItem("covr", box("covr", data(type, artwork.bytes)))
        }
        if (tags.isrc.isNotBlank()) {
            // A free-form item: com.apple.iTunes:ISRC.
            val mean = box("mean", ByteArray(4) + latin1Bytes("com.apple.iTunes"))
            val name = box("name", ByteArray(4) + latin1Bytes("ISRC"))
            out += WrittenItem(
                type = "----",
                bytes = box("----", mean + name + data(1, tags.isrc.trim().toByteArray(StandardCharsets.UTF_8))),
                freeFormKey = "com.apple.iTunes" to "ISRC",
            )
        }
        return out
    }

    private fun data(type: Int, value: ByteArray) = box("data", be32Bytes(type) + ByteArray(4) + value)

    // --- offsets -------------------------------------------------------------

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "moof", "traf")

    /** Moves stco/co64 entries at or past [from] by [delta]; false when one no longer fits. */
    private fun patchChunkOffsets(bytes: ByteArray, start: Int, end: Int, from: Long, delta: Long): Boolean {
        for (box in children(bytes, start, end) ?: return false) {
            when (box.type) {
                in CONTAINERS -> if (!patchChunkOffsets(bytes, box.bodyStart, box.end, from, delta)) return false
                "stco" -> {
                    val count = be32(bytes, box.bodyStart + 4)
                    if (count < 0 || box.bodyStart + 8 + count.toLong() * 4 > box.end) return false
                    for (i in 0 until count) {
                        val at = box.bodyStart + 8 + i * 4
                        val value = be32(bytes, at).toLong() and 0xFFFFFFFFL
                        if (value >= from) {
                            val moved = value + delta
                            if (moved < 0 || moved > 0xFFFFFFFFL) return false
                            putBe32(bytes, at, moved.toInt())
                        }
                    }
                }
                "co64" -> {
                    val count = be32(bytes, box.bodyStart + 4)
                    if (count < 0 || box.bodyStart + 8 + count.toLong() * 8 > box.end) return false
                    for (i in 0 until count) {
                        val at = box.bodyStart + 8 + i * 8
                        val value = be64(bytes, at)
                        if (value >= from) putBe64(bytes, at, value + delta)
                    }
                }
            }
        }
        return true
    }

    /** Moves a fragment's explicit base offset (tfhd flag 0x1) at or past [from] by [delta]. */
    private fun patchFragmentBase(bytes: ByteArray, start: Int, end: Int, from: Long, delta: Long): Boolean {
        for (box in children(bytes, start, end) ?: return false) {
            when (box.type) {
                "traf" -> if (!patchFragmentBase(bytes, box.bodyStart, box.end, from, delta)) return false
                "tfhd" -> {
                    val flags = be32(bytes, box.bodyStart) and 0xFFFFFF
                    if (flags and 0x1 != 0) {
                        val at = box.bodyStart + 8
                        if (at + 8 > box.end) return false
                        val value = be64(bytes, at)
                        if (value >= from) putBe64(bytes, at, value + delta)
                    }
                }
            }
        }
        return true
    }

    // --- boxes ---------------------------------------------------------------

    private class TopBox(val type: String, val offset: Long, val size: Long, val headerSize: Int)

    private class Child(val type: String, val start: Int, val end: Int, val headerSize: Int) {
        val bodyStart get() = start + headerSize
    }

    private fun topLevel(input: RandomAccessFile): List<TopBox>? {
        val length = input.length()
        val boxes = mutableListOf<TopBox>()
        var position = 0L
        while (position < length) {
            if (length - position < 8) return null
            input.seek(position)
            val small = input.readInt().toLong() and 0xFFFFFFFFL
            val typeBytes = ByteArray(4).also(input::readFully)
            var header = 8
            val size = when (small) {
                1L -> {
                    if (length - position < 16) return null
                    header = 16
                    input.readLong()
                }
                0L -> length - position
                else -> small
            }
            if (size < header || position + size > length) return null
            boxes += TopBox(String(typeBytes, StandardCharsets.ISO_8859_1), position, size, header)
            position += size
        }
        return boxes
    }

    private fun children(bytes: ByteArray, start: Int, end: Int): List<Child>? {
        val out = mutableListOf<Child>()
        var position = start
        while (position < end) {
            if (end - position < 8) return null
            val small = be32(bytes, position).toLong() and 0xFFFFFFFFL
            var header = 8
            val size = when (small) {
                1L -> {
                    if (end - position < 16) return null
                    header = 16
                    be64(bytes, position + 8)
                }
                0L -> (end - position).toLong()
                else -> small
            }
            if (size < header || position + size > end) return null
            out += Child(latin1(bytes, position + 4, 4), position, (position + size).toInt(), header)
            position += size.toInt()
        }
        return out
    }

    /** ISO's meta is a full box (4 bytes of version and flags); QuickTime's is not. */
    private fun metaBodyStart(bytes: ByteArray, meta: Child): Int =
        // QuickTime's starts straight with its hdlr box; ISO's has the 4 bytes first.
        if (meta.end - meta.bodyStart >= 8 && latin1(bytes, meta.bodyStart + 4, 4) == "hdlr") meta.bodyStart
        else meta.bodyStart + 4

    private fun box(type: String, body: ByteArray): ByteArray = be32Bytes(body.size + 8) + latin1Bytes(type) + body

    private fun read(input: RandomAccessFile, offset: Long, length: Int): ByteArray =
        ByteArray(length).also { input.seek(offset); input.readFully(it) }

    private fun copy(input: RandomAccessFile, offset: Long, length: Long, out: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        input.seek(offset)
        var left = length
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (read < 0) throw java.io.EOFException("The file ended early.")
            out.write(buffer, 0, read)
            left -= read
        }
    }

    private fun latin1(bytes: ByteArray, at: Int, length: Int) = String(bytes, at, length, StandardCharsets.ISO_8859_1)
    private fun latin1Bytes(text: String) = text.toByteArray(StandardCharsets.ISO_8859_1)
    private fun u16(value: Int) = byteArrayOf((value shr 8 and 0xFF).toByte(), (value and 0xFF).toByte())
    private fun be32Bytes(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())

    private fun be32(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF shl 24) or (bytes[at + 1].toInt() and 0xFF shl 16) or
            (bytes[at + 2].toInt() and 0xFF shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private fun be64(bytes: ByteArray, at: Int): Long =
        (be32(bytes, at).toLong() and 0xFFFFFFFFL shl 32) or (be32(bytes, at + 4).toLong() and 0xFFFFFFFFL)

    private fun putBe32(bytes: ByteArray, at: Int, value: Int) {
        bytes[at] = (value ushr 24).toByte(); bytes[at + 1] = (value ushr 16).toByte()
        bytes[at + 2] = (value ushr 8).toByte(); bytes[at + 3] = value.toByte()
    }

    private fun putBe64(bytes: ByteArray, at: Int, value: Long) {
        putBe32(bytes, at, (value ushr 32).toInt())
        putBe32(bytes, at + 4, value.toInt())
    }

    private const val MAX_MOOV_BYTES = 32L * 1024 * 1024
}
