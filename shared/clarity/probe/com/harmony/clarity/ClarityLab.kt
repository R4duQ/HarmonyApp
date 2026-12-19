package com.harmony.clarity

import com.harmony.core.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/** Test-only adapter for the same matrix on ART and on the Windows JVM. */
object ClarityLab {
    private fun patch(o: JSONObject, s: ClarityStudio): ClarityStudio {
        fun number(key: String, current: Float) = o.optDouble(key, current.toDouble()).toFloat()
        fun quality(key: String, current: StudioQuality) =
            if (o.isNull(key)) current else StudioQuality.valueOf(o.getString(key))
        return s.copy(
            recover = number("recover",s.recover), tame = number("tame",s.tame),
            bias = number("bias",s.bias), brighten = number("brighten",s.brighten),
            boostDb = number("boostDb",s.boostDb), gainDb = number("gainDb",s.gainDb),
            aHz = number("aHz",s.aHz), bHz = number("bHz",s.bHz),
            mode = StudioMode.valueOf(o.optString("mod",s.mode.name)),
            realtime = quality("calitateRealtime",s.realtime), offline = quality("calitateOffline",s.offline),
            bypass = o.optBoolean("bypass",s.bypass),
            sidechain = if (o.has("analiza")) o.getString("analiza") == "Sidechain" else s.sidechain,
        ).safe()
    }

