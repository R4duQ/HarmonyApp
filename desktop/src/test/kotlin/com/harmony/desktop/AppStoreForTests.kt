package com.harmony.desktop

import com.harmony.desktop.connect.ConnectHost
import com.harmony.desktop.connect.ZeroInput
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.DecodeStream
import com.harmony.desktop.engine.Decoder
import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.library.LibraryCache
import com.harmony.desktop.library.LibraryScanner
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.PlayerController
import java.io.File
import java.net.DatagramSocket
import java.util.WeakHashMap

/** The whole app over a made-up library in its own temporary folder: silence for songs, no sound card, no real ports. */
object AppStoreForTests {
    private val folders = WeakHashMap<DesktopApp, File>()

    fun tracks(n: Int) = List(n) { i ->
        LocalTrack("/m/$i.flac", "Song $i", "Artist ${i / 40}", "Album ${i / 10}", trackNumber = i % 10 + 1, durationMs = 60_000, codec = "flac", sampleRate = 44_100, bitDepth = 16, modified = 1_700_000_000_000 + i)
    }

    private object Silence : Decoder {
        override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int) = object : DecodeStream {
            override val input = ZeroInput(sampleRate * channels * 4L * (60_000 - startMs) / 1000)
            override fun finish(): String? = null
            override fun close() {}
        }
    }

    fun userFile(app: DesktopApp) = File(folders.getValue(app), "user.json")

    fun app(library: List<LocalTrack>): DesktopApp {
        val dir = createTempDir("harmony-app").apply { deleteOnExit() }
        LibraryCache(File(dir, "library.json")).save(library)
        val settings = SettingsStore(File(dir, "settings.json"))
        val engine = AudioEngine({ CountingSink(realTime = true) }, Silence)
        val player = PlayerController(engine)
        val connect = ConnectHost("pc-1", { "PC" }, player, emptyMap(), {}, httpPort = 0, discoveryPort = DatagramSocket().use { it.localPort })
        connect.start()
        return DesktopApp(
            settings, engine, player, connect, LibraryCache(File(dir, "library.json")), LibraryScanner { null }, CoverCache(File(dir, "covers")),
            PlayStats(File(dir, "plays.json")), outputs = { listOf("Speakers") }, history = ListenHistory(File(dir, "history.json")), user = UserStore(File(dir, "user.json")),
        ).also { folders[it] = dir }
    }
}
