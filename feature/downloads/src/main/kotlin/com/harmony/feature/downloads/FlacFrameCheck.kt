package com.harmony.feature.downloads

import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile

/**
 * Whether a FLAC's audio arrived whole. Every FLAC frame ends in a CRC-16 of
 * itself; a file whose header is right but whose audio is damaged, or was left
 * encrypted by its source, plays as loud noise in some players and as silence
 * in others. Reads the file once and decodes nothing.
 */
internal object FlacFrameCheck {
    /** What is wrong with [file]'s audio, for the log; null when every frame is whole. */
    fun damage(file: File): String? = try {
        audioDamage(file)
    } catch (_: EOFException) {
        "ends before its audio"
    } catch (e: IllegalArgumentException) {
        e.message ?: "unreadable header"
    }

    private fun audioDamage(file: File): String? {
        val spec = SpotiFlacQualityPolicy.read(file)
        RandomAccessFile(file, "r").use { input ->
            input.seek(4)
            do {
                val header = input.readInt()
                input.seek(input.filePointer + (header and 0xFFFFFF))
            } while (header >= 0) // The last metadata block has the top bit set.

            val buffer = ByteArray(BUFFER_BYTES)
            var at = 0
            var end = 0
            /** Keeps a whole frame header readable at [at], up to the end of the file. */
            fun fill() {
                buffer.copyInto(buffer, 0, at, end)
                end -= at
                at = 0
                while (end < buffer.size) {
                    val read = input.read(buffer, end, buffer.size - end)
                    if (read < 0) break
                    end += read
                }
            }

            fill()
            var samples = 0L
            var frameSamples = frameSamples(buffer, at, end) ?: return "no audio frame after the header"
            var crc = 0
            var length = 0
            while (true) {
                if (end - at < MAX_HEADER_BYTES) fill()
                if (at == end || length > MAX_FRAME_BYTES) return "damaged audio at ${samples / spec.sampleRateHz} s"
                crc = ((crc shl 8) and 0xFFFF) xor CRC16[(crc ushr 8) xor (buffer[at++].toInt() and 0xFF)]
                length++
                // A frame's CRC taken over its own CRC is 0: it can end here, and does if another one starts.
                if (crc != 0) continue
                if (end - at < MAX_HEADER_BYTES) fill()
                val next = frameSamples(buffer, at, end)
                if (next == null) {
                    // The end of the file, or tags some programs add after the music.
                    if (at == end || spec.totalSamples in 1..samples + frameSamples) return null
                    continue
                }
                samples += frameSamples
                frameSamples = next
                length = 0
            }
        }
    }

    /** The samples in the frame whose header starts at [at]; null when none does (its CRC-8 has to agree). */
    private fun frameSamples(bytes: ByteArray, at: Int, end: Int): Int? {
        fun u8(index: Int) = if (index < end) bytes[index].toInt() and 0xFF else -1
        if (u8(at) != 0xFF || u8(at + 1) and 0xFE != 0xF8) return null
        val blockCode = u8(at + 2) ushr 4
        val rateCode = u8(at + 2) and 0xF
        var next = at + 4
        // The frame's number, coded as UTF-8 does: the first byte's leading ones count its bytes.
        val lead = u8(next)
        next += if (lead < 0x80) 1 else Integer.numberOfLeadingZeros((lead xor 0xFF) shl 24)
        val samples = when (blockCode) {
            0 -> return null
            1 -> 192
            in 2..5 -> 576 shl (blockCode - 2)
            6 -> u8(next++) + 1
            7 -> ((u8(next++) shl 8) or u8(next++)) + 1
            else -> 256 shl (blockCode - 8)
        }
        next += when (rateCode) {
            12 -> 1
            13, 14 -> 2
            15 -> return null
            else -> 0
        }
        if (next >= end) return null
        var crc = 0
        for (i in at until next) {
            crc = crc xor u8(i)
            repeat(8) { crc = if (crc and 0x80 != 0) (crc shl 1) xor 0x107 else crc shl 1 }
        }
        return samples.takeIf { crc == u8(next) }
    }

    private const val BUFFER_BYTES = 64 * 1024
    private const val MAX_HEADER_BYTES = 18
    /** The largest block (65,535 samples, 8 channels, 32 bits) stored as it is, and its headers. */
    private const val MAX_FRAME_BYTES = 65_535 * 8 * 4 + 1_024
    private val CRC16 = IntArray(256) { value ->
        var crc = value shl 8
        repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x18005 else crc shl 1 }
        crc
    }
}
