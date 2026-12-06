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

    private val genres = listOf("Electronic", "R&B", "Pop", "Hip hop", "Rock")

    private fun tracks() = List(36) { i ->
        val a = i / 6
        val feat = if (i % 9 == 4) " (feat. ${artists[(a + 2) % artists.size]})" else ""
        LocalTrack(
            path = "/music/$i.flac", title = titles[i % titles.size] + feat, artist = artists[a % artists.size], album = albums[a],
            trackNumber = i % 6 + 1, year = 2011 + a * 2, durationMs = 180_000L + (i * 17_000L) % 140_000, genre = genres[a % genres.size],
            codec = if (a == 3) "mp3" else "flac", sampleRate = if (a == 0) 96_000 else 44_100,
            bitDepth = if (a == 3) null else if (a == 0) 24 else 16, bitrateKbps = if (a == 3) 320 else 1411, modified = 1_700_000_000_000L + i * 86_400_000L,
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
        // Tags, a playlist and bookmarks, for Tags, Playlists and Bookmarks.
        val user = UserStore(File(tmp, "user.json"))
        if (library.size > 20) user.update {
            it.copy(
                tags = listOf(
                    TagDef("Late night", 0, albums = setOf(com.harmony.desktop.ui.albumKey(albums[1], artists[1]), com.harmony.desktop.ui.albumKey(albums[2], artists[2])), tracks = setOf(library[3].path, library[20].path), artists = setOf(artists[2])),
                    TagDef("Road trip", 2, albums = setOf(com.harmony.desktop.ui.albumKey(albums[0], artists[0]))),
                    TagDef("Sunday morning", 3, tracks = setOf(library[7].path)),
                ),
                playlists = listOf(Playlist("Evening mix", library.take(9).map { t -> t.path })),
                bookmarks = listOf(Bookmark("Hi-res albums", "albums", "{}"), Bookmark("Late night", "tag:Late night", "{}")),
            )
        }
        return DesktopApp(store, engine, player, connect, LibraryCache(File(tmp, "library.json")), LibraryScanner { null }, CoverCache(File(tmp, "covers")), plays,
            outputs = { listOf("Speakers (Realtek(R) Audio)", "Headphones (WH-1000XM4)", "LG ULTRAGEAR (NVIDIA High Definition Audio)") }, remote = remote, history = history, user = user)
    }

    private fun shot(name: String, app: DesktopApp, nav: String? = null, click: String? = null, then: String? = null, extra: Int = 0, type: String? = null, steps: List<String> = emptyList(), before: () -> Unit = {}) = runDesktopComposeUiTest(width, height + extra) {
        mainClock.autoAdvance = false
        before()
        setContent { HarmonyDesktopApp(app) }
        mainClock.advanceTimeBy(800)
        if (nav != null) {
            onNodeWithTag(nav).performSemanticsAction(SemanticsActions.OnClick)
            repeat(10) { mainClock.advanceTimeBy(300); waitForIdle() }
        }
        for (tag in listOfNotNull(click, then) + steps) {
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

    // Listen.
    @Test fun home() = shot("home", app())
    @Test fun homeLight() = shot("home-light", app(dark = false))
    @Test fun richHomeLight() = nowPlayingLocal("rich-home-light", dark = false, extra = 1400)
    @Test fun richHome() = nowPlayingLocal("rich-home", dark = true, extra = 1400)
    @Test fun emptyLight() = shot("empty-light", app(dark = false, library = emptyList()))

    // Full screen (F11): the maximize button becomes Exit full screen, and leaves it.
    @Test fun fullScreenTitleBar() = runDesktopComposeUiTest(width, height) {
        val app = app()
        var left = 0
        mainClock.autoAdvance = false
        setContent {
            HarmonyDesktopApp(
                app,
                com.harmony.desktop.ui.WindowChrome(
                    maximized = true, onMinimize = {}, onToggleMaximize = {}, onClose = {}, dragArea = Modifier,
                    fullScreen = true, onToggleFullScreen = { left++ },
                ),
            )
        }
        mainClock.advanceTimeBy(800)
        assertEquals(0, onAllNodesWithTag("caption_restore").fetchSemanticsNodes().size)
        ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(dir, "full-screen.png"))
        onNodeWithTag("caption_exit full screen").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(1, left)
        app.close()
    }

    // Browse.
    @Test fun genresLight() = shot("genres-light", app(dark = false), nav = "nav_genres", extra = 300)
    @Test fun genres() = shot("genres", app(), nav = "nav_genres", extra = 300)
    @Test fun genreLight() = shot("genre-light", app(dark = false), nav = "nav_genres", click = "family_ELECTRONIC", extra = 900)
    @Test fun genre() = shot("genre", app(), nav = "nav_genres", click = "family_ELECTRONIC", extra = 900)
    @Test fun discoverLight() = shot("discover-light", app(dark = false), nav = "nav_discover", extra = 900)
    @Test fun discover() = shot("discover", app(), nav = "nav_discover", extra = 900)
    @Test fun onlineLight() = shot("online-light", app(dark = false), nav = "nav_online")
    @Test fun online() = shot("online", app(), nav = "nav_online")

    // Library.
    @Test fun albumsLight() = shot("albums-light", app(dark = false), nav = "nav_albums")
    @Test fun albums() = shot("albums", app(), nav = "nav_albums")
    @Test fun albumsFocusLight() = shot("albums-focus-light", app(dark = false), nav = "nav_albums", click = "focus_button")
    @Test fun albumLight() = shot("album-light", app(dark = false), nav = "nav_albums", click = "card_After Hours", extra = 500)
    @Test fun album() = shot("album", app(), nav = "nav_albums", click = "card_After Hours", extra = 500)
    @Test fun albumCreditsLight() = shot("album-credits-light", app(dark = false), nav = "nav_albums", click = "card_After Hours", then = "tab_credits")
    @Test fun albumVersionsLight() = shot("album-versions-light", app(dark = false), nav = "nav_albums", click = "card_After Hours", then = "tab_versions")
    @Test fun fileInfoLight() = shot("file-info-light", app(dark = false), nav = "nav_albums", click = "card_After Hours", then = "track_more_0", steps = listOf("menu_file_info"))
    @Test fun fileInfo() = shot("file-info", app(), nav = "nav_albums", click = "card_After Hours", then = "track_more_0", steps = listOf("menu_file_info"))
    @Test fun artistsLight() = shot("artists-light", app(dark = false), nav = "nav_artists")
    @Test fun artists() = shot("artists", app(), nav = "nav_artists")
    @Test fun artistLight() = shot("artist-light", app(dark = false), nav = "nav_artists", click = "card_Daft Punk", extra = 900)
    @Test fun artist() = shot("artist", app(), nav = "nav_artists", click = "card_Daft Punk", extra = 900)
    @Test fun discographyLight() = shot("discography-light", app(dark = false), nav = "nav_artists", click = "card_Daft Punk", then = "tab_discography")
    @Test fun songsLight() = shot("tracks-light", app(dark = false), nav = "nav_songs")
    @Test fun songs() = shot("tracks", app(), nav = "nav_songs")
    @Test fun favouritesLight() = shot("favourites-light", app(dark = false), nav = "nav_favorites")
    @Test fun favourites() = shot("favourites", app(), nav = "nav_favorites")
    @Test fun composersLight() = shot("composers-light", app(dark = false), nav = "nav_composers")
    @Test fun playlistsLight() = shot("playlists-light", app(dark = false), nav = "nav_playlists")
    @Test fun playlists() = shot("playlists", app(), nav = "nav_playlists")
    @Test fun tagsLight() = shot("tags-light", app(dark = false), nav = "nav_tags")
    @Test fun tags() = shot("tags", app(), nav = "nav_tags")
    @Test fun historyLight() = shot("history-light", app(dark = false), nav = "nav_history")
    @Test fun history() = shot("history", app(), nav = "nav_history")
    @Test fun bookmarksLight() = shot("bookmarks-light", app(dark = false), nav = "nav_albums", click = "title_bookmarks")
    @Test fun bookmarks() = shot("bookmarks", app(), nav = "nav_albums", click = "title_bookmarks")

    // Playing.
    @Test fun nowPlayingLight() = nowPlayingLocal("now-playing-light", dark = false, click = "bar_song")
    @Test fun nowPlaying() = nowPlayingLocal("now-playing", dark = true, click = "bar_song")
    @Test fun lyricsLight() = nowPlayingLocal("lyrics-light", dark = false, click = "bar_song", then = "np_tab_lyrics")
    @Test fun lyrics() = nowPlayingLocal("lyrics", dark = true, click = "bar_song", then = "np_tab_lyrics")
    @Test fun nowPlayingInfoLight() = nowPlayingLocal("now-playing-info-light", dark = false, click = "bar_song", then = "np_tab_info")
    @Test fun nowPlayingArtist() = nowPlayingLocal("now-playing-artist", dark = true, click = "bar_song", then = "np_tab_artist")
    @Test fun queueLight() = nowPlayingLocal("queue-light", dark = false, click = "np_queue", extra = 300)
    @Test fun queue() = nowPlayingLocal("queue", dark = true, click = "np_queue", extra = 300)
    @Test fun signalPathLight() = nowPlayingLocal("signal-path-light", dark = false, click = "bar_signal")
    @Test fun signalPath() = nowPlayingLocal("signal-path", dark = true, click = "bar_signal")
    @Test fun volumeLight() = nowPlayingLocal("volume-light", dark = false, click = "np_devices", extra = 200)
    @Test fun volume() = nowPlayingLocal("volume", dark = true, click = "np_devices", extra = 200)
    @Test fun moreMenuLight() = nowPlayingLocal("more-menu-light", dark = false, click = "bar_more")

    // Sound and settings.
    @Test fun settingsLight() = shot("settings-light", app(dark = false), nav = "nav_settings", extra = 900)
    @Test fun settings() = shot("settings", app(), nav = "nav_settings", extra = 900)
    @Test fun soundStudioLight() = nowPlayingLocal("sound-studio-light", dark = false, nav = "nav_settings", click = "settings_studio", extra = 700)
    @Test fun soundStudio() = nowPlayingLocal("sound-studio", dark = true, nav = "nav_settings", click = "settings_studio", extra = 700)
    @Test fun peqLight() = shot("peq-light", app(EqConfig(enabled = true, peqOn = true, peq = com.harmony.desktop.ui.SoundPresets.all.getValue("Late night").first, peqPreampDb = -2.5f), dark = false), nav = "nav_settings", click = "settings_studio", then = "peq_edit", extra = 200)
    @Test fun peq() = shot("peq", app(EqConfig(enabled = true, peqOn = true, peq = com.harmony.desktop.ui.SoundPresets.all.getValue("Late night").first, peqPreampDb = -2.5f)), nav = "nav_settings", click = "settings_studio", then = "peq_edit", extra = 200)
    @Test fun deviceSetupLight() = shot("device-setup-light", app(dark = false), nav = "nav_settings", click = "settings_device", extra = 500)
    @Test fun deviceSetup() = shot("device-setup", app(), nav = "nav_settings", click = "settings_device", extra = 500)

    // Devices.
    @Test fun connect() {
        val a = app()
        shot("connect", a, nav = "nav_connect")
        assertEquals(4, a.connect.state.value.code.length)
    }
    @Test fun connectLight() = shot("connect-light", app(dark = false), nav = "nav_connect")
    @Test fun pairLight() = shot("pair-light", app(dark = false), nav = "nav_connect", click = "connect_pair")
    @Test fun searchLight() = shot("search-light", app(dark = false), click = "title_search")
    @Test fun searchTyped() = shot("search-typed-light", app(dark = false), click = "title_search", type = "da")
    @Test fun foldersLight() = shot("folders-light", app(dark = false), nav = "nav_folders")
    @Test fun nowPlayingFromPhone() = fromPhone("now-playing-phone", click = "bar_song")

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

    private fun nowPlayingLocal(name: String, dark: Boolean, click: String? = null, then: String? = null, nav: String? = null, extra: Int = 0, steps: List<String> = emptyList()) {
        val song = songOnDisk()
        val library = listOf(song) + tracks().drop(1)
        val a = app(dark = dark, library = library)
        a.setVolume(0.62f)
        a.setEq(EqConfig(enabled = true, bassDb = 2.4f))
        if (song.path.let(::File).isFile) kotlinx.coroutines.runBlocking { com.harmony.desktop.engine.Waveforms.of(song.path) }
        if (click == "np_devices") a.setOutputDevice("Headphones (WH-1000XM4)")
        shot(name, a, nav = nav, click = click, then = then, extra = extra, steps = steps) {
            a.player.playLocal(library, 0)
            a.player.togglePlay()
            a.player.seek(84_000)
        }
    }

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

    private fun fromPhone(name: String, click: String? = null) {
        val a = app()
        shot(name, a, click = click) {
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
}
