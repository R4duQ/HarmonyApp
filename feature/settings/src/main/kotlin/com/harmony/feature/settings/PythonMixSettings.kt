package com.harmony.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import javax.net.ssl.SSLException

@Composable
internal fun PythonMixSettings(
    paired: OnlineMixServer?,
    bitrate: Int,
    onPair: (OnlineMixServer?) -> Unit,
    onBitrate: (Int) -> Unit,
    phoneFolder: String? = null,
    onPhoneFolder: (String?) -> Unit = {},
) {
    PhoneMixFolderSetting(phoneFolder, onPhoneFolder)
    var editing by remember { mutableStateOf(false) }
    if (phoneFolder == null) {
        SettingLink(
            stringResource(R.string.settings_python_server),
            when {
                paired == null -> stringResource(R.string.settings_python_missing)
                paired.isOnThisDevice -> stringResource(R.string.settings_python_on_phone)
                else -> paired.address
            },
            { editing = !editing },
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                modifier = Modifier.rotate(if (editing) 90f else 0f), tint = Room.muted,
            )
        }
        if (editing) PairingForm(paired, onPair) { editing = false }
    }
    SettingChoice(
        stringResource(R.string.settings_python_quality), null,
        listOf("256 kbps", "320 kbps"), if (bitrate == 320) 1 else 0,
    ) { onBitrate(if (it == 0) 256 else 320) }
}

@Composable
private fun PhoneMixFolderSetting(folder: String?, onFolder: (String?) -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            error = true
            if (uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(uri)) {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    onFolder(uri.toString())
                    error = false
                } catch (_: SecurityException) {
                    // The picker may return a directory that grants access for this session only.
                }
            }
        }
    }
    val name = remember(folder) {
        folder?.let {
            runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(it)).substringAfter(':').substringAfterLast('/') }
                .getOrNull()?.takeIf(String::isNotBlank)
        }
    }
    SettingLink(
        stringResource(R.string.settings_python_folder),
        name ?: stringResource(R.string.settings_python_folder_pick),
        { pick.launch(folder?.let(Uri::parse)) },
    ) {
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Room.muted)
    }
    if (error) {
        Text(stringResource(R.string.settings_python_folder_error), Modifier.padding(horizontal = 16.dp), color = Room.wine)
    }
    if (folder != null) {
        RoomButton(
            stringResource(R.string.settings_python_folder_remove), { onFolder(null) },
            kind = RoomButtonKind.Text,
        )
    }
}

@Composable
private fun PairingForm(paired: OnlineMixServer?, onPair: (OnlineMixServer?) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val server = remember(input, paired) { if (input.isBlank()) paired else OnlineMixServer.parse(input) }
    val invalid = input.isNotEmpty() && server == null
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.settings_python_instructions), style = RoomType.bodySmall, color = Room.muted)
        OutlinedTextField(
            value = input,
            onValueChange = { input = it.filterNot(Char::isWhitespace).take(256); error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.settings_python_code)) },
            singleLine = true,
            enabled = !checking,
            isError = invalid || error != null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        if (input.isNotEmpty() && server != null) Text(server.address, style = RoomType.bodySmall, color = Room.ink)
        val message = if (invalid) R.string.settings_python_invalid else error
        message?.let { Text(stringResource(it), style = RoomType.bodySmall, color = Room.wine) }
        RoomButton(
            text = stringResource(if (checking) R.string.settings_python_checking else R.string.settings_python_pair),
            fillWidth = true,
            loading = checking,
            enabled = !checking && server != null,
            onClick = {
                if (server != null) scope.launch {
                    checking = true
                    error = withContext(Dispatchers.IO) { checkMixServer(server) }
                    checking = false
                    if (error == null) {
                        onPair(server)
                        close()
                    }
                }
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RoomButton(stringResource(android.R.string.cancel), close, kind = RoomButtonKind.Text)
            if (paired != null) {
                RoomButton(
                    stringResource(R.string.settings_python_forget), { onPair(null); close() },
                    kind = RoomButtonKind.Text, enabled = !checking,
                )
            }
        }
    }
}

/** Pair only with an authenticated v1 server that has at least one playable recording. */
internal fun checkMixServer(server: OnlineMixServer): Int? {
    val connection = server.open("/v1/status")
    return try {
        when (connection.responseCode) {
            200 -> {
                val status = JSONObject(OnlineMixServer.readReply(connection))
                when {
                    status.optInt("version") != 1 -> R.string.settings_python_invalid
                    status.optInt("songs") < 1 -> R.string.settings_python_empty
                    else -> null
                }
            }
            401, 403 -> R.string.settings_python_invalid
            else -> R.string.settings_python_unreachable
        }
    } catch (_: SSLException) {
        R.string.settings_python_invalid
    } catch (_: JSONException) {
        R.string.settings_python_invalid
    } catch (_: IOException) {
        R.string.settings_python_unreachable
    } finally {
        connection.disconnect()
    }
}
