package com.harmony.feature.downloads

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts the audio of a Common Encryption MP4 (ISO/IEC 23001-7) with a known
 * key, for the one format FFmpeg cannot remux: Amazon's AC-4.
 *
 * Everything happens inside the file's own bytes and no box changes size, so
 * every offset in it stays right: each sample is decrypted where it is, the
 * encrypted sample entry (`enca`) gets its real format back from `frma`, and
 * the boxes that only describe the encryption (`sinf`, `senc`, `saiz`, `saio`,
 * `pssh`, the `seig` sample groups) become `free` space, which players skip.
 *
 * Supports `cenc` (AES-CTR) and `cbcs` (AES-CBC, with or without a pattern),
 * whole-sample or subsample encryption, in a plain MP4 (sample tables) or a
 * fragmented one (`moof`/`traf`/`trun`), with the per-sample IVs in `senc` (or
 * its older PIFF `uuid` form). Anything else is refused, never guessed at.
 *
 * Decrypting with a wrong key "succeeds" too: the caller has to check the
 * result ([Ac4FrameCheck]). [Sample.headEncrypted] says whether a sample's
 * first bytes were encrypted, so whether that check can tell at all.
 */
internal object Mp4Cenc {
    class Failure(val stage: String, message: String) : Exception(message)

    class Sample(val offset: Int, val size: Int, val headEncrypted: Boolean)

    class Result(
        /** The audio's own format, e.g. "ac-4". */
        val format: String,
        /** The body of the sample entry's codec box (`dac4` for AC-4), if any. */
        val config: ByteArray?,
        val samples: List<Sample>,
        val wasEncrypted: Boolean,
    )

    private class Box(val type: String, val start: Int, val body: Int, val end: Int)

    private class Protection(
        val scheme: String,
        val ivSize: Int,
        val constantIv: ByteArray?,
        val cryptBlocks: Int,
        val skipBlocks: Int,
    )

    private class AuxEntry(val iv: ByteArray, val subsamples: IntArray?)

