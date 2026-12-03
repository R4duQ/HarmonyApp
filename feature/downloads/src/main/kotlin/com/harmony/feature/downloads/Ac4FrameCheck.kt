package com.harmony.feature.downloads

/**
 * Tells a correctly decrypted AC-4 track from one decrypted with a wrong key,
 * without an AC-4 decoder (FFmpeg has none, and Android's is the phone's own).
 *
 * Every AC-4 frame (ETSI TS 103 190) starts with its table of contents:
 * bitstream_version, a sequence_counter that goes up by one each frame
 * (1…1020, then 1 again), and fs_index and frame_rate_index, which have to be
 * what the track's `dac4` box says. A wrong key turns those bits into noise: one
 * frame matches by chance about once in 128 tries before its counter is even
 * looked at, and a song has thousands of frames.
 *
 * This is only a test of the key when those first bytes were encrypted. When
 * the encryption left them clear in most frames, the answer is [Verdict.UNVERIFIABLE]
 * and the file is not kept.
 */
internal object Ac4FrameCheck {
    enum class Verdict { OK, WRONG, UNVERIFIABLE }

    fun check(bytes: ByteArray, samples: List<Mp4Cenc.Sample>, dac4: ByteArray?, wasEncrypted: Boolean): Verdict =
        try {
            checkFrames(bytes, samples, dac4, wasEncrypted)
        } catch (_: IndexOutOfBoundsException) {
            Verdict.WRONG // a table of contents longer than its frame
        }

    private fun checkFrames(bytes: ByteArray, samples: List<Mp4Cenc.Sample>, dac4: ByteArray?, wasEncrypted: Boolean): Verdict {
        if (samples.isEmpty() || dac4 == null || dac4.size < 2) return Verdict.WRONG
        val dsi = Bits(dac4, 0, dac4.size)
        dsi.read(3) // ac4_dsi_version
        val version = dsi.read(7)
        val fsIndex = dsi.read(1)
        val frameRateIndex = dsi.read(4)

        var previous = -1
        var breaks = 0
        for (sample in samples) {
            if (sample.size < 4) return Verdict.WRONG
            val toc = Bits(bytes, sample.offset, sample.size)
            var frameVersion = toc.read(2)
            if (frameVersion == 3) frameVersion += toc.variableBits(2)
            val counter = toc.read(10)
            if (toc.read(1) == 1) { // b_wait_frames
                if (toc.read(3) > 0) toc.read(2) // wait_frames, br_code
            }
            if (frameVersion != version || toc.read(1) != fsIndex || toc.read(4) != frameRateIndex) return Verdict.WRONG
            if (previous != -1 && counter != previous % 1020 + 1) breaks++
            previous = counter
        }
        // A spliced stream may restart its counter now and then; noise breaks it every frame.
        if (breaks > maxOf(1, samples.size / 50)) return Verdict.WRONG
        if (wasEncrypted && samples.count { it.headEncrypted } * 10 < samples.size * 9) return Verdict.UNVERIFIABLE
        return Verdict.OK
    }

    private class Bits(private val bytes: ByteArray, private val start: Int, length: Int) {
        private val limit = length * 8
        private var position = 0

        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                if (position >= limit) throw IndexOutOfBoundsException()
                val byte = bytes[start + (position ushr 3)].toInt()
                value = (value shl 1) or ((byte ushr (7 - (position and 7))) and 1)
                position++
            }
            return value
        }

        fun variableBits(count: Int): Int {
            var value = 0
            while (true) {
                value += read(count)
                if (read(1) == 0) return value
                value = (value shl count) + (1 shl count)
            }
        }
    }
}
