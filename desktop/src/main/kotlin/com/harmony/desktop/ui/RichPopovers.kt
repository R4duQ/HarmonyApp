package com.harmony.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.SleepTimer
import com.harmony.core.model.Parametric
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.roundToInt

/** The volume ceiling the user set (Volume and sound, "Safety limit"), 0–1. */
fun DesktopApp.safetyLimit(): Float = user.current.int("safetyLimit", 100) / 100f

/** Sets the volume, never above the safety limit. */
fun DesktopApp.setVolumeLimited(v: Float) = setVolume((v.coerceAtMost(safetyLimit()) * 100).roundToInt() / 100f)

/** Louder or quieter by [step], here or on the phone shown. */
fun DesktopApp.changeVolume(step: Float) {
    if (deck.nowPlaying.value?.onPhone == true) setPhoneVolume((deck.phoneVolume.value ?: return) + step) else setVolumeLimited(settingsFlow.value.volume + step)
}

/**
 * What opens over the window from the player: the signal path, volume and
 * sound, the More menu, the toast, and covers flying to the queue. A click
 * outside a popover closes it.
 */
@Composable
fun BoxScope.PlayerOverlay(
    app: DesktopApp,
    loader: ImageLoader,
    popover: PlayerPopover?,
    onClose: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenDeviceSetup: () -> Unit,
    onOpenConnect: () -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onFileInfo: () -> Unit,
) {
    val fx = LocalPlayerFx.current
    val density = LocalDensity.current
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.matchParentSize().onSizeChanged { rootSize = it })
    if (popover != null) {
        Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose))
        val bottom = with(density) { (rootSize.height - fx.playerTop).toDp() } + 10.dp
        // The room between the title bar (52) and the player: a popover taller than
        // that (a short window) scrolls instead of going under the title bar.
        val room = (with(density) { fx.playerTop.toDp() } - 52.dp - 20.dp).coerceAtLeast(240.dp)
        val open = remember(popover) { Animatable(0f) }
        LaunchedEffect(popover) { open.animateTo(1.4f, tween(1400, easing = LinearEasing)) }
        val t = open.value
        when (popover) {
            PlayerPopover.SIGNAL -> {
                val right = with(density) { (rootSize.width - fx.signalAnchor.right).toDp() } - 140.dp
                SignalPathPanel(app, t, onClose, onOpenSoundStudio, Modifier.align(Alignment.BottomEnd).padding(end = right.coerceAtLeast(16.dp), bottom = bottom).heightIn(max = room))
            }
            PlayerPopover.VOLUME -> VolumePanel(app, t, onClose, onOpenSoundStudio, onOpenDeviceSetup, onOpenConnect, Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom).heightIn(max = room))
            PlayerPopover.MORE -> {
                val right = with(density) { (rootSize.width - fx.moreAnchor.right).toDp() }
                MoreMenu(app, t, onClose, onOpenAlbum, onOpenArtist, onFileInfo, Modifier.align(Alignment.BottomEnd).padding(end = right.coerceAtLeast(8.dp), bottom = bottom).heightIn(max = room))
            }
        }
    }
    ToastLayer(fx, Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = with(density) { (rootSize.height - fx.playerTop).toDp() }.coerceAtLeast(0.dp) + 14.dp))
    FlightLayer(fx, loader)
}

