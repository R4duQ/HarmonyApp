package com.harmony.feature.downloads.album

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.designShot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The album page's states Figma has no frame for (paused, a source's check,
 * partly owned, songs left out, not found, offline, Soulseek off), and the
 * main ones at 200% text and in Romanian. Output: build/shots/album-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h3300dp-xhdpi")
class AlbumPageDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val looking = AlbumPageState(title = "Harbour Lights", artist = "Mira Sol")
    private val others = listOf(
        AlbumSamples.paused to 640, AlbumSamples.needsCheck to 640, AlbumSamples.ownedSome.copy(wifiOnly = true) to 660, AlbumSamples.leftOut to 660,
    )
    private val messages = listOf(
        looking.copy(busy = true) to 420, looking.copy(notFound = true) to 520, looking.copy(online = false) to 460,
        AlbumSamples.ready.copy(source = DownloadSource.SOULSEEK, soulseek = SoulseekConnectionStatus.DISCONNECTED) to 760,
        AlbumSamples.done.copy(message = AlbumMessage.STOPPED) to 700,
    )

    private fun render(states: List<Pair<AlbumPageState, Int>>, dark: Boolean = false, fontScale: Float = 1f) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Column(Modifier.width(392.dp).background(Room.ground)) {
                        states.forEach { (state, h) -> AlbumPageContent(state, AlbumPageActions(), Modifier.height(h.dp)) }
                    }
                }
            }
        }
    }

    @Test fun others() { render(others); rule.designShot("album-others-light") }
    @Test fun othersDark() { render(others, dark = true); rule.designShot("album-others-dark") }
    @Test fun messages() { render(messages); rule.designShot("album-messages-light") }

    @Test fun largeText() {
        render(listOf(AlbumSamples.ready to 900, AlbumSamples.choosing to 1200, AlbumSamples.getting to 1200), fontScale = 2f)
        rule.designShot("album-font200-a")
    }

    @Test fun largeTextMissing() {
        render(listOf(AlbumSamples.partial to 1700, AlbumSamples.done to 900), fontScale = 2f)
        rule.designShot("album-font200-b")
    }

    @Config(qualifiers = "ro-w392dp-h3300dp-xhdpi")
    @Test fun romanian() {
        render(listOf(AlbumSamples.ready to 560, AlbumSamples.choosing to 640, AlbumSamples.getting to 640, AlbumSamples.partial to 880, AlbumSamples.leftOut to 560))
        rule.designShot("album-ro-light")
    }
}
