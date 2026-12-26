package com.harmony.desktop

import com.harmony.desktop.dsp.ClaritySettings
import com.harmony.core.model.ClarityStudio
import com.harmony.desktop.engine.EqConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.UUID

/** Where Harmony keeps its things: %APPDATA%\Harmony on Windows, ~/.harmony elsewhere. */
object AppDirs {
    val preview = java.lang.Boolean.getBoolean("harmony.clarityPreview")
    val appName = if (preview) "Harmony Clarity" else "Harmony"
    val root: File by lazy {
        val appData = System.getenv("APPDATA")
        val dir = if (!appData.isNullOrBlank()) File(appData, appName)
            else File(System.getProperty("user.home"), if (preview) ".harmony-clarity" else ".harmony")
        dir.apply { mkdirs() }
    }
    val library: File get() = File(root, "library.json")
    val covers: File get() = File(root, "covers")
    val settings: File get() = File(root, "settings.json")
    val plays: File get() = File(root, "plays.json")

    /** What was listened to, here and on the phone (Search, before typing). */
    val history: File get() = File(root, "history.json")

    /** "Send to phone": what was sent to which phone and how far it got (no music, only the list). */
    val transfers: File get() = File(root, "transfers.json")

    /**
     * Songs from the phone kept for playing here (Universal Queue cache): in
     * the local, not roaming, app data, away from the music folders, so it is
     * never scanned into the library.
     */
    val connectCache: File by lazy {
        val local = System.getenv("LOCALAPPDATA")
        (if (!local.isNullOrBlank()) File(local, appName) else root).resolve("connect-cache").apply { mkdirs() }
    }

    /** What the app did (Connect, the shared queue, transfers, the engine), for testing and reports. */
    val logs: File by lazy { connectCache.resolveSibling("logs").apply { mkdirs() } }

    /**
     * Writes everything logged under "com.harmony" to logs/harmony-0.log
     * (three files of 1 MB, the newest first). Ids and timings only, never
     * tokens. Called once at start.
     */
    fun startFileLog() {
        runCatching {
            System.setProperty("java.util.logging.SimpleFormatter.format", "%1${'$'}tF %1${'$'}tT.%1${'$'}tL %4${'$'}s %3${'$'}s: %5${'$'}s%6${'$'}s%n")
            val handler = java.util.logging.FileHandler(File(logs, "harmony-%g.log").absolutePath, 1_000_000, 3, true)
            handler.formatter = java.util.logging.SimpleFormatter()
            java.util.logging.Logger.getLogger("com.harmony").addHandler(handler)
            java.util.logging.Logger.getLogger("com.harmony").info("---- Harmony started · ${System.getProperty("os.name")} · Java ${System.getProperty("java.version")}")
        }
    }

    /** This computer's songs converted to FLAC for phones that can't play their format (APE, WavPack, DSD...). */
    val connectConverted: File by lazy { connectCache.resolveSibling("connect-converted").apply { mkdirs() } }
}

