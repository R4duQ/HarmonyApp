package com.harmony.feature.downloads.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.harmony.core.ui.room.RoomButton
import com.harmony.core.ui.room.RoomButtonKind
import com.harmony.core.ui.room.RoomTopBar
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.feature.downloads.R
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.SoulseekConnectionState
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.ui.boxed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Soulseek session, as this page needs it. */
interface SoulseekAccess {
    val connection: StateFlow<SoulseekConnectionState>
    fun savedUsername(): String
    suspend fun connect(username: String, password: String)
    suspend fun disconnect()
}

class RealSoulseekAccess @Inject constructor(private val client: SoulseekClient) : SoulseekAccess {
    override val connection: StateFlow<SoulseekConnectionState> = client.connectionState
    override fun savedUsername(): String = client.savedUsername()
    override suspend fun connect(username: String, password: String) = client.connect(username, password)
    override suspend fun disconnect() = client.disconnect()
}

data class SoulseekAccountState(
    val username: String = "",
    val password: String = "",
    val connection: SoulseekConnectionState = SoulseekConnectionState(),
    /** Why the last sign-in failed, when the session itself did not say. */
    val error: String? = null,
) {
    val connected: Boolean get() = connection.status == SoulseekConnectionStatus.CONNECTED
    val connecting: Boolean get() = connection.status == SoulseekConnectionStatus.CONNECTING
    val canSignIn: Boolean get() = username.isNotBlank() && password.isNotBlank() && !connecting
    val problem: String?
        get() = when {
            connected || connecting -> null
            connection.status == SoulseekConnectionStatus.ERROR -> connection.message.ifBlank { error }
            else -> error
        }
}

data class SoulseekAccountActions(
    val onUsername: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onSignOut: () -> Unit = {},
)

/**
 * Settings › Adding music › Soulseek account: sign in, or see who is
 * signed in and sign out. The name is kept, the password never is.
 */
@HiltViewModel
class SoulseekAccountViewModel internal constructor(
    private val access: SoulseekAccess,
    scope: CoroutineScope?,
) : ViewModel() {
    @Inject constructor(access: RealSoulseekAccess) : this(access, null)

    private val work: CoroutineScope = scope ?: viewModelScope
    private val form = MutableStateFlow(SoulseekAccountState(username = access.savedUsername()))

    val state: StateFlow<SoulseekAccountState> = combine(form, access.connection) { f, c -> f.copy(connection = c) }
        .stateIn(work, SharingStarted.Eagerly, form.value.copy(connection = access.connection.value))

    fun setUsername(value: String) = form.update { it.copy(username = value, error = null) }

    fun setPassword(value: String) = form.update { it.copy(password = value, error = null) }

    fun signIn() {
        val now = state.value
        if (!now.canSignIn) return
        work.launch {
            try {
                access.connect(now.username.trim(), now.password)
                form.update { it.copy(password = "", error = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                form.update { it.copy(error = e.message ?: "Soulseek did not answer.") }
            }
        }
    }

    fun signOut() {
        work.launch {
            access.disconnect()
            form.update { it.copy(password = "", error = null) }
        }
    }
}

@Composable
fun SoulseekAccountScreen(onBack: () -> Unit, viewModel: SoulseekAccountViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Room.ground).verticalScroll(rememberScrollState())) {
        RoomTopBar(stringResource(R.string.adding_soulseek), onBack = onBack)
        SoulseekAccountContent(
            state,
            SoulseekAccountActions(viewModel::setUsername, viewModel::setPassword, viewModel::signIn, viewModel::signOut),
        )
    }
}

/** The page under its top bar (Figma "DL · Setări · Cont Soulseek"). */
@Composable
fun SoulseekAccountContent(state: SoulseekAccountState, actions: SoulseekAccountActions, modifier: Modifier = Modifier) {
    val r = Room
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)) {
        Text(stringResource(R.string.slsk_account_intro), style = RoomType.bodySmall.boxed(), color = r.muted)
        Spacer(Modifier.height(20.dp))
        if (state.connected) {
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape).background(r.surface).border(1.dp, r.line, shape).padding(17.dp)
                    .semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = r.moss, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.slsk_account_connected, state.connection.username.ifBlank { state.username }),
                        style = RoomType.label.boxed(), color = r.ink,
                    )
                    Text(stringResource(R.string.slsk_account_connected_body), style = RoomType.bodySmall.boxed(), color = r.muted)
                }
            }
            Spacer(Modifier.height(20.dp))
            RoomButton(stringResource(R.string.slsk_sign_out), actions.onSignOut, kind = RoomButtonKind.Tonal)
        } else {
            Field(stringResource(R.string.slsk_username), state.username, actions.onUsername, enabled = !state.connecting)
            Spacer(Modifier.height(16.dp))
            Field(stringResource(R.string.slsk_password), state.password, actions.onPassword, enabled = !state.connecting, secret = true)
            state.problem?.let { problem ->
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = r.wine, modifier = Modifier.size(18.dp))
                    Text(problem, style = RoomType.bodySmall.boxed(), color = r.wine)
                }
            }
            Spacer(Modifier.height(20.dp))
            RoomButton(
                stringResource(R.string.slsk_sign_in), actions.onSignIn, prominent = true, fillWidth = true,
                enabled = state.canSignIn, loading = state.connecting,
            )
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.slsk_account_note), style = RoomType.bodySmall.boxed(), color = r.muted)
        }
    }
}

/** Figma TextField: 56 dp, the label above the value inside the box. */
@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, enabled: Boolean, secret: Boolean = false) {
    val r = Room
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    BasicTextField(
        value, onChange,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        enabled = enabled,
        singleLine = true,
        textStyle = RoomType.body.copy(fontSize = 16.sp, lineHeight = 24.sp, color = r.ink).boxed(),
        cursorBrush = SolidColor(r.ink),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
            imeAction = if (secret) ImeAction.Done else ImeAction.Next,
            autoCorrectEnabled = false,
        ),
        decorationBox = { inner ->
            Column(
                // At least 56 dp, as in Figma; larger text grows it rather than cutting the value off.
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).background(r.surface)
                    .border(1.dp, if (focused) r.ink else r.outline, shape).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(label, style = RoomType.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp).boxed(), color = r.muted)
                inner()
            }
        },
    )
}
