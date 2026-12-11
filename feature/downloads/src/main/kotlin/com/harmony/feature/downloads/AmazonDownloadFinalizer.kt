package com.harmony.feature.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Completes Amazon's provider-supplied MOV descriptor before the existing FLAC finalizer. */
internal object AmazonDownloadFinalizer {
    // Output is deliberately not a data class: neither commands nor key material belong in diagnostics.
    class Execution(val success: Boolean, val output: String)
    class Completed(val file: File, val codec: String)
    /** [detail]: what exactly went wrong, for the diagnostics log; never key material. */
    class Failure(val stage: String, message: String, val detail: String? = null) : Exception(message)

    suspend fun finish(
        provider: String,
        response: JSONObject,
        source: File,
        jobDir: File,
        /** What Amazon was asked for: FLAC/ALAC normally, E-AC-3 or AC-4 for a song's Dolby version. */
        acceptedCodecs: Set<String> = LOSSLESS_CODECS,
        execute: suspend (List<String>) -> Execution,
    ): Completed {
        if (provider != "amazon") throw Failure("provider", "This finalizer only handles Amazon Music.")
        val descriptor = response.optJSONObject("decryption")?.takeIf { it.optString("key").isNotBlank() }
        val rawKey = descriptor?.optString("key") ?: response.optString("decryption_key")
        val strategy = descriptor?.optString("strategy").orEmpty().trim().lowercase(Locale.ROOT)
        if (strategy !in STRATEGIES) throw Failure("descriptor", "Amazon returned an unsupported audio finalization strategy.")
        val format = descriptor?.optString("input_format").orEmpty().trim().lowercase(Locale.ROOT)
        if (format !in INPUT_FORMATS) throw Failure("descriptor", "Amazon returned an unsupported audio container.")
        val key = normalizeKey(rawKey)
            ?: throw Failure("descriptor", "Amazon returned an invalid audio finalization key. Retry the download.")
        if (!source.isFile || source.length() == 0L ||
            !source.canonicalPath.startsWith(jobDir.canonicalPath + File.separator)) {
            throw Failure("source", "Amazon's downloaded audio file is missing from this download.")
        }
        val output = File(jobDir, "harmony-amazon-${UUID.randomUUID()}.m4a")
        var completed = false
        try {
            if (acceptedCodecs == AC4_CODECS) {
                finishAc4(source, output, key)
                completed = true
                return Completed(output, "ac4")
            }
            // Input format must precede -i: the provider may name encrypted MOV bytes .flac.
            // Copy the actual codec first; do not turn AAC/other lossy content into fake FLAC.
            val remux = execute(listOf(
                "-v", "error", "-xerror", "-nostdin", "-nostats", "-hide_banner", "-y",
                "-decryption_key", key, "-f", "mov", "-i", source.absolutePath,
                "-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1",
                "-c:a", "copy", "-strict", "-2", "-movflags", "+faststart",
                "-f", "mp4", output.absolutePath,
            ))
            if (!remux.success || !isMp4(output)) {
                throw Failure("remux", "Harmony could not finish Amazon Music's audio on this phone. Retry the download.")
            }
            // Stream-copy can succeed with a wrong key. Decode the entire private result, and use
            // FFmpeg's actual input codec rather than trusting the provider's codec/extension.
            val validation = execute(listOf(
                "-v", "info", "-xerror", "-nostdin", "-nostats", "-hide_banner",
                "-i", output.absolutePath, "-map", "0:a:0", "-vn", "-sn", "-dn",
                "-f", "null", "-",
            ))
            if (!validation.success) throw Failure("decode", "Amazon's audio could not be decoded completely. Retry the download.")
            val codec = INPUT_CODEC.find(validation.output)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            if (codec == null || codec !in acceptedCodecs) {
                throw Failure(
                    "codec",
                    if (acceptedCodecs == LOSSLESS_CODECS) "Amazon did not return verified lossless FLAC or ALAC audio for this download."
                    else "Amazon did not return the Dolby audio asked for.",
                )
            }
            completed = true
            return Completed(output, checkNotNull(codec))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Failure) {
            throw failure
        } catch (_: Exception) {
            // FFmpeg and ProcessBuilder errors may echo arguments. Never propagate raw exceptions,
            // output or a cause containing the key into the UI, crash reports or provider diagnostics.
            throw Failure("execution", "Amazon audio finalization could not complete on this phone.")
        } finally {
            if (!completed) output.delete()
        }
    }

