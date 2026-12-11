package com.harmony.domain.library.dolby

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads which Dolby codec an MP4/M4A file holds, from its boxes alone.
 *
 * It finds the first audio track's sample entry (moov/trak/mdia/minf/stbl/stsd):
 * `ec-3` is Dolby Digital Plus, and its `dec3` box says whether Atmos objects
 * (JOC) ride along (ETSI TS 102 366, Annex F: the flag after the substreams);
 * `ac-4` is AC-4. An `enca` entry is encrypted audio, which Harmony does not
 * keep. Works whether `moov` is before or after the audio, and on fragmented
 * files (their `moov` has the same sample entry).
 */
object DolbyMp4Probe {

    data class Info(
        /** The sample entry's format: "ec-3", "ac-4", "ac-3", "mp4a", "fLaC", "alac"… */
        val format: String,
        val codec: DolbyCodec?,
        val encrypted: Boolean,
        val sampleRateHz: Int?,
        val channels: Int?,
    )

    /** Random access to the file's bytes, so tests can use an array. */
    interface Source {
        val size: Long
        fun read(position: Long, length: Int): ByteArray
    }

    fun probe(file: File): Info? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            probe(object : Source {
                override val size = raf.length()
                override fun read(position: Long, length: Int): ByteArray {
                    val out = ByteArray(length)
                    raf.seek(position)
                    raf.readFully(out)
                    return out
                }
            })
        }
    }.getOrNull()

    fun probe(bytes: ByteArray): Info? = runCatching {
        probe(object : Source {
            override val size = bytes.size.toLong()
            override fun read(position: Long, length: Int): ByteArray {
                require(length >= 0 && position >= 0 && position <= bytes.size - length) { "out of range" }
                return bytes.copyOfRange(position.toInt(), position.toInt() + length)
            }
        })
    }.getOrNull()

    fun probe(source: Source): Info? {
        // ftyp first: anything else is not an MP4.
        val first = header(source, 0, source.size) ?: return null
        if (first.type != "ftyp") return null
        val moov = children(source, 0, source.size).firstOrNull { it.type == "moov" } ?: return null
        for (trak in children(source, moov.bodyStart, moov.end).filter { it.type == "trak" }) {
            val mdia = child(source, trak, "mdia") ?: continue
            val hdlr = child(source, mdia, "hdlr")
            if (hdlr != null && hdlr.end - hdlr.bodyStart >= 12) {
                // version/flags (4) + pre_defined (4) + handler_type
                val handler = ascii(source.read(hdlr.bodyStart + 8, 4))
                if (handler != "soun") continue
            }
            val stbl = child(source, mdia, "minf")?.let { child(source, it, "stbl") } ?: continue
            val stsd = child(source, stbl, "stsd") ?: continue
            // full box (4) + entry_count (4), then the sample entries
            val entry = children(source, stsd.bodyStart + 8, stsd.end).firstOrNull() ?: continue
            val info = sampleEntry(source, entry)
            // dec3 without the Atmos flag: the frames themselves may still say so.
            if (info.codec == DolbyCodec.EAC3 && !info.encrypted && framesCarryAtmos(source)) {
                return info.copy(codec = DolbyCodec.EAC3_JOC)
            }
            return info
        }
        return null
    }

    private fun sampleEntry(source: Source, entry: Box): Info {
        // AudioSampleEntry: 6 reserved + 2 data_reference_index + 8 reserved,
        // channelcount (2), samplesize (2), 4 more, samplerate 16.16 (4) = 28 bytes.
        val fixed = if (entry.end - entry.bodyStart >= 28) source.read(entry.bodyStart, 28) else ByteArray(0)
        val entryChannels = if (fixed.size == 28) u16(fixed, 16).takeIf { it > 0 } else null
        val entryRate = if (fixed.size == 28) (u32(fixed, 24) ushr 16).toInt().takeIf { it > 0 } else null
        val boxes = children(source, entry.bodyStart + 28, entry.end)
        var format = entry.type
        val encrypted = entry.type == "enca"
        if (encrypted) {
            // sinf/frma names the format underneath.
            boxes.firstOrNull { it.type == "sinf" }
                ?.let { sinf -> children(source, sinf.bodyStart, sinf.end).firstOrNull { it.type == "frma" } }
                ?.takeIf { it.end - it.bodyStart >= 4 }
                ?.let { format = ascii(source.read(it.bodyStart, 4)) }
        }
        return when (format) {
            "ec-3" -> {
                val dec3 = boxes.firstOrNull { it.type == "dec3" }
                    ?.let { source.read(it.bodyStart, (it.end - it.bodyStart).coerceIn(0L, 64L).toInt()) }
                val parsed = dec3?.let(::parseDec3)
                Info(
                    format = format,
                    codec = if (parsed?.joc == true) DolbyCodec.EAC3_JOC else DolbyCodec.EAC3,
                    encrypted = encrypted,
                    sampleRateHz = parsed?.sampleRateHz ?: entryRate,
                    channels = parsed?.channels ?: entryChannels,
                )
            }
            "ac-4" -> Info(format, DolbyCodec.AC4, encrypted, entryRate, null)
            else -> Info(format, null, encrypted, entryRate, entryChannels)
        }
    }

    internal data class Dec3(val joc: Boolean, val sampleRateHz: Int?, val channels: Int?)

    /** The `dec3` body: data_rate (13 bits), num_ind_sub (3), the substreams, then the JOC flag if present. */
    internal fun parseDec3(body: ByteArray): Dec3? {
        val bits = Bits(body)
        if (body.size < 5) return null
        bits.skip(13)
        val independent = bits.read(3) + 1
        var sampleRate: Int? = null
        var channels: Int? = null
        repeat(independent) { index ->
            val fscod = bits.read(2)
            bits.skip(5 + 1 + 1 + 3) // bsid, reserved, asvc, bsmod
            val acmod = bits.read(3)
            val lfe = bits.read(1)
            bits.skip(3)
            val dependent = bits.read(4)
            if (dependent > 0) bits.skip(9) else bits.skip(1)
            if (index == 0) {
                sampleRate = when (fscod) { 0 -> 48_000; 1 -> 44_100; 2 -> 32_000; else -> null }
                // Dependent substreams add channels the box doesn't count simply: leave it unknown then.
                channels = if (dependent == 0) CHANNELS_BY_ACMOD[acmod] + lfe else null
            }
        }
        if (bits.overrun) return null
        // reserved (7) + flag_ec3_extension_type_a (1), then complexity_index_type_a (8).
        val joc = bits.remaining >= 8 && (bits.read(8) and 0x01) == 1
        return Dec3(joc, sampleRate, channels)
    }

    /**
     * Whether the first E-AC-3 frames say Atmos objects ride along. Some files
     * leave the flag out of `dec3`; the encoder also writes it into each frame's
     * own header (ETSI TS 102 366 Annex E: addbsi, whose first byte ends with
     * flag_ec3_extension_type_a, the same flag as in `dec3`). Reads the start of
     * the first `mdat`, where the first frames are.
     */
    private fun framesCarryAtmos(source: Source): Boolean {
        var scanned = 0
        for (mdat in children(source, 0, source.size)) {
            if (mdat.type != "mdat") continue
            val remaining = FRAME_SCAN_BYTES - scanned
            if (remaining < 8) break
            val length = (mdat.end - mdat.bodyStart).coerceIn(0L, remaining.toLong()).toInt()
            if (length < 8) continue
            scanned += length
            if (eac3FramesCarryAtmos(source.read(mdat.bodyStart, length))) return true
        }
        return false
    }

    /** [data] starts at (or within a few bytes before) an E-AC-3 frame; reads its first independent frames. */
    internal fun eac3FramesCarryAtmos(data: ByteArray): Boolean {
        var at = (0 until minOf(data.size - 1, 64)).firstOrNull {
            data[it] == 0x0B.toByte() && data[it + 1] == 0x77.toByte()
        } ?: return false
        var independent = 0
        while (at + 6 <= data.size && independent < 4) {
            if (data[at] != 0x0B.toByte() || data[at + 1] != 0x77.toByte()) return false
            val header = Bits(data.copyOfRange(at, minOf(data.size, at + 64)))
            header.skip(16)
            val streamType = header.read(2)
            val substream = header.read(3)
            val frameBytes = (header.read(11) + 1) * 2
            if (streamType == 0 && substream == 0) {
                when (eac3FrameAtmos(data.copyOfRange(at, minOf(data.size, at + frameBytes)))) {
                    true -> return true
                    false -> independent++
                    null -> return false
                }
            }
            at += frameBytes
        }
        return false
    }

    /**
     * One E-AC-3 frame's header, read up to addbsi as FFmpeg's decoder reads it
     * (eac3dec.c): true when it carries the Atmos flag, false when not, null when
     * it is not an E-AC-3 frame or ends early.
     */
    internal fun eac3FrameAtmos(frame: ByteArray): Boolean? {
        val b = Bits(frame)
        if (b.read(16) != 0x0B77) return null
        val streamType = b.read(2)
        b.skip(3) // substreamid
        b.skip(11) // frmsiz
        val fscod = b.read(2)
        val blocks = if (fscod == 3) { b.skip(2); 6 } else intArrayOf(1, 2, 3, 6)[b.read(2)]
        val acmod = b.read(3)
        val lfe = b.read(1)
        val bsid = b.read(5)
        if (bsid !in 11..16) return null
        val programs = if (acmod == 0) 2 else 1
        repeat(programs) {
            b.skip(5) // dialnorm
            if (b.read(1) == 1) b.skip(8) // compr
        }
        if (streamType == 1 && b.read(1) == 1) b.skip(16) // chanmap
        if (b.read(1) == 1) { // mixing metadata
            if (acmod > 2) {
                b.skip(2) // dmixmod
                if (acmod and 1 != 0) b.skip(6) // centre mix levels
                if (acmod and 4 != 0) b.skip(6) // surround mix levels
            }
            if (lfe == 1 && b.read(1) == 1) b.skip(5)
            if (streamType == 0) {
                repeat(programs) { if (b.read(1) == 1) b.skip(6) } // program scale
                if (b.read(1) == 1) b.skip(6) // external program scale
                when (b.read(2)) { // mixdef
                    1 -> b.skip(5)
                    2 -> b.skip(12)
                    3 -> b.skip((b.read(5) + 2) * 8)
                }
                if (acmod < 2) repeat(programs) { if (b.read(1) == 1) b.skip(14) } // pan info
                if (b.read(1) == 1) repeat(blocks) { if (blocks == 1 || b.read(1) == 1) b.skip(5) } // mix config
            }
        }
        if (b.read(1) == 1) { // informational metadata
            b.skip(5) // bsmod, copyright, original
            if (acmod == 2) b.skip(4)
            if (acmod >= 6) b.skip(2)
            repeat(programs) { if (b.read(1) == 1) b.skip(8) }
            if (fscod != 3) b.skip(1)
        }
        if (streamType == 0 && blocks != 6) b.skip(1) // convsync
        if (streamType == 2 && (blocks == 6 || b.read(1) == 1)) b.skip(6)
        if (b.read(1) == 1) { // addbsie
            b.skip(6) // addbsil
            val first = b.read(8)
            return if (b.overrun) null else (first and 0x01) == 1
        }
        return if (b.overrun) null else false
    }

    private val CHANNELS_BY_ACMOD = intArrayOf(2, 1, 2, 3, 3, 4, 4, 5)

    private data class Box(val type: String, val start: Long, val bodyStart: Long, val end: Long) {
        val size get() = end - start
    }

    private fun header(source: Source, at: Long, limit: Long): Box? {
        if (at < 0 || limit < at || limit - at < 8) return null
        val head = source.read(at, 8)
        var size = u32(head, 0)
        val type = ascii(head.copyOfRange(4, 8))
        var bodyStart = at + 8
        if (size == 1L) {
            if (limit - at < 16) return null
            val large = source.read(at + 8, 8)
            size = (u32(large, 0) shl 32) or u32(large, 4)
            bodyStart = at + 16
        } else if (size == 0L) {
            size = limit - at
        }
        if (size < bodyStart - at || size > limit - at) return null
        return Box(type, at, bodyStart, at + size)
    }

    private fun children(source: Source, from: Long, to: Long): List<Box> {
        val out = ArrayList<Box>()
        var at = from
        while (at < to && out.size < MAX_CHILDREN) {
            val box = header(source, at, to) ?: break
            out += box
            at = box.end
        }
        return out
    }

    private fun child(source: Source, parent: Box, type: String): Box? =
        children(source, parent.bodyStart, parent.end).firstOrNull { it.type == type }

    private fun u16(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

    private fun u32(bytes: ByteArray, at: Int): Long =
        ((bytes[at].toLong() and 0xFF) shl 24) or ((bytes[at + 1].toLong() and 0xFF) shl 16) or
            ((bytes[at + 2].toLong() and 0xFF) shl 8) or (bytes[at + 3].toLong() and 0xFF)

    private fun ascii(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)

    private class Bits(private val data: ByteArray) {
        private var position = 0
        var overrun = false
            private set
        val remaining: Int get() = data.size * 8 - position

        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                if (position >= data.size * 8) { overrun = true; return value }
                val bit = (data[position / 8].toInt() shr (7 - position % 8)) and 1
                value = (value shl 1) or bit
                position++
            }
            return value
        }

        fun skip(count: Int) {
            position += count
            if (position > data.size * 8) overrun = true
        }
    }

    private const val MAX_CHILDREN = 4096
    private const val FRAME_SCAN_BYTES = 64 * 1024
}
