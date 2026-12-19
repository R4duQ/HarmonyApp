package com.harmony.core.model

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * A local, read-only auxiliary signal shared by the crossfade engines.
 * Decode once on a worker. Bound the direct allocation before trusting the
 * file header. The audio thread only does indexed reads, never opens a file.
 */
class StudioWave private constructor(val rate: Int, val channels: Int, private val samples: ByteBuffer) {
    val frames = samples.capacity() / (channels * 4)
    val durationMs = frames * 1000L / rate

    fun sample(frame: Int, channel: Int): Float {
        require(frame in 0 until frames && channel in 0 until channels)
        return samples.getFloat((frame * channels + channel) * 4)
    }

    fun fill(target: ByteBuffer, framesToWrite: Int, start: Long, outputRate: Int, offsetMs: Float) {
        require(outputRate in 8000..384000 && framesToWrite in 0..target.capacity() / 8 && offsetMs.isFinite())
        val ratio = rate.toDouble() / outputRate
        val offset = offsetMs.toDouble() * rate / 1000.0
        val cutoff = if (ratio > 1.0) 0.90 / ratio else 1.0
        for (i in 0 until framesToWrite) {
            // Use an absolute sample clock, so seek and automation give the
            // exact same interpolation phase regardless of the host block.
            val pos = (start + i) * ratio - offset
            if (pos < 0 || pos >= frames) {
                target.putLong(i * 8, 0L)
            } else if (ratio > 1.0) {
                // Zero-phase downsampling. The whole reference is available,
                // so a symmetric low pass costs no extra playback delay.
                val radius = LOBES / cutoff
                val lo = ceil(pos - radius).toInt().coerceAtLeast(0)
                val hi = floor(pos + radius).toInt().coerceAtMost(frames - 1)
                var weight = 0.0
                var left = 0.0
                var right = 0.0
                for (j in lo..hi) {
                    val u = abs(j - pos) * cutoff * RESOLUTION
                    val ix = u.toInt().coerceAtMost(KERNEL.size - 2)
                    val w = KERNEL[ix] + (KERNEL[ix+1] - KERNEL[ix]) * (u - ix)
                    val a = j * channels * 4
                    weight += w
                    left += w * samples.getFloat(a)
                    right += w * samples.getFloat(a + (channels - 1) * 4)
                }
                if (abs(weight) > 1e-6) {
                    target.putFloat(i * 8, (left / weight).toFloat())
                    target.putFloat(i * 8 + 4, (right / weight).toFloat())
                } else {
                    val idx = floor(pos).toInt().coerceIn(0, frames - 1)
                    val a = idx * channels * 4
                    target.putFloat(i * 8, samples.getFloat(a))
                    target.putFloat(i * 8 + 4, samples.getFloat(a + (channels - 1) * 4))
                }
            } else {
                val index = floor(pos).toInt()
                val f = (pos - index).toFloat()
                val a = index * channels * 4
                val b = minOf(index + 1, frames - 1) * channels * 4
                val left = samples.getFloat(a)
                val right = samples.getFloat(a + (channels - 1) * 4)
                target.putFloat(i * 8, left + (samples.getFloat(b) - left) * f)
                target.putFloat(i * 8 + 4, right + (samples.getFloat(b + (channels - 1) * 4) - right) * f)
            }
        }
    }

