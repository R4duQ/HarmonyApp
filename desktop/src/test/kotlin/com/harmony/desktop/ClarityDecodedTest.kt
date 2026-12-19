package com.harmony.desktop

import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.StudioMode
import com.harmony.core.model.StudioWave
import com.harmony.desktop.dsp.WindowsClarity
import com.harmony.desktop.engine.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

/** The real FFmpeg -> AudioEngine -> JNI -> PCM32 route. Only the sound
 * card is replaced. No music, driver, library database or network is needed. */
class ClarityDecodedTest {
    @get:Rule val folder = TemporaryFolder()

    @Before fun tools() {
        assumeTrue("Requires the Windows native library", WindowsClarity.available)
        assumeTrue("Requires FFmpeg", runCatching {
            val p = ProcessBuilder(FfmpegTools.ffmpeg, "-version")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0
        }.getOrDefault(false))
    }

    private fun tone(name: String, hz: Double, active: Int = 144000): File {
        val n = 3 * 48000
        val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(2).putInt(48000).putInt(48000 * 4).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(n * 4)
        repeat(n) { i ->
            val x = if (i < active) (4096 * cos(2 * PI * i * hz / 48000)).roundToInt() else 0
            b.putShort(x.toShort()).putShort((-x).toShort())
        }
        return folder.newFile(name).also { it.writeBytes(b.array()) }
    }

    private fun AudioEngine.await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) {
            check(state.value.status != EngineStatus.ERROR && System.nanoTime() < deadline) { state.value.toString() }
            Thread.sleep(5)
        }
    }

    @Test fun pauseAndSeekRealignSidechainAndCommitLiveAtTheNewPosition() {
        val sink = CountingSink(realTime = true, bufferMs = 100)
        val engine = AudioEngine({ sink })
        val track = tone("track.wav", 1000.0)
        val reference = tone("aux.wav", 590.0, active = 72000)
        val settings = ClarityStudio(recover = 80f, tame = 90f, gainDb = 3f, sidechain = true)
        val d = FloatArray(ClarityStudio.READOUT)
        try {
            engine.setReference(reference.inputStream().use { StudioWave.read(it) }, "ready")
            engine.eq = EqConfig(enabled = true, clarity = true, studio = settings)
            engine.load(track.absolutePath, durationMs = 3000)
            engine.await { engine.positionMs() >= 160 && engine.studioTelemetry(d) && d[7] == 1f && d[22] == 1f }
            assertEquals(1008f, d[2], 0f)
            engine.pause()
            val position = engine.positionMs()
            Thread.sleep(100)
            assertEquals(EngineStatus.PAUSED, engine.state.value.status)
            assertEquals(position, engine.positionMs())
            engine.eq = engine.eq.copy(studio = settings.copy(mode = StudioMode.Live))
            val alreadyHeard = sink.frames
            engine.seek(2000)
            engine.await { engine.state.value.status == EngineStatus.PAUSED }
            assertEquals(2000L, engine.positionMs())
            engine.play()
            engine.await { engine.state.value.status == EngineStatus.ENDED }
            assertEquals(48000L, sink.frames - alreadyHeard)
            assertEquals(3000L, engine.positionMs())
            assertTrue(engine.studioTelemetry(d))
            assertEquals(96f, d[2], 0f)
            assertEquals(1f, d[22], 0f) // Still routed to the external file.
            assertEquals(0f, d[7], 0f)  // Its last half is silent.
            val pcm = ByteBuffer.wrap(sink.written.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            val index = pcm.limit() - 24000 * 8
            val expected = 0.125 * 10.0.pow(3.0 / 20)
            assertEquals(expected, pcm.getInt(index) / 2147483648.0, 0.000002)
            assertEquals(-expected, pcm.getInt(index + 4) / 2147483648.0, 0.000002)
        } finally {
            engine.shutdown()
        }
    }

    @Test fun crossfadeUsesOneGainAndDrainsOnlyTheRealTail() {
        val sink = CountingSink(realTime = true)
        val engine = AudioEngine({ sink })
        val a = tone("first.wav", 1000.0)
        val b = tone("second.wav", 500.0)
        val gain = 10.0.pow(3.0 / 20)
        var transitions = 0
        try {
            engine.eq = EqConfig(enabled = true, clarity = true, studio = ClarityStudio(gainDb = 3f))
            engine.crossfadeMs = 1000
            engine.upcoming = { Upcoming(b.absolutePath, 3000) }
            engine.onAdvanced = {
                transitions++
                engine.upcoming = { null }
            }
            engine.load(a.absolutePath, durationMs = 3000)
            engine.await { engine.state.value.status == EngineStatus.ENDED }
            assertEquals(1, transitions)
            // The first complete 1024-frame block at or beyond two seconds.
            val boundary = ((96000 + 1023) / 1024) * 1024
            assertEquals(boundary + 144000L, sink.frames)
            assertEquals(3000L, engine.positionMs())
            val pcm = ByteBuffer.wrap(sink.written.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(sink.frames * 8, pcm.limit().toLong())
            for (i in intArrayOf(48000, boundary + 96000)) {
                val value = pcm.getInt(i * 8) / 2147483648.0
                assertEquals(0.125 * gain, value, 0.000002)
            }
            // In the middle, left and right must still be exact opposites.
            for (i in boundary until boundary + 48000) {
                assertEquals(-pcm.getInt(i * 8), pcm.getInt(i * 8 + 4))
            }
        } finally {
            engine.shutdown()
        }
    }
}