/** Everything the desktop app remembers between runs. */
data class DesktopSettings(
    val folders: List<String> = defaultFolders(),
    val volume: Float = 0.8f,
    val eq: EqConfig = EqConfig(),
    val pcId: String = UUID.randomUUID().toString(),
    val pcName: String = defaultName(),
    /** Connect tokens: token -> phone name. */
    val phones: Map<String, String> = emptyMap(),
    val darkTheme: Boolean = true,
    /** Songs marked with the heart: their paths. */
    val favorites: List<String> = emptyList(),
    /** The sound output chosen by name; null for Windows' default. */
    val outputDevice: String? = null,
    /** The rate Harmony plays at: best set to Windows' Default Format for the device. Used from the next start. */
    val outputRate: Int = 48_000,
    /** Universal Queue (beta): this computer keeps a queue the phone shares while it plays here. */
    val sharedQueue: Boolean = false,
    /** How much of the disk the phone's songs kept here may take, in GB (never more than a tenth of the free space). */
    val cacheLimitGb: Int = 2,
    /** How long songs fade into each other, seconds (0: they follow on without a gap). */
    val crossfadeSeconds: Int = 0,
) {
    fun toJson(): String = JSONObject()
        .put("folders", JSONArray(folders))
        .put("volume", volume.toDouble())
        .put("eq", JSONObject()
            .put("enabled", eq.enabled)
            .put("winamp", JSONArray(eq.winampGainsDb.map { it.toDouble() }))
            .put("preamp", eq.winampPreampDb.toDouble())
            .put("clarity", eq.clarity)
            .put("studioSchema", eq.studio.schemaVersion)
            .put("studio", eq.studio.encode())
            .put("recover", eq.claritySettings.recover.toDouble())
            .put("tame", eq.claritySettings.tame.toDouble())
            .put("bias", eq.claritySettings.bias.toDouble())
            .put("brighten", eq.claritySettings.brighten.toDouble())
            .put("boost", eq.claritySettings.boostDb.toDouble())
            .put("bass", eq.bassDb.toDouble())
            .put("treble", eq.trebleDb.toDouble())
            .put("width", eq.width.toDouble())
            .put("leveling", eq.leveling)
            .put("peq", JSONArray(eq.peq.map { b ->
                JSONObject().put("type", b.type.name).put("f", b.freqHz.toDouble()).put("g", b.gainDb.toDouble()).put("q", b.q.toDouble()).put("on", b.on)
            }))
            .put("peqOn", eq.peqOn)
            .put("peqPreamp", eq.peqPreampDb.toDouble())
            .put("headroom", eq.headroomDb.toDouble())
            .put("crossfeed", eq.crossfeed))
        .put("pcId", pcId)
        .put("pcName", pcName)
        .put("phones", JSONObject(phones))
        .put("dark", darkTheme)
        .put("favorites", JSONArray(favorites))
        .putOpt("outputDevice", outputDevice)
        .put("outputRate", outputRate)
        .put("sharedQueue", sharedQueue)
        .put("cacheLimitGb", cacheLimitGb)
        .put("crossfade", crossfadeSeconds)
        .toString(2)

    companion object {
        fun defaultFolders(): List<String> =
            if (AppDirs.preview) emptyList() else
                listOf(File(System.getProperty("user.home"), "Music")).filter { it.isDirectory }.map { it.absolutePath }

        fun defaultName(): String = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "Harmony PC"

        fun fromJson(json: String): DesktopSettings = runCatching {
            val o = JSONObject(json)
            val d = DesktopSettings()
            val eq = o.optJSONObject("eq")
            // Both names occurred in Classic settings. This was output trim.
            val oldTrim = eq?.optDouble("boost", eq.optDouble("boostDb", 0.0))?.toFloat() ?: 0f
            val winamp = eq?.optJSONArray("winamp")
            val phones = o.optJSONObject("phones")
            DesktopSettings(
                folders = o.optJSONArray("folders")?.let { a -> List(a.length()) { a.getString(it) } } ?: d.folders,
                volume = o.optDouble("volume", d.volume.toDouble()).toFloat(),
                eq = if (eq == null) d.eq else EqConfig(
                    enabled = eq.optBoolean("enabled"),
                    winampGainsDb = if (winamp != null && winamp.length() == 10) List(10) { winamp.getDouble(it).toFloat() } else d.eq.winampGainsDb,
                    winampPreampDb = eq.optDouble("preamp", 0.0).toFloat(),
                    clarity = eq.optBoolean("clarity"),
                    studio = ClarityStudio.decode(eq.optString("studio")) ?: run {
                        val old = ClarityStudio.fromWindows(
                            eq.optDouble("recover", 0.5).toFloat(), eq.optDouble("tame", 0.5).toFloat(),
                            eq.optDouble("bias", 0.0).toFloat(), eq.optDouble("brighten", 0.0).toFloat(),
                            oldTrim,
                        )
                        if (eq.optBoolean("clarity") || old != ClarityStudio(classic = true, recover = 50f, tame = 50f))
                            old else ClarityStudio()
                    },
                    claritySettings = ClaritySettings(
                        recover = eq.optDouble("recover", 0.5).toFloat(),
                        tame = eq.optDouble("tame", 0.5).toFloat(),
                        bias = eq.optDouble("bias", 0.0).toFloat(),
                        brighten = eq.optDouble("brighten", 0.0).toFloat(),
                        boostDb = oldTrim,
                    ).clamped(),
                    bassDb = eq.optDouble("bass", 0.0).toFloat(),
                    trebleDb = eq.optDouble("treble", 0.0).toFloat(),
                    width = eq.optDouble("width", 1.0).toFloat().coerceIn(0f, 2f),
                    leveling = eq.optBoolean("leveling"),
                    peq = eq.optJSONArray("peq")?.let { a ->
                        List(a.length()) { i ->
                            val b = a.getJSONObject(i)
                            com.harmony.core.model.PeqBand(
                                type = runCatching { com.harmony.core.model.PeqType.valueOf(b.optString("type")) }.getOrDefault(com.harmony.core.model.PeqType.PEAK),
                                freqHz = b.optDouble("f", 1000.0).toFloat().coerceIn(20f, 20_000f),
                                gainDb = b.optDouble("g", 0.0).toFloat().coerceIn(-12f, 12f),
                                q = b.optDouble("q", 1.0).toFloat().coerceIn(com.harmony.core.model.Parametric.MIN_Q, com.harmony.core.model.Parametric.MAX_Q),
                                on = b.optBoolean("on", true),
                            )
                        }.take(com.harmony.core.model.Parametric.MAX_BANDS)
                    } ?: emptyList(),
                    peqOn = eq.optBoolean("peqOn"),
                    peqPreampDb = eq.optDouble("peqPreamp", 0.0).toFloat().coerceIn(-12f, 0f),
                    headroomDb = eq.optDouble("headroom", 0.0).toFloat().coerceIn(-12f, 0f),
                    crossfeed = eq.optInt("crossfeed", 0).coerceIn(0, 3),
                ),
                pcId = o.optString("pcId").ifEmpty { d.pcId },
                pcName = o.optString("pcName").ifEmpty { d.pcName },
                phones = phones?.keys()?.asSequence()?.associateWith { phones.getString(it) } ?: emptyMap(),
                darkTheme = o.optBoolean("dark", true),
                favorites = o.optJSONArray("favorites")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
                outputDevice = o.optString("outputDevice").takeIf { it.isNotEmpty() },
                outputRate = o.optInt("outputRate", d.outputRate).takeIf { it in OUTPUT_RATES } ?: d.outputRate,
                sharedQueue = o.optBoolean("sharedQueue", false),
                cacheLimitGb = o.optInt("cacheLimitGb", d.cacheLimitGb).coerceIn(1, 100),
                crossfadeSeconds = o.optInt("crossfade", d.crossfadeSeconds).coerceIn(0, 12),
            )
        }.getOrDefault(DesktopSettings())
    }
}

