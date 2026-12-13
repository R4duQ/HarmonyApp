package com.harmony.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.model.AudioOutput
import com.harmony.core.model.CONNECT_USB_HOST
import com.harmony.core.model.OutputForm
import com.harmony.domain.playback.ConnectComputer
import com.harmony.domain.playback.ConnectState

/** What the "Play on" sheet can do. */
internal class PlayOnActions(
    val search: () -> Unit = {},
    val connect: (ConnectComputer) -> Unit = {},
    val pair: (ConnectComputer, String) -> Unit = { _, _ -> },
    val addByAddress: (String) -> Unit = {},
    val playHere: () -> Unit = {},
    val forget: (ConnectComputer) -> Unit = {},
    val dismissError: () -> Unit = {},
    /** Saves the Connect log for testing on devices (stage 9). */
    val saveDiagnostics: () -> Unit = {},
    /** After an unsure handoff (stage 10): play here, or leave things as they are. */
    val continueHere: () -> Unit = {},
    val dismissUnsure: () -> Unit = {},
    /** The computer's songs kept on this phone (stage 10). */
    val setCacheLimit: (Long) -> Unit = {},
    val emptyCache: () -> Unit = {},
    /** The phone link: a paired computer shows what plays here and steers it. */
    val setLinkEnabled: (Boolean) -> Unit = {},
)

internal object PlayOnTags {
    const val SHEET = "play_on_sheet"
    const val PHONE = "play_on_phone"
    const val SEARCH = "play_on_search"
    const val CODE = "play_on_code"
    const val PAIR = "play_on_pair"
    const val ADDRESS = "play_on_address"
    const val USB = "play_on_usb"
    const val ERROR = "play_on_error"
    const val DIAGNOSTICS = "play_on_diagnostics"
    const val UNSURE = "play_on_unsure"
    const val CONTINUE_HERE = "play_on_continue_here"
    const val LEAVE_IT = "play_on_leave_it"
    const val CACHE = "play_on_cache"
    const val CACHE_EMPTY = "play_on_cache_empty"
    const val LINK = "play_on_link"
    fun cacheLimit(bytes: Long) = "play_on_cache_${bytes / (1024 * 1024)}"
    fun computer(id: String) = "play_on_pc_$id"
    fun computerOverUsb(id: String) = "play_on_pc_usb_$id"
}