    /**
     * AC-4, which FFmpeg can neither remux into MP4 nor decode: Harmony decrypts
     * the file in-place via streaming RandomAccessFile I/O (never loading the
     * whole file into JVM heap) and keeps it only if every frame then reads as
     * AC-4 should (Ac4FrameCheck), the way a full decode proves the key for the
     * other formats.
     */
    private suspend fun finishAc4(source: File, output: File, key: String) = withContext(Dispatchers.IO) {
        if (source.length() > MAX_AC4_BYTES) throw Failure("source", "Amazon's AC-4 audio is larger than Harmony expects.")
        source.inputStream().use { input ->
            output.outputStream().use { out ->
                input.copyTo(out, COPY_BUFFER_BYTES)
            }
        }
        val keyBytes = key.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val decrypted = try {
            StreamingMp4Cenc.decrypt(output, keyBytes)
        } catch (failure: Mp4Cenc.Failure) {
            throw Failure("ac4_${failure.stage}", "Harmony could not finish Amazon Music's AC-4 audio on this phone.", failure.message)
        }
        if (decrypted.format != "ac-4") {
            throw Failure("codec", "Amazon did not return the Dolby audio asked for.", "format=${decrypted.format.take(8)}")
        }
        val shape = "samples=${decrypted.sampleCount} encrypted=${decrypted.wasEncrypted} dac4=${decrypted.config?.size ?: 0}"
        when (Ac4FrameCheck.check(decrypted.headBytes, decrypted.headSamples, decrypted.config, decrypted.wasEncrypted)) {
            Ac4FrameCheck.Verdict.OK -> Unit
            Ac4FrameCheck.Verdict.WRONG -> throw Failure("decode", "Amazon's audio could not be decoded completely. Retry the download.", "frames do not read as AC-4; $shape")
            Ac4FrameCheck.Verdict.UNVERIFIABLE -> throw Failure("ac4_unverifiable", "Harmony could not check Amazon's AC-4 audio, so it was not kept.", shape)
        }
        if (!isMp4(output)) throw Failure("remux", "Amazon's AC-4 audio is not an MP4 file Harmony can keep.")
    }

    private fun isMp4(file: File): Boolean {
        if (!file.isFile || file.length() < 12L) return false
        val header = ByteArray(8)
        return file.inputStream().use { it.read(header) } == header.size &&
            header.copyOfRange(4, 8).contentEquals("ftyp".toByteArray(Charsets.US_ASCII))
    }

