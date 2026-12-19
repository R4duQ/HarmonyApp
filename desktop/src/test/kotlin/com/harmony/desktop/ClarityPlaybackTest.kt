package com.harmony.desktop

import com.harmony.core.model.*
import com.harmony.desktop.dsp.WindowsClarity
import com.harmony.desktop.engine.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.*

class ClarityPlaybackTest {
    private fun play(frames: Int, s: ClarityStudio, enabled: Boolean = true, another: Boolean = false): Pair<FloatArray,FloatArray> {
        assumeTrue(WindowsClarity.available)
        val sink = CountingSink()
        val end = CountDownLatch(1)
        val data = ByteBuffer.allocate(frames*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) {
            val x = (0.15 * cos(2 * PI * it * 1000 / 48000) * 2147483648.0).roundToInt()
            data.putInt(x).putInt(-x)
        }
        val decoder = object : Decoder {
            override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int) = object : DecodeStream {
                override val input = ByteArrayInputStream(data.array())
                override fun finish(): String? = null
                override fun close() = input.close()
            }
        }
        val engine = AudioEngine({sink},decoder)
        engine.eq = EqConfig(enabled=enabled, clarity=enabled,studio=s)
        engine.onEnded = { end.countDown() }
        engine.onError = { _,_,_ -> end.countDown() }
        if (another) {
            engine.upcoming = { Upcoming("second",frames*1000L/48000) }
            engine.onAdvanced = { engine.upcoming = { null } }
        }
        try {
            engine.load("test",durationMs = frames*1000L/48000)
            assertTrue(end.await(10,TimeUnit.SECONDS))
            assertEquals(engine.state.value.toString(),EngineStatus.ENDED, engine.state.value.status)
            val samples = ByteBuffer.wrap(sink.written.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            val total = frames * if (another) 2 else 1
            assertEquals(total*8,samples.remaining())
            val out = FloatArray(total)
            for (i in out.indices) {
                val x = samples.int
                val y = samples.int
                assertEquals(x,-y)
                out[i] = x / 2147483648f
            }
            val telemetry = FloatArray(ClarityStudio.READOUT)
            if (enabled) assertTrue(engine.studioTelemetry(telemetry)) else assertTrue(engine.untouched)
            return out to telemetry
        } finally { engine.shutdown() }
    }

    @Test fun bufferedFramesAndRealOutput() {
        for (n in listOf(1,63,1007,1008,1025,48000)) {
            val raw = play(n,ClarityStudio(),false).first
            val zero = play(n,ClarityStudio()).first
            assertArrayEquals(raw,zero,0.0000001f)
        }
        val (processed,t) = play(48000,ClarityStudio(gainDb=3f))
        assertEquals(0.15*10.0.pow(3.0/20),processed[24000].toDouble(),1e-6)
        assertEquals(1008f,t[2],0f)
        assertEquals(1f,t[7],0f)
        val (next,l) = play(4000,ClarityStudio(mode=StudioMode.Live),another=true)
        assertEquals(96f,l[2],0f)
        assertEquals(8000,next.size)
        assertEquals(0.15f,next[4000],0.000001f)
    }

    @Test fun migrationPreservesVolumeAndClassicAndCrossedLimits() {
        val p = DesktopSettings.fromJson("""{"eq":{"clarity":true,"boost":6,"recover":0.75,"tame":0.3,"brighten":0.3}}""")
        assertTrue(p.eq.studio.classic)
        assertEquals(6f,p.eq.studio.gainDb,0f)
        assertEquals(0f,p.eq.studio.boostDb,0f)
        assertEquals(75f,p.eq.studio.recover,0f)
        assertEquals(6f,p.eq.claritySettings.boostDb,0f)
        val alternate = DesktopSettings.fromJson("""{"eq":{"clarity":true,"boostDb":-4.25}}""")
        assertEquals(-4.25f,alternate.eq.studio.gainDb,0f)
        assertEquals(-4.25f,alternate.eq.claritySettings.boostDb,0f)
        assertEquals(0f,alternate.eq.studio.boostDb,0f)
        assertEquals(alternate.eq, DesktopSettings.fromJson(alternate.toJson()).eq)
        val q = p.copy(eq = p.eq.copy(studio=p.eq.studio.copy(classic=false,aHz=4000f,bHz=200f,boostDb=-18f,
            mode=StudioMode.Master,realtime=StudioQuality.Better,sideFile="C:/Audio/reference.wav")))
        val reloaded = DesktopSettings.fromJson(q.toJson())
        assertEquals(q.eq,reloaded.eq)
        assertEquals(q.eq,DesktopSettings.fromJson(reloaded.toJson()).eq)
    }

    @Test fun offAndWholeChainCompareRestoreOriginalPcm32DuringPlayback() {
        assumeTrue(WindowsClarity.available)
        val n = 48000
        val data = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { i ->
            // Deliberately nonzero low bits that cannot survive a float round-trip.
            data.putInt(310_000_001 + i * 19).putInt(-112_233_445 + i * 71)
        }
        for (compare in listOf(false, true)) {
            val sink = CountingSink()
            val end = CountDownLatch(1)
            lateinit var engine: AudioEngine
            val decoder = object : Decoder {
                override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int) = object : DecodeStream {
                    override val input = object : ByteArrayInputStream(data.array()) {
                        var switched = false
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (!switched && pos >= n * 8 / 3) {
                                switched = true
                                if (compare) engine.bypass = true
                                else engine.eq = engine.eq.copy(enabled = false)
                            }
                            return super.read(b,off,len)
                        }
                    }
                    override fun finish(): String? = null
                    override fun close() = input.close()
                }
            }
            engine = AudioEngine({sink},decoder)
            engine.eq = EqConfig(enabled=true,clarity=true,studio=ClarityStudio(gainDb=6f))
            engine.onEnded = { end.countDown() }
            engine.onError = { _,_,_ -> end.countDown() }
            try {
                engine.load("test",durationMs = 1000)
                assertTrue(end.await(10,TimeUnit.SECONDS))
                val out = sink.written.toByteArray()
                assertEquals(data.capacity(),out.size)
                assertFalse(out.copyOfRange(0,800).contentEquals(data.array().copyOfRange(0,800)))
                assertArrayEquals(data.array().copyOfRange(8*36000,out.size),out.copyOfRange(8*36000,out.size))
                assertTrue(engine.untouched)
            } finally { engine.shutdown() }
        }
    }
}