/** The popover's card: surface, the hairline, radius 12, a deep soft shadow. */
@Composable
private fun Panel(width: Dp, t: Float, modifier: Modifier, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    Column(
        modifier
            .popIn(t)
            .width(width)
            .richShadow(c, 28.dp, RoundedCornerShape(12.dp), 0.12f)
            .clip(RoundedCornerShape(12.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(12.dp))
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .testTag(tag)
            .verticalScroll(rememberScrollState())
            .padding(17.dp),
        content = content,
    )
}

/** One stage of the sound: its light on the line, a tile, the name and two lines. */
private data class Stage(val icon: ImageVector, val title: String, val line1: String, val line2: String, val q: SignalQuality)

/** Figma "Signal path": every stage the sound passes, from the file to the speakers. */
@Composable
private fun SignalPathPanel(app: DesktopApp, t: Float, onClose: () -> Unit, onOpenSoundStudio: () -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val eq = settings.eq
    val track = app.currentTrack(np)
    val engine = app.engine
    val q = signalQuality(track, np, eq, engine)
    val sourceQ = signalQuality(track, np, eq.copy(enabled = false, leveling = false))
    val stages = buildList {
        val where = when {
            np?.onPhone == true -> "${np?.fromPhone ?: "Phone"} · plays there"
            np?.fromPhone != null -> "${np?.fromPhone} · Harmony Connect"
            track != null -> "This computer · " + (settings.folders.firstOrNull { track.path.startsWith(it) } ?: File(track.path).parent ?: "")
            else -> "Nothing playing"
        }
        add(Stage(RichIcons.File, "Source", formatLong(track, np), where, sourceQ))
        val rate = sourceRate(track, np)
        if (rate != null && rate != engine.sampleRate) {
            add(Stage(RichIcons.Wave, "Sample rate conversion", "${sampleRateLabel(rate)} → ${sampleRateLabel(engine.sampleRate)}", "Once, by Harmony · output rate in Device setup", SignalQuality.HIGH))
        }
        val bits = sourceBits(track, np)
        val outBits = engine.outputBits
        if (bits != null && outBits != null && outBits < bits) add(Stage(RichIcons.Wave, "Bit depth", "$bits-bit → $outBits-bit", "This sound card takes $outBits-bit only", SignalQuality.HIGH))
        if (eq.enabled && eq.peqOn && eq.peq.any { it.on && it.gainDb != 0f }) {
            val n = eq.peq.count { it.on }
            add(Stage(RichIcons.Eq, "Parametric EQ", "$n bands · preset “${user.pref("peqPreset", "Custom")}”", "Harmony Sound studio", SignalQuality.ENHANCED))
        }
        if (eq.enabled && eq.winampGainsDb.any { it != 0f }) add(Stage(RichIcons.Eq, "Graphic EQ", "10 bands · preamp ${db(eq.winampPreampDb)}", "Harmony Sound studio", SignalQuality.ENHANCED))
        if (eq.enabled && (eq.bassDb != 0f || eq.trebleDb != 0f)) add(Stage(RichIcons.Sparkles, "Tone", "Bass ${db(eq.bassDb)} · treble ${db(eq.trebleDb)}", "Harmony Sound studio", SignalQuality.ENHANCED))
        if (eq.enabled && eq.clarity && np?.onPhone != true) {
            val label = when {
                engine.bypass || com.harmony.core.model.StudioSession.bypassed -> "Session bypassed"
                eq.studio.classic -> "Classic"
                !com.harmony.desktop.dsp.WindowsClarity.available -> "Unavailable"
                eq.studio.bypass -> "Matched bypass"
                !eq.studio.hasCorrection -> "Neutral"
                else -> eq.studio.mode.name + " · 40 linked bands"
            }
            add(Stage(RichIcons.Sparkles, "Clarity", label, "Harmony Sound studio",
                if (engine.untouched) sourceQ else SignalQuality.ENHANCED))
        }
        if (eq.enabled && eq.crossfeed > 0) add(Stage(RichIcons.Headphones, "Crossfeed", listOf("", "Light", "Medium", "Strong")[eq.crossfeed.coerceIn(0, 3)] + " · for headphones", "Harmony Sound studio", SignalQuality.ENHANCED))
        if (eq.enabled && (eq.headroomDb != 0f || eq.peqOn)) {
            val peak = (if (eq.peqOn) Parametric.peakDb(eq.peq) + eq.peqPreampDb else 0f) + eq.headroomDb
            add(Stage(RichIcons.Gauge, "Headroom", "${db(eq.headroomDb)} · ${if (peak <= 0.05f) "no clipping from the EQ" else "may clip"}", "Peak after EQ ${db(peak)}", if (peak <= 0.05f) SignalQuality.ENHANCED else SignalQuality.LOW))
        }
        if (eq.leveling) add(Stage(RichIcons.Volume, "Volume leveling", "${user.pref("levelMode", "Auto")} mode · even loudness", "Songs at a similar level", SignalQuality.HIGH))
        if (!eq.shapes() && np != null && !engine.untouched) add(Stage(RichIcons.Volume, "Volume", "Set below 100%", "Turn it up to full to keep every bit", SignalQuality.HIGH))
        add(Stage(RichIcons.Monitor, "Output", "Shared mode · ${outputLabel(engine)}", (settings.outputDevice?.let { shortOutput(it) } ?: "Speakers") + " · Windows audio", q))
    }
    Panel(420.dp, t, modifier, "signal_path") {
        Row(Modifier.rise(t, 0), verticalAlignment = Alignment.CenterVertically) {
            Heading("Signal path", 19.sp)
            Row(
                Modifier.padding(start = 10.dp).height(23.dp).clip(RoundedCornerShape(12.dp)).background(q.soft(c)).padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(q.color(c)))
                Body(q.label, Modifier.padding(start = 6.dp), size = 11.sp, weight = FontWeight.SemiBold, color = if (q == SignalQuality.LOSSLESS) c.accent else q.color(c))
            }
            Spacer(Modifier.weight(1f))
            SmallRound(RichIcons.X, "Close", onClose, 24.dp)
        }
        Body(
            when (q) {
                SignalQuality.ENHANCED -> "Sound studio changes the audio on purpose. Turn it off to hear the file bit for bit."
                SignalQuality.LOSSLESS -> "Nothing changes the audio on its way: you hear the file as it was made."
                else -> "Close to the file, but not bit for bit: the steps below change it."
            },
            Modifier.rise(t, 1).padding(top = 12.dp), size = 12.sp, maxLines = 2, lineHeight = 17.sp,
        )
        Column(Modifier.padding(top = 12.dp)) {
            stages.forEachIndexed { i, s ->
                Row(Modifier.rise(t, 2 + i).fillMaxWidth().height(if (i == stages.lastIndex) 52.dp else 58.dp)) {
                    Box(Modifier.width(18.dp).fillMaxSize()) {
                        Canvas(Modifier.width(18.dp).fillMaxSize()) {
                            val x = 5.dp.toPx()
                            if (i < stages.lastIndex) drawLine(c.line, Offset(x, 12.dp.toPx()), Offset(x, size.height + 12.dp.toPx()), 1.dp.toPx())
                            drawCircle(s.q.color(c).copy(alpha = 0.22f), 6.dp.toPx(), Offset(x, 12.dp.toPx()))
                            drawCircle(s.q.color(c), 3.5.dp.toPx(), Offset(x, 12.dp.toPx()))
                        }
                    }
                    Box(Modifier.padding(start = 4.dp).size(26.dp).clip(RoundedCornerShape(6.dp)).background(c.soft), contentAlignment = Alignment.Center) {
                        Icon(s.icon, null, tint = c.ink, modifier = Modifier.size(14.dp))
                    }
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Body(s.title, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(s.line1, Modifier.padding(top = 1.dp), size = 12.sp, color = c.ink)
                        Body(s.line2, size = 11.sp, color = c.muted)
                    }
                }
            }
        }
        HLine(Modifier.rise(t, 3 + stages.size).padding(top = 10.dp))
        Row(Modifier.rise(t, 4 + stages.size).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("Lossless" to c.lossless, "Enhanced" to c.enhanced, "High" to c.high, "Low" to c.low, "Clipping" to c.clip).forEach { (l, col) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(col))
                    MonoText(l, Modifier.padding(start = 5.dp), size = 10.sp, color = c.muted)
                }
            }
        }
        Row(Modifier.rise(t, 5 + stages.size).padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Body("Bypass Sound studio", size = 13.sp, color = c.ink)
            RToggle(!eq.enabled, { bypass -> app.setEq(eq.copy(enabled = !bypass)) }, Modifier.padding(start = 10.dp), tag = "signal_bypass")
            Spacer(Modifier.weight(1f))
            RLink("Open Sound studio", { onClose(); onOpenSoundStudio() })
        }
    }
}

