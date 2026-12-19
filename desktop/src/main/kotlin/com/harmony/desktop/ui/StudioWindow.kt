package com.harmony.desktop.ui

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.harmony.clarity.StudioPanel
import com.harmony.core.model.ClarityStudio
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.dsp.WindowsClarity
import java.awt.FileDialog
import java.awt.GraphicsEnvironment
import java.io.File

@Composable
internal fun StudioWindow(app: DesktopApp, initial: ClarityStudio, dark: Boolean, close: () -> Unit) {
    val settings by app.settingsFlow.collectAsState()
    val now by app.deck.nowPlaying.collectAsState()
    val bounds = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val scale = remember { initial.size.scale }
    val state = rememberDialogState(width = (1000f * scale).coerceIn(480f, maxOf(480f, bounds.width - 36f)).dp,
        height = (790f * scale).coerceIn(390f, maxOf(390f, bounds.height - 44f)).dp)
    DialogWindow(onCloseRequest = close, state = state, title = "Clarity  ·  Harmony Sound studio", resizable = true) {
        val owner = window
        val remote = now?.onPhone == true
        val eq = settings.eq
        StudioPanel(initial = eq.studio, enabled = eq.enabled && eq.clarity && !remote && WindowsClarity.available,
            dark = dark, mobile = false, version = System.getProperty("harmony.desktop.version", "Windows"),
            update = { s -> app.setEq(app.settingsFlow.value.eq.copy(studio = s)) },
            poll = app.engine::studioTelemetry, status = {
                when {
                    !WindowsClarity.available -> "Clarity DSP is unavailable in this build. Switch to Classic or use the complete Windows distribution."
                    remote -> "Playing on the phone · adjust Clarity on the phone"
                    app.engine.bypass -> "Sound studio comparison · all processing bypassed"
                    eq.studio.sidechain && app.engine.referenceEnded -> "Reference ended · silent sidechain"
                    eq.studio.sidechain -> app.engine.referenceStatus
                    else -> ""
                }
            },
            choose = { selected ->
                val dialog = FileDialog(owner, "Select a WAV reference", FileDialog.LOAD)
                try {
                    dialog.file = "*.wav"
                    dialog.isVisible = true
                    dialog.file?.let { selected(File(dialog.directory, it).absolutePath) }
                } finally {
                    dialog.dispose()
                }
            }, close = close)
    }
}
