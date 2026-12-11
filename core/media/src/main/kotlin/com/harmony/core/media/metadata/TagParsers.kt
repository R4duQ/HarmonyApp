package com.harmony.core.media.metadata

import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale

/**
 * Why hand-rolled parsers exist here at all:
 *
 * MediaMetadataRetriever covers title/artist/album/track/etc., but has no API
 * for ReplayGain tags, embedded lyrics (USLT), or FLAC bit depth. The usual
 * fixes are JAudioTagger (heavy, java.io.File-centric — awkward with SAF
 * streams) or TagLib over JNI (native build complexity we're saving for the
 * DSP core). Since we only need a handful of fields from two well-specified
 * containers, two compact read-only parsers are the smallest correct tool.
 *
 * Both parsers are defensive: any structural surprise returns what was parsed
 * so far rather than throwing. They only ever read the metadata region, never
 * audio frames.
 *
 * Known limitations (documented, accepted for now):
 *  - ID3v2 unsynchronisation (rare in modern files) is not decoded; affected
 *    frames are skipped.
 *  - Ogg/Opus Vorbis comments (inside Ogg pages, not raw FLAC blocks) are not
 *    yet parsed -> no ReplayGain for .ogg/.opus until the Ogg page walker is
 *    added (tracked as remaining work).
 */
object TagParsers {

