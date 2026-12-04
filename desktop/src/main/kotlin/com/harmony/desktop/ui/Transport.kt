package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.player.Repeat
import kotlin.math.roundToInt

/** What a sound device is called without the driver in brackets: "Speakers (Realtek(R) Audio)" → "Speakers". */
internal fun shortOutput(name: String?): String = name?.substringBefore(" (")?.trim()?.ifBlank { name } ?: "This computer"

/**
 * The transport along the bottom (Figma "Transport"): the song, the five
 * round buttons in the middle, then the volume, where it plays, and the queue.
 * Its top edge is also the song's position: a click or a drag there seeks.
 */
@Composable
fun Transport(app: DesktopApp, loader: ImageLoader, onOpenNowPlaying: () -> Unit, onOpenQueue: () -> Unit, onOpenOutput: () -> Unit) {
    val c = LocalHarmonyColors.current
    val np by app.deck.nowPlaying.collectAsState()
    val engine by app.player.engineState.collectAsState()
    val shuffle by app.deck.shuffle.collectAsState()
    val repeat by app.deck.repeat.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val reconnecting = app.connect.link.collectAsState().value is com.harmony.core.remote.PhoneLink.Reconnecting
    val muted by app.muted.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val position = rememberPosition(playing) { app.deck.positionMs() }
    val song = np

    BoxWithConstraints(Modifier.fillMaxWidth().height(90.dp).background(c.surface).testTag("player_bar")) {
        val compact = maxWidth < 1150.dp
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // The song: opens Now Playing.
            Row(
                Modifier
                    .weight(1f)
                    .padding(start = 18.dp, end = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .hoverClick(onOpenNowPlaying, enabled = song != null)
                    .padding(10.dp)
                    .semantics { contentDescription = "Open Now Playing" }
                    .testTag("bar_song"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtImage(song?.art, loader, RoundedCornerShape(4.dp), Modifier.size(56.dp))
                AnimatedContent(
                    targetState = song,
                    transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(120))) },
                    contentKey = { it?.key },
                    modifier = Modifier.padding(start = 14.dp),
                ) { s ->
                    Column {
                        Text(s?.title ?: "Nothing playing", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val error = engine.error.takeIf { engine.status == EngineStatus.ERROR && s?.onPhone != true }
                        Text(
                            error ?: s?.artist?.ifBlank { null } ?: if (s == null) "Pick a song, or play one from your phone" else "",
                            fontSize = 13.sp, color = if (error != null) Accent.Pink else c.muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            // The five buttons.
            val gapOuter = if (compact) 30.dp else 44.dp
            val gapInner = if (compact) 26.dp else 36.dp
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundTransportButton(
                    if (repeat == Repeat.ONE) Glyphs.RepeatOne else Glyphs.Repeat,
                    when (repeat) { Repeat.OFF -> "Repeat"; Repeat.ALL -> "Repeat all"; Repeat.ONE -> "Repeat one" },
                    app.deck::cycleRepeat, 37.dp, Size(11.54f, 12.97f), active = repeat != Repeat.OFF, tag = "bar_repeat",
                )
                Spacer(Modifier.width(gapOuter))
                RoundTransportButton(Glyphs.Replay, "Previous", app.deck::previous, 46.6.dp, Size(14.36f, 14.46f), tag = "bar_previous")
                Spacer(Modifier.width(gapInner))
                PlayButton(playing, app.deck::togglePlay)
                Spacer(Modifier.width(gapInner))
                RoundTransportButton(Glyphs.Next, "Next", app.deck::next, 46.6.dp, Size(13.25f, 13.25f), tag = "bar_next")
                Spacer(Modifier.width(gapOuter))
                RoundTransportButton(Glyphs.Shuffle, "Shuffle", app.deck::toggleShuffle, 37.dp, Size(15.82f, 15.82f), active = shuffle, tag = "bar_shuffle")
            }

            // Volume, output, queue.
            Row(Modifier.weight(1f).padding(start = 12.dp, end = 29.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(if (compact) 64.dp else 77.dp)) {
                    Text(
                        if (muted) "MUTED" else "VOL  ${(settings.volume * 100).roundToInt()}%",
                        fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 11.sp, color = if (muted) Accent.Pink else c.muted, maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(role = Role.Switch, onClick = app::toggleMute)
                            .semantics { contentDescription = if (muted) "Unmute" else "Mute" }
                            .testTag("bar_mute"),
                    )
                    VolumeSlider(if (muted) 0f else settings.volume, { app.setVolume((it * 100).roundToInt() / 100f) }, Modifier.padding(top = 9.dp).fillMaxWidth().height(14.dp))
                }
                Spacer(Modifier.width(13.dp))
                val phoneHere = song?.onPhone == true
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 92.dp, max = if (compact) 130.dp else 170.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .hoverClick(onOpenOutput)
                        .padding(horizontal = 9.dp, vertical = 8.dp)
                        .semantics { contentDescription = "Choose where it plays" }
                        .testTag("np_devices"),
                ) {
                    Mono(if (phoneHere) "Playing on" else "Output", if (phoneHere) c.accent else c.muted)
                    Text(
                        when {
                            reconnecting && song?.fromPhone != null -> "Reconnecting…"
                            phoneHere -> "${song?.fromPhone} · Phone"
                            else -> if (settings.outputDevice == null) "This computer" else shortOutput(settings.outputDevice)
                        },
                        fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (reconnecting && song?.fromPhone != null) Accent.Amber else c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.width(if (compact) 12.dp else 28.dp))
                PillButton("Queue", onOpenQueue, kind = PillKind.Tonal, enabled = song != null, tag = "np_queue")
            }
        }
        SeekEdge(position, song?.durationMs ?: 0, app.deck::seek, Modifier.align(Alignment.TopCenter))
    }
}

/** A round outlined button (repeat, previous, next, shuffle): accent when its mode is on. */
@Composable
private fun RoundTransportButton(icon: ImageVector, label: String, onClick: () -> Unit, size: Dp, glyph: Size, active: Boolean = false, tag: String) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val fill by animateColorAsState(
        when {
            active -> c.accentSoft
            hovered -> lerpColor(c.buttonFill, c.ink, 0.06f)
            else -> c.buttonFill
        },
        tween(120),
    )
    Box(
        Modifier
            .size(size + 1.dp)
            .clip(CircleShape)
            .background(fill)
            .border(0.95.dp, if (active) c.accent.copy(alpha = 0.5f) else c.buttonStroke, CircleShape)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (tag == "bar_repeat" || tag == "bar_shuffle") stateDescription = if (active) "On" else "Off"
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) c.accent else c.ink, modifier = Modifier.size(glyph.width.dp, glyph.height.dp))
    }
}