    private fun header(frames: Int, channels: Int, fs: Int): ByteArray =
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            val b = channels * 3
            put("RIFF".toByteArray()); putInt(frames*b+36)
            put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(fs); putInt(fs*b); putShort(b.toShort()); putShort(24)
            put("data".toByteArray()); putInt(frames*b)
        }.array()

    fun run(output: File, blocks: IntArray, cpuTime: (() -> Long)? = null, open: (String) -> InputStream) {
        val doc = JSONObject(open("cazuri.json").bufferedReader().use { it.readText() })
        val base = doc.getJSONObject("valoriImplicite")
        val cases = doc.getJSONArray("cazuri")
        check(output.isDirectory || output.mkdirs())
        val records = JSONArray()
        val stimuli = mutableMapOf<String,StudioWave>()
        fun file(name: String): StudioWave = stimuli.getOrPut(name) {
            require(Regex("[a-zA-Z0-9_]+[.]wav").matches(name))
            open("wav-48000/$name").use { StudioWave.read(it) }
        }
        val scratch = ByteArray(3 * 2 * blocks.max())
        var manual = 0
        for (i in 0 until cases.length()) {
            val row = cases.getJSONObject(i)
            val id = row.getString("id")
            require(Regex("[a-z0-9_]+").matches(id))
            if (row.optBoolean("manual")) {
                if (id == "peak_hold") verifyHeldPeaks(file(row.getString("intrare")))
                manual++
                continue
            }
            val main = file(row.getString("intrare"))
            val aux = if (row.isNull("auxiliar")) null else file(row.getString("auxiliar"))
            val values = row.getJSONObject("setari")
            var s = patch(values, patch(base,ClarityStudio()))
            var on = values.optBoolean("activ",base.getBoolean("activ"))
            val events = mutableListOf(StudioEvent(0,s,on))
            val edits = row.optJSONArray("evenimente")
            if (edits != null) for (j in 0 until edits.length()) {
                val e = edits.getJSONObject(j)
                val p = e.getJSONObject("setari")
                s = patch(p,s)
                on = p.optBoolean("activ",on)
                events.add(StudioEvent((e.getDouble("laSec")*main.rate).roundToInt(),s,on))
            }
            val offline = values.optString("traseu",base.getString("traseu")) == "Offline"
            val raw = id.startsWith("impuls_")
            val data = java.io.ByteArrayOutputStream(main.frames * main.channels * 3)
            var peak = 0f
            var clipped = 0
            val automation = if (events.size > 1) FloatArray(main.frames * main.channels) else null
            var sampleIndex = 0
            val result = StudioRenderer.render(main,events,aux,offline,blocks,row.optString("transformareIntrare") == "swapLR",cpuTime) { pcm,n ->
                for (j in 0 until n*main.channels) {
                    val sample = pcm.getFloat(j*4)
                    check(sample.isFinite())
                    if (automation != null) automation[sampleIndex++] = sample
                    peak = maxOf(peak,abs(sample))
                    if (abs(sample) >= 1f) clipped++
                    val v = (sample*8388608f).roundToInt().coerceIn(-8388608,8388607)
                    scratch[j*3] = v.toByte()
                    scratch[j*3+1] = (v shr 8).toByte()
                    scratch[j*3+2] = (v shr 16).toByte()
                }
                data.write(scratch,0,n*main.channels*3)
            }
            if (automation != null) {
                var k = 0
                val alternate = intArrayOf(1,31,64,127,256,511,1024,4096)
                StudioRenderer.render(main,events,aux,offline,alternate,row.optString("transformareIntrare") == "swapLR") { pcm,n ->
                    for (j in 0 until n*main.channels) {
                        check(automation[k].toRawBits() == pcm.getFloat(j*4).toRawBits()) {
                            "$id changed with host block size at sample $k"
                        }
                        k++
                    }
                }
                check(k == automation.size)
            }
            check(result.latency == result.firstOutputAt)
            val pad = if (raw) result.firstOutputAt else 0
            File(output,"$id.wav").outputStream().buffered().use { dest ->
                dest.write(header(result.outputFrames+pad,main.channels,main.rate))
                if (pad > 0) dest.write(ByteArray(pad*3*main.channels))
                data.writeTo(dest)
            }
            val t = result.telemetry
            val meta = JSONObject().put("id",id).put("input",result.inputFrames).put("output",result.outputFrames)
                .put("variableBlocksVerified",automation != null)
                .put("latency",result.latency).put("firstOutput",result.firstOutputAt).put("padding",pad)
                .put("blocks",result.blocks).put("renderMs",result.elapsedNs/1e6)
                .put("cpuMs",result.threadCpuNs?.div(1e6) ?: JSONObject.NULL)
                .put("p95us",result.p95Ns/1e3).put("p99us",result.p99Ns/1e3)
                .put("maxUs",result.maxBlockNs/1e3).put("overruns",result.overruns)
                .put("peak",peak.toDouble()).put("clipped",clipped)
                .put("mode",t[3].toInt()).put("quality",t[4].toInt()).put("active",t[7]>0)
                .put("analysisTicks",t[20].toInt()).put("eqTicks",t[21].toInt())
                .put("side",t[22]>0).put("bias",t[10].toDouble()).put("brightness",t[11].toDouble())
            records.put(meta)
            if (id == "liniste" || id == "aux_fara_scurgeri") check(peak == 0f)
            if (id == "antifaza") check(t[7]>0)
            if (id == "aux_tacut") check(t[22]>0 && t[7]==0f)
            if (id == "aux_absent") check(t[22]==0f && t[7]>0)
            if (raw) check(result.firstOutputAt == if (s.mode == StudioMode.Live) 96 else 1008)
        }
        check(records.length() + manual == cases.length() && records.length() > 0)
        File(output,"measurements.json").writeText(JSONObject().put("manual",manual).put("results",records).toString(2))
    }

    /** Individual meter holds survive the quieter section, then respond to
     * a reset while PCM is still flowing and register the next high peak. */
    private fun verifyHeldPeaks(wave: StudioWave) {
        val cfg = ClarityStudio()
        val snapshot = FloatArray(ClarityStudio.READOUT)
        var index = 0
        StudioProcessor(wave.rate, wave.channels, 1024, rendering = true).use { dsp ->
            fun advance(ms: Int, expected: Float) {
                val end = ms * wave.rate / 1000
                while (index < end) {
                    val n = minOf(end - index, dsp.capacity)
                    for (i in 0 until n) for (ch in 0 until wave.channels) {
                        dsp.pcm.putFloat((i * wave.channels + ch)*4, wave.sample(index+i,ch))
                    }
                    dsp.process(n, cfg, true)
                    index += n
                }
                check(dsp.poll(snapshot))
                for (j in 16..19) check(abs(snapshot[j] - expected) < 0.02f) {
                    "Peak hold $j at $ms ms was ${snapshot[j]}, expected $expected"
                }
            }
            advance(1000,-140f)
            advance(2000,-9f)
            advance(3100,-9f)
            StudioSession.resetPeaks()
            advance(3400,-140f)
            advance(4600,-6f)
        }
    }
}
