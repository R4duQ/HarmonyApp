package com.harmony.core.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.harmony.core.model.Parametric
import com.harmony.core.model.PeqBand
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow

/**
 * The Pro equalizer's bands and preamp, ahead of the native engine so its
 * limiter still catches any peak. Float out, no added delay, any channel
 * count. With nothing set, samples only change format.
 *
 * Every slot always runs, an unused one as a filter that does nothing, and a
 * change glides from the old coefficients to the new. A biquad's stable
 * region is convex, so every step of the glide is stable too.
 */
@UnstableApi
class ParametricAudioProcessor : BaseAudioProcessor() {
    private class Config(val bands: List<PeqBand>, val preampDb: Float)

    @Volatile private var wanted = Config(emptyList(), 0f)
    private var applied: Config? = null

    private val target = DoubleArray(SIZE)
    private val current = DoubleArray(SIZE)
    private val step = DoubleArray(SIZE)
    private var glideFrames = 0
    private var idle = true

    /** x1, x2, y1, y2 for every channel and slot. */
    private var state = DoubleArray(0)

    /** The start of a frame whose end is in the next buffer. */
    private val carry = ByteBuffer.allocate(MAX_FRAME_BYTES).order(ByteOrder.nativeOrder())

    /** From any thread; heard from the next buffer on. */
    fun set(bands: List<PeqBand>, preampDb: Float) {
        wanted = Config(bands.filter { it.active }.take(Parametric.MAX_BANDS), preampDb)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (CustomEqAudioProcessor.engineFormatOf(inputAudioFormat.encoding) == 0 ||
            inputAudioFormat.bytesPerFrame !in 1..MAX_FRAME_BYTES
        ) throw UnhandledAudioFormatException(inputAudioFormat)
        return AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
    }

    override fun onFlush() {
        carry.clear()
        if (!isActive) return
        // A new rate needs new coefficients; there's nothing to glide from after a seek.
        design(wanted)
        target.copyInto(current)
        glideFrames = 0
        state = DoubleArray(inputAudioFormat.channelCount * Parametric.MAX_BANDS * 4)
        idle = isNeutral()
    }

    /** Takes all of [inputBuffer], as [CustomEqAudioProcessor.queueInput] explains. */
    override fun queueInput(inputBuffer: ByteBuffer) {
        val frameBytes = inputAudioFormat.bytesPerFrame
        val order = inputBuffer.order()
        inputBuffer.order(ByteOrder.nativeOrder())
        takeAll(inputBuffer, frameBytes)
        inputBuffer.order(order)
    }

    private fun takeAll(inputBuffer: ByteBuffer, frameBytes: Int) {
        val frames = (carry.position() + inputBuffer.remaining()) / frameBytes
        if (frames == 0) {
            carry.put(inputBuffer)
            return
        }
        val config = wanted
        if (config !== applied) glideTo(config)

        val channels = inputAudioFormat.channelCount
        val out = replaceOutputBuffer(frames * channels * Float.SIZE_BYTES)
        var left = frames
        if (carry.position() > 0) {
            while (carry.position() < frameBytes) carry.put(inputBuffer.get())
            carry.flip()
            process(carry, out, 1, channels)
            carry.clear()
            left--
        }
        process(inputBuffer, out, left, channels)
        carry.put(inputBuffer)
        out.flip()
    }

    private fun process(input: ByteBuffer, out: ByteBuffer, frames: Int, channels: Int) {
        val encoding = inputAudioFormat.encoding
        val c = current
        repeat(frames) {
            if (glideFrames > 0) {
                if (--glideFrames == 0) {
                    target.copyInto(c)
                    idle = isNeutral()
                } else {
                    for (i in c.indices) c[i] += step[i]
                }
            }
            for (ch in 0 until channels) {
                val raw = read(input, encoding)
                if (idle) {
                    out.putFloat(raw)
                    continue
                }
                var x = raw * c[GAIN]
                var s = ch * Parametric.MAX_BANDS * 4
                var k = 0
                while (k < GAIN) {
                    val y = c[k] * x + c[k + 1] * state[s] + c[k + 2] * state[s + 1] -
                        c[k + 3] * state[s + 2] - c[k + 4] * state[s + 3]
                    state[s + 1] = state[s]
                    state[s] = x
                    state[s + 3] = state[s + 2]
                    // Silence ends at zero instead of in slow denormal numbers.
                    state[s + 2] = if (abs(y) < 1e-20) 0.0 else y
                    x = y
                    s += 4
                    k += 5
                }
                out.putFloat(x.toFloat())
            }
        }
    }

    private fun read(b: ByteBuffer, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_16BIT -> b.getShort() / 32_768f
        C.ENCODING_PCM_24BIT -> {
            // Packed little-endian, as every Android device has it.
            val low = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8)
            (low or (b.get().toInt() shl 16)) / 8_388_608f
        }
        C.ENCODING_PCM_32BIT -> (b.getInt() / 2_147_483_648.0).toFloat()
        else -> b.getFloat().let { if (it.isFinite()) it else 0f }
    }

    private fun glideTo(config: Config) {
        design(config)
        if (idle) {
            if (target.contentEquals(current)) return
            state.fill(0.0)
            idle = false
        }
        glideFrames = (inputAudioFormat.sampleRate * GLIDE_SECONDS).toInt().coerceAtLeast(1)
        for (i in step.indices) step[i] = (target[i] - current[i]) / glideFrames
    }

    private fun design(config: Config) {
        applied = config
        target.fill(0.0)
        for (slot in 0 until Parametric.MAX_BANDS) target[slot * 5] = 1.0
        config.bands.forEachIndexed { slot, band ->
            Parametric.coefficients(band, inputAudioFormat.sampleRate).copyInto(target, slot * 5)
        }
        target[GAIN] = 10.0.pow(config.preampDb / 20.0)
    }

    private fun isNeutral(): Boolean =
        current[GAIN] == 1.0 && (0 until GAIN).all { current[it] == if (it % 5 == 0) 1.0 else 0.0 }

    private companion object {
        /** Ten sets of b0, b1, b2, a1, a2, then the preamp. */
        const val GAIN = Parametric.MAX_BANDS * 5
        const val SIZE = GAIN + 1
        const val GLIDE_SECONDS = 0.02
        const val MAX_FRAME_BYTES = 8 * 4
    }
}