/**
 * Where the music plays: this phone (with the kind of device its output is,
 * as before) or a computer running Harmony for Windows (Harmony Connect).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayOnSheet(
    connect: ConnectState,
    /** The phone's own output, not the computer. */
    phoneOutput: AudioOutput,
    output: OutputChoice,
    actions: PlayOnActions,
    /** Where the Connect log was last saved (null: not saved yet). */
    diagnostics: String? = null,
    /** The phone link: switched on, and what it is doing. */
    linkEnabled: Boolean = true,
    link: com.harmony.domain.playback.PhoneLinkStatus = com.harmony.domain.playback.PhoneLinkStatus.Off,
) {
    LaunchedEffect(Unit) { actions.search() }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)
            .testTag(PlayOnTags.SHEET),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Play on", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Text(
                    "Play on a computer over USB or Wi-Fi. Control it here.",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                if (connect.searching) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                } else {
                    IconButton(onClick = actions.search, modifier = Modifier.testTag(PlayOnTags.SEARCH)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Search again")
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = connect.error != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Surface(
                color = colors.errorContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(top = 14.dp).fillMaxWidth().testTag(PlayOnTags.ERROR),
            ) {
                Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(connect.error.orEmpty(), color = colors.onErrorContainer, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = actions.dismissError) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = colors.onErrorContainer)
                    }
                }
            }
        }

        val unsure = connect.unsure
        AnimatedVisibility(
            visible = unsure != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val name = unsure?.computerName ?: "The computer"
            Surface(
                color = colors.tertiaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(top = 14.dp).fillMaxWidth().testTag(PlayOnTags.UNSURE),
            ) {
                Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
                    Text(
                        if (connect.active != null) {
                            "$name stopped answering just after it was told to play, so it may be playing there. This phone stays silent until you choose."
                        } else {
                            "$name didn't say it stopped, so it may still be playing. The music is paused on this phone."
                        },
                        color = colors.onTertiaryContainer,
                        fontSize = 13.sp,
                    )
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = actions.continueHere, modifier = Modifier.testTag(PlayOnTags.CONTINUE_HERE)) {
                            Text("Continue here")
                        }
                        TextButton(onClick = actions.dismissUnsure, modifier = Modifier.testTag(PlayOnTags.LEAVE_IT)) {
                            Text(if (connect.active != null) "Keep it there" else "Leave it", color = colors.onTertiaryContainer)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        val here = connect.active == null
        PlaceRow(
            icon = if (here) OutputIcons.forOutput(phoneOutput.type, output.form) else Icons.Rounded.PhoneAndroid,
            title = "This phone",
            subtitle = if (here) phoneOutput.label else "Bring the music back here, from where it is",
            selected = here,
            busy = false,
            onClick = { if (!here) actions.playHere() },
            modifier = Modifier.testTag(PlayOnTags.PHONE),
        )
        val pick = output.pick
        AnimatedVisibility(visible = here && pick != null) {
            Column(Modifier.padding(start = 64.dp, top = 6.dp)) {
                Text("What kind of device is it?", fontSize = 12.sp, color = colors.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !output.chosen,
                        onClick = { pick?.invoke(null) },
                        label = { Text("Automatic") },
                    )
                    OutputIcons.pickable(phoneOutput.type).forEach { form: OutputForm ->
                        FilterChip(
                            selected = output.chosen && output.form == form,
                            onClick = { pick?.invoke(form) },
                            label = { Text(form.label) },
                            leadingIcon = { Icon(OutputIcons.forForm(form), null, Modifier.size(18.dp)) },
                        )
                    }
                }
            }
        }

        // The phone link: playing here, a paired computer shows it and steers it.
        if (connect.computers.any { it.paired }) {
            LinkRow(linkEnabled, link, onEnabled = actions.setLinkEnabled)
        }

        Text(
            "COMPUTERS",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 22.dp, bottom = 8.dp),
        )
        if (connect.computers.isEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceVariant.copy(alpha = 0.5f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Wifi, null, tint = colors.onSurfaceVariant)
                Text(
                    if (connect.searching) "Looking over USB and Wi-Fi…"
                    else "Open Harmony on your PC. Connect a USB data cable or use the same Wi-Fi.",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        val asking = connect.needsCode
        connect.computers.forEach { pc ->
            // The cable and the Wi-Fi are separate rows for the same computer.
            val usb = pc.host == CONNECT_USB_HOST
            val active = connect.active?.id == pc.id && connect.active?.host == pc.host
            var menu by remember(pc.id, pc.host) { mutableStateOf(false) }
            Box {
                PlaceRow(
                    icon = if (usb) Icons.Rounded.Usb else Icons.Rounded.Computer,
                    title = pc.name,
                    subtitle = when {
                        active -> {
                            val route = if (connect.active?.host == CONNECT_USB_HOST) "USB" else "Wi-Fi"
                            "Playing here · $route" + (connect.remoteVolume?.let { v ->
                                " · Volume ${kotlin.math.round(v * 100f).toInt().coerceIn(0, 100)}%"
                            } ?: "")
                        }
                        connect.busyWith == pc.id -> "Connecting…"
                        pc.nearby && usb -> if (pc.paired) "USB cable" else "USB cable · needs its code once"
                        pc.nearby && pc.paired -> "On this Wi-Fi"
                        pc.nearby -> "On this Wi-Fi · needs its code once"
                        else -> "Not found right now"
                    },
                    selected = active,
                    busy = connect.busyWith == pc.id,
                    dim = !pc.nearby && !active,
                    onClick = { actions.connect(pc) },
                    onLongClick = if (pc.paired) ({ menu = true }) else null,
                    trailing = if (pc.paired && !active) ({
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for ${pc.name}") }
                    }) else null,
                    modifier = Modifier.padding(bottom = 8.dp).testTag(if (usb) PlayOnTags.computerOverUsb(pc.id) else PlayOnTags.computer(pc.id)),
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Forget this computer") }, onClick = { menu = false; actions.forget(pc) })
                }
            }
            // Its code, asked for right under it.
            AnimatedVisibility(
                visible = asking?.id == pc.id,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                CodeEntry(pc, busy = connect.busyWith == pc.id, onPair = { actions.pair(pc, it) }, onCancel = actions.dismissError)
            }
        }
        if (asking != null && connect.computers.none { it.id == asking.id }) {
            CodeEntry(asking, busy = connect.busyWith == asking.id, onPair = { actions.pair(asking, it) }, onCancel = actions.dismissError)
        }

        if (asking == null) {
            if (connect.active == null && connect.computers.none { it.nearby && it.host == CONNECT_USB_HOST }) {
                TextButton(
                    onClick = { actions.addByAddress(CONNECT_USB_HOST) },
                    enabled = connect.busyWith == null,
                    modifier = Modifier.testTag(PlayOnTags.USB),
                ) { Text("Connect by USB") }
            }
            AddByAddress(busy = connect.busyWith != null && connect.computers.none { it.id == connect.busyWith }, onAdd = actions.addByAddress)
        }

        val cache = connect.phoneCache
        if (cache != null && (cache.usedBytes > 0 || connect.computers.any { it.paired })) {
            PhoneCacheCard(cache, onLimit = actions.setCacheLimit, onEmpty = actions.emptyCache)
        }

        // For testing on devices: what Connect did, with its timings, to send along with a report.
        TextButton(onClick = actions.saveDiagnostics, modifier = Modifier.padding(top = 12.dp).testTag(PlayOnTags.DIAGNOSTICS)) {
            Text("Save diagnostics", fontSize = 13.sp)
        }
        if (diagnostics != null) {
            Text("Saved to $diagnostics. Share it from the Files app.", fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
    }
}

/**
 * "Show on your computer": while this phone plays, a paired computer shows
 * what it plays and can play, pause and skip it. On by default; the line
 * under it says where it is shown, or that it's looking.
 */
@Composable
private fun LinkRow(enabled: Boolean, link: com.harmony.domain.playback.PhoneLinkStatus, onEnabled: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val linked = link as? com.harmony.domain.playback.PhoneLinkStatus.Linked
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Switch) { onEnabled(!enabled) }
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag(PlayOnTags.LINK),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Computer, contentDescription = null, tint = if (linked != null) colors.primary else colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text("Show on your computer", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            Text(
                when {
                    !enabled -> "Your computer can show what plays here and play, pause or skip it."
                    linked != null -> "Shown on ${linked.computer}. It can play, pause, skip and change the queue."
                    link == com.harmony.domain.playback.PhoneLinkStatus.Searching -> "Looking for your computer over USB and Wi-Fi…"
                    else -> "When music plays here, your computer shows it."
                },
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
            )
        }
        androidx.compose.material3.Switch(checked = enabled, onCheckedChange = null)
    }
}