private fun db(v: Float): String = when {
    v > 0.05f -> "+" + String.format(java.util.Locale.ROOT, "%.1f", v) + " dB"
    v < -0.05f -> "−" + String.format(java.util.Locale.ROOT, "%.1f", -v) + " dB"
    else -> "0 dB"
}

/** Figma "Volume and sound": the device, its volume and limits, leveling, crossfade, sleep timer, Sound studio, and where to play. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VolumePanel(
    app: DesktopApp,
    t: Float,
    onClose: () -> Unit,
    onOpenSoundStudio: () -> Unit,
    onOpenDeviceSetup: () -> Unit,
    onOpenConnect: () -> Unit,
    modifier: Modifier,
) {
    val c = LocalHarmonyColors.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val muted by app.muted.collectAsState()
    val sleep by app.sleep.mode.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val phoneVolume by app.deck.phoneVolume.collectAsState()
    val onPhone = np?.onPhone == true
    val eq = settings.eq
    val volume = if (onPhone) (phoneVolume ?: 1f) else if (muted) 0f else settings.volume
    val comfort = user.int("comfortLimit", 100)
    val safety = user.int("safetyLimit", 100)
    val devices = remember { runCatching { app.outputDevices() }.getOrDefault(emptyList()) }
    val output = settings.outputDevice?.let { shortOutput(it) } ?: "This computer"
    Panel(400.dp, t, modifier, "volume_panel") {
        Row(Modifier.rise(t, 0).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(RichIcons.Monitor, null, tint = c.ink, modifier = Modifier.size(16.dp))
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Body(if (onPhone) (np?.fromPhone ?: "Phone") else "This computer", size = 14.sp, weight = FontWeight.SemiBold, color = c.ink)
                Body(if (onPhone) "Phone volume · synced live" else (settings.outputDevice ?: "Windows default output"), size = 11.sp)
            }
            SmallRound(RichIcons.Settings, "Device setup", { onClose(); onOpenDeviceSetup() }, 26.dp)
        }
        // The volume: − slider + and the number.
        Row(Modifier.rise(t, 1).padding(top = 14.dp).fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallRound(RichIcons.Minus, "Quieter", { if (onPhone) app.setPhoneVolume(volume - 0.07f) else app.setVolumeLimited(volume - 0.02f) }, 24.dp, modifier = Modifier.background(c.soft, CircleShape), tint = c.ink)
            BigVolume(volume, if (onPhone) 1f else comfort / 100f, if (onPhone) 1f else safety / 100f, { if (onPhone) app.setPhoneVolume(it) else app.setVolumeLimited(it) }, Modifier.padding(horizontal = 10.dp).weight(1f).height(28.dp))
            SmallRound(RichIcons.Plus, "Louder", { if (onPhone) app.setPhoneVolume(volume + 0.07f) else app.setVolumeLimited(volume + 0.02f) }, 24.dp, modifier = Modifier.background(c.soft, CircleShape), tint = c.ink)
            Heading((volume * 100).roundToInt().toString(), 26.sp, Modifier.padding(start = 12.dp).width(42.dp))
        }
        // Limits.
        Row(
            Modifier.rise(t, 2).padding(top = 12.dp).fillMaxWidth().height(29.dp).clip(RoundedCornerShape(7.dp)).background(c.low.copy(alpha = 0.10f)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(RichIcons.Lock, null, tint = c.low, modifier = Modifier.size(13.dp))
            Body(if (safety >= 100 && comfort >= 100) "No volume limits" else "Comfort limit $comfort · Safety limit $safety", Modifier.padding(start = 8.dp).weight(1f), size = 12.sp, color = c.ink)
            Body("Change", Modifier.press({
                val steps = listOf(70 to 85, 80 to 90, 90 to 100, 100 to 100)
                val i = steps.indexOfFirst { it.first == comfort }
                val (cf, sf) = steps[(i + 1) % steps.size]
                app.user.setPref("comfortLimit", cf); app.user.setPref("safetyLimit", sf)
                if (settings.volume > sf / 100f) app.setVolume(sf / 100f)
            }, label = "Change limits"), size = 12.sp, weight = FontWeight.SemiBold, color = c.accent)
        }
        HLine(Modifier.rise(t, 3).padding(vertical = 14.dp))
        Row(Modifier.rise(t, 4).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Body("Volume leveling", Modifier.weight(1f), size = 13.sp, color = c.ink)
            val modes = listOf("Off", "Track", "Album", "Auto")
            RSegmented(modes, if (!eq.leveling) 0 else modes.indexOf(user.pref("levelMode", "Auto")).coerceAtLeast(1), { i ->
                if (i == 0) app.setEq(eq.copy(leveling = false)) else { app.user.setPref("levelMode", modes[i]); app.setEq(eq.copy(leveling = true)) }
            }, tag = "volume_leveling")
        }
        Row(Modifier.rise(t, 5).padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Body("Crossfade", Modifier.weight(1f), size = 13.sp, color = c.ink)
            val last = user.int("crossfadeLast", 6)
            MonoText("${if (settings.crossfadeSeconds > 0) settings.crossfadeSeconds else last} s", Modifier.padding(end = 10.dp).press({
                val next = listOf(2, 4, 6, 8, 10, 12).let { l -> l[(l.indexOf(if (settings.crossfadeSeconds > 0) settings.crossfadeSeconds else last) + 1) % l.size] }
                app.user.setPref("crossfadeLast", next)
                if (settings.crossfadeSeconds > 0) app.setCrossfade(next)
            }, label = "Crossfade length"), size = 11.sp, color = c.muted)
            RToggle(settings.crossfadeSeconds > 0, { on -> app.setCrossfade(if (on) last else 0) }, tag = "volume_crossfade")
        }
        Column(Modifier.rise(t, 6).padding(top = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(RichIcons.Moon, null, tint = c.ink, modifier = Modifier.size(14.dp))
                Body("Sleep timer", Modifier.padding(start = 8.dp).weight(1f), size = 13.sp, color = c.ink)
                val note = when (val m = sleep) {
                    is SleepTimer.Mode.At -> "Stops at ${java.text.SimpleDateFormat("HH:mm").format(m.atMs)} · fades out"
                    SleepTimer.Mode.EndOfTrack -> "Stops after this song"
                    SleepTimer.Mode.EndOfAlbum -> "Stops after this album"
                    SleepTimer.Mode.Off -> ""
                }
                Body(note, size = 12.sp, weight = FontWeight.Medium, color = c.accent)
            }
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val chosen = when (val m = sleep) { SleepTimer.Mode.Off -> "Off"; is SleepTimer.Mode.At -> when (m.minutes) { 15 -> "15 min"; 30 -> "30 min"; else -> "1 hour" }; SleepTimer.Mode.EndOfTrack -> "End of track"; SleepTimer.Mode.EndOfAlbum -> "End of album" }
                listOf("Off", "15 min", "30 min", "1 hour", "End of track", "End of album").forEach { o ->
                    RChip(o, o == chosen, {
                        app.sleep.set(
                            when (o) {
                                "15 min" -> SleepTimer.Mode.At(System.currentTimeMillis() + 15 * 60_000L, 15)
                                "30 min" -> SleepTimer.Mode.At(System.currentTimeMillis() + 30 * 60_000L, 30)
                                "1 hour" -> SleepTimer.Mode.At(System.currentTimeMillis() + 60 * 60_000L, 60)
                                "End of track" -> SleepTimer.Mode.EndOfTrack
                                "End of album" -> SleepTimer.Mode.EndOfAlbum
                                else -> SleepTimer.Mode.Off
                            },
                        )
                    }, tag = "sleep_" + o.lowercase().replace(' ', '_'))
                }
            }
        }
        Row(Modifier.rise(t, 7).padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Body("Sound studio", Modifier.weight(1f).press({ onClose(); onOpenSoundStudio() }, label = "Open Sound studio"), size = 13.sp, color = c.ink)
            RSelect(user.pref("peqPreset", "Flat"), SoundPresets.names, { SoundPresets.apply(app, it) }, icon = RichIcons.Eq)
            RToggle(eq.enabled, { app.setEq(eq.copy(enabled = it)) }, Modifier.padding(start = 10.dp), tag = "volume_studio")
        }
        HLine(Modifier.rise(t, 8).padding(vertical = 14.dp))
        Column(Modifier.rise(t, 9)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(RichIcons.Transfer, null, tint = c.ink, modifier = Modifier.size(14.dp))
                Body("Move playback to", Modifier.padding(start = 8.dp).weight(1f), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                MonoText("QUEUE MOVES TOO", size = 9.sp)
            }
            Column(Modifier.padding(top = 8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                DeviceRow(RichIcons.Monitor, if (settings.outputDevice == null) "This computer" else "Windows default", if (settings.outputDevice == null) "Playing now" else "Default output", settings.outputDevice == null) { app.setOutputDevice(null) }
                devices.forEach { d ->
                    val on = d == settings.outputDevice
                    DeviceRow(if (d.contains("head", true)) RichIcons.Headphones else RichIcons.Speaker, shortOutput(d), if (on) "Playing now" else "Same computer · switch output", on) { app.setOutputDevice(d) }
                }
                app.pairedPhones().forEach { (_, name) ->
                    DeviceRow(RichIcons.Phone, name, "Harmony Connect · on the same Wi-Fi", false) { onClose(); onOpenConnect() }
                }
            }
        }
        if (output.isEmpty()) Unit
    }
}

/** The big volume line: 8 high, an 18 knob, and a tick at the comfort limit. */
@Composable
private fun BigVolume(value: Float, comfort: Float, safety: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val change by rememberUpdatedState(onChange)
    var width by remember { mutableFloatStateOf(1f) }
    Canvas(
        modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) { detectTapGestures { change((it.x / width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> ch.consume(); change((ch.position.x / width).coerceIn(0f, 1f)) } }
            .semantics { contentDescription = "Volume" }
            .testTag("volume_slider"),
    ) {
        width = size.width
        val h = 8.dp.toPx(); val mid = size.height / 2
        drawRoundRect(c.soft, Offset(0f, mid - h / 2), Size(size.width, h), CornerRadius(4.dp.toPx()))
        if (safety < 1f) drawRoundRect(c.clip.copy(alpha = 0.18f), Offset(size.width * safety, mid - h / 2), Size(size.width * (1 - safety), h), CornerRadius(4.dp.toPx()))
        val x = size.width * value.coerceIn(0f, 1f)
        drawRoundRect(if (value > comfort) c.low else c.accentFill, Offset(0f, mid - h / 2), Size(x, h), CornerRadius(4.dp.toPx()))
        if (comfort < 1f) drawRoundRect(c.low, Offset(size.width * comfort - 1.dp.toPx(), mid - 9.dp.toPx()), Size(2.dp.toPx(), 18.dp.toPx()), CornerRadius(1.dp.toPx()))
        val r = 9.dp.toPx()
        val cx = x.coerceIn(r, size.width - r)
        drawCircle(Color.Black.copy(alpha = 0.12f), r + 1.dp.toPx(), Offset(cx, mid + 1.dp.toPx()))
        drawCircle(Color.White, r, Offset(cx, mid))
        drawCircle(c.line, r, Offset(cx, mid), style = Stroke(1.dp.toPx()))
    }
}

@Composable
private fun DeviceRow(icon: ImageVector, name: String, detail: String, on: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    HoverRow(Modifier.fillMaxWidth().height(44.dp), selected = on, onClick = onClick) {
        Icon(icon, null, tint = if (on) c.accent else c.ink, modifier = Modifier.padding(start = 10.dp).size(15.dp))
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Body(name, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body(detail, size = 11.sp)
        }
        Icon(if (on) RichIcons.Check else RichIcons.Right, null, tint = if (on) c.accent else c.muted, modifier = Modifier.padding(end = 10.dp).size(15.dp))
    }
}

/** The More menu: the song's album and artist, its file, and stop. */
@Composable
private fun MoreMenu(
    app: DesktopApp,
    t: Float,
    onClose: () -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onFileInfo: () -> Unit,
    modifier: Modifier,
) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val track = app.currentTrack(np)
    Column(
        modifier.popIn(t).width(230.dp).richShadow(c, 24.dp, RoundedCornerShape(10.dp), 0.12f).clip(RoundedCornerShape(10.dp))
            .background(c.surface).border(1.dp, c.line, RoundedCornerShape(10.dp)).padding(6.dp).testTag("more_menu"),
    ) {
        @Composable
        fun item(icon: ImageVector, label: String, k: Int, enabled: Boolean = true, onClick: () -> Unit) {
            HoverRow(Modifier.rise(t, k).fillMaxWidth().height(34.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }, onClick = if (enabled) ({ onClose(); onClick() }) else null) {
                Icon(icon, null, tint = c.ink, modifier = Modifier.padding(start = 10.dp).size(15.dp))
                Body(label, Modifier.padding(start = 10.dp), size = 13.sp, color = c.ink)
            }
        }
        item(RichIcons.Disc, "Go to album", 0, track != null) { track?.let { onOpenAlbum(it.album, it.albumArtist ?: it.artist) } }
        item(RichIcons.User, "Go to artist", 1, np != null && np?.fromPhone == null) { np?.let { onOpenArtist(it.artist.split(",", " & ").first().trim()) } }
        item(RichIcons.Info, "File info", 2, track != null) { onFileInfo() }
        item(RichIcons.X, "Stop", 3, np != null) { app.deck.stop() }
    }
}

