package com.harmony.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertTrue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteTrack
import com.harmony.desktop.connect.ConnectHost
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.library.LibraryCache
import com.harmony.desktop.library.LibraryScanner
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.PlayerController
import com.harmony.desktop.ui.HarmonyDesktopApp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class UiShots {
    private val dir = File(System.getProperty("screenshots.dir") ?: "build/screenshots").apply { mkdirs() }

    // 1920x1080 (-Dshots.width/-Dshots.height) for the Microsoft Store listing.
    private val width = System.getProperty("shots.width")?.toIntOrNull() ?: 1280
    private val height = System.getProperty("shots.height")?.toIntOrNull() ?: 820

    private val artists = listOf("Daft Punk", "The Weeknd", "Joji", "Mira Sol", "Harbor & Pine")
    private val albums = listOf("Random Access Memories", "After Hours", "Smithereens", "Harbour Lights", "Open Water", "Field Notes", "Evergreen")
    private val titles = listOf("Instant Crush", "Blinding Lights", "Glimpse of Us", "Night Ferry", "Slow Weather", "Paper Moons", "Afterglow Street", "Glass Harbour", "Blue Hour Radio", "Tidewater", "Satellite Hearts", "Winter Garden")

    private fun tracks() = List(36) { i ->
        LocalTrack(
            path = "/music/$i.flac", title = titles[i % titles.size], artist = artists[i % artists.size], album = albums[i % albums.size],
            trackNumber = i % 12 + 1, year = 2013 + i % 10, durationMs = 180_000L + (i * 17_000L) % 140_000,
            codec = if (i % 3 == 0) "mp3" else "flac", sampleRate = if (i % 4 == 0) 96_000 else 44_100,
            bitDepth = if (i % 3 == 0) null else if (i % 4 == 0) 24 else 16, bitrateKbps = if (i % 3 == 0) 320 else 1411,
        )
    }

    private fun app(eq: EqConfig = EqConfig(), dark: Boolean = true, library: List<LocalTrack> = tracks(), remote: com.harmony.desktop.connect.PhoneRemote = com.harmony.desktop.connect.PhoneRemote()): DesktopApp {
        val tmp = createTempDir("harmony-ui")
        LibraryCache(File(tmp, "library.json")).save(library)
        val store = SettingsStore(File(tmp, "settings.json"))
        store.update {
            it.copy(
                folders = listOf("C:\\Users\\radu\\Music"), pcName = "RADU-DESKTOP", eq = eq, darkTheme = dark, phones = mapOf("t1" to "Pixel 8 Pro"),
                favorites = if (library.size > 9) listOf(library[0].path, library[4].path, library[9].path) else emptyList(),
            )
        }
        // A listening history, for Most played and Jump back in.
        var now = 1_700_000_000_000L
        val plays = PlayStats(File(tmp, "plays.json")) { now }
        listOf(0, 0, 0, 0, 0, 4, 4, 4, 4, 9, 9, 9, 13, 13, 2, 2, 7, 11, 18, 22, 25).filter { it < library.size }.forEach { now += 60_000; plays.record(library[it].path) }
        // What was listened to lately, here and on the phone, for Search.
        val history = ListenHistory(File(tmp, "history.json"))
        val t = System.currentTimeMillis()
        val min = 60_000L
        fun local(i: Int, ago: Long) = library.getOrNull(i)?.let { history.record(Listened(it.title, it.artist, it.album, it.durationMs, path = it.path, at = t - ago)) }
        fun phone(title: String, artist: String, album: String, ago: Long) = history.record(Listened(title, artist, album, 200_000, phone = "Pixel 8 Pro", at = t - ago))
        local(13, 3 * 24 * 60 * min)
        phone("Midnight City", "M83", "Hurry Up, We're Dreaming", 26 * 60 * min)
        local(9, 5 * 60 * min)
        phone("Redbone", "Childish Gambino", "\"Awaken, My Love!\"", 3 * 60 * min)
        local(4, 70 * min)
        phone("Nights", "Frank Ocean", "Blonde", 24 * min)
        local(0, 6 * min)
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val player = PlayerController(engine)
        val udp = DatagramSocket().use { it.localPort }
        val connect = ConnectHost(store.current.pcId, { store.current.pcName }, player, store.current.phones, {}, httpPort = 0, discoveryPort = udp)
        connect.start()
        return DesktopApp(store, engine, player, connect, LibraryCache(File(tmp, "library.json")), LibraryScanner { null }, CoverCache(File(tmp, "covers")), plays,
            outputs = { listOf("Speakers (Realtek(R) Audio)", "Headphones (WH-1000XM4)", "LG ULTRAGEAR (NVIDIA High Definition Audio)") }, remote = remote, history = history)
    }

    private fun shot(name: String, app: DesktopApp, nav: String? = null, click: String? = null, then: String? = null, extra: Int = 0, type: String? = null, before: () -> Unit = {}) = runDesktopComposeUiTest(width, height + extra) {
        mainClock.autoAdvance = false
        before()
        setContent { HarmonyDesktopApp(app) }
        mainClock.advanceTimeBy(800)
        if (nav != null) {
            onNodeWithTag(nav).performSemanticsAction(SemanticsActions.OnClick)
            repeat(10) { mainClock.advanceTimeBy(300); waitForIdle() }
        }
        for (tag in listOfNotNull(click, then)) {
            onAllNodesWithTag(tag)[0].performSemanticsAction(SemanticsActions.OnClick)
            repeat(10) { mainClock.advanceTimeBy(300); waitForIdle() }
        }
        if (type != null) {
            onNodeWithTag("search").performTextInput(type)
            repeat(5) { mainClock.advanceTimeBy(300); waitForIdle() }
        }
        ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
        app.close()
    }

    @Test fun home() = shot("home", app())

    @Test fun homeLight() = shot("home-light", app(dark = false))

    @Test fun songs() = shot("songs", app(), nav = "nav_songs")

    @Test fun songsLight() = shot("songs-light", app(dark = false), nav = "nav_songs")

    @Test fun favourites() = shot("favourites", app(), nav = "nav_favorites")

    /** A real song on disk (made with ffmpeg), so the waveform has a shape. */
    private fun songOnDisk(): LocalTrack {
        val file = File(createTempDir("harmony-song"), "Midnight Drive.flac")
        runCatching {
            ProcessBuilder(
                com.harmony.desktop.engine.FfmpegTools.ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi",
                "-i", "aevalsrc=0.7*sin(2*PI*110*t)*(0.35+0.65*abs(sin(PI*t/37)))*(0.6+0.4*abs(sin(PI*t*1.9))):s=44100:d=226",
                "-c:a", "flac", file.path,
            ).inheritIO().start().waitFor()
        }
        return tracks()[0].copy(path = file.path, title = "Midnight Drive", artist = "Neon Coast", album = "Chill Vibes", durationMs = 226_000, codec = "flac", sampleRate = 44_100, bitDepth = 16, bitrateKbps = 1411)
    }

    private fun nowPlayingLocal(name: String, dark: Boolean, click: String? = null, then: String? = null) {
        val song = songOnDisk()
        val library = listOf(song) + tracks().drop(1)
        val a = app(dark = dark, library = library)
        a.setVolume(0.62f)
        a.setEq(EqConfig(enabled = true, bassDb = 2.4f))
        if (song.path.let(::File).isFile) kotlinx.coroutines.runBlocking { com.harmony.desktop.engine.Waveforms.of(song.path) }
        if (click == "np_devices") a.setOutputDevice("Headphones (WH-1000XM4)")
        shot(name, a, nav = "nav_now_playing", click = click, then = then) {
            a.player.playLocal(library, 0)
            a.player.togglePlay()
            a.player.seek(84_000)
        }
    }

    @Test fun nowPlaying() = nowPlayingLocal("now-playing", dark = true)

    @Test fun nowPlayingLight() = nowPlayingLocal("now-playing-light", dark = false)

    @Test fun devicesPanel() = nowPlayingLocal("now-playing-devices", dark = true, click = "np_devices")

    @Test fun queuePanelLight() = nowPlayingLocal("now-playing-queue-light", dark = false, click = "np_queue")

    @Test fun albums() = shot("albums", app(), nav = "nav_albums")

    @Test fun nowPlayingFromPhone() = fromPhone("now-playing-phone")

    /** The phone's library on the computer: its songs, and its albums. */
    private fun phoneLibrary(name: String, tab: String?, dark: Boolean = true, then: String? = null) {
        val songs = List(60) { i ->
            com.harmony.core.remote.LibrarySong(
                i.toLong(), titles[i % titles.size], artists[i % artists.size], albums[i % albums.size], null, (i % albums.size).toLong(),
                180_000L + i * 1_000, i % 12 + 1, 1, 2016 + i % 8, false, if (i % 3 == 0) "FLAC 24/96" else if (i % 3 == 1) "FLAC 16/44.1" else "MP3 320",
            )
        }
        val lib = com.harmony.core.remote.PhoneLibrary("v1", songs)
        val remote = com.harmony.desktop.connect.PhoneRemote(fetchLibrary = { lib })
        val a = app(dark = dark, remote = remote)
        shot(name, a, nav = "nav_phone", click = tab, then = then) {
            remote.changed(
                com.harmony.core.remote.LinkedPhone(
                    "t1",
                    com.harmony.core.remote.PhoneNowPlaying(
                        "Pixel 8 Pro", RemoteTrack("2", titles[2], artists[2], albums[2], 182_000, "", null, key = "dev:phone:2"),
                        positionMs = 61_000, durationMs = 182_000, playing = true,
                        library = com.harmony.core.remote.LibraryOffer("v1", "http://127.0.0.1:9/library", "http://127.0.0.1:9/libart/{id}"),
                    ),
                    receivedAt = System.nanoTime() / 1_000_000,
                ),
            )
            val end = System.currentTimeMillis() + 5_000
            while (remote.library.value == null && System.currentTimeMillis() < end) Thread.sleep(10)
        }
    }

    @Test fun phoneSongs() = phoneLibrary("phone-library", null)

    @Test fun phoneAlbumsLight() = phoneLibrary("phone-library-albums-light", "phone_tab_albums", dark = false)

    /** The phone link: the phone plays in its headphones, shown and steered from here. */
    @Test fun phoneLinked() {
        val a = app()
        shot("now-playing-linked", a, nav = "nav_now_playing") {
            a.remote.changed(
                com.harmony.core.remote.LinkedPhone(
                    "t1",
                    com.harmony.core.remote.PhoneNowPlaying(
                        "Pixel 8 Pro",
                        RemoteTrack("1", "Instant Crush", "Daft Punk", "Random Access Memories", 337_000, "", null, key = "dev:phone:1"),
                        positionMs = 120_000, durationMs = 337_000, playing = true, shuffle = true,
                    ),
                    receivedAt = System.nanoTime() / 1_000_000,
                ),
            )
        }
    }

    @Test fun phoneQueue() = fromPhone("now-playing-phone-queue", click = "np_queue")

    private fun fromPhone(name: String, click: String? = null) {
        val a = app()
        shot(name, a, nav = "nav_now_playing", click = click) {
            a.player.play(
                PlayRequest(
                    RemoteTrack("1", "Instant Crush", "Daft Punk", "Random Access Memories", 337_000, "http://127.0.0.1:9/none", null, "FLAC 16/44.1"),
                    positionMs = 120_000, playing = false, phoneName = "Pixel 8 Pro",
                    upNext = listOf(RemoteTrack("2", "Blinding Lights", "The Weeknd", "After Hours", 200_000, "x"), RemoteTrack("3", "Glimpse of Us", "Joji", "Smithereens", 233_000, "y")) +
                        List(8) { RemoteTrack("${10 + it}", titles[it % titles.size], artists[it % artists.size], albums[it % albums.size], 200_000, "") },
                ),
            )
        }
    }

    @Test fun equalizer() = shot("equalizer", app(EqConfig(enabled = true, winampGainsDb = listOf(6f, 4f, 2f, 0f, -2f, -1f, 2f, 4f, 5f, 6f), winampPreampDb = -4f, clarity = true)), nav = "nav_equalizer")

    @Test fun equalizerLight() = shot("equalizer-light", app(EqConfig(enabled = true, winampGainsDb = listOf(6f, 4f, 2f, 0f, -2f, -1f, 2f, 4f, 5f, 6f), winampPreampDb = -4f, bassDb = 3f, leveling = true), dark = false), nav = "nav_equalizer")

    @Test fun equalizerLive() {
        // Pink noise through a bass-and-treble curve, so the analyzer has something to show.
        val noise = File(createTempDir("noise"), "pink.wav")
        val p = ProcessBuilder(
            com.harmony.desktop.engine.FfmpegTools.ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", "anoisesrc=color=pink:amplitude=0.25:duration=20:sample_rate=48000", noise.absolutePath,
        ).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        org.junit.Assume.assumeTrue("ffmpeg is needed", p.waitFor() == 0)
        val eq = EqConfig(
            enabled = true, winampGainsDb = listOf(8f, 6f, 3f, 0f, -2f, -1f, 2f, 5f, 6f, 7f), winampPreampDb = -6f,
            bassDb = 3f, trebleDb = 2f, width = 1.3f, leveling = true,
        )
        val a = app(eq)
        val engine = a.engine
        a.engine.load(noise.absolutePath, 0, play = true, durationMs = 20_000)
        runDesktopComposeUiTest(width, height + 500) {
            mainClock.autoAdvance = false
            setContent { HarmonyDesktopApp(a) }
            mainClock.advanceTimeBy(800)
            onNodeWithTag("nav_equalizer").performSemanticsAction(SemanticsActions.OnClick)
            repeat(10) { mainClock.advanceTimeBy(300); waitForIdle() }
            Thread.sleep(1_500)
            repeat(20) { mainClock.advanceTimeBy(40); Thread.sleep(15) }
            ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(dir, "equalizer-live.png"))
        }
        engine.stop()
        a.close()
    }

    @Test fun connect() {
        val a = app()
        shot("connect", a, nav = "nav_connect")
        assertEquals(4, a.connect.state.value.code.length)
    }

    @Test fun connectLight() = shot("connect-light", app(dark = false), nav = "nav_connect")

    @Test fun pairLight() = shot("pair-light", app(dark = false), nav = "nav_connect", click = "connect_pair")

    @Test fun pair() = shot("pair", app(), nav = "nav_connect", click = "connect_pair")

    @Test fun audioDetailsLight() = nowPlayingLocal("audio-details-light", dark = false, click = "np_details")

    @Test fun queuePageLight() = nowPlayingLocal("queue-light", dark = false, click = "np_queue", then = "queue_full")

    @Test fun outputPickerLight() = nowPlayingLocal("output-picker-light", dark = false, click = "np_devices")

    @Test fun albumsLight() = shot("albums-light", app(dark = false), nav = "nav_albums")

    @Test fun artistsLight() = shot("artists-light", app(dark = false), nav = "nav_artists")

    @Test fun albumLight() = shot("album-light", app(dark = false), nav = "nav_albums", click = "card_After Hours")

    @Test fun artistLight() = shot("artist-light", app(dark = false), nav = "nav_artists", click = "card_Daft Punk")

    @Test fun favouritesLight() = shot("favourites-light", app(dark = false), nav = "nav_favorites")

    @Test fun searchLight() = shot("search-light", app(dark = false), click = "title_search")

    @Test fun searchTyped() = shot("search-typed-light", app(dark = false), click = "title_search", type = "da")

    @Test fun search() = shot("search", app(), click = "title_search")

    @Test fun searchPhone() = shot("search-phone-light", app(dark = false), click = "title_search", then = "history_phone")

    @Test fun foldersLight() = shot("folders-light", app(dark = false), nav = "nav_folders")

    @Test fun emptyLight() = shot("empty-light", app(dark = false, library = emptyList()))

    @Test fun phoneArtistsLight() = phoneLibrary("phone-library-artists-light", "phone_tab_artists", dark = false)

    @Test fun phoneAlbumLight() = phoneLibrary("phone-album-light", "phone_tab_albums", dark = false, then = "card_After Hours")

    @Test fun phoneArtistLight() = phoneLibrary("phone-artist-light", "phone_tab_artists", dark = false, then = "card_Joji")

    @Test fun equalizerClarity() = shot(
        "equalizer-clarity", app(EqConfig(enabled = true, winampGainsDb = listOf(3f, 2f, 1f, -1f, -2f, 0f, 2f, 3f, 2f, 1f), clarity = true)),
        nav = "nav_equalizer", click = "eq_cell_clarity", extra = 520,
    )
}