    companion object {
        const val LIMIT = 96 * 1024 * 1024
        private const val LOBES = 10
        private const val RESOLUTION = 256
        // Built once, when a file is opened on the worker, never per block.
        private val KERNEL = DoubleArray(LOBES * RESOLUTION + 1) { n ->
            val x = n * PI / RESOLUTION
            if (n == 0) 1.0 else sin(x) / x * (0.42 + 0.5 * cos(x / LOBES) + 0.08 * cos(2 * x / LOBES))
        }
        fun read(input: InputStream, byteLimit: Int = LIMIT): StudioWave {
            val stream = DataInputStream(input.buffered())
            fun u16() = java.lang.Short.reverseBytes(stream.readShort()).toInt() and 0xffff
            fun u32() = Integer.reverseBytes(stream.readInt()).toLong() and 0xffffffffL
            fun skip(count: Long) {
                var left = count
                while (left > 0) {
                    val n = stream.skip(left)
                    if (n > 0) left -= n else {
                        stream.readUnsignedByte()
                        left--
                    }
                }
            }
            require(stream.readInt() == 0x52494646) { "Select a RIFF WAV file" }
            var remain = u32() - 4
            require(stream.readInt() == 0x57415645) { "Expected WAVE audio" }
            var rate = 0
            var channels = 0
            var bytes = 0
            var floating = false
            while (remain >= 8) {
                val chunk = stream.readInt()
                val size = u32()
                require(size <= remain - 8) { "Invalid WAV chunk length" }
                when (chunk) {
                    0x666d7420 -> { // fmt
                        require(size in 16..65536)
                        var format = u16()
                        channels = u16()
                        rate = u32().toInt()
                        u32()
                        val align = u16()
                        val bits = u16()
                        if (format == 65534 && size >= 40) {
                            skip(8)
                            format = u16()
                            skip(size - 26)
                        } else skip(size - 16)
                        floating = format == 3 && bits == 32
                        require(rate in 8000..384000 && channels in 1..2 &&
                            (floating || format == 1 && (bits == 16 || bits == 24 || bits == 32))) {
                            "Choose mono or stereo WAV, PCM 16/24/32 or float 32"
                        }
                        bytes = bits / 8
                        require(align == channels * bytes)
                    }
                    0x64617461 -> { // data
                        require(bytes > 0 && size > 0 && size % (channels * bytes) == 0L)
                        val length = (size / bytes) * 4
                        require(length <= minOf(byteLimit, LIMIT)) { "Reference is too long. Use a shorter WAV." }
                        val pcm = ByteBuffer.allocateDirect(length.toInt()).order(ByteOrder.nativeOrder())
                        val scratch = ByteArray(12288)
                        val block = ByteBuffer.wrap(scratch).order(ByteOrder.LITTLE_ENDIAN)
                        var left = size
                        while (left > 0) {
                            val count = minOf(scratch.size.toLong(), left).toInt()
                            stream.readFully(scratch, 0, count)
                            var n = 0
                            while (n < count) {
                                val value = when {
                                    floating -> block.getFloat(n)
                                    bytes == 2 -> block.getShort(n) / 32768f
                                    bytes == 3 -> ((scratch[n].toInt() and 255) or
                                        (block.getShort(n + 1).toInt() shl 8)) / 8388608f
                                    else -> block.getInt(n) / 2147483648f
                                }
                                pcm.putFloat(if (value.isFinite()) value.coerceIn(-16f, 16f) else 0f)
                                n += bytes
                            }
                            left -= count
                        }
                        pcm.flip()
                        return StudioWave(rate, channels, pcm)
                    }
                    else -> skip(size)
                }
                skip(size and 1L)
                remain -= 8 + size + (size and 1L)
            }
            error("WAV data missing")
        }
    }
}

/** Each player has its own sample clock. An absent wave falls back to Main.
 * A connected, silent wave and its zero-padded tail stay connected. */
class StudioFeed(private val capacity: Int) {
    init { require(capacity in 1..65536) }
    private val scratch = ByteBuffer.allocateDirect(capacity * 8).order(ByteOrder.nativeOrder())
    @Volatile var source: StudioWave? = null
        set(value) {
            if (field !== value) {
                field = value
                ended = false
            }
        }
    @Volatile var ended = false
        private set
    private var frame = 0L
    fun seek(us: Long, rate: Int) {
        seekFrame((us.coerceAtLeast(0) * (rate.toDouble() / 1_000_000)).roundToLong())
    }
    fun seekFrame(position: Long) {
        frame = position.coerceAtLeast(0)
        ended = false
    }
    fun next(n: Int, rate: Int, config: ClarityStudio, enabled: Boolean = true): ByteBuffer? {
        require(n in 0..capacity && rate in 8000..384000)
        val start = frame
        frame += n
        val wave = source
        if (!enabled || !config.sidechain || wave == null || config.classic) return null
        wave.fill(scratch, n, start, rate, config.offsetMs)
        ended = (frame.toDouble() / rate - config.offsetMs / 1000.0) * wave.rate >= wave.frames
        return scratch
    }
}
