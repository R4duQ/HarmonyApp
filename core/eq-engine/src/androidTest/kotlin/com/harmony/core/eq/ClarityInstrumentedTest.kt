package com.harmony.core.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.test.platform.app.InstrumentationRegistry
import com.harmony.clarity.ClarityLab
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.StudioMode
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class ClarityInstrumentedTest {
    @Test fun renderReferenceMatrix() {
        val test = InstrumentationRegistry.getInstrumentation()
        val assets = test.context.assets
        assumeTrue(assets.list("")?.contains("cazuri.json") == true)
        System.loadLibrary("harmonyeq")
        val dir = File(test.targetContext.getExternalFilesDir(null), "clarity-renders")
        ClarityLab.run(dir, intArrayOf(1024), android.os.Debug::threadCpuTimeNanos) { assets.open(it) }
    }

    @Test fun media3KeepsEveryFrameOnDevice() {
        val stage = CustomEqAudioProcessor()
        try {
            for (mode in StudioMode.entries) {
                stage.setStudio(ClarityStudio(mode = mode, recover = 85f, tame = 120f), true)
                stage.configure(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
                stage.flush()
                val pcm = ByteBuffer.allocateDirect(4096*8).order(ByteOrder.nativeOrder())
                var received = 0
                var peak = 0f
                fun collect() {
                    while (true) {
                        val out = stage.output.order(ByteOrder.nativeOrder())
                        if (!out.hasRemaining()) break
                        while (out.hasRemaining()) {
                            val x = out.float
                            val y = out.float
                            assertTrue(x.isFinite() && y.isFinite())
                            assertEquals(x, -y, 0.000002f)
                            peak = maxOf(peak, kotlin.math.abs(x))
                            received++
                        }
                    }
                }
                var frames = 0
                for (n in listOf(1,31,64,127,256,511,1024,4096,4096)) {
                    pcm.clear()
                    repeat(n) {
                        val x = (0.25 * sin(2*PI*440*frames++/48000)).toFloat()
                        pcm.putFloat(x).putFloat(-x)
                    }
                    pcm.flip()
                    stage.queueInput(pcm)
                    collect()
                }
                val t = FloatArray(ClarityStudio.READOUT)
                assertTrue(stage.studioTelemetry(t))
                assertEquals(1f, t[7], 0f)
                assertEquals(if (mode == StudioMode.Live) 96 else 1008, t[2].toInt())
                stage.queueEndOfStream()
                collect()
                assertEquals(frames, received)
                assertTrue(peak > .01f && stage.isEnded)
            }
        } finally { stage.release() }
    }
}
