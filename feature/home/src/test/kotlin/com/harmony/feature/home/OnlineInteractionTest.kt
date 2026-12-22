package com.harmony.feature.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.unit.dp
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.online.CatalogArtist
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What each part of the Online page does when tapped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class OnlineInteractionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val log = mutableListOf<String>()
    private val songs = listOf(onlineTrack("aaaaaaaaaaa", "Night Ferry", "Mira Sol"), onlineTrack("bbbbbbbbbbb", "Driftwood", "Oda Rivers"))

    private fun show(state: OnlineHomeState) {
        val actions = OnlineActions({ log += "enable" }, { log += "query-$it" }, { log += "search" }, { log += "play-${it.title}" }, { log += "pick-$it" }, { log += "start" }, { log += "retry" }, { log += "ready-${it.title}" })
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Box(Modifier.size(392.dp, 850.dp)) { OnlineContent(state, actions) }
            }
        }
    }

    @Test fun aSongPlaysAndThePlayButtonStartsTheFirst() {
        show(OnlineHomeState(enabled = true, recommended = songs, because = "Mira Sol"))
        rule.onNodeWithText("Because you play Mira Sol").assertExists()
        rule.onNodeWithText("Driftwood").performClick()
        rule.onNodeWithText("Play").performClick()
        assertEquals(listOf("play-Driftwood", "play-Night Ferry"), log)
    }

    @Test fun theSongBeingPreparedSaysSoInItsRow() {
        show(OnlineHomeState(enabled = true, recommended = songs, preparing = "bbbbbbbbbbb"))
        rule.onNodeWithText("Mira Sol").assertExists()
        rule.onNodeWithText("Oda Rivers").assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.online_preparing), useUnmergedTree = true).assertExists()
    }

    @Test fun searchIsSentFromTheKeyboardAndCleared() {
        show(OnlineHomeState(enabled = true, query = "Mira", results = songs))
        rule.onNodeWithText("Quick picks").assertDoesNotExist()
        rule.onNodeWithText("Mira").performImeAction()
        rule.onNodeWithContentDescription("Clear the search").performClick()
        assertEquals(listOf("search", "query-"), log)
    }

    @Test fun artistsArePickedAndThenStarted() {
        show(OnlineHomeState(enabled = true, artists = listOf(CatalogArtist("Mira Sol", null), CatalogArtist("Oda Rivers", null)), picked = setOf("Mira Sol")))
        rule.onNodeWithText("Mira Sol").assertIsOn()
        rule.onNodeWithText("Oda Rivers").assertIsOff().performClick()
        rule.onNodeWithText("Continue with 1 artist").performClick()
        assertEquals(listOf("pick-Oda Rivers", "start"), log)
    }

    @Test fun offlinePlaysWhatIsOnThePhoneAndTriesAgain() {
        show(OnlineHomeState(enabled = true, offline = true, recommended = songs, ready = listOf(readySong("aaaaaaaaaaa", "Low Tide", "Mira Sol"), readySong("bbbbbbbbbbb", "Paper Moon", "Ana Verde"))))
        rule.onNodeWithText("Quick picks").assertDoesNotExist()
        rule.onNodeWithText("Paper Moon").performClick()
        rule.onNodeWithText("Play all").performClick()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(listOf("ready-Paper Moon", "ready-Low Tide", "retry"), log)
    }

    @Test fun offOffersOnlyToTurnItOn() {
        show(OnlineHomeState(enabled = false))
        rule.onNodeWithText("Turn on").performClick()
        assertEquals(listOf("enable"), log)
    }
}