/** The computer's songs kept on this phone: how much, the limit, and emptying it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneCacheCard(cache: com.harmony.domain.playback.PhoneCache, onLimit: (Long) -> Unit, onEmpty: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .padding(top = 18.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(PlayOnTags.CACHE),
    ) {
        Text("Songs from your computers", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Text(
            "The one playing and the next few are kept here whole, so they play without waiting on the Wi-Fi. " +
                "${sizeLabel(cache.usedBytes)} used of ${sizeLabel(cache.limitBytes)} (never more than a tenth of the free space).",
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
            cache.choices.forEach { bytes ->
                FilterChip(
                    selected = bytes == cache.limitBytes,
                    onClick = { onLimit(bytes) },
                    label = { Text(sizeLabel(bytes)) },
                    modifier = Modifier.testTag(PlayOnTags.cacheLimit(bytes)),
                )
            }
            TextButton(onClick = onEmpty, enabled = cache.usedBytes > 0, modifier = Modifier.testTag(PlayOnTags.CACHE_EMPTY)) {
                Text("Empty")
            }
        }
    }
}

/** 512 MB, 1 GB, 1.5 GB… */
internal fun sizeLabel(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return when {
        mb < 1024 -> "${mb.toLong()} MB"
        mb % 1024 == 0.0 -> "${(mb / 1024).toLong()} GB"
        else -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dim: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (selected) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.45f), label = "place-fill")
    val ink = if (selected) colors.onPrimaryContainer else colors.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(fill)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (selected) colors.primary else colors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) colors.onPrimary else colors.onSurfaceVariant.copy(alpha = if (dim) 0.5f else 1f),
                modifier = Modifier.size(22.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink.copy(alpha = if (dim) 0.6f else 1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, color = if (selected) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant, maxLines = 2)
        }
        when {
            busy -> CircularProgressIndicator(Modifier.padding(horizontal = 10.dp).size(20.dp), strokeWidth = 2.dp)
            selected -> Icon(Icons.Rounded.Check, contentDescription = "Current", tint = colors.primary, modifier = Modifier.padding(horizontal = 10.dp))
            trailing != null -> trailing()
        }
    }
}

@Composable
private fun CodeEntry(computer: ConnectComputer, busy: Boolean, onPair: (String) -> Unit, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var code by rememberSaveable(computer.id) { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.secondaryContainer,
        border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.25f)),
        modifier = Modifier.padding(bottom = 10.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("Pair with ${computer.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = colors.onSecondaryContainer)
            Text(
                "Type the 4-digit code shown on the computer, in Harmony → Connect. Only needed once.",
                fontSize = 13.sp,
                color = colors.onSecondaryContainer.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter(Char::isDigit).take(4) },
                    singleLine = true,
                    placeholder = { Text("0000") },
                    textStyle = MaterialTheme.typography.titleLarge.copy(letterSpacing = 8.sp, fontWeight = FontWeight.Bold),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (code.length == 4 && !busy) onPair(code) }),
                    modifier = Modifier.width(150.dp).testTag(PlayOnTags.CODE),
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Cancel") }
                Button(onClick = { onPair(code) }, enabled = code.length == 4 && !busy, modifier = Modifier.testTag(PlayOnTags.PAIR)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                    else Text("Pair")
                }
            }
        }
    }
}

@Composable
private fun AddByAddress(busy: Boolean, onAdd: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    if (!open) {
        TextButton(onClick = { open = true }, modifier = Modifier.padding(top = 4.dp)) {
            Text("Not listed? Add it by its address")
        }
        return
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = address,
            onValueChange = { address = it.trim() },
            singleLine = true,
            label = { Text("Computer's address") },
            placeholder = { Text("192.168.1.20") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (address.isNotBlank()) onAdd(address) }),
            modifier = Modifier.weight(1f).testTag(PlayOnTags.ADDRESS),
        )
        Spacer(Modifier.width(10.dp))
        Button(onClick = { onAdd(address) }, enabled = address.isNotBlank() && !busy) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            else Text("Add")
        }
    }
}
