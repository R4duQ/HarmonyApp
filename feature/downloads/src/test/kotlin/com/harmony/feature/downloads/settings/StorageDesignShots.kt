package com.harmony.feature.downloads.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.core.ui.theme.Room
import com.harmony.feature.downloads.designShot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every state of Where music is saved, stacked, in light, dark and at 200%
 * text, and what each button asks for. Output: build/shots/storage-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h3200dp-xhdpi")
class StorageDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val states = listOf(
        StorageState(MusicFolder.Default("Music/Harmony/Downloads"), UploadFolder.Off),
        StorageState(MusicFolder.Chosen("SD card/Music/FLAC"), UploadFolder.Sharing("Music/Shared", 1284, truncated = true)),
        StorageState(MusicFolder.Lost("SD card/Music/FLAC"), UploadFolder.Waiting("Music/Shared")),
        StorageState(MusicFolder.Default("Music/Harmony/Downloads"), UploadFolder.Reading(null)),
    )

    private fun render(dark: Boolean, fontScale: Float = 1f, only: StorageState? = null, actions: StorageActions = StorageActions()) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Column(Modifier.width(392.dp).background(Room.ground)) {
                        (only?.let(::listOf) ?: states).forEach { StorageFolders(it, actions) }
                    }
                }
            }
        }
    }

    @Test fun light() { render(false); rule.designShot("storage-light") }
    @Test fun dark() { render(true); rule.designShot("storage-dark") }
    @Test fun largeText() { render(false, fontScale = 2f); rule.designShot("storage-light-font200") }

    @Test fun buttonsAskForWhatTheySay() {
        val log = mutableListOf<String>()
        val actions = StorageActions(
            onChooseMusic = { log += "music" }, onDefaultMusic = { log += "default" },
            onChooseUpload = { log += "upload" }, onStopSharing = { log += "stop" },
            onConnectSoulseek = { log += "connect" },
        )
        render(false, only = states[2], actions = actions)
        rule.mainClock.autoAdvance = true
        listOf("Choose it again", "Back to default", "Connect Soulseek", "Stop sharing").forEach {
            rule.onNodeWithText(it).performClick()
        }
        assertEquals(listOf("music", "default", "connect", "stop"), log)
    }
}