    fun decrypt(bytes: ByteArray, key: ByteArray): Result {
        if (key.size != 16) throw Failure("key", "The key is not 16 bytes.")
        val top = children(bytes, 0, bytes.size)
        val moov = top.singleOrNull { it.type == "moov" } ?: throw Failure("structure", "No single moov box.")
        val trak = children(bytes, moov.body, moov.end).filter { it.type == "trak" }.firstOrNull { isAudio(bytes, it) }
            ?: throw Failure("structure", "No audio track.")
        val trackId = trackId(bytes, trak)
        val mdia = child(bytes, trak, "mdia")
        val stbl = child(bytes, child(bytes, mdia, "minf"), "stbl")
        val stsd = child(bytes, stbl, "stsd")
        val entry = children(bytes, stsd.body + 8, stsd.end).firstOrNull() ?: throw Failure("structure", "No sample entry.")
        val entryChildren = children(bytes, entry.body + AUDIO_SAMPLE_ENTRY_SIZE, entry.end)

        val sinf = entryChildren.firstOrNull { it.type == "sinf" }
        val format: String
        val protection: Protection?
        if (entry.type == "enca") {
            sinf ?: throw Failure("structure", "An encrypted entry without sinf.")
            val sinfChildren = children(bytes, sinf.body, sinf.end)
            val frma = sinfChildren.firstOrNull { it.type == "frma" } ?: throw Failure("structure", "No frma.")
            format = ascii(bytes, frma.body)
            val schm = sinfChildren.firstOrNull { it.type == "schm" } ?: throw Failure("structure", "No schm.")
            val scheme = ascii(bytes, schm.body + 4)
            if (scheme != "cenc" && scheme != "cbcs") throw Failure("scheme", "Unsupported encryption scheme.")
            val schi = sinfChildren.firstOrNull { it.type == "schi" } ?: throw Failure("structure", "No schi.")
            val tenc = children(bytes, schi.body, schi.end).firstOrNull { it.type == "tenc" } ?: throw Failure("structure", "No tenc.")
            protection = parseTenc(bytes, tenc, scheme)
        } else {
            format = entry.type
            protection = null
        }
        val config = entryChildren.firstOrNull { it.type != "sinf" && it.type != "btrt" }
            ?.let { bytes.copyOfRange(it.body, it.end) }

        val samples = mutableListOf<Sample>()
        val toFree = mutableListOf<Box>()
        val stblChildren = children(bytes, stbl.body, stbl.end)
        val stsz = stblChildren.firstOrNull { it.type == "stsz" }
        val sampleCountInTables = stsz?.let { u32(bytes, it.body + 8) } ?: 0
        if (sampleCountInTables > 0) {
            val ranges = sampleTable(bytes, stblChildren)
            val aux = stblChildren.firstOrNull { isSenc(bytes, it) }
            toFree += stblChildren.filter { isSenc(bytes, it) || it.type == "saiz" || it.type == "saio" || isSeigGroup(bytes, it) }
            samples += decryptRun(bytes, ranges, aux, protection, key)
        }
        val trex = children(bytes, moov.body, moov.end).firstOrNull { it.type == "mvex" }
            ?.let { mvex -> children(bytes, mvex.body, mvex.end).firstOrNull { it.type == "trex" && u32(bytes, it.body + 4) == trackId } }
        val trexSize = trex?.let { u32(bytes, it.body + 16) } ?: 0
        for (moof in top.filter { it.type == "moof" }) {
            var previousDataEnd = moof.start
            val moofChildren = children(bytes, moof.body, moof.end)
            toFree += moofChildren.filter { it.type == "pssh" }
            for (traf in moofChildren.filter { it.type == "traf" }) {
                val trafChildren = children(bytes, traf.body, traf.end)
                val tfhd = trafChildren.firstOrNull { it.type == "tfhd" } ?: throw Failure("structure", "No tfhd.")
                val flags = bytes.int32(tfhd.body) and 0xFFFFFF
                var at = tfhd.body + 4
                val id = u32(bytes, at); at += 4
                val base = if (flags and 0x1 != 0) u64AsInt(bytes, at).also { at += 8 }
                    else if (flags and 0x20000 != 0) moof.start else previousDataEnd
                if (flags and 0x2 != 0) at += 4
                if (flags and 0x8 != 0) at += 4
                val defaultSize = if (flags and 0x10 != 0) u32(bytes, at) else trexSize
                if (id != trackId) continue
                val ranges = mutableListOf<IntArray>()
                var next = base
                for (trun in trafChildren.filter { it.type == "trun" }) {
                    val tf = bytes.int32(trun.body) and 0xFFFFFF
                    var p = trun.body + 4
                    val count = u32(bytes, p); p += 4
                    if (tf and 0x1 != 0) { next = base + bytes.int32(p); p += 4 }
                    if (tf and 0x4 != 0) p += 4
                    repeat(count) {
                        if (tf and 0x100 != 0) p += 4
                        val size = if (tf and 0x200 != 0) u32(bytes, p).also { p += 4 } else defaultSize
                        if (tf and 0x400 != 0) p += 4
                        if (tf and 0x800 != 0) p += 4
                        ranges += intArrayOf(next, size)
                        next += size
                    }
                }
                previousDataEnd = next
                val aux = trafChildren.firstOrNull { isSenc(bytes, it) }
                toFree += trafChildren.filter { isSenc(bytes, it) || it.type == "saiz" || it.type == "saio" || isSeigGroup(bytes, it) }
                samples += decryptRun(bytes, ranges, aux, protection, key)
            }
        }
        if (samples.isEmpty()) throw Failure("structure", "No audio samples.")

        if (protection != null) {
            writeAscii(bytes, entry.start + 4, format)
            toFree += sinf!!
            toFree += children(bytes, moov.body, moov.end).filter { it.type == "pssh" }
            toFree += top.filter { it.type == "pssh" }
            for (box in toFree) writeAscii(bytes, box.start + 4, "free")
        }
        return Result(format, config, samples, protection != null)
    }

    // -- decrypting -------------------------------------------------------------