/**
 * The settings file. Changes take effect at once in [current]; the file is
 * written in the background, a moment after the last change, so dragging a
 * slider never waits on the disk.
 */
class SettingsStore(private val file: File = AppDirs.settings) {
    private val saveLock = Any()
    private var lastSaved: DesktopSettings? = null

    @Volatile var current: DesktopSettings = load()
        private set

    private val writer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "harmony-settings").apply { isDaemon = true }
    }
    private var pendingWrite: java.util.concurrent.ScheduledFuture<*>? = null

    private fun load(): DesktopSettings {
        val exists = file.isFile
        val s = if (exists) DesktopSettings.fromJson(file.readText()) else DesktopSettings()
        if (!exists) save(s) else synchronized(saveLock) { lastSaved = s }
        return s
    }

    @Synchronized
    fun update(change: (DesktopSettings) -> DesktopSettings): DesktopSettings {
        val next = change(current)
        current = next
        pendingWrite?.cancel(false)
        pendingWrite = writer.schedule({ save(current) }, SAVE_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        return next
    }

    /** Writes what's pending now (the app is closing). */
    fun flush() {
        val hadPending = synchronized(this) {
            val cancelled = pendingWrite?.cancel(false) == true
            pendingWrite = null
            cancelled
        }
        // Wait for any in-flight scheduled save on the daemon thread to finish before returning.
        runCatching { writer.submit {}.get() }
        val snap = current
        if (hadPending || synchronized(saveLock) { lastSaved !== snap }) {
            save(snap)
        }
    }

    private fun save(s: DesktopSettings) = synchronized(saveLock) {
        runCatching {
            file.parentFile?.mkdirs()
            // Written beside it, then swapped in atomically, so a crash mid-write never loses the settings.
            val tmp = File(file.parentFile, "${file.name}.${UUID.randomUUID()}.tmp")
            try {
                tmp.writeText(s.toJson())
                try {
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: Exception) {
                    java.nio.file.Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                }
                lastSaved = s
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 400L
    }
}

/** The rates a sound card is commonly set to in Windows. */
val OUTPUT_RATES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)
