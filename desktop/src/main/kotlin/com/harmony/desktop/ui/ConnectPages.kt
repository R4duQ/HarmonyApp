package com.harmony.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.remote.PhoneLink
import com.harmony.desktop.DesktopApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/*
 * Connect (Figma "Connect", "Pair phone"): where the music plays, the phone
 * that's linked, and pairing a new one with the code. Under the two cards,
 * the rest of Connect: the shared queue, the songs kept from the phone, the
 * songs sent to phones and the phones allowed to play here.
 */

private val CardPad = PaddingValues(start = 28.dp, end = 30.dp, top = 33.dp, bottom = 41.dp)

/** The two cards side by side: [left] (two thirds) and the linked phone. */
@Composable
private fun ConnectCards(app: DesktopApp, onOpenPhoneLibrary: () -> Unit, left: @Composable () -> Unit) {
    Row(Modifier.padding(top = 33.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        SurfaceCard(Modifier.weight(678f).fillMaxHeight().heightIn(min = 445.dp), padding = CardPad) { left() }
        LinkedCard(app, onOpenPhoneLibrary, Modifier.weight(434f).fillMaxHeight())
    }
}

/** The linked phone (or the one last paired), on the featured colour. */
@Composable
private fun LinkedCard(app: DesktopApp, onOpenPhoneLibrary: () -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val phone by app.player.phone.collectAsState()
    val link by app.connect.link.collectAsState()
    val state by app.connect.state.collectAsState()
    val linked by app.remote.phone.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val name = phone ?: linked?.phoneName ?: state.phones.values.lastOrNull()
    SurfaceCard(modifier.testTag("linked_card"), color = c.accentSoft, padding = PaddingValues(start = 27.dp, end = 27.dp, top = 34.dp, bottom = 43.dp)) {
        Mono(if (phone != null || linked != null) "Linked device" else "Paired device", c.accent)
        Text(
            name ?: "No phone yet", fontSize = 43.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 30.dp),
        )
        Text(
            when {
                phone != null && link is PhoneLink.Reconnecting -> "Reconnecting…"
                phone != null -> "Playing on this computer"
                linked != null -> "Playing on the phone"
                name != null -> "Paired · not playing now"
                else -> "Pair a phone to play its music here"
            },
            fontSize = 17.sp, color = c.muted, modifier = Modifier.padding(top = 14.dp),
        )
        Spacer(Modifier.height(52.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabelValue("Shared queue", if (settings.sharedQueue) "On" else "Off", Modifier.weight(1f), valueSize = 20.sp, valueWeight = FontWeight.Normal)
            HarmonySwitch(settings.sharedQueue, { app.setSharedQueue(it) }, Modifier.testTag("shared_queue"))
        }
        HLine(Modifier.padding(top = 18.dp), color = c.ink.copy(alpha = 0.12f))
        Spacer(Modifier.weight(1f).heightIn(min = 40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Phone library", onOpenPhoneLibrary, tag = "linked_library")
            if (phone != null) PillButton("Stop", { app.connect.stopPhone() }, kind = PillKind.Surface, tag = "linked_stop")
        }
    }
}

/** A device to play on: its name, what it is, and SELECTED or AVAILABLE. */
@Composable
private fun PlayOnRow(name: String, detail: String, status: String, selected: Boolean, tag: String) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 18.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 1.dp)) {
            Text(name, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 15.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        Mono(status, if (selected) c.accent else c.muted, Modifier.padding(start = 16.dp, end = 66.dp))
    }
    HLine()
}

