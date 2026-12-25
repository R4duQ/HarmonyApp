package com.harmony.feature.downloads.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.designShot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings › Adding music's rows in each state, the Quality sheet and the
 * Soulseek account page (signed out, refused, connected), stacked, in light,
 * dark, at 200% text and in Romanian. Output: build/shots/adding-music-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h3200dp-xhdpi")
class AddingMusicDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val rows = listOf(
        AddingMusicState(SpotiFlacOutputFormat.FLAC_HI_RES_96, wifiOnly = false, soulseek = SoulseekLine.CONNECTED),
        AddingMusicState(SpotiFlacOutputFormat.FLAC_LOSSLESS, wifiOnly = true, soulseek = SoulseekLine.CONNECTING),
        AddingMusicState(SpotiFlacOutputFormat.MP3_320, wifiOnly = false, soulseek = SoulseekLine.OFF),
    )
    private val accounts = listOf(
        SoulseekAccountState(username = "mirasol", password = "secretpass"),
        SoulseekAccountState(
            username = "mirasol", password = "secretpass",
            connection = SoulseekConnectionState(SoulseekConnectionStatus.ERROR, message = "Soulseek refused the name or password."),
        ),
        SoulseekAccountState(username = "mirasol", connection = SoulseekConnectionState(SoulseekConnectionStatus.CONNECTED, "mirasol")),
    )

    private fun render(dark: Boolean, fontScale: Float = 1f) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Column(Modifier.width(392.dp).background(Room.ground)) {
                        rows.forEach { AddingMusicRows(it, AddingMusicActions()) }
                        Column(Modifier.background(Room.surface)) { QualitySheetContent(SpotiFlacOutputFormat.FLAC_LOSSLESS, onPick = {}) }
                        accounts.forEach { SoulseekAccountContent(it, SoulseekAccountActions()) }
                    }
                }
            }
        }
    }

    @Test fun light() { render(false); rule.designShot("adding-music-light") }
    @Test fun dark() { render(true); rule.designShot("adding-music-dark") }
    @Test fun largeText() { render(false, fontScale = 2f); rule.designShot("adding-music-light-font200") }

    @Config(qualifiers = "ro-w392dp-h3200dp-xhdpi")
    @Test fun romanian() { render(false); rule.designShot("adding-music-ro-light") }
}