/** Play and pause: the filled 59 circle, with a thin ring around it in the light theme. */
@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val base = if (c.dark) c.accent else c.ink
    val fill by animateColorAsState(if (hovered) lerpColor(base, c.background, 0.12f) else base, tween(120))
    Box(
        Modifier
            .size(68.4.dp)
            .then(if (c.dark) Modifier else Modifier.border(0.78.dp, c.line, CircleShape))
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (playing) "Pause" else "Play" }
            .testTag("bar_play"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(58.9.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            Icon(
                if (playing) Glyphs.Pause else Glyphs.Play, contentDescription = null,
                tint = if (c.dark) Color(0xFF1B1928) else Color(0xFFF9F8FF),
                // The triangle sits a touch right of centre, as drawn.
                modifier = Modifier.padding(start = if (playing) 0.dp else 3.dp).size(12.13.dp, 15.75.dp),
            )
        }
    }
}

/** The 3-high volume line: accent to the level, a 10 thumb on it. */
@Composable
private fun VolumeSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val change by rememberUpdatedState(onChange)
    var width by remember { mutableFloatStateOf(1f) }
    fun at(x: Float) = (x / width).coerceIn(0f, 1f)
    Canvas(
        modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) { detectTapGestures { change(at(it.x)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> ch.consume(); change(at(ch.position.x)) } }
            .semantics { contentDescription = "Volume" }
            .testTag("bar_volume"),
    ) {
        width = size.width
        val mid = size.height / 2
        val h = 3.dp.toPx()
        val x = size.width * value.coerceIn(0f, 1f)
        drawRoundRect(c.line, Offset(0f, mid - h / 2), Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
        if (x > 0f) drawRoundRect(c.accent, Offset(0f, mid - h / 2), Size(x, h), androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
        val r = 5.dp.toPx()
        drawCircle(c.ink, r, Offset(x.coerceIn(r, size.width - r), mid))
    }
}

/**
 * The transport's top divider, which is also the song's position: the played
 * part in the accent colour. It thickens under the mouse; a click or a drag seeks.
 */
@Composable
private fun SeekEdge(position: State<Long>, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val seek by rememberUpdatedState(onSeek)
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val thickness by animateDpAsState(if ((hovered || dragging != null) && durationMs > 0) 4.dp else 2.dp, tween(140))
    Canvas(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .hoverable(hover)
            .pointerHoverIcon(if (durationMs > 0) PointerIcon.Hand else PointerIcon.Default)
            .pointerInput(durationMs) { detectTapGestures { o -> if (durationMs > 0) seek(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) } }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = (it.x / size.width).coerceIn(0f, 1f) },
                    onHorizontalDrag = { ch, _ -> ch.consume(); dragging = (ch.position.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { dragging?.let { if (durationMs > 0) seek((it * durationMs).toLong()) }; dragging = null },
                    onDragCancel = { dragging = null },
                )
            }
            .semantics { contentDescription = "Song position" }
            .testTag("bar_progress"),
    ) {
        drawRect(c.line, Offset.Zero, Size(size.width, 1.dp.toPx()))
        val t = dragging ?: if (durationMs > 0) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        if (t > 0f) drawRect(c.accent, Offset.Zero, Size(size.width * t, thickness.toPx()))
    }
}