/** Connect (Figma "Connect"). */
@Composable
fun ConnectPage(app: DesktopApp, onOpenPhoneLibrary: () -> Unit, onPair: () -> Unit) {
    val c = LocalHarmonyColors.current
    val state by app.connect.state.collectAsState()
    val phone by app.player.phone.collectAsState()
    val link by app.connect.link.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val reconnecting = link is PhoneLink.Reconnecting
    val outputName = settings.outputDevice?.let { shortOutput(it) } ?: "Speakers"
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { app.connect.refresh() } }
    ScrollPage(Modifier.testTag("connect_page")) {
        PageTop("Devices", "Connect") {
            // For testing and reports: what Connect, the shared queue and transfers did, with timings.
            PillButton("Open log folder", { runCatching { java.awt.Desktop.getDesktop().open(com.harmony.desktop.AppDirs.logs) } }, kind = PillKind.Surface, height = 40.dp)
        }
        ConnectCards(app, onOpenPhoneLibrary) {
            Mono("Harmony Connect", c.accent)
            Text("Play on", fontSize = 43.sp, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
            PlayOnRow("This computer", "Windows · $outputName", if (phone == null) "Selected" else "Available", phone == null, "connect_this")
            val names = (listOfNotNull(phone) + state.phones.values).distinct()
            val routes by app.connect.usbRoutes.collectAsState()
            val onCable = app.usb?.phones?.collectAsState()?.value.orEmpty().filter { it.ready }
            names.forEachIndexed { i, name ->
                val playing = name == phone
                // Which way this phone reaches the computer: the USB cable or the Wi-Fi.
                val tokens = state.phones.filterValues { it == name }.keys
                val viaUsb = tokens.any { routes[it] == true }
                val cable = onCable.any { com.harmony.desktop.connect.UsbBridge.sameDevice(it.model, name) }
                PlayOnRow(
                    name,
                    when {
                        playing && reconnecting -> "Android · Reconnecting…"
                        playing -> "Android · Playing here now · " + if (viaUsb) "USB cable" else "Wi-Fi"
                        cable -> "Android · Paired · USB cable"
                        else -> "Android · Paired"
                    },
                    when {
                        playing && reconnecting -> "Reconnecting"
                        playing -> "Selected"
                        else -> "Available"
                    },
                    playing, "connect_phone_$i",
                )
            }
            if (names.isEmpty()) Text("No phone paired yet.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 22.dp))
            UsbStatus(app)
            Spacer(Modifier.weight(1f).heightIn(min = 40.dp))
            PillButton("Pair a phone", onPair, kind = PillKind.Tonal, tag = "connect_pair")
        }
        state.error?.let { Text(it, fontSize = 14.sp, color = Accent.Pink, modifier = Modifier.padding(top = 18.dp)) }
        ConnectExtras(app)
    }
}

/** Pair a phone (Figma "Pair phone"): the code to type in Play on, on the phone. */
@Composable
fun PairPage(app: DesktopApp, onBack: () -> Unit, onOpenPhoneLibrary: () -> Unit) {
    val c = LocalHarmonyColors.current
    val state by app.connect.state.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    // The code changes once a phone uses it; the host refreshes this state when that happens.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { app.connect.refresh() } }
    ScrollPage(Modifier.testTag("pair_page")) {
        PageTop("Devices", "Pair a phone")
        ConnectCards(app, onOpenPhoneLibrary) {
            Mono("Harmony Connect", c.accent)
            Text("Pair a phone", fontSize = 43.sp, fontWeight = FontWeight.Bold, color = c.ink, modifier = Modifier.padding(top = 24.dp))
            Text("Enter this code in Play on on your phone.", fontSize = 18.sp, color = c.muted, modifier = Modifier.padding(top = 20.dp))
            Text(
                state.code, fontFamily = Bitcount, fontSize = 88.sp, color = c.accent, letterSpacing = 2.sp,
                modifier = Modifier.padding(top = 30.dp).testTag("pair_code"),
            )
            Spacer(Modifier.weight(1f).heightIn(min = 32.dp))
            PillButton("Back to Connect", onBack, kind = PillKind.Tonal, tag = "pair_back")
        }
        SurfaceCard(Modifier.padding(top = 24.dp).fillMaxWidth(), padding = PaddingValues(28.dp)) {
            Mono("On your phone", c.accent)
            Text(
                "Use a USB data cable with USB debugging allowed, or the same Wi-Fi. On your phone, open Play on, choose ${settings.pcName} and enter the code once.",
                fontSize = 15.sp, color = c.ink, modifier = Modifier.padding(top = 12.dp),
            )
            Text("If Windows asks whether Harmony may use the network, allow it on private networks.", fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 8.dp))
            if (state.addresses.isNotEmpty()) Mono(
                "This computer  " + state.addresses.joinToString("  ") { "$it:${state.port}" },
                modifier = Modifier.padding(top = 14.dp),
            )
            state.error?.let { Text(it, fontSize = 14.sp, color = Accent.Pink, modifier = Modifier.padding(top = 10.dp)) }
        }
    }
}


