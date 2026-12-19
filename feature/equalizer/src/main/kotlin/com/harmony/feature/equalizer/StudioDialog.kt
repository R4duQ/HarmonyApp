package com.harmony.feature.equalizer

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.harmony.clarity.StudioPanel
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.EqSettings
import com.harmony.core.model.StudioSize
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.domain.playback.ClarityLive

@Composable
internal fun StudioDialog(eq: EqSettings, on: Boolean, bitPerfect: Boolean, receiver: String?, palette: EditorialPalette,
                          change: (ClarityStudio) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val version = remember { runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} · ${info.longVersionCode}"
    }.getOrDefault("Android") }
    val currentEq by rememberUpdatedState(eq)
    val currentChange by rememberUpdatedState(change)
    var selectionError by remember { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                currentChange(currentEq.studio.copy(sideFile = uri.toString(), sidechain = true))
                selectionError = ""
            }.onFailure { selectionError = "Choose a local WAV with permission to read it." }
        }
    }
    // Scale text within the available phone width, keeping all touch targets
    // at least 48 dp and respecting the system font preference.
    val size = remember { eq.studio.size }
    val multiplier = when (size) {
        StudioSize.Tiny -> 0.90f
        StudioSize.Small -> 0.95f
        StudioSize.Normal -> 1f
        StudioSize.Large -> 1.10f
        StudioSize.Huge -> 1.20f
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val system = LocalDensity.current
        val density = remember(system, multiplier) { Density(system.density, system.fontScale * multiplier) }
        CompositionLocalProvider(LocalDensity provides density) {
        Box(Modifier.fillMaxWidth().fillMaxHeight().systemBarsPadding().imePadding()) {
            StudioPanel(eq.studio, on && receiver == null, palette.field.luminance() < 0.5f, true, version,
                update = change, poll = { ClarityLive.studio?.invoke(it) == true },
                status = {
                    when {
                        bitPerfect -> "Bit-perfect USB · Clarity is off"
                        receiver != null -> "Playing on $receiver · adjust Clarity there"
                        selectionError.isNotEmpty() -> selectionError
                        eq.studio.sidechain && ClarityLive.referenceEnded?.invoke() == true -> "Reference ended · silent sidechain"
                        eq.studio.sidechain -> ClarityLive.referenceStatus
                        else -> ""
                    }
                },
                choose = {
                    launcher.launch(arrayOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave"))
                }, close = close)
        }
        }
    }
}
