package com.harmony.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.harmony.core.model.MixSource
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.ShuffleMode
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SmartShuffleSheetTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun modePillsToggleSmartControlsAndShowSourceWhenEnabled() {
        var mode by mutableStateOf(ShuffleMode.OFF)
        var source by mutableStateOf(MixSource.COMBINED)
        val pickedModes = mutableListOf<ShuffleMode>()
        val pickedSources = mutableListOf<MixSource>()

        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false) {
                SmartShuffleSheetContent(
                    mode = mode,
                    smartStyle = SmartShuffleStyle.BALANCED,
                    familiarity = 0.5f,
                    discovery = 0.5f,
                    variety = 0.5f,
                    energy = null,
                    selectedMood = null,
                    journeyProgress = null,
                    activeJourneyMood = null,
                    mixSourceChoice = source,
                    onSelectMode = {
                        pickedModes += it
                        mode = it
                    },
                    onChooseMixSource = {
                        pickedSources += it
                        source = it
                    },
                )
            }
        }

        // Source controls are always shown when online mixes are enabled.
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithText("Combined").assertIsDisplayed()
        rule.onNodeWithText("Online").assertIsDisplayed()
        rule.onNodeWithText("Online").performClick()
        assertEquals(listOf(MixSource.ONLINE), pickedSources)

        // Smart-only sections stay collapsed when Off.
        assertEquals(0, rule.onAllNodesWithText("Calmer").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Fine tune").fetchSemanticsNodes().size)

        // Switching to Smart reveals Style, Energy, Mood, and Fine tune.
        rule.onNodeWithText("Smart").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShuffleMode.SMART), pickedModes)
        rule.onNodeWithText("Balanced").assertIsDisplayed()
        rule.onNodeWithText("Calmer").assertIsDisplayed()
        rule.onNodeWithTag("fine-tune-toggle").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun calmerLivelierAndResetUpdateEnergy() {
        var energy by mutableStateOf<Float?>(null)
        val updates = mutableListOf<Float?>()

        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false) {
                SmartShuffleSheetContent(
                    mode = ShuffleMode.SMART,
                    smartStyle = SmartShuffleStyle.FLOW,
                    familiarity = 0.5f,
                    discovery = 0.5f,
                    variety = 0.5f,
                    energy = energy,
                    selectedMood = null,
                    journeyProgress = null,
                    activeJourneyMood = null,
                    onEnergyChange = {
                        updates += it
                        energy = it
                    },
                )
            }
        }

        rule.onNodeWithText("Calmer").performClick()
        rule.waitForIdle()
        assertEquals(0.3f, updates.last()!!, 0.001f)

        rule.onNodeWithText("Reset").performClick()
        rule.waitForIdle()
        assertEquals(null, updates.last())

        rule.onNodeWithText("Livelier").performClick()
        rule.waitForIdle()
        assertEquals(0.7f, updates.last()!!, 0.001f)
    }

    @Test
    fun singleMoodListSupportsNowAndEaseInJourney() {
        val moodCalls = mutableListOf<MoodFilter?>()
        val journeyCalls = mutableListOf<Pair<MoodFilter, Int>>()
        var cancelled = 0

        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false) {
                SmartShuffleSheetContent(
                    mode = ShuffleMode.JOURNEY,
                    smartStyle = SmartShuffleStyle.BALANCED,
                    familiarity = 0.5f,
                    discovery = 0.5f,
                    variety = 0.5f,
                    energy = null,
                    selectedMood = null,
                    journeyProgress = 0.4f,
                    activeJourneyMood = MoodFilter.DARK,
                    onMoodFilterSelected = { moodCalls += it },
                    onStartJourneyToMood = { m, steps -> journeyCalls += m to steps },
                    onCancelJourney = { cancelled++ },
                )
            }
        }

        // Only ONE mood list exists (no duplicate Journey moods).
        assertEquals(1, rule.onAllNodesWithText("Calm").fetchSemanticsNodes().size)
        // Active journey banner is shown with progress and Cancel.
        rule.onNodeWithText("Drifting toward Late night · 40%").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)

        // Default "Now" mode sets mood filter immediately.
        rule.onNodeWithText("Calm").performScrollTo().performClick()
        assertEquals(listOf<MoodFilter?>(MoodFilter.CALM), moodCalls)

        // Switching to "Ease in" starts a 5-song journey from the same mood chip list.
        rule.onNodeWithText("Ease in").performScrollTo().performClick()
        rule.onNodeWithText("Focus").performScrollTo().performClick()
        assertEquals(listOf(MoodFilter.FOCUS to 5), journeyCalls)
    }

    @Test
    fun fineTuneCollapsedByDefaultAndNoDebugOrComingUp() {
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false) {
                SmartShuffleSheetContent(
                    mode = ShuffleMode.SMART,
                    smartStyle = SmartShuffleStyle.BALANCED,
                    familiarity = 0.5f,
                    discovery = 0.5f,
                    variety = 0.5f,
                    energy = null,
                    selectedMood = null,
                    journeyProgress = null,
                    activeJourneyMood = null,
                )
            }
        }

        // Removed sections must not appear in Smart Shuffle sheet.
        assertEquals(0, rule.onAllNodesWithText("Diagnostic Brain").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Coming up").fetchSemanticsNodes().size)

        // Sliders are collapsed by default.
        assertEquals(0, rule.onAllNodesWithText("Familiarity").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Discovery").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Variety").fetchSemanticsNodes().size)

        // Opening Fine tune reveals the three sliders.
        rule.onNodeWithTag("fine-tune-toggle").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Familiarity").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Discovery").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Variety").performScrollTo().assertIsDisplayed()
    }
}