    private fun normalizeKey(raw: String): String? {
        val text = raw.trim().removePrefix("0x").removePrefix("0X")
        val hex = text.replace(Regex("[\\s:-]"), "")
        if (hex.matches(Regex("[0-9a-fA-F]{32}"))) return hex.lowercase(Locale.ROOT)
        val decoded = runCatching { Base64.getDecoder().decode(text.replace(Regex("\\s"), "")) }.getOrNull()
        return decoded?.takeIf { it.size == 16 }?.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 255) }
    }

    val LOSSLESS_CODECS = setOf("flac", "alac")
    val DOLBY_CODECS = setOf("eac3")
    val AC4_CODECS = setOf("ac4")
    private const val MAX_AC4_BYTES = 256L * 1024 * 1024
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private val STRATEGIES = setOf("", "ffmpeg.mov_key", "ffmpeg_mov_key", "mov_decryption_key", "mp4_decryption_key", "ffmpeg.mp4_decryption_key")
    private val INPUT_FORMATS = setOf("", "mov", "mp4", "m4a", "mov,mp4,m4a,3gp,3g2,mj2")
    private val INPUT_CODEC = Regex("Stream #0:[^\\r\\n]*?\\bAudio:\\s*([A-Za-z0-9_]+)")

    /**
     * Streaming Common Encryption MP4 decryptor operating in-place via [RandomAccessFile].
     * Reads only metadata boxes (`moov`, `moof`) and one audio sample at a time so heap usage
     * stays bounded regardless of total `mdat` size.
     */
    private object StreamingMp4Cenc {
        class StreamResult(
            val format: String,
            val config: ByteArray?,
            val sampleCount: Int,
            val headBytes: ByteArray,
            val headSamples: List<Mp4Cenc.Sample>,
            val wasEncrypted: Boolean,
        )

        private class FileBox(val type: String, val start: Long, val body: Long, val end: Long)
        private class Box(val type: String, val start: Int, val body: Int, val end: Int)
        private class Protection(
            val scheme: String,
            val ivSize: Int,
            val constantIv: ByteArray?,
            val cryptBlocks: Int,
            val skipBlocks: Int,
        )
        private class AuxEntry(val iv: ByteArray, val subsamples: IntArray?)

        suspend fun decrypt(file: File, key: ByteArray): StreamResult {
            if (key.size != 16) throw Mp4Cenc.Failure("key", "The key is not 16 bytes.")
            RandomAccessFile(file, "rw").use { raf ->
                val fileLength = raf.length()
                val top = topLevelBoxes(raf, fileLength)
                val moovBox = top.singleOrNull { it.type == "moov" }
                    ?: throw Mp4Cenc.Failure("structure", "No single moov box.")
                val moovBytes = readBoxBytes(raf, moovBox)
                val moovBody = (moovBox.body - moovBox.start).toInt()
                val moovChildren = children(moovBytes, moovBody, moovBytes.size)
                val trak = moovChildren.filter { it.type == "trak" }.firstOrNull { isAudio(moovBytes, it) }
                    ?: throw Mp4Cenc.Failure("structure", "No audio track.")
                val trackId = trackId(moovBytes, trak)
                val mdia = child(moovBytes, trak, "mdia")
                val stbl = child(moovBytes, child(moovBytes, mdia, "minf"), "stbl")
                val stsd = child(moovBytes, stbl, "stsd")
                val entry = children(moovBytes, stsd.body + 8, stsd.end).firstOrNull()
                    ?: throw Mp4Cenc.Failure("structure", "No sample entry.")
                val entryChildren = children(moovBytes, entry.body + AUDIO_SAMPLE_ENTRY_SIZE, entry.end)

                val sinf = entryChildren.firstOrNull { it.type == "sinf" }
                val format: String
                val protection: Protection?
                if (entry.type == "enca") {
                    sinf ?: throw Mp4Cenc.Failure("structure", "An encrypted entry without sinf.")
                    val sinfChildren = children(moovBytes, sinf.body, sinf.end)
                    val frma = sinfChildren.firstOrNull { it.type == "frma" }
                        ?: throw Mp4Cenc.Failure("structure", "No frma.")
                    format = ascii(moovBytes, frma.body)
                    val schm = sinfChildren.firstOrNull { it.type == "schm" }
                        ?: throw Mp4Cenc.Failure("structure", "No schm.")
                    val scheme = ascii(moovBytes, schm.body + 4)
                    if (scheme != "cenc" && scheme != "cbcs") {
                        throw Mp4Cenc.Failure("scheme", "Unsupported encryption scheme.")
                    }
                    val schi = sinfChildren.firstOrNull { it.type == "schi" }
                        ?: throw Mp4Cenc.Failure("structure", "No schi.")
                    val tenc = children(moovBytes, schi.body, schi.end).firstOrNull { it.type == "tenc" }
                        ?: throw Mp4Cenc.Failure("structure", "No tenc.")
                    protection = parseTenc(moovBytes, tenc, scheme)
                } else {
                    format = entry.type
                    protection = null
                }
                val config = entryChildren.firstOrNull { it.type != "sinf" && it.type != "btrt" }
                    ?.let { moovBytes.copyOfRange(it.body, it.end) }

                val toFreeOffsets = mutableListOf<Long>()
                val headOut = ByteArrayOutputStream()
                val headSamples = mutableListOf<Mp4Cenc.Sample>()

                val stblChildren = children(moovBytes, stbl.body, stbl.end)
                val stsz = stblChildren.firstOrNull { it.type == "stsz" }
                val sampleCountInTables = stsz?.let { u32(moovBytes, it.body + 8) } ?: 0
                if (sampleCountInTables > 0) {
                    val ranges = sampleTable(moovBytes, stblChildren)
                    val aux = stblChildren.firstOrNull { isSenc(moovBytes, it) }
                    stblChildren.filter {
                        isSenc(moovBytes, it) || it.type == "saiz" || it.type == "saio" || isSeigGroup(moovBytes, it)
                    }.forEach { toFreeOffsets += moovBox.start + it.start }
                    decryptRunInFile(raf, fileLength, ranges, moovBytes, aux, protection, key, headOut, headSamples)
                }

                val trex = moovChildren.firstOrNull { it.type == "mvex" }
                    ?.let { mvex ->
                        children(moovBytes, mvex.body, mvex.end).firstOrNull {
                            it.type == "trex" && u32(moovBytes, it.body + 4) == trackId
                        }
                    }
                val trexSize = trex?.let { u32(moovBytes, it.body + 16) } ?: 0
                for (moofBox in top.filter { it.type == "moof" }) {
                    currentCoroutineContext().ensureActive()
                    val moofBytes = readBoxBytes(raf, moofBox)
                    val moofBody = (moofBox.body - moofBox.start).toInt()
                    var previousDataEnd = moofBox.start
                    val moofChildren = children(moofBytes, moofBody, moofBytes.size)
                    moofChildren.filter { it.type == "pssh" }.forEach { toFreeOffsets += moofBox.start + it.start }
                    for (traf in moofChildren.filter { it.type == "traf" }) {
                        val trafChildren = children(moofBytes, traf.body, traf.end)
                        val tfhd = trafChildren.firstOrNull { it.type == "tfhd" }
                            ?: throw Mp4Cenc.Failure("structure", "No tfhd.")
                        val flags = moofBytes.int32(tfhd.body) and 0xFFFFFF
                        var at = tfhd.body + 4
                        val id = u32(moofBytes, at); at += 4
                        val base = if (flags and 0x1 != 0) u64NonNegative(moofBytes, at).also { at += 8 }
                            else if (flags and 0x20000 != 0) moofBox.start else previousDataEnd
                        if (flags and 0x2 != 0) at += 4
                        if (flags and 0x8 != 0) at += 4
                        val defaultSize = if (flags and 0x10 != 0) u32(moofBytes, at) else trexSize
                        if (id != trackId) continue
                        val ranges = mutableListOf<LongArray>()
                        var next = base
                        for (trun in trafChildren.filter { it.type == "trun" }) {
                            val tf = moofBytes.int32(trun.body) and 0xFFFFFF
                            var p = trun.body + 4
                            val count = u32(moofBytes, p); p += 4
                            if (tf and 0x1 != 0) { next = base + moofBytes.int32(p); p += 4 }
                            if (tf and 0x4 != 0) p += 4
                            repeat(count) {
                                if (tf and 0x100 != 0) p += 4
                                val size = if (tf and 0x200 != 0) u32(moofBytes, p).also { p += 4 } else defaultSize
                                if (tf and 0x400 != 0) p += 4
                                if (tf and 0x800 != 0) p += 4
                                ranges += longArrayOf(next, size.toLong())
                                next += size
                            }
                        }
                        previousDataEnd = next
                        val aux = trafChildren.firstOrNull { isSenc(moofBytes, it) }
                        trafChildren.filter {
                            isSenc(moofBytes, it) || it.type == "saiz" || it.type == "saio" || isSeigGroup(moofBytes, it)
                        }.forEach { toFreeOffsets += moofBox.start + it.start }
                        decryptRunInFile(raf, fileLength, ranges, moofBytes, aux, protection, key, headOut, headSamples)
                    }
                }
                if (headSamples.isEmpty()) throw Mp4Cenc.Failure("structure", "No audio samples.")

                if (protection != null) {
                    writeAscii(raf, moovBox.start + entry.start + 4L, format)
                    sinf?.let { toFreeOffsets += moovBox.start + it.start }
                    moovChildren.filter { it.type == "pssh" }.forEach { toFreeOffsets += moovBox.start + it.start }
                    top.filter { it.type == "pssh" }.forEach { toFreeOffsets += it.start }
                    for (boxStart in toFreeOffsets) writeAscii(raf, boxStart + 4L, "free")
                }
                return StreamResult(format, config, headSamples.size, headOut.toByteArray(), headSamples, protection != null)
            }
        }

        private suspend fun decryptRunInFile(
            raf: RandomAccessFile,
            fileLength: Long,
            ranges: List<LongArray>,
            metaBytes: ByteArray,
            senc: Box?,
            protection: Protection?,
            key: ByteArray,
            headOut: ByteArrayOutputStream,
            headSamples: MutableList<Mp4Cenc.Sample>,
        ) {
            for (range in ranges) {
                val offset = range[0]
                val size = range[1]
                if (offset < 0L || size < 0L || size > MAX_SAMPLE_BYTES || offset + size > fileLength) {
                    throw Mp4Cenc.Failure("structure", "A sample lies outside the file.")
                }
            }
            if (protection == null) {
                val headBuf = ByteArray(AC4_HEAD_BYTES)
                for (i in ranges.indices) {
                    if (i and 0xFF == 0) currentCoroutineContext().ensureActive()
                    val offset = ranges[i][0]
                    val size = ranges[i][1]
                    val headLen = minOf(size, AC4_HEAD_BYTES.toLong()).toInt()
                    if (headLen > 0) {
                        raf.seek(offset)
                        raf.readFully(headBuf, 0, headLen)
                    }
                    val headOffset = headOut.size()
                    headOut.write(headBuf, 0, headLen)
                    headSamples += Mp4Cenc.Sample(headOffset, headLen, headEncrypted = false)
                }
                return
            }
            senc ?: throw Mp4Cenc.Failure("structure", "Encrypted samples without senc.")
            val entries = parseSenc(metaBytes, senc, protection)
            if (entries.size != ranges.size) throw Mp4Cenc.Failure("structure", "senc does not match the samples.")
            val keySpec = SecretKeySpec(key, "AES")
            val cipher = Cipher.getInstance(
                if (protection.scheme == "cenc") "AES/CTR/NoPadding" else "AES/CBC/NoPadding",
            )
            var sampleBuf = ByteArray(0)
            for (i in ranges.indices) {
                if (i and 0xFF == 0) currentCoroutineContext().ensureActive()
                val offset = ranges[i][0]
                val size = ranges[i][1].toInt()
                val entry = entries[i]
                val parts = entry.subsamples ?: intArrayOf(0, size)
                var total = 0L
                for (n in parts) total += n
                if (total > size) throw Mp4Cenc.Failure("structure", "Subsamples larger than their sample.")
                if (sampleBuf.size < size) sampleBuf = ByteArray(size)
                if (size > 0) {
                    raf.seek(offset)
                    raf.readFully(sampleBuf, 0, size)
                }
                val headEncrypted = if (protection.scheme == "cenc") {
                    decryptCtr(sampleBuf, parts, entry.iv, keySpec, cipher)
                } else {
                    decryptCbcs(sampleBuf, parts, entry.iv, protection, keySpec, cipher)
                }
                if (size > 0) {
                    raf.seek(offset)
                    raf.write(sampleBuf, 0, size)
                }
                val headLen = minOf(size, AC4_HEAD_BYTES)
                val headOffset = headOut.size()
                headOut.write(sampleBuf, 0, headLen)
                headSamples += Mp4Cenc.Sample(headOffset, headLen, headEncrypted)
            }
        }

        private fun decryptCtr(
            bytes: ByteArray,
            parts: IntArray,
            iv: ByteArray,
            key: SecretKeySpec,
            cipher: Cipher,
        ): Boolean {
            var protectedLen = 0
            for (i in 1 until parts.size step 2) protectedLen += parts[i]
            if (protectedLen == 0) return false
            val protectedBytes = ByteArray(protectedLen)
            var at = 0
            var filled = 0
            for (i in parts.indices step 2) {
                at += parts[i]
                System.arraycopy(bytes, at, protectedBytes, filled, parts[i + 1])
                at += parts[i + 1]; filled += parts[i + 1]
            }
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv.copyOf(16)))
            val clear = cipher.doFinal(protectedBytes)
            at = 0; filled = 0
            for (i in parts.indices step 2) {
                at += parts[i]
                System.arraycopy(clear, filled, bytes, at, parts[i + 1])
                at += parts[i + 1]; filled += parts[i + 1]
            }
            return parts[0] == 0 && parts[1] > 0
        }

        private fun decryptCbcs(
            bytes: ByteArray,
            parts: IntArray,
            iv: ByteArray,
            protection: Protection,
            key: SecretKeySpec,
            cipher: Cipher,
        ): Boolean {
            var at = 0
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
                    if (i == 0 && parts[0] == 0 && blocks.first() == 0) head = true
                }
                at += length
            }
            return head
        }

        private fun parseTenc(bytes: ByteArray, tenc: Box, scheme: String): Protection {
            val version = bytes[tenc.body].toInt() and 0xFF
            var at = tenc.body + 4
            at += 1 // reserved
            val pattern = bytes[at].toInt() and 0xFF; at += 1
            val isProtected = bytes[at].toInt() and 0xFF; at += 1
            val ivSize = bytes[at].toInt() and 0xFF; at += 1
            at += 16 // default_KID
            if (isProtected != 1) throw Mp4Cenc.Failure("scheme", "The track is marked as not protected.")
            val constantIv = if (ivSize == 0) {
                val n = bytes[at].toInt() and 0xFF
                if (n != 8 && n != 16) throw Mp4Cenc.Failure("structure", "Bad constant IV.")
                bytes.copyOfRange(at + 1, at + 1 + n)
            } else null
            if (ivSize != 0 && ivSize != 8 && ivSize != 16) throw Mp4Cenc.Failure("structure", "Bad IV size.")
            if (scheme == "cbcs" && constantIv == null && ivSize == 0) {
                throw Mp4Cenc.Failure("structure", "cbcs without an IV.")
            }
            val crypt = if (version >= 1) pattern ushr 4 else 0
            val skip = if (version >= 1) pattern and 0xF else 0
            return Protection(scheme, ivSize, constantIv, crypt, skip)
        }

        private fun isSenc(bytes: ByteArray, box: Box): Boolean =
            box.type == "senc" || (
                box.type == "uuid" &&
                    box.start + 24 <= bytes.size &&
                    bytes.copyOfRange(box.start + 8, box.start + 24).contentEquals(PIFF_SENC)
                )

        private fun isSeigGroup(bytes: ByteArray, box: Box): Boolean =
            (box.type == "sbgp" || box.type == "sgpd") && box.end - box.body >= 8 && ascii(bytes, box.body + 4) == "seig"

        private fun parseSenc(bytes: ByteArray, senc: Box, protection: Protection): List<AuxEntry> {
            val flags = bytes.int32(senc.body) and 0xFFFFFF
            var at = senc.body + 4
            if (senc.type == "uuid" && flags and 0x1 != 0) at += 20 // PIFF: AlgorithmID, IV_size, KID
            val count = u32(bytes, at); at += 4
            val ivSize = protection.ivSize
            return List(count) {
                if (at + ivSize > senc.end) throw Mp4Cenc.Failure("structure", "senc is cut off.")
                val iv = if (ivSize > 0) bytes.copyOfRange(at, at + ivSize) else protection.constantIv!!
                at += ivSize
                val subsamples = if (flags and 0x2 != 0) {
                    val n = u16(bytes, at); at += 2
                    if (at + 6L * n > senc.end) throw Mp4Cenc.Failure("structure", "senc is cut off.")
                    IntArray(n * 2) { k ->
                        if (k % 2 == 0) u16(bytes, at + 6 * (k / 2)) else u32(bytes, at + 6 * (k / 2) + 2)
                    }.also { at += 6 * n }
                } else null
                AuxEntry(iv, subsamples)
            }
        }

        private fun sampleTable(bytes: ByteArray, stbl: List<Box>): List<LongArray> {
            val stsz = stbl.first { it.type == "stsz" }
            val fixed = u32(bytes, stsz.body + 4)
            val count = u32(bytes, stsz.body + 8)
            val sizes = IntArray(count) { if (fixed != 0) fixed else u32(bytes, stsz.body + 12 + 4 * it) }
            val chunkOffsets: LongArray = stbl.firstOrNull { it.type == "stco" }?.let { stco ->
                LongArray(u32(bytes, stco.body + 4)) { u32Unsigned(bytes, stco.body + 8 + 4 * it) }
            } ?: stbl.firstOrNull { it.type == "co64" }?.let { co64 ->
                LongArray(u32(bytes, co64.body + 4)) { u64NonNegative(bytes, co64.body + 8 + 8 * it) }
            } ?: throw Mp4Cenc.Failure("structure", "No chunk offsets.")
            val stsc = stbl.firstOrNull { it.type == "stsc" } ?: throw Mp4Cenc.Failure("structure", "No stsc.")
            val runs = u32(bytes, stsc.body + 4)
            val firstChunk = IntArray(runs) { u32(bytes, stsc.body + 8 + 12 * it) }
            val perChunk = IntArray(runs) { u32(bytes, stsc.body + 12 + 12 * it) }
            val ranges = ArrayList<LongArray>(count)
            var sample = 0
            var run = 0
            for (chunk in chunkOffsets.indices) {
                while (run + 1 < runs && firstChunk[run + 1] <= chunk + 1) run++
                var at = chunkOffsets[chunk]
                repeat(if (runs == 0) 0 else perChunk[run]) {
                    if (sample < count) {
                        ranges += longArrayOf(at, sizes[sample].toLong())
                        at += sizes[sample]
                        sample++
                    }
                }
            }
            if (sample != count) throw Mp4Cenc.Failure("structure", "The sample tables do not add up.")
            return ranges
        }

        private fun topLevelBoxes(raf: RandomAccessFile, fileLength: Long): List<FileBox> {
            val boxes = mutableListOf<FileBox>()
            val headerBuf = ByteArray(8)
            val sizeBuf = ByteArray(8)
            var at = 0L
            while (at + 8L <= fileLength) {
                raf.seek(at)
                raf.readFully(headerBuf)
                var size = u32Unsigned(headerBuf, 0)
                val type = ascii(headerBuf, 4)
                var header = 8L
                if (size == 1L) {
                    if (at + 16L > fileLength) throw Mp4Cenc.Failure("structure", "A box is cut off.")
                    raf.readFully(sizeBuf)
                    size = u64NonNegative(sizeBuf, 0)
                    header = 16L
                } else if (size == 0L) {
                    size = fileLength - at
                }
                if (type == "uuid") header += 16L
                if (size < header || at + size > fileLength) throw Mp4Cenc.Failure("structure", "A box is cut off.")
                boxes += FileBox(type, at, at + header, at + size)
                at += size
                if (boxes.size > MAX_CHILDREN) throw Mp4Cenc.Failure("structure", "Too many boxes.")
            }
            return boxes
        }

        private fun readBoxBytes(raf: RandomAccessFile, box: FileBox): ByteArray {
            val size = box.end - box.start
            if (size < 0L || size > MAX_META_BOX_BYTES) {
                throw Mp4Cenc.Failure("structure", "Metadata box is too large.")
            }
            val buf = ByteArray(size.toInt())
            raf.seek(box.start)
            raf.readFully(buf)
            return buf
        }

        private fun isAudio(bytes: ByteArray, trak: Box): Boolean {
            val mdia = children(bytes, trak.body, trak.end).firstOrNull { it.type == "mdia" } ?: return false
            val hdlr = children(bytes, mdia.body, mdia.end).firstOrNull { it.type == "hdlr" } ?: return false
            return hdlr.end - hdlr.body >= 12 && ascii(bytes, hdlr.body + 8) == "soun"
        }

        private fun trackId(bytes: ByteArray, trak: Box): Int {
            val tkhd = children(bytes, trak.body, trak.end).firstOrNull { it.type == "tkhd" }
                ?: throw Mp4Cenc.Failure("structure", "No tkhd.")
            val version = bytes[tkhd.body].toInt() and 0xFF
            return u32(bytes, tkhd.body + if (version == 1) 20 else 12)
        }

        private fun child(bytes: ByteArray, parent: Box, type: String): Box =
            children(bytes, parent.body, parent.end).firstOrNull { it.type == type }
                ?: throw Mp4Cenc.Failure("structure", "No $type box.")

        private fun children(bytes: ByteArray, from: Int, to: Int): List<Box> {
            val boxes = mutableListOf<Box>()
            var at = from
            while (at + 8 <= to) {
                var size = u32Unsigned(bytes, at)
                val type = ascii(bytes, at + 4)
                var header = 8
                if (size == 1L) {
                    if (at + 16 > to) throw Mp4Cenc.Failure("structure", "A box is cut off.")
                    size = u64NonNegative(bytes, at + 8); header = 16
                } else if (size == 0L) {
                    size = (to - at).toLong()
                }
                if (type == "uuid") header += 16
                if (size < header || at + size > to) throw Mp4Cenc.Failure("structure", "A box is cut off.")
                boxes += Box(type, at, at + header, (at + size).toInt())
                at += size.toInt()
                if (boxes.size > MAX_CHILDREN) throw Mp4Cenc.Failure("structure", "Too many boxes.")
            }
            return boxes
        }

        private fun ascii(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.ISO_8859_1)
        private fun writeAscii(raf: RandomAccessFile, at: Long, text: String) {
            raf.seek(at)
            raf.write(text.toByteArray(Charsets.ISO_8859_1))
        }
        private fun u16(bytes: ByteArray, at: Int) =
            ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)
        private fun ByteArray.int32(at: Int) = (u16(this, at) shl 16) or u16(this, at + 2)
        private fun u32Unsigned(bytes: ByteArray, at: Int): Long = bytes.int32(at).toLong() and 0xFFFFFFFFL
        private fun u32(bytes: ByteArray, at: Int): Int {
            val v = bytes.int32(at)
            if (v < 0) throw Mp4Cenc.Failure("structure", "A value is too large.")
            return v
        }
        private fun u64NonNegative(bytes: ByteArray, at: Int): Long {
            val v = ((bytes.int32(at).toLong() and 0xFFFFFFFFL) shl 32) or
                (bytes.int32(at + 4).toLong() and 0xFFFFFFFFL)
            if (v < 0L) throw Mp4Cenc.Failure("structure", "A value is too large.")
            return v
        }

        private const val AUDIO_SAMPLE_ENTRY_SIZE = 28
        private const val MAX_CHILDREN = 1_000_000
        private const val MAX_META_BOX_BYTES = 16L * 1024 * 1024
        private const val MAX_SAMPLE_BYTES = 8L * 1024 * 1024
        private const val AC4_HEAD_BYTES = 32
        private val PIFF_SENC = byteArrayOf(
            0xA2.toByte(), 0x39, 0x4F, 0x52, 0x5A, 0x9B.toByte(), 0x4F, 0x14,
            0xA2.toByte(), 0x44, 0x6C, 0x42, 0x7C, 0x64, 0x8D.toByte(), 0xF4.toByte(),
        )
    }
}

