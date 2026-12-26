package com.harmony.core.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.harmony.core.model.Parametric
import com.harmony.core.model.PeqBand
import com.harmony.core.model.PeqType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParametricAudioProcessorTest {
    private val bands = listOf(
        PeqBand(PeqType.LOW_SHELF, 105f, 6f, 0.7f), PeqBand(PeqType.PEAK, 1_000f, -8f, 2f),
        PeqBand(PeqType.HIGH_SHELF, 8_000f, 4f, 0.7f), PeqBand(PeqType.HIGH_PASS, 40f, q = 0.71f),
    )

    private fun processor(rate: Int, channels: Int, encoding: Int = C.ENCODING_PCM_FLOAT) = ParametricAudioProcessor().apply {
        val out = configure(AudioFormat(rate, channels, encoding))
        assertEquals(AudioFormat(rate, channels, C.ENCODING_PCM_FLOAT), out)
        flush()
    }

    private fun floats(values: FloatArray): ByteBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).also { b -> values.forEach(b::putFloat); b.flip() }

    private fun ParametricAudioProcessor.run(input: ByteBuffer): FloatArray {
        queueInput(input)
        assertEquals("input left behind", 0, input.remaining())
        return output.let { o -> FloatArray(o.remaining() / 4) { o.getFloat() } }
    }

    private fun sine(hz: Double, rate: Int, frames: Int, channels: Int = 1, amp: Double = 0.25) =
        FloatArray(frames * channels) { (amp * sin(2 * PI * hz * (it / channels) / rate)).toFloat() }

    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test
    fun whatIsHeardIsTheCurveOnTheGraph() {
        for (rate in listOf(44_100, 96_000)) for (hz in listOf(50.0, 100.0, 1_000.0, 5_000.0, 12_000.0)) {
            val p = processor(rate, 1)
            p.set(bands, -6f)
            p.flush()
            val x = sine(hz, rate, rate)
            val y = p.run(floats(x))
            val half = rate / 2
            val db = 20 * log10(rms(y.copyOfRange(half, rate)) / rms(x.copyOfRange(half, rate)))
            assertEquals("$hz Hz at $rate", Parametric.responseDb(bands, hz, rate) - 6.0, db, 0.05)
        }
    }

    @Test
    fun withNothingSetEverySampleComesOutAsItWent() {
        val random = Random(1)
        val shorts = ShortArray(2_000) { random.nextInt(-32_768, 32_768).toShort() }
        val b16 = ByteBuffer.allocateDirect(4_000).order(ByteOrder.nativeOrder()).also { b -> shorts.forEach(b::putShort); b.flip() }
        assertArrayEquals(FloatArray(2_000) { shorts[it] / 32_768f }, processor(48_000, 2, C.ENCODING_PCM_16BIT).run(b16), 0f)

        val ints = IntArray(2_000) { random.nextInt(-8_388_608, 8_388_608) }
        val b24 = ByteBuffer.allocateDirect(6_000).order(ByteOrder.nativeOrder())
        ints.forEach { v -> repeat(3) { b24.put((v shr (8 * it)).toByte()) } }
        b24.flip()
        assertArrayEquals(FloatArray(2_000) { ints[it] / 8_388_608f }, processor(48_000, 2, C.ENCODING_PCM_24BIT).run(b24), 0f)
    }

    @Test
    fun brokenUpBuffersGiveTheSameSoundAsOne() {
        val random = Random(2)
        val x = FloatArray(6 * 5_000) { random.nextFloat() - 0.5f }
        val whole = processor(48_000, 6).apply { set(bands, -3f); flush() }.run(floats(x))
        val p = processor(48_000, 6).apply { set(bands, -3f); flush() }
        val all = floats(x)
        val got = ArrayList<Float>()
        while (all.hasRemaining()) {
            val part = all.slice() // big-endian, as slice() leaves it
            part.limit(minOf(random.nextInt(1, 300), part.remaining()))
            all.position(all.position() + part.remaining())
            p.run(part).forEach(got::add)
        }
        assertArrayEquals(whole, got.toFloatArray(), 0f)
    }

    @Test
    fun changesGlideAndTurningOffReturnsTheOriginal() {
        val rate = 48_000
        val p = processor(rate, 1)
        val x = sine(100.0, rate, rate)
        val block = 480
        val y = ArrayList<Float>()
        for (i in 0 until rate / block) {
            when (i) {
                20 -> p.set(bands, -6f)
                35 -> p.set(listOf(PeqBand(PeqType.HIGH_SHELF, 300f, -12f, 0.5f)), 0f)
                50 -> p.set(listOf(PeqBand(PeqType.PEAK, 100f, 12f, 12f)), -12f)
                70 -> p.set(emptyList(), 0f)
            }
            p.run(floats(x.copyOfRange(i * block, (i + 1) * block))).forEach(y::add)
        }
        // A click is a jump the sine itself never makes; its own steps stay under 0.0033 at full gain 0 dB.
        val jump = (2 until y.size).maxOf { abs(y[it] - 2 * y[it - 1] + y[it - 2]) }
        assertTrue("jump $jump", jump < 0.002f)
        assertTrue(y.all { it.isFinite() && abs(it) < 1f })
        val from = 72 * block
        assertArrayEquals(x.copyOfRange(from, rate), y.subList(from, rate).toFloatArray(), 0f)
    }

    @Test
    fun aMinuteOfHiResStereoIsFarFasterThanRealTime() {
        val rate = 192_000
        val p = processor(rate, 2)
        p.set(List(10) { PeqBand(PeqType.PEAK, 100f * (it + 1), 3f) }, -3f)
        p.flush()
        val second = floats(sine(440.0, rate, rate, 2))
        val started = System.nanoTime()
        repeat(10) { second.rewind(); p.run(second) }
        val ms = (System.nanoTime() - started) / 1_000_000
        println("10 s of 192 kHz stereo, 10 bands: $ms ms")
        assertTrue("$ms ms", ms < 5_000)
    }
}