/** The toast over the player's right end: in from 10 below, held, then out (Figma "Toast"). */
@Composable
private fun ToastLayer(fx: PlayerFx, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val toast = fx.toast ?: return
    val anim = remember(toast.id) { Animatable(0f) }
    LaunchedEffect(toast.id) {
        anim.animateTo(1f, tween(190, easing = EaseOut))
        delay(1_200)
        anim.animateTo(2f, tween(200, easing = EaseOut))
        if (fx.toast?.id == toast.id) fx.toast = null
    }
    val v = anim.value
    Row(
        modifier
            .graphicsLayer {
                alpha = if (v <= 1f) v else 2f - v
                translationY = (if (v <= 1f) (1f - v) * 10f else (v - 1f) * 4f) * density
            }
            .height(31.dp)
            .richShadow(c, 12.dp, RoundedCornerShape(8.dp), 0.2f)
            .clip(RoundedCornerShape(8.dp))
            .background(c.inkFill)
            .padding(horizontal = 12.dp)
            .testTag("toast"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(toast.icon, null, tint = c.onInkFill, modifier = Modifier.size(14.dp))
        Text(toast.text, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = c.onInkFill, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A cover flying from the song to the queue button: up 34, across, and down to 30 % (Figma "Flying cover"). */
@Composable
private fun FlightLayer(fx: PlayerFx, loader: ImageLoader) {
    val c = LocalHarmonyColors.current
    val flight = fx.flight ?: return
    val anim = remember(flight.id) { Animatable(0f) }
    LaunchedEffect(flight.id) {
        anim.animateTo(0.64f, tween(640, easing = LinearEasing))
        fx.landed()
    }
    val t = anim.value
    val to = fx.queueAnchor.center
    val from = flight.from
    val density = LocalDensity.current
    val half = with(density) { (FlightSize / 2).toPx() }
    Box(
        Modifier
            .graphicsLayer {
                val k = seg(t, 0f, 0.60f, 0f, 1f, EaseInOut)
                val x = from.x + (to.x - from.x) * k
                val rise = seg(t, 0f, 0.22f, 0f, -34f) * density.density
                val y = if (t < 0.22f) from.y + rise else from.y - 34f * density.density + (to.y - from.y + 34f * density.density) * seg(t, 0.22f, 0.60f, 0f, 1f, EaseInOut)
                translationX = x - half
                translationY = y - half
                rotationZ = seg2(t, 0f, 0.30f, 0.60f, 0f, 6f, -10f, EaseOut, EaseInOut)
                val s = seg2(t, 0f, 0.20f, 0.60f, 1f, 1.12f, 0.3f, EaseOut, EaseInOut)
                scaleX = s; scaleY = s
                alpha = seg2(t, 0f, 0.05f, 0.54f, 0f, 1f, 1f).let { if (t > 0.54f) seg(t, 0.54f, 0.64f, 1f, 0f) else it }
            }
            .size(FlightSize)
            .richShadow(c, 10.dp, RoundedCornerShape(5.dp), 0.25f)
            .clip(RoundedCornerShape(5.dp))
            .background(c.soft),
    ) { ArtImage(flight.art, loader, RoundedCornerShape(5.dp), Modifier.fillMaxSize()) }
}
