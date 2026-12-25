package com.harmony.feature.downloads

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.feature.downloads.activity.ActivityCallbacks
import com.harmony.feature.downloads.activity.DownloadActivity
import com.harmony.feature.downloads.get.AddSamples
import com.harmony.feature.downloads.get.GetCallbacks
import com.harmony.feature.downloads.get.GetUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Add in light, dark and at 200% text, and where each way in leads. Output: build/shots/add-*.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class AddDesignShots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(
        state: GetUiState,
        dark: Boolean,
        name: String?,
        fontScale: Float = 1f,
        activity: DownloadActivity = AddSamples.startActivity,
        callbacks: GetCallbacks = GetCallbacks(),
    ) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                    Box(Modifier.size(392.dp, 850.dp)) {
                        AddContent(state, activity, callbacks, ActivityCallbacks())
                    }
                }
            }
        }
        if (name != null) rule.designShot(name)
    }

    @Test fun light() = render(AddSamples.empty, false, "add-light")
    @Test fun dark() = render(AddSamples.empty, true, "add-dark")
    @Test fun largeText() = render(AddSamples.empty, false, "add-light-font200", fontScale = 2f)
    @Test fun resultsLight() = render(AddSamples.found, false, "add-results-light")
    @Test fun resultsDark() = render(AddSamples.found, true, "add-results-dark")
    @Test fun resultsLargeText() = render(AddSamples.found, false, "add-results-light-font200", fontScale = 2f)
    @Test fun youTubeLight() = render(AddSamples.youTube, false, "add-link-youtube-light")
    @Test fun offlineLight() = render(AddSamples.offline, false, "add-offline-light", activity = AddSamples.offlineActivity)

    @Test fun waysInLeadWhereTheySay() {
        val log = mutableListOf<String>()
        render(
            AddSamples.empty, false, null,
            callbacks = GetCallbacks(
                onIdentify = { log += "identify" }, onSpotify = { log += "spotify" },
                onDiscover = { log += "discover" }, onComputer = { log += "computer" },
                onOpenDownloads = { log += "downloads" },
            ),
        )
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Identify a song", substring = true).performClick()
        listOf("Bring a Spotify playlist", "Discover new music", "From your computer", "See all").forEach {
            rule.onNodeWithText(it, substring = true).performClick()
        }
        assertEquals(listOf("identify", "spotify", "discover", "computer", "downloads"), log)
    }

    @Test fun getOnAResultAsksForThatResult() {
        val asked = mutableListOf<String>()
        render(
            AddSamples.found, false, null,
            callbacks = GetCallbacks(onGetSong = { asked += it.candidate.title }, onGetAlbum = { asked += it.edition.title }),
        )
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Get Night Ferries", substring = true).performClick()
        rule.onNodeWithContentDescription("Get Soft Machines", substring = true).performClick()
        assertEquals(listOf("Night Ferries", "Soft Machines"), asked)
    }
}