    private fun decryptRun(
        bytes: ByteArray,
        ranges: List<IntArray>,
        senc: Box?,
        protection: Protection?,
        key: ByteArray,
    ): List<Sample> {
        for ((offset, size) in ranges) {
            if (offset < 0 || size < 0 || offset.toLong() + size > bytes.size) throw Failure("structure", "A sample lies outside the file.")
        }
        if (protection == null) return ranges.map { (offset, size) -> Sample(offset, size, headEncrypted = false) }
        senc ?: throw Failure("structure", "Encrypted samples without senc.")
        val entries = parseSenc(bytes, senc, protection)
        if (entries.size != ranges.size) throw Failure("structure", "senc does not match the samples.")
        val keySpec = SecretKeySpec(key, "AES")
        val cipher = Cipher.getInstance(
            if (protection.scheme == "cenc") "AES/CTR/NoPadding" else "AES/CBC/NoPadding",
        )
        return ranges.mapIndexed { i, (offset, size) ->
            val entry = entries[i]
            val parts = entry.subsamples ?: intArrayOf(0, size)
            var total = 0L
            for (n in parts) total += n
            if (total > size) throw Failure("structure", "Subsamples larger than their sample.")
            val head = if (protection.scheme == "cenc") {
                decryptCtr(bytes, offset, parts, entry.iv, keySpec, cipher)
            } else {
                decryptCbcs(bytes, offset, parts, entry.iv, protection, keySpec, cipher)
            }
            Sample(offset, size, head)
        }
    }

