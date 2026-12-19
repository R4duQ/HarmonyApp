package com.harmony.core.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.StudioMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Runs the processor against the real native engine. Needs a host build of
 * libharmonyeq on java.library.path (core/eq-engine/src/test/cpp builds it);
 * skipped where there is none.
 */
class CustomEqAudioProcessorTest {
    private lateinit var processor: CustomEqAudioProcessor

    @Before
    fun setUp() {
        assumeTrue("host libharmonyeq not built", nativeAvailable)
        processor = CustomEqAudioProcessor()
    }

    @After
    fun tearDown() {
        if (::processor.isInitialized) processor.release()
    }

    private fun pcm16Sine(frames: Int, channels: Int, rate: Int, hz: Double, amplitude: Double): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(frames * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (amplitude * sin(2 * PI * hz * i / rate) * 32767).roundToInt().toShort()
            repeat(channels) { buffer.putShort(v) }
        }
        buffer.flip()
        return buffer
    }

    private fun pcm24Sine(frames: Int, rate: Int, hz: Double, amplitude: Double): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(frames * 2 * 3).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (amplitude * sin(2 * PI * hz * i / rate) * 8_388_607).roundToInt()
            repeat(2) {
                buffer.put((v and 0xFF).toByte())
                buffer.put(((v shr 8) and 0xFF).toByte())
                buffer.put(((v shr 16) and 0xFF).toByte())
            }
        }
        buffer.flip()
        return buffer
    }

    /** Pushes [input] through in [chunkBytes] pieces, then ends the stream; returns every output float. */
    private fun runThrough(input: ByteBuffer, chunkBytes: Int): FloatArray {
        val out = ArrayList<Float>()
        fun collect() {
            while (true) {
                val output = processor.output
                if (!output.hasRemaining()) return
                val floats = output.order(ByteOrder.nativeOrder()).asFloatBuffer()
                while (floats.hasRemaining()) out += floats.get()
                output.position(output.limit())
            }
        }
        while (input.hasRemaining()) {
            val slice = input.duplicate().order(ByteOrder.nativeOrder())
            slice.limit(minOf(input.limit(), input.position() + chunkBytes))
            processor.queueInput(slice)
            input.position(slice.position())
            collect()
        }
        processor.queueEndOfStream()
        collect()
        assertTrue(processor.isEnded)
        return out.toFloatArray()
    }

    @Test
    fun studioAndLimiterDrainOnceAcrossRatesAndPartialFrames() {
        processor.setEqEnabled(true)
        for (rate in listOf(16000,44100,48000,96000,192000,384000)) {
            for (mode in StudioMode.entries) {
                processor.setStudio(ClarityStudio(mode = mode, recover = 65f, tame = 90f), true)
                val format = AudioFormat(rate, 2, C.ENCODING_PCM_24BIT)
                processor.configure(format)
                for (frames in listOf(1,31,rate / 25 + 7)) {
                    processor.flush()
                    val out = runThrough(pcm24Sine(frames,rate,560.0,0.2), chunkBytes = 511)
                    assertEquals("$mode at $rate Hz", frames * 2, out.size)
                    assertTrue(out.all { it.isFinite() && abs(it) < 1f })
                    if (frames > 31) assertTrue(out.any { abs(it) > 0.01f })
                    assertFalse(processor.output.hasRemaining())
                    val t = FloatArray(ClarityStudio.READOUT)
                    assertTrue(processor.studioTelemetry(t))
                    val ms = if (mode == StudioMode.Live) 2 else 21
                    assertEquals((rate * ms + 500) / 1000, t[2].toInt())
                }
            }
        }
    }

    @Test
    fun offAndNeutralHaveIdenticalFloatOutputWithTheSameManualEqAndLimiter() {
        fun run(s: ClarityStudio, enabled: Boolean): FloatArray {
            // A seek preserves the existing player's learned headroom. Use
            // independent players to start each comparison at the same state.
            processor.release()
            processor = CustomEqAudioProcessor()
            processor.setEqEnabled(true)
            processor.setBandGain(3, 2f)
            processor.setStudio(s, enabled)
            processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            processor.flush()
            return runThrough(pcm16Sine(17041,2,48000,510.0,0.12),chunkBytes=4096)
        }
        val raw = run(ClarityStudio(), false)
        val neutral = run(ClarityStudio(bias = -99f, brighten = 80f), true)
        org.junit.Assert.assertArrayEquals(raw, neutral, 0f)
        val active = run(ClarityStudio(gainDb = 3f), true)
        assertTrue(raw.indices.any { abs(active[it] - raw[it]) > 0.02f })
        org.junit.Assert.assertArrayEquals(raw, run(ClarityStudio(gainDb = 3f), false), 0f)
    }

    @Test
    fun `16-bit in, float out, every frame accounted for, under the ceiling`() {
        val format = processor.configure(AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        assertEquals(AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT), format)
        processor.flush()
        processor.setBandGains(FloatArray(10) { 12f })
        val frames = 44_100
        val out = runThrough(pcm16Sine(frames, 2, 44_100, 1000.0, 0.99), chunkBytes = 4096)
        assertEquals(frames * 2, out.size)
        val ceiling = 10f.pow(-0.15f / 20f)
        assertTrue("peaked at ${out.maxOf { abs(it) }}", out.all { abs(it) <= ceiling + 1e-6f })
        assertTrue(processor.currentPreampDb() < -7f)
    }

    @Test
    fun `odd-sized buffers are always taken in full, partial frames carried over`() {
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        // The DAC's 10 Hz high-pass leaves 1 kHz where it was (the speaker's 90 Hz one shifts its phase).
        processor.setOutputDeviceType(OutputDeviceType.USB_DAC_HIRES)
        val frames = 9_600
        val input = pcm16Sine(frames, 2, 48_000, 1000.0, 0.25)
        // 1001 bytes a time: a 16-bit stereo frame is 4 bytes, so most chunks end mid-frame.
        // runThrough loops until the input is gone, so a processor that left bytes behind would hang here.
        val out = runThrough(input, chunkBytes = 1001)
        assertEquals("every frame accounted for", frames * 2, out.size)
        val reference = FloatArray(frames) { input.getShort(it * 4) / 32768f }
        for (i in frames / 2 until frames step 97) assertEquals("frame $i", reference[i], out[i * 2], 5e-3f)

        // A single byte at a time, too: nothing is ever left in the caller's buffer.
        processor.flush()
        val tiny = pcm16Sine(64, 2, 48_000, 1000.0, 0.25)
        while (tiny.hasRemaining()) {
            val one = tiny.duplicate().order(ByteOrder.nativeOrder())
            one.limit(one.position() + 1)
            processor.queueInput(one)
            assertFalse("byte left behind", one.hasRemaining())
            tiny.position(one.position())
            processor.output
        }
    }

    @Test
    fun `flat EQ keeps the signal where it was`() {
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setOutputDeviceType(OutputDeviceType.USB_DAC_HIRES)
        val frames = 9_600
        val input = pcm16Sine(frames, 2, 48_000, 1000.0, 0.25)
        val reference = FloatArray(frames) { input.getShort(it * 4) / 32768f }
        val out = runThrough(input, chunkBytes = 1000)
        for (i in frames / 2 until frames) {
            assertEquals("frame $i", reference[i], out[i * 2], 5e-3f)
        }
    }

    @Test
    fun `hi-res 24-bit at 96 kHz, then 192 kHz, from heap or direct buffers`() {
        processor.configure(AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT))
        processor.flush()
        val direct = runThrough(pcm24Sine(9_600, 96_000, 2_000.0, 0.5), chunkBytes = 3 * 2 * 333)
        assertEquals(9_600 * 2, direct.size)

        assertEquals(
            AudioFormat(192_000, 2, C.ENCODING_PCM_FLOAT),
            processor.configure(AudioFormat(192_000, 2, C.ENCODING_PCM_24BIT)),
        )
        processor.flush()
        val source = pcm24Sine(19_200, 192_000, 2_000.0, 0.5)
        val heap = ByteBuffer.allocate(source.remaining()).order(ByteOrder.nativeOrder())
        heap.put(source).flip()
        val fromHeap = runThrough(heap, chunkBytes = 6 * 1000)
        assertEquals(19_200 * 2, fromHeap.size)
        assertTrue(fromHeap.drop(1000).maxOf { abs(it) } > 0.45f)
    }

    @Test
    fun `the spectrum polls into caller arrays`() {
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setSpectrumBarCount(64)
        val bars = FloatArray(CustomEqAudioProcessor.MAX_BARS)
        val peaks = FloatArray(CustomEqAudioProcessor.MAX_BARS)
        runThrough(pcm16Sine(4_800, 2, 48_000, 440.0, 0.5), chunkBytes = 4096)
        assertEquals(64, processor.pollSpectrum(bars, peaks))
        assertTrue(bars.all { it in 0f..1f } && peaks.all { it in 0f..1f })
    }

    @Test
    fun `Auto calibrates live and the telemetry reports it in one call`() {
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setOutputDeviceType(OutputDeviceType.WIRED_HEADPHONES)
        processor.setAutoMode(true)
        processor.setBandGains(FloatArray(10).also { it[5] = 2f })
        // Three seconds of a muddy 250 Hz hum: Auto hears too much of it and takes it down.
        runThrough(pcm16Sine(144_000, 2, 48_000, 250.0, 0.3), chunkBytes = 4096)
        val offsets = FloatArray(10)
        processor.liveAutoOffsets(offsets)
        assertTrue("250 Hz cut: ${offsets.toList()}", offsets[3] < -1f)
        assertTrue("within ±4.5: ${offsets.toList()}", offsets.all { it in -4.5f..4.5f })
        assertEquals("the middle holds", 0f, offsets[5])

        val effective = FloatArray(10)
        val bars = FloatArray(32)
        val peaks = FloatArray(32)
        val preamp = processor.pollDspTelemetry(effective, bars, peaks)
        assertTrue("preamp $preamp", preamp.isFinite() && preamp <= 0f)
        assertEquals("slider plus offset", 2f + offsets[5], effective[5], 0.3f)
        assertEquals("slider plus offset", offsets[3], effective[3], 0.3f)
        assertTrue(bars.all { it in 0f..1f } && peaks.all { it in 0f..1f })
        assertFalse("music is playing", processor.tonalFrozen())
        // Null arrays are fine: just the preamp.
        assertEquals(preamp, processor.pollDspTelemetry(null, null, null), 0.5f)
    }

    @Test
    fun `bit-perfect mode leaves the audio alone`() {
        processor.setEqEnabled(true)
        processor.setStudio(ClarityStudio(recover = 200f, gainDb = 24f), true)
        processor.bitPerfectPassthrough = true
        processor.configure(AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT))
        processor.flush()
        assertFalse(processor.isActive)
    }

    @Test
    fun `flush applies pending Studio mode latency immediately`() {
        val telemetry = FloatArray(ClarityStudio.READOUT)
        processor.setEqEnabled(true)
        processor.setStudio(ClarityStudio(classic = false, mode = StudioMode.Live), true)
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        assertTrue("expected studio telemetry after flush", processor.studioTelemetry(telemetry))
        val liveLatency = telemetry[2].toInt()
        assertEquals(StudioMode.Live.ordinal.toFloat(), telemetry[3], 0f)
        assertTrue("expected Live latency ~96, got $liveLatency", liveLatency in 90..110)

        processor.setStudio(ClarityStudio(classic = false, mode = StudioMode.Master), true)
        processor.flush()
        assertTrue("expected studio telemetry after second flush", processor.studioTelemetry(telemetry))
        val masterLatency = telemetry[2].toInt()
        assertEquals(StudioMode.Master.ordinal.toFloat(), telemetry[3], 0f)
        assertTrue("expected Master latency > liveLatency ($liveLatency), got $masterLatency", masterLatency > liveLatency + 800)
    }

    private companion object {
        val nativeAvailable: Boolean = runCatching { System.loadLibrary("harmonyeq") }.isSuccess
    }
}