    /** Case-insensitive key -> value map of the textual tags we care about. */
    fun parse(displayName: String, open: () -> InputStream?): Map<String, String> {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return try {
            when (ext) {
                "flac" -> open()?.use(::parseFlacVorbisComments) ?: emptyMap()
                "mp3" -> open()?.use(::parseId3v2) ?: emptyMap()
                "wav" -> open()?.use(::parseWavId3v2) ?: emptyMap()
                "aiff", "aif" -> open()?.use(::parseAiffId3v2) ?: emptyMap()
                else -> emptyMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    // ------------------------------------------------------------------ FLAC

    /**
     * FLAC layout: "fLaC" magic, then metadata blocks:
     * [1 byte: last-flag(1) + type(7)] [3 bytes: length BE] [payload].
     * Type 4 = VORBIS_COMMENT: [4B vendorLen LE][vendor][4B count LE] then
     * count x ([4B len LE]["KEY=value" UTF-8]).
     */
    internal fun parseFlacVorbisComments(input: InputStream): Map<String, String> {
        val magic = readExactly(input, 4) ?: return emptyMap()
        if (String(magic, Charsets.ISO_8859_1) != "fLaC") return emptyMap()

        val tags = HashMap<String, String>()
        while (true) {
            val header = readExactly(input, 4) ?: break
            val isLast = (header[0].toInt() and 0x80) != 0
            val type = header[0].toInt() and 0x7F
            val length = ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or
                (header[3].toInt() and 0xFF)

            if (type == 4) { // VORBIS_COMMENT
                val block = readExactly(input, length, MAX_TEXT_FRAME_BYTES) ?: break
                var pos = 0
                fun u32le(): Long {
                    if (pos + 4 > block.size) return -1
                    val v = (block[pos].toLong() and 0xFF) or
                        ((block[pos + 1].toLong() and 0xFF) shl 8) or
                        ((block[pos + 2].toLong() and 0xFF) shl 16) or
                        ((block[pos + 3].toLong() and 0xFF) shl 24)
                    pos += 4
                    return v
                }
                val vendorLen = u32le()
                if (vendorLen < 0 || pos + vendorLen > block.size) return tags
                pos += vendorLen.toInt()
                val count = u32le()
                if (count < 0) return tags
                repeat(count.toInt().coerceAtMost(MAX_COMMENTS)) {
                    val len = u32le()
                    if (len < 0 || pos + len > block.size) return tags
                    val comment = String(block, pos, len.toInt(), Charsets.UTF_8)
                    pos += len.toInt()
                    val eq = comment.indexOf('=')
                    if (eq > 0) {
                        tags[comment.substring(0, eq).uppercase(Locale.ROOT)] = comment.substring(eq + 1)
                    }
                }
                return tags // comments found; no need to read further blocks
            } else {
                if (skipExactly(input, length.toLong()) < length) break
            }
            if (isLast) break
        }
        return tags
    }

    // --------------------------------------------------------- WAV / AIFF ID3

    /** Walks RIFF/WAVE chunks to locate an embedded "id3 " or "ID3 " chunk. */
    internal fun parseWavId3v2(input: InputStream): Map<String, String> {
        val header = readExactly(input, 12) ?: return emptyMap()
        val riff = String(header, 0, 4, Charsets.ISO_8859_1)
        val wave = String(header, 8, 4, Charsets.ISO_8859_1)
        if ((riff != "RIFF" && riff != "RF64") || wave != "WAVE") return emptyMap()
        return walkContainerForId3(input, bigEndian = false)
    }

    /** Walks IFF FORM/AIFF chunks to locate an embedded "ID3 " or "id3 " chunk. */
    internal fun parseAiffId3v2(input: InputStream): Map<String, String> {
        val header = readExactly(input, 12) ?: return emptyMap()
        val form = String(header, 0, 4, Charsets.ISO_8859_1)
        val aiff = String(header, 8, 4, Charsets.ISO_8859_1)
        if (form != "FORM" || (aiff != "AIFF" && aiff != "AIFC")) return emptyMap()
        return walkContainerForId3(input, bigEndian = true)
    }

    private fun walkContainerForId3(input: InputStream, bigEndian: Boolean): Map<String, String> {
        repeat(MAX_CONTAINER_CHUNKS) {
            val chunkHeader = readExactly(input, 8) ?: return emptyMap()
            val chunkId = String(chunkHeader, 0, 4, Charsets.ISO_8859_1)
            val chunkSize = if (bigEndian) u32be(chunkHeader, 4) else u32le(chunkHeader, 4)
            if (chunkId == "id3 " || chunkId == "ID3 ") {
                return parseId3v2(input)
            }
            val paddedSize = chunkSize + (chunkSize and 1L)
            if (skipExactly(input, paddedSize) < paddedSize) return emptyMap()
        }
        return emptyMap()
    }

    // ----------------------------------------------------------------- ID3v2

    /**
     * ID3v2.3/2.4 header: "ID3" [2B version] [1B flags] [4B syncsafe size].
     * Frames: [4B id][4B size (syncsafe in v2.4, plain BE in v2.3)][2B flags].
     * Streams frame-by-frame so large binary frames (especially APIC cover art)
     * are skipped without allocating multi-megabyte buffers on the heap.
     */
    internal fun parseId3v2(input: InputStream): Map<String, String> {
        val header = readExactly(input, 10) ?: return emptyMap()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() ||
            header[2] != '3'.code.toByte()
        ) return emptyMap()
        val majorVersion = header[3].toInt()
        if (majorVersion !in 3..4) return emptyMap()
        val flags = header[5].toInt()
        if (flags and 0x80 != 0) return emptyMap() // unsynchronisation: bail out safely
        val tagSize = syncsafe(header, 6)
        if (tagSize <= 0) return emptyMap()

        var remaining = tagSize.toLong()
        // Skip extended header if present.
        if (flags and 0x40 != 0) {
            if (remaining < 4) return emptyMap()
            val extLen = readExactly(input, 4) ?: return emptyMap()
            remaining -= 4
            val extSize = if (majorVersion == 4) syncsafe(extLen, 0) else be32(extLen, 0)
            val extraSkip = if (majorVersion == 4) extSize - 4 else extSize
            if (extraSkip < 0 || extraSkip.toLong() > remaining) return emptyMap()
            if (extraSkip > 0) {
                if (skipExactly(input, extraSkip.toLong()) < extraSkip.toLong()) return emptyMap()
                remaining -= extraSkip.toLong()
            }
        }

        val tags = HashMap<String, String>()
        while (remaining >= 10) {
            val frameHeader = readExactly(input, 10) ?: break
            remaining -= 10
            if (frameHeader[0] == 0.toByte()) break // padding reached
            val id = String(frameHeader, 0, 4, Charsets.ISO_8859_1)
            val frameSize = if (majorVersion == 4) {
                syncsafe(frameHeader, 4)
            } else {
                be32(frameHeader, 4)
            }
            if (frameSize <= 0 || frameSize.toLong() > remaining) break
            remaining -= frameSize.toLong()

            if (id in ID3_TEXT_FRAMES && frameSize <= MAX_TEXT_FRAME_BYTES) {
                val payload = readExactly(input, frameSize, MAX_TEXT_FRAME_BYTES) ?: break
                when (id) {
                    "TXXX" -> parseTxxx(payload, 0, payload.size)?.let { (k, v) ->
                        tags[k.uppercase(Locale.ROOT)] = v
                    }
                    "USLT" -> parseUslt(payload, 0, payload.size)?.let { tags["LYRICS"] = it }
                    "TBPM" -> decodeTextFrame(payload, 0, payload.size)?.let { tags["BPM"] = it }
                    // The standard text frames, kept under their own frame ids.
                    // MediaMetadataRetriever normally reads these, so nothing here
                    // is used unless it comes back empty — see MetadataExtractor,
                    // which prefers MMR and falls back to this map. The FLAC side
                    // has always exposed the equivalent Vorbis comments; this just
                    // stops MP3 from being the format without a safety net.
                    else -> decodeTextFrame(payload, 0, payload.size)?.let { tags[id] = it }
                }
            } else {
                if (skipExactly(input, frameSize.toLong()) < frameSize.toLong()) break
            }
        }
        return tags
    }

    private fun parseTxxx(body: ByteArray, start: Int, size: Int): Pair<String, String>? {
        return decodePair(body, start, size)
    }

    private fun parseUslt(body: ByteArray, start: Int, size: Int): String? {
        if (size < 5) return null
        // [1B encoding][3B language][descriptor \0 lyrics]
        val encoding = body[start].toInt()
        if (charsetFor(encoding) == null) return null
        val dataStart = start + 4
        val end = start + size
        val termLen = terminatorLength(encoding)
        val sep = findTerminator(body, dataStart, end, termLen)
        return if (sep >= 0) {
            val descCharset = detectUtf16BomCharset(body, dataStart, sep - dataStart)
            val valueStart = sep + termLen
            decodeEncodedString(body, valueStart, end - valueStart, encoding, descCharset)
                .trimEnd('\u0000')
                .trimStart('\uFEFF')
        } else {
            decodeEncodedString(body, dataStart, end - dataStart, encoding, fallbackUtf16 = null)
                .trimEnd('\u0000')
                .trimStart('\uFEFF')
        }
    }

    private fun decodeTextFrame(body: ByteArray, start: Int, size: Int): String? {
        if (size < 2) return null
        val encoding = body[start].toInt()
        if (charsetFor(encoding) == null) return null
        return decodeEncodedString(body, start + 1, size - 1, encoding, fallbackUtf16 = null)
            .trim('\u0000', '\uFEFF')
    }

    /** Decodes "[1B enc] description \0 value" used by TXXX. */
    private fun decodePair(body: ByteArray, start: Int, size: Int): Pair<String, String>? {
        if (size < 2) return null
        val encoding = body[start].toInt()
        if (charsetFor(encoding) == null) return null
        val dataStart = start + 1
        val end = start + size
        val termLen = terminatorLength(encoding)
        val sep = findTerminator(body, dataStart, end, termLen)
        if (sep < 0) return null
        val descCharset = detectUtf16BomCharset(body, dataStart, sep - dataStart)
        val key = decodeEncodedString(body, dataStart, sep - dataStart, encoding, fallbackUtf16 = null)
            .trim('\u0000', '\uFEFF')
        val valueStart = sep + termLen
        val value = decodeEncodedString(body, valueStart, end - valueStart, encoding, descCharset)
            .trim('\u0000', '\uFEFF')
        return key to value
    }

    private fun terminatorLength(encodingByte: Int): Int =
        if (encodingByte == 1 || encodingByte == 2) 2 else 1

    private fun findTerminator(body: ByteArray, start: Int, end: Int, termLen: Int): Int {
        if (termLen == 2) {
            var i = start
            while (i + 1 < end) {
                if (body[i] == 0.toByte() && body[i + 1] == 0.toByte()) return i
                i += 2
            }
            return -1
        }
        for (i in start until end) {
            if (body[i] == 0.toByte()) return i
        }
        return -1
    }

    private fun detectUtf16BomCharset(bytes: ByteArray, offset: Int, length: Int): Charset? {
        if (length < 2) return null
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return when {
            b0 == 0xFF && b1 == 0xFE -> Charsets.UTF_16LE
            b0 == 0xFE && b1 == 0xFF -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun decodeEncodedString(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        encodingByte: Int,
        fallbackUtf16: Charset?,
    ): String {
        if (length <= 0) return ""
        if (encodingByte == 1) {
            val bomCharset = detectUtf16BomCharset(bytes, offset, length)
            return if (bomCharset != null) {
                String(bytes, offset + 2, length - 2, bomCharset)
            } else {
                String(bytes, offset, length, fallbackUtf16 ?: Charsets.UTF_16BE)
            }
        }
        val charset = charsetFor(encodingByte) ?: Charsets.ISO_8859_1
        return String(bytes, offset, length, charset)
    }

    private fun charsetFor(encodingByte: Int): Charset? = when (encodingByte) {
        0 -> Charsets.ISO_8859_1
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> null
    }

    // -------------------------------------------------------------- helpers

    private fun syncsafe(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun be32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun u32be(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun u32le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    private fun readExactly(input: InputStream, count: Int, maxBytes: Int = MAX_TEXT_FRAME_BYTES): ByteArray? {
        if (count < 0 || count > maxBytes) return null
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n <= 0) return null
            read += n
        }
        return buffer
    }

    private fun skipExactly(input: InputStream, count: Long): Long {
        var remaining = count
        var scratch: ByteArray? = null
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped <= 0) {
                val buf = scratch ?: ByteArray(8192).also { scratch = it }
                val toRead = minOf(remaining, buf.size.toLong()).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                remaining -= n
            } else {
                remaining -= skipped
            }
        }
        return count - remaining
    }

    private val ID3_TEXT_FRAMES = setOf(
        "TXXX", "USLT", "TBPM",
        "TIT2", "TPE1", "TPE2", "TALB", "TCON", "TCOM",
        "TDRC", "TYER", "TRCK", "TPOS",
    )

    private const val MAX_COMMENTS = 512
    private const val MAX_CONTAINER_CHUNKS = 256
    private const val MAX_TEXT_FRAME_BYTES = 1024 * 1024 // cap per-frame text allocation at 1 MiB
}

/** Interprets ReplayGain values out of a parsed tag map. */
object ReplayGainTags {

    /** e.g. "-6.54 dB" -> -6.54f */
    fun trackGainDb(tags: Map<String, String>): Float? =
        parseDb(tags["REPLAYGAIN_TRACK_GAIN"])

    fun albumGainDb(tags: Map<String, String>): Float? =
        parseDb(tags["REPLAYGAIN_ALBUM_GAIN"])

    private fun parseDb(raw: String?): Float? =
        raw?.trim()
            ?.removeSuffix("dB")?.removeSuffix("DB")?.removeSuffix("db")
            ?.trim()
            ?.replace(',', '.')
            ?.toFloatOrNull()
            ?.takeIf { it in -60f..60f } // sanity bound against corrupt tags
}