/** The rest of Connect, under the cards, in the same style. */
@Composable
private fun ConnectExtras(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val state by app.connect.state.collectAsState()
    val phone by app.player.phone.collectAsState()
    val link by app.connect.link.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    SectionTitle("More for Connect", Modifier.padding(top = 56.dp, bottom = 22.dp))
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        SurfaceCard(Modifier.weight(1f).fillMaxHeight(), padding = PaddingValues(28.dp)) {
            Mono("Phones allowed to play here", c.accent)
            if (state.phones.isEmpty()) Text("None yet.", fontSize = 15.sp, color = c.muted, modifier = Modifier.padding(top = 16.dp))
            state.phones.entries.forEachIndexed { i, (token, name) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (name == phone) Mono(if (link is PhoneLink.Reconnecting) "Reconnecting" else "Playing", if (link is PhoneLink.Reconnecting) Accent.Amber else c.accent, Modifier.padding(end = 14.dp))
                    PillButton("Forget", { app.connect.forget(token) }, kind = PillKind.Surface, height = 36.dp, tag = "forget_$i")
                }
                HLine()
            }
        }
        SurfaceCard(Modifier.weight(1f).fillMaxHeight(), padding = PaddingValues(28.dp)) {
            Mono("Crossfade", c.accent)
            Text(
                "Songs fade into each other over the last seconds, when the next one is already decoded. A phone playing here uses its own setting.",
                fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 12.dp),
            )
            Segments(listOf(0, 2, 4, 6, 8, 12), settings.crossfadeSeconds, { if (it == 0) "Off" else "$it s" }, { "crossfade_$it" }, { app.setCrossfade(it) }, Modifier.padding(top = 18.dp))
        }
    }
    app.cache?.let { cache -> CacheCard(cache, settings.cacheLimitGb, app::setCacheLimit) }
    SentToPhonesCard(app, Modifier.padding(top = 24.dp).fillMaxWidth())
    Spacer(Modifier.height(44.dp))
}

/**
 * The phone's songs kept on this computer (Universal Queue cache): how much
 * they take, the most they may take, and a way to empty it.
 */
@Composable
private fun CacheCard(cache: com.harmony.core.remote.cache.MediaCache, limitGb: Int, setLimit: (Int) -> Unit) {
    val c = LocalHarmonyColors.current
    val scope = rememberCoroutineScope()
    var used by remember(cache) { mutableLongStateOf(0L) }
    var clearing by remember(cache) { mutableStateOf(false) }
    LaunchedEffect(cache) {
        while (true) {
            used = withContext(Dispatchers.IO) { cache.usage() }
            delay(2_000)
        }
    }
    SurfaceCard(Modifier.padding(top = 24.dp).fillMaxWidth(), padding = PaddingValues(28.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Mono("Songs kept from the phone", c.accent)
                Text(
                    "The song playing and the next few are fetched whole, in their original quality, so they play without waiting on the Wi-Fi and carry on if it drops. Kept apart from your library; the oldest go when the limit is reached (never more than a tenth of the free space).",
                    fontSize = 14.sp, color = c.muted, modifier = Modifier.padding(top = 12.dp, end = 24.dp),
                )
            }
            LabelValue("Used", "%.1f GB".format(Locale.ROOT, used / 1_073_741_824.0), valueSize = 22.sp, valueWeight = FontWeight.Normal, modifier = Modifier.testTag("cache_used"))
        }
        Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Segments(listOf(1, 2, 5, 10, 20), limitGb, { "$it GB" }, { "cache_limit_$it" }, setLimit)
            Spacer(Modifier.weight(1f))
            PillButton(
                "Empty",
                {
                    if (!clearing) {
                        clearing = true
                        scope.launch {
                            try {
                                used = withContext(Dispatchers.IO) {
                                    cache.clear()
                                    cache.usage()
                                }
                            } finally {
                                clearing = false
                            }
                        }
                    }
                },
                kind = PillKind.Surface,
                enabled = !clearing,
                height = 36.dp,
                tag = "cache_clear",
            )
        }
    }
}

/** Phones on the USB cable (adb): connected, or waiting for "Allow USB debugging" on the phone. */
@Composable
private fun UsbStatus(app: DesktopApp) {
    val usb = app.usb ?: return
    if (!usb.available) return
    val c = LocalHarmonyColors.current
    val phones by usb.phones.collectAsState()
    val connected = phones.firstOrNull { it.connected }
    val line = when {
        connected?.compatibility == true -> "USB · ${connected.model} · audio connected by cable"
        connected != null -> "USB · ${connected.model} connected by cable"
        phones.any { it.ready } -> "USB · Phone detected. Checking the connection in both directions…"
        phones.isNotEmpty() -> "USB · On the phone, tap Allow for USB debugging from this computer"
        else -> "USB · Plug in a phone with USB debugging on to connect without Wi-Fi"
    }
    Text(line, fontSize = 14.sp, color = if (connected != null) c.accent else c.muted, modifier = Modifier.padding(top = 18.dp).testTag("connect_usb"))
}
