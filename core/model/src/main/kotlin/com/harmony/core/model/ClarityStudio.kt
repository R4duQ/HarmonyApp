package com.harmony.core.model

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

enum class StudioMode { Standard, Live, Master }
enum class StudioQuality { Normal, Better, Best }
enum class StudioSize(val scale: Float) { Tiny(0.5f), Small(0.8f), Normal(1f), Large(1.4f), Huge(2f) }

/** Public units are %, dB and Hz. A and B have stable identities even when crossed. */
data class ClarityStudio(
    val classic: Boolean = false,
    val recover: Float = 0f,
    val tame: Float = 0f,
    val bias: Float = 0f,
    val brighten: Float = 0f,
    val boostDb: Float = 0f,
    val gainDb: Float = 0f,
    val aHz: Float = 20f,
    val bHz: Float = 20000f,
    val mode: StudioMode = StudioMode.Standard,
    val realtime: StudioQuality = StudioQuality.Normal,
    val offline: StudioQuality = StudioQuality.Normal,
    val bypass: Boolean = false,
    val sidechain: Boolean = false,
    val offsetMs: Float = 0f,
    val simple: Boolean = false,
    val size: StudioSize = StudioSize.Normal,
    val refreshHz: Int = 30,
    val axisDb: Int = 12,
    val reduceMotion: Boolean = false,
    /** Local SAF URI or Windows path. Never sent to a receiver or stored in the song. */
    val sideFile: String = "",
) {
    val schemaVersion get() = VERSION
    val hasCorrection get() = recover != 0f || tame != 0f || boostDb != 0f || gainDb != 0f
    val intensity get() = (maxOf(recover, tame) / 2f).coerceIn(0f, 100f)
    val balance get() = if (intensity > 0) 100f * (recover - tame) / maxOf(recover, tame) else 0f

    fun macro(intensity: Float, balance: Float): ClarityStudio {
        val n = 2 * intensity.safe(0f, 100f)
        val b = balance.safe(-100f, 100f) * 0.01f
        return copy(recover = n * (1f + minOf(b, 0f)), tame = n * (1f - maxOf(b, 0f)))
    }

    fun reset() = ClarityStudio(mode = mode, realtime = realtime, offline = offline, simple = simple,
        size = size, refreshHz = refreshHz, axisDb = axisDb, reduceMotion = reduceMotion)

    fun safe() = copy(
        recover = recover.safe(0f, 200f), tame = tame.safe(0f, 200f),
        bias = bias.safe(-100f, 100f), brighten = brighten.safe(-100f, 100f),
        boostDb = boostDb.safe(-50f, 50f), gainDb = gainDb.safe(-24f, 24f),
        aHz = aHz.safe(20f, 20000f, 20f), bHz = bHz.safe(20f, 20000f, 20000f),
        offsetMs = offsetMs.safe(-10000f, 10000f),
        refreshHz = refreshHz.takeIf { it in REFRESH } ?: 30, axisDb = axisDb.takeIf { it in AXES } ?: 12,
        sideFile = sideFile.takeIf { it.length <= 8192 && '\u0000' !in it }.orEmpty(),
    )

    /** Write into the caller's preallocated control block. No objects per audio frame. */
    fun patch(out: FloatArray, enabled: Boolean, rendering: Boolean = false,
              session: Boolean = StudioSession.bypassed, clear: Int = StudioSession.clearPeaks.get()) {
        require(out.size >= PATCH)
        out[0] = (enabled && !classic).flag()
        out[1] = recover
        out[2] = tame
        out[3] = bias
        out[4] = brighten
        out[5] = boostDb
        out[6] = gainDb
        out[7] = aHz
        out[8] = bHz
        out[9] = mode.ordinal.toFloat()
        out[10] = (if (rendering) offline else realtime).ordinal.toFloat()
        out[11] = bypass.flag()
        out[12] = session.flag()
        out[13] = sidechain.flag()
        out[14] = (clear and 0xffffff).toFloat()
        out[15] = refreshHz.toFloat()
    }

    /** Fixed versioned fields; the last, free-form field may contain the delimiter. */
    fun encode(): String = safe().run {
        listOf(VERSION, classic, recover, tame, bias, brighten, boostDb, gainDb, aHz, bHz, mode.name,
            realtime.name, offline.name, bypass, sidechain, offsetMs, simple, size.name, refreshHz,
            axisDb, reduceMotion, sideFile).joinToString("|")
    }

    companion object {
        const val VERSION = 2
        const val PATCH = 16
        const val BANDS = 40
        const val HEADER = 28
        const val READOUT = HEADER + BANDS * 5
        val REFRESH = listOf(10, 15, 20, 30, 60)
        val AXES = listOf(3, 6, 9, 12, 18, 24)

        fun decode(value: String?): ClarityStudio? {
            val a = value?.takeIf { it.length <= 9000 }?.split('|', limit = 22) ?: return null
            if (a.size != 22 || a[0].toIntOrNull() != VERSION) return null
            return runCatching {
                ClarityStudio(
                    a[1].toBooleanStrict(), a[2].toFloat(), a[3].toFloat(), a[4].toFloat(),
                    a[5].toFloat(), a[6].toFloat(), a[7].toFloat(), a[8].toFloat(), a[9].toFloat(),
                    StudioMode.valueOf(a[10]), StudioQuality.valueOf(a[11]), StudioQuality.valueOf(a[12]),
                    a[13].toBooleanStrict(), a[14].toBooleanStrict(), a[15].toFloat(), a[16].toBooleanStrict(),
                    StudioSize.valueOf(a[17]), a[18].toInt(), a[19].toInt(), a[20].toBooleanStrict(), a[21],
                ).safe()
            }.getOrNull()
        }

        /** Saved classic configurations keep running the original filters until promoted. */
        fun fromWindows(recover: Float, tame: Float, bias: Float, brighten: Float, oldVolume: Float) =
            ClarityStudio(classic = true, recover = recover.safe(0f, 1f) * 100,
                tame = tame.safe(0f, 1f) * 100, bias = bias.safe(-1f, 1f) * 100,
                brighten = brighten.safe(-1f, 1f) * 100, gainDb = oldVolume.safe(-6f, 6f))

        fun fromAndroid(intensity: Float, balance: Float): ClarityStudio {
            val v = EqClarity.intensity(intensity) * 100f
            val b = EqClarity.balance(balance) * 0.6f
            return ClarityStudio(classic = true, recover = v * (1f + b), tame = v * (1f - b))
        }
    }
}

