package com.harmony.feature.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.online.ArtistMix
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders Listen and Online in light, dark and at 200% text for design review (not a
 * pixel assertion). Songs, artists and covers are synthetic.
 * Output: build/shots/listen-*.png and online-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class HomeDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = HomeUiState(
        loaded = true,
        stats = LibraryStats(1306, 120, 84, 6),
        nowPlaying = NowPlayingCard(designSong(1), isPlaying = true, queuePosition = 1, queueSize = 24),
        recentlyPlayed = (2L..7L).map(::designSong),
        playlists = listOf(
            HomePlaylist(11, "Late Night Drive", 24, 5_340_000, (0..3).mapNotNull(::designCover)),
            HomePlaylist(12, "Desk Focus", 41, 9_960_000, (4..7).mapNotNull(::designCover)),
        ),
        quality = QualityStatus(isLossless = true, format = "FLAC", bitDepth = 24, sampleRateHz = 96_000, bitrateKbps = 2_117, hasSong = true),
        recentAlbums = (0..4).map { HomeAlbum(21L + it, listOf("Harbour Lights", "Soft Machines", "Open Water", "Small Hours", "Field Notes")[it], listOf("Mira Sol", "The Paper Coast", "Juno Park", "Lumen Drive", "Vesna Kay")[it], designCover(it)) },
    )

    private fun render(dark: Boolean, name: String, fontScale: Float = 1f, s: HomeUiState = state) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Box(Modifier.size(392.dp, 850.dp)) {
                        ListenContent(state = s, actions = ListenActions())
                    }
                }
            }
        }
        rule.designShot(name)
    }

    @Test fun light() = render(false, "listen-light")
    @Test fun dark() = render(true, "listen-dark")
    @Test fun largeText() = render(true, "listen-dark-font200", fontScale = 2f)
    @Test fun resume() = render(false, "listen-resume", s = state.copy(nowPlaying = null, resumeSong = designSong(1)))
    @Test fun empty() = render(false, "listen-empty", s = HomeUiState(loaded = true, libraryEmpty = true))

    private val songs = listOf(
        "Last Bus Home" to "Juno Park", "Level Minus Two" to "Kid Meridian", "Table for One" to "Ana Verde", "High Beams" to "Northbound",
        "No Vacancy" to "Lumen Drive", "Red Coat" to "Ines Calder", "Cobalt" to "Kid Meridian", "Good Dog" to "Tom Harrow",
    ).mapIndexed { i, (title, artist) -> onlineTrack("shot%07d".format(i), title, artist) }
    private val online = OnlineHomeState(enabled = true, recommended = songs, because = "Mira Sol")

    private fun renderOnline(dark: Boolean, name: String, state: OnlineHomeState, fontScale: Float = 1f, height: Int = 850) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Box(Modifier.size(392.dp, height.dp)) { OnlineContent(state, OnlineActions()) }
                }
            }
        }
        rule.designShot(name)
    }

    @Test fun onlineDark() = renderOnline(true, "online-dark", online.copy(preparing = songs[1].videoId))
    @Test fun onlineLight() = renderOnline(false, "online-light", online.copy(message = R.string.online_needs_wifi, messageFor = songs[2].videoId))
    @Test fun onlineLargeText() = renderOnline(true, "online-dark-font200", online, fontScale = 2f)
    @Test fun onlineSearch() = renderOnline(true, "online-search", online.copy(query = "Kid Meridian", results = songs))
    private val artists = songs.map { it.artist }.distinct().map { CatalogArtist(it, null) } + CatalogArtist("The Very Long Name Orchestra of Somewhere", null)
    @Test fun onlineArtists() = renderOnline(true, "online-artists", OnlineHomeState(enabled = true, artists = artists, picked = setOf(artists[0].name, artists[2].name)))
    @Test fun onlineArtistsLargeText() = renderOnline(false, "online-artists-light-font200", OnlineHomeState(enabled = true, artists = artists, picked = setOf(artists[0].name)), fontScale = 2f)
    private val offline = OnlineHomeState(enabled = true, offline = true, ready = songs.take(5).map { readySong(it.videoId, it.title, it.artist) })
    @Test fun onlineOffline() = renderOnline(true, "online-offline", offline)
    @Test fun onlineOfflineEmpty() = renderOnline(false, "online-offline-empty", offline.copy(ready = emptyList()))
    private val feed = online.copy(
        mixes = listOf(ArtistMix("Mira Sol", songs), ArtistMix("The Very Long Name Orchestra", songs.drop(3))),
        again = songs.take(7), more = ArtistMix("Mira Sol", songs.reversed()), moreFinished = 6, similarArtists = artists.drop(1),
    )
    @Config(sdk = [34], qualifiers = "w392dp-h2000dp-xhdpi")
    @Test fun onlineFeed() = renderOnline(true, "online-feed", feed.copy(preparing = songs[4].videoId), height = 2000)
    @Config(sdk = [34], qualifiers = "w392dp-h3000dp-xhdpi")
    @Test fun onlineFeedLargeText() = renderOnline(false, "online-feed-light-font200", feed, fontScale = 2f, height = 3000)
    @Test fun onlineMood() = renderOnline(false, "online-mood", online.copy(mood = OnlineMood.FOCUS, results = songs))
    @Test fun onlineOff() = renderOnline(false, "online-off", OnlineHomeState(enabled = false))
}

internal fun readySong(id: String, title: String, artist: String) =
    com.harmony.domain.playback.OnlineSongs.song(id, "file:///cache/online-mix/$id.m4a", title, artist, "", 200_000)

internal fun onlineTrack(id: String, title: String, artist: String) =
    CatalogTrack(id, title, listOf(artist), null, null, 200_000, CatalogKind.SONG, null, null)
