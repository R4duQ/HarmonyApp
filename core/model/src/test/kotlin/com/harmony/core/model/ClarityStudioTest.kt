package com.harmony.core.model

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class ClarityStudioTest {
    @Test fun roundTripAndSessionScope() {
        val s = ClarityStudio(recover=182f,tame=200f,bias=-78f,brighten=3.1f,boostDb=-48f,gainDb=1.5f,
            aHz=18000f,bHz=90f,mode=StudioMode.Live,realtime=StudioQuality.Best,offline=StudioQuality.Better,
            bypass=true,sidechain=true,offsetMs=-2.5f,simple=true,size=StudioSize.Large,refreshHz=15,axisDb=18,
            reduceMotion=true,sideFile="content://ref/ă|雪.wav")
        assertEquals(s,ClarityStudio.decode(s.encode()))
        assertEquals(ClarityStudio(),ClarityStudio.decode(ClarityStudio().encode()))
        assertNull(ClarityStudio.decode("1|broken"))
        val bad = ClarityStudio(recover=Float.NaN,tame=501f,gainDb=Float.POSITIVE_INFINITY,axisDb=70,bHz=Float.NaN)
        val clean = ClarityStudio.decode(bad.encode())!!
        assertEquals(200f,clean.tame,0f)
        assertEquals(0f,clean.gainDb,0f)
        assertEquals(20000f,clean.bHz,0f)
        assertEquals(12,clean.axisDb)
        val out=FloatArray(ClarityStudio.PATCH)
        val other=s.copy(bypass=false)
        try {
            StudioSession.toggle()
            for (p in listOf(s,other)) {
                p.patch(out,true,rendering=true)
                assertEquals(1f,out[12],0f)
                assertEquals(StudioQuality.Better.ordinal.toFloat(),out[10],0f)
            }
        } finally { if (StudioSession.bypassed) StudioSession.toggle() }
        s.patch(out,true)
        assertEquals(0f,out[12],0f)
        assertEquals(1f,out[11],0f)
        other.patch(out,true)
        assertEquals(0f,out[11],0f)
        assertEquals(StudioQuality.Best.ordinal.toFloat(),out[10],0f)
        assertFalse(s.reset().hasCorrection)
        assertEquals(20f,s.reset().aHz,0f)
        assertEquals(20000f,s.reset().bHz,0f)
        assertFalse(s.reset().sidechain)
    }

    @Test fun preservesOldProfilesAndDoesNotConvertLiveNameToMode() {
        val legacy=ClarityStudio.fromAndroid(.75f,1f)
        assertTrue(legacy.classic)
        assertEquals(StudioMode.Standard,legacy.mode)
        assertEquals(legacy,ClarityStudio.decode(ClarityStudio.decode(legacy.encode())!!.encode()))
        val win=ClarityStudio.fromWindows(1f,.75f,.2f,0f,6f)
        assertEquals(0f,win.boostDb,0f)
        assertEquals(6f,win.gainDb,0f)
        val out = FloatArray(ClarityStudio.PATCH)
        win.patch(out,true)
        assertEquals(0f,out[0],0f)
        val custom=win.copy(classic=false,recover=113f,tame=189f)
        assertEquals(custom,custom.copy(simple=true).copy(simple=false))
        assertEquals(200f,custom.macro(100f,100f).recover,0f)
        assertEquals(0f,custom.macro(100f,100f).tame,0f)
    }

    private fun mono(): ByteArray = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(44); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1);putShort(1);putInt(16000);putInt(32000);putShort(2);putShort(16)
        put("data".toByteArray());putInt(8);putShort(16384);putShort(0);putShort(-16384);putShort(0)
    }.array()

    @Test fun referenceFollowsClockAndOffsetAndStaysSilentAtEnd() {
        val wave=StudioWave.read(ByteArrayInputStream(mono()))
        val feed=StudioFeed(32)
        val config=ClarityStudio(sidechain=true)
        assertNull(feed.next(2,32000,config))
        feed.source=wave
        assertNull(feed.next(2, 32000, config, enabled = false))
        assertEquals(-.5f, feed.next(1,32000,config)!!.getFloat(0),0f)
        feed.seekFrame(5)
        assertEquals(-.25f, feed.next(1,32000,config)!!.getFloat(0),0f)
        feed.seek(0,32000)
        feed.next(2,32000,config)
        assertFalse(feed.ended)
        val b=feed.next(6,32000,config)!!
        assertEquals(0f,b.getFloat(0),0f)
        assertEquals(-.25f,b.getFloat(8),0f)
        assertEquals(-.5f,b.getFloat(20),0f)
        feed.seek(0,32000)
        val offset=feed.next(10,32000,config.copy(offsetMs=0.0625f))!!
        assertEquals(0f,offset.getFloat(0),0f)
        assertEquals(.5f,offset.getFloat(16),0f)
        assertEquals(0f,feed.next(1,32000,config)!!.getFloat(0),0f)
        assertTrue(feed.ended)
        feed.source = null
        assertFalse(feed.ended)
        assertThrows(IllegalArgumentException::class.java) { StudioWave.read(ByteArrayInputStream(mono()),4) }
        assertThrows(Exception::class.java) { StudioWave.read(ByteArrayInputStream(mono().copyOf(49))) }
    }

    @Test fun auxiliaryDownsamplingRejectsFrequenciesBeyondTheNewNyquist() {
        fun rms(hz: Double): Double {
            val n = 9600
            val wav = ByteBuffer.allocate(44 + n*2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(mono(), 0, 44)
                putInt(4, capacity() - 8)
                putInt(24, 96000)
                putInt(28, 192000)
                putInt(40, n*2)
                for (i in 0 until n) putShort((16384 * sin(2*PI*i*hz/96000)).toInt().toShort())
            }
            val wave = StudioWave.read(ByteArrayInputStream(wav.array()))
            val feed = StudioFeed(1600)
            feed.source = wave
            val cfg = ClarityStudio(sidechain = true)
            val whole = feed.next(1600,16000,cfg)!!
            val samples = FloatArray(1600) { whole.getFloat(it * 8) }
            feed.seek(0,16000)
            var start = 0
            for (count in listOf(1,31,64,127,256,511,610)) {
                val part = feed.next(count,16000,cfg)!!
                for (i in 0 until count) {
                    assertEquals(samples[start + i], part.getFloat(i*8), 0f)
                    assertEquals(samples[start + i], part.getFloat(i*8 + 4), 0f)
                }
                start += count
            }
            assertEquals(samples.size, start)
            return sqrt((100 until 1500).sumOf { samples[it].toDouble() * samples[it] } / 1400)
        }
        assertEquals(0.35355, rms(1000.0), 0.001)
        assertTrue(rms(13000.0) < 0.0005)
    }

    @Test fun sessionObserveNotifiesAndUnsubscribesCleanly() {
        val seen = mutableListOf<Boolean>()
        val unsubscribe = StudioSession.observe { seen.add(it) }
        try {
            assertEquals(listOf(false), seen)
            StudioSession.toggle()
            assertEquals(listOf(false, true), seen)
            unsubscribe()
            StudioSession.toggle()
            assertEquals(listOf(false, true), seen)
        } finally {
            unsubscribe()
            if (StudioSession.bypassed) StudioSession.toggle()
        }
    }

    @Test fun auxiliaryDownsamplingHandlesTinyFilesSafely() {
        for (sampleCount in listOf(1, 2)) {
            for ((srcRate, dstRate) in listOf(192000 to 44100, 96000 to 8000)) {
                val wav = ByteBuffer.allocate(44 + sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put(mono(), 0, 44)
                    putInt(4, capacity() - 8)
                    putInt(24, srcRate)
                    putInt(28, srcRate * 2)
                    putInt(40, sampleCount * 2)
                    for (i in 0 until sampleCount) putShort((if (i % 2 == 0) 16384 else -16384).toShort())
                }
                val wave = StudioWave.read(ByteArrayInputStream(wav.array()))
                val out = ByteBuffer.allocateDirect(64 * 8).order(ByteOrder.nativeOrder())
                wave.fill(out, 64, 0L, dstRate, 0f)
                for (i in 0 until 128) {
                    val v = out.getFloat(i * 4)
                    assertTrue("non-finite sample $v for $sampleCount frames $srcRate->$dstRate", v.isFinite())
                    assertTrue("out-of-bounds sample $v for $sampleCount frames $srcRate->$dstRate", v in -1.5f..1.5f)
                }
            }
        }
    }
}