private fun Float.safe(low: Float, high: Float, fallback: Float = 0f) = if (isFinite()) coerceIn(low, high) else fallback
private fun Boolean.flag() = if (this) 1f else 0f

/** Session controls belong to the process, never to a saved preset. */
object StudioSession {
    @Volatile var bypassed = false
        private set
    val clearPeaks = AtomicInteger()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()
    fun toggle() {
        val next = synchronized(this) {
            bypassed = !bypassed
            bypassed
        }
        for (listener in listeners) listener(next)
    }
    fun resetPeaks() { clearPeaks.incrementAndGet() }
    fun observe(listener: (Boolean) -> Unit): () -> Unit {
        listeners.add(listener)
        listener(bypassed)
        return { listeners.remove(listener) }
    }
}

/** Shared standalone JNI stage. The integrator loads the library from its trusted app bundle. */
object ClarityNative {
    @JvmStatic external fun create(sampleRate: Int, channels: Int): Long
    @JvmStatic external fun destroy(handle: Long)
    @JvmStatic external fun update(handle: Long, patch: FloatArray, reset: Int): Int
    @JvmStatic external fun process(handle: Long, audio: ByteBuffer, frames: Int, side: ByteBuffer?,
                                    drain: Boolean, telemetry: FloatArray?): Int
}