    /** cenc: one AES-CTR stream over a sample's protected bytes. Returns whether byte 0 was among them. */
    private fun decryptCtr(
        bytes: ByteArray, offset: Int, parts: IntArray, iv: ByteArray, key: SecretKeySpec, cipher: Cipher,
    ): Boolean {
        val protectedBytes = ByteArray((1 until parts.size step 2).sumOf { parts[it] })
        var at = offset
        var filled = 0
        for (i in parts.indices step 2) {
            at += parts[i]
            System.arraycopy(bytes, at, protectedBytes, filled, parts[i + 1])
            at += parts[i + 1]; filled += parts[i + 1]
        }
        if (protectedBytes.isEmpty()) return false
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv.copyOf(16)))
        val clear = cipher.doFinal(protectedBytes)
        at = offset; filled = 0
        for (i in parts.indices step 2) {
            at += parts[i]
            System.arraycopy(clear, filled, bytes, at, parts[i + 1])
            at += parts[i + 1]; filled += parts[i + 1]
        }
        return parts[0] == 0 && parts[1] > 0
    }

    /**
     * cbcs: AES-CBC from the IV at each subsample's protected range, over its
     * encrypted 16-byte blocks (all of them, or crypt:skip in a pattern); a last
     * partial block is clear.
     */
    private fun decryptCbcs(
        bytes: ByteArray, offset: Int, parts: IntArray, iv: ByteArray, protection: Protection, key: SecretKeySpec, cipher: Cipher,
    ): Boolean {
        var at = offset
        var head = false
        val everyBlock = protection.cryptBlocks == 0 && protection.skipBlocks == 0
        for (i in parts.indices step 2) {
            at += parts[i]
            val length = parts[i + 1]
            val blocks = mutableListOf<Int>()
            var b = 0
            val full = length / 16
            while (b < full) {
                val crypt = if (everyBlock) full - b else minOf(protection.cryptBlocks, full - b)
                repeat(crypt) { blocks += at + 16 * (b + it) }
                b += crypt + if (everyBlock) 0 else protection.skipBlocks
            }
            if (blocks.isNotEmpty()) {
                val buffer = ByteArray(blocks.size * 16)
                blocks.forEachIndexed { n, start -> System.arraycopy(bytes, start, buffer, n * 16, 16) }
                cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv.copyOf(16)))
                val clear = cipher.doFinal(buffer)
                blocks.forEachIndexed { n, start -> System.arraycopy(clear, n * 16, bytes, start, 16) }
                if (i == 0 && parts[0] == 0 && blocks.first() == offset) head = true
            }
            at += length
        }
        return head
    }

    // -- encryption boxes ---------------------------------------------------------

    private fun parseTenc(bytes: ByteArray, tenc: Box, scheme: String): Protection {
        val version = bytes[tenc.body].toInt() and 0xFF
        var at = tenc.body + 4
        at += 1 // reserved
        val pattern = bytes[at].toInt() and 0xFF; at += 1
        val isProtected = bytes[at].toInt() and 0xFF; at += 1
        val ivSize = bytes[at].toInt() and 0xFF; at += 1
        at += 16 // default_KID
        if (isProtected != 1) throw Failure("scheme", "The track is marked as not protected.")
        val constantIv = if (ivSize == 0) {
            val n = bytes[at].toInt() and 0xFF
            if (n != 8 && n != 16) throw Failure("structure", "Bad constant IV.")
            bytes.copyOfRange(at + 1, at + 1 + n)
        } else null
        if (ivSize != 0 && ivSize != 8 && ivSize != 16) throw Failure("structure", "Bad IV size.")
        if (scheme == "cbcs" && constantIv == null && ivSize == 0) throw Failure("structure", "cbcs without an IV.")
        val crypt = if (version >= 1) pattern ushr 4 else 0
        val skip = if (version >= 1) pattern and 0xF else 0
        return Protection(scheme, ivSize, constantIv, crypt, skip)
    }

    private fun isSenc(bytes: ByteArray, box: Box): Boolean =
        box.type == "senc" || (box.type == "uuid" && bytes.copyOfRange(box.start + 8, box.start + 24).contentEquals(PIFF_SENC))

    private fun isSeigGroup(bytes: ByteArray, box: Box): Boolean =
        (box.type == "sbgp" || box.type == "sgpd") && box.end - box.body >= 8 && ascii(bytes, box.body + 4) == "seig"

    private fun parseSenc(bytes: ByteArray, senc: Box, protection: Protection): List<AuxEntry> {
        val flags = bytes.int32(senc.body) and 0xFFFFFF
        var at = senc.body + 4
        if (senc.type == "uuid" && flags and 0x1 != 0) at += 20 // PIFF: AlgorithmID, IV_size, KID
        val count = u32(bytes, at); at += 4
        val ivSize = protection.ivSize
        return List(count) {
            if (at + ivSize > senc.end) throw Failure("structure", "senc is cut off.")
            val iv = if (ivSize > 0) bytes.copyOfRange(at, at + ivSize) else protection.constantIv!!
            at += ivSize
            val subsamples = if (flags and 0x2 != 0) {
                val n = u16(bytes, at); at += 2
                if (at + 6L * n > senc.end) throw Failure("structure", "senc is cut off.")
                IntArray(n * 2) { k -> if (k % 2 == 0) u16(bytes, at + 6 * (k / 2)) else u32(bytes, at + 6 * (k / 2) + 2) }
                    .also { at += 6 * n }
            } else null
            AuxEntry(iv, subsamples)
        }
    }

    // -- sample tables ------------------------------------------------------------

    private fun sampleTable(bytes: ByteArray, stbl: List<Box>): List<IntArray> {
        val stsz = stbl.first { it.type == "stsz" }
        val fixed = u32(bytes, stsz.body + 4)
        val count = u32(bytes, stsz.body + 8)
        val sizes = IntArray(count) { if (fixed != 0) fixed else u32(bytes, stsz.body + 12 + 4 * it) }
        val chunkOffsets: IntArray = stbl.firstOrNull { it.type == "stco" }?.let { stco ->
            IntArray(u32(bytes, stco.body + 4)) { u32(bytes, stco.body + 8 + 4 * it) }
        } ?: stbl.firstOrNull { it.type == "co64" }?.let { co64 ->
            IntArray(u32(bytes, co64.body + 4)) { u64AsInt(bytes, co64.body + 8 + 8 * it) }
        } ?: throw Failure("structure", "No chunk offsets.")
        val stsc = stbl.firstOrNull { it.type == "stsc" } ?: throw Failure("structure", "No stsc.")
        val runs = u32(bytes, stsc.body + 4)
        val firstChunk = IntArray(runs) { u32(bytes, stsc.body + 8 + 12 * it) }
        val perChunk = IntArray(runs) { u32(bytes, stsc.body + 12 + 12 * it) }
        val ranges = ArrayList<IntArray>(count)
        var sample = 0
        var run = 0
        for (chunk in chunkOffsets.indices) {
            while (run + 1 < runs && firstChunk[run + 1] <= chunk + 1) run++
            var at = chunkOffsets[chunk]
            repeat(if (runs == 0) 0 else perChunk[run]) {
                if (sample < count) {
                    ranges += intArrayOf(at, sizes[sample])
                    at += sizes[sample]
                    sample++
                }
            }
        }
        if (sample != count) throw Failure("structure", "The sample tables do not add up.")
        return ranges
    }

    // -- boxes --------------------------------------------------------------------

    private fun isAudio(bytes: ByteArray, trak: Box): Boolean {
        val mdia = children(bytes, trak.body, trak.end).firstOrNull { it.type == "mdia" } ?: return false
        val hdlr = children(bytes, mdia.body, mdia.end).firstOrNull { it.type == "hdlr" } ?: return false
        return hdlr.end - hdlr.body >= 12 && ascii(bytes, hdlr.body + 8) == "soun"
    }

    private fun trackId(bytes: ByteArray, trak: Box): Int {
        val tkhd = children(bytes, trak.body, trak.end).firstOrNull { it.type == "tkhd" } ?: throw Failure("structure", "No tkhd.")
        val version = bytes[tkhd.body].toInt() and 0xFF
        return u32(bytes, tkhd.body + if (version == 1) 20 else 12)
    }

    private fun child(bytes: ByteArray, parent: Box, type: String): Box =
        children(bytes, parent.body, parent.end).firstOrNull { it.type == type } ?: throw Failure("structure", "No $type box.")

    private fun children(bytes: ByteArray, from: Int, to: Int): List<Box> {
        val boxes = mutableListOf<Box>()
        var at = from
        while (at + 8 <= to) {
            var size = u32(bytes, at).toLong() and 0xFFFFFFFFL
            val type = ascii(bytes, at + 4)
            var header = 8
            if (size == 1L) {
                if (at + 16 > to) throw Failure("structure", "A box is cut off.")
                size = u64(bytes, at + 8); header = 16
            } else if (size == 0L) size = (to - at).toLong()
            if (type == "uuid") header += 16
            if (size < header || at + size > to) throw Failure("structure", "A box is cut off.")
            boxes += Box(type, at, at + header, (at + size).toInt())
            at += size.toInt()
            if (boxes.size > MAX_CHILDREN) throw Failure("structure", "Too many boxes.")
        }
        return boxes
    }

    private fun ascii(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.ISO_8859_1)
    private fun writeAscii(bytes: ByteArray, at: Int, text: String) = text.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, at)
    private fun u16(bytes: ByteArray, at: Int) = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)
    private fun ByteArray.int32(at: Int) = (u16(this, at) shl 16) or u16(this, at + 2)
    private fun u32(bytes: ByteArray, at: Int): Int {
        val v = bytes.int32(at)
        if (v < 0) throw Failure("structure", "A value is too large.")
        return v
    }
    private fun u64(bytes: ByteArray, at: Int): Long =
        ((bytes.int32(at).toLong() and 0xFFFFFFFFL) shl 32) or (bytes.int32(at + 4).toLong() and 0xFFFFFFFFL)
    private fun u64AsInt(bytes: ByteArray, at: Int): Int =
        u64(bytes, at).takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: throw Failure("structure", "A value is too large.")

    private operator fun IntArray.component1() = this[0]
    private operator fun IntArray.component2() = this[1]

    private const val AUDIO_SAMPLE_ENTRY_SIZE = 28
    private const val MAX_CHILDREN = 1_000_000
    private val PIFF_SENC = byteArrayOf(
        0xA2.toByte(), 0x39, 0x4F, 0x52, 0x5A, 0x9B.toByte(), 0x4F, 0x14,
        0xA2.toByte(), 0x44, 0x6C, 0x42, 0x7C, 0x64, 0x8D.toByte(), 0xF4.toByte(),
    )
}
