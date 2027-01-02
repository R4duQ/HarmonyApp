package com.harmony.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.ui.theme.HarmonyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ro-rRO-w392dp-h850dp-xhdpi")
class PythonMixSettingsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun selectBitrateRejectInvalidPairingCodeAndForgetAPhoneServer() {
        var bitrate by mutableStateOf(256)
        var paired by mutableStateOf<OnlineMixServer?>(null)
        var folder by mutableStateOf<String?>(null)
        val address = "127.0.0.1:8765"
        val code = "$address/" + "a".repeat(64) + "/" + "f".repeat(32)
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Column { PythonMixSettings(paired, bitrate, { paired = it }, { bitrate = it }, folder, { folder = it }) }
            }
        }
        rule.onNodeWithText("320 kbps").performClick()
        rule.runOnIdle { assertEquals(320, bitrate) }
        rule.onNodeWithText("256 kbps").performClick()
        rule.runOnIdle { assertEquals(256, bitrate) }
        rule.onNodeWithText("Server Python extern").performClick()
        val save = rule.onNodeWithText("Verifică și salvează")
        save.assertIsNotEnabled()
        val field = rule.onNode(hasSetTextAction())
        field.performTextReplacement("https://example.org")
        save.assertIsNotEnabled()
        rule.onNodeWithText(rule.activity.getString(R.string.settings_python_invalid)).assertIsDisplayed()
        field.performTextReplacement(code)
        save.assertIsEnabled()
        rule.onNodeWithText(address).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(android.R.string.cancel)).performClick()
        rule.runOnIdle {
            assertNull(paired)
            paired = OnlineMixServer.parse(code)
        }
        rule.onNodeWithText("Pe acest telefon").assertIsDisplayed()
        rule.onNodeWithText("Server Python extern").performClick()
        rule.onNodeWithText("Elimină asocierea").performClick()
        rule.runOnIdle { assertNull(paired) }
        rule.runOnIdle { folder = "content://com.android.externalstorage.documents/tree/primary%3AMusic" }
        rule.onNodeWithText("Music").assertIsDisplayed()
        rule.onNodeWithText("Server Python extern").assertDoesNotExist()
    }
}
