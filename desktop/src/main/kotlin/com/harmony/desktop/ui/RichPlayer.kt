package com.harmony.desktop.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.player.NowPlaying
import com.harmony.desktop.player.Repeat
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlayerPopover { SIGNAL, VOLUME, MORE }

/** The Figma waveform's bars, for a song whose own isn't read yet. */
private val FallbackBars = intArrayOf(
    5, 11, 11, 10, 9, 9, 9, 11, 9, 6, 11, 5, 13, 14, 12, 7, 14, 15, 10, 15, 17, 17, 10, 10, 11, 16, 13, 7, 15, 17, 11, 11, 17, 16, 9, 16,
    14, 15, 20, 10, 8, 9, 10, 20, 15, 20, 17, 16, 18, 17, 18, 10, 14, 12, 15, 11, 20, 12, 16, 19, 20, 20, 13, 17, 15, 10, 9, 21, 15, 15,
    16, 20, 14, 18, 17, 11, 8, 11, 13, 17, 9, 11, 11, 15, 10, 9, 10, 16, 14, 11, 10, 10, 11, 9, 11, 14, 15, 11, 14, 13, 6, 7, 9, 7, 5, 5,
    10, 11, 5, 9,
)

/** "1:42". */
internal fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000).toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * The Rich player along the bottom of the page column (Figma "Player",
 * 90 high): the song and its heart on the left; shuffle, previous, play,
 * next and repeat over the waveform in the middle; the signal path, the
 * output and its volume, radio, the queue and more on the right. Every
 * change moves as the Figma motion frames do.
 */
@Composable
fun RichPlayer(
    app: DesktopApp,
    loader: ImageLoader,
    popover: PlayerPopover?,
    onPopover: (PlayerPopover?) -> Unit,
    queueOpen: Boolean,
    radio: Boolean,
    onRadio: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val np by app.deck.nowPlaying.collectAsState()
    val playing by app.deck.playing.collectAsState()
    val shuffle by app.deck.shuffle.collectAsState()
    val repeat by app.deck.repeat.collectAsState()
    val settings by app.settingsFlow.collectAsState()
    val muted by app.muted.collectAsState()
    val phoneVolume by app.deck.phoneVolume.collectAsState()
    val queue by app.player.queue.collectAsState()
    val qIndex by app.player.index.collectAsState()
    val engine by app.player.engineState.collectAsState()
    val position = rememberPosition(playing) { app.deck.positionMs() }
    val track = app.currentTrack(np)

    // Track change: the old song slides out left, the new one in from the right (Figma "Track change").
    val change = rememberTimeline(1.15f)
    var shown by remember { mutableStateOf(np) }
    var leaving by remember { mutableStateOf<NowPlaying?>(null) }
    var leavingTimes by remember { mutableStateOf("" to "") }
    var lastTimes by remember { mutableStateOf("" to "") }
    var leavingBars by remember { mutableStateOf<FloatArray?>(null) }
    var lastBars by remember { mutableStateOf<FloatArray?>(null) }
    var leavingFormat by remember { mutableStateOf("") }
    LaunchedEffect(np) {
        if (np?.key != shown?.key) {
            leaving = shown
            leavingTimes = lastTimes
            leavingBars = lastBars
            leavingFormat = formatShort(app.currentTrack(shown), shown)
            shown = np
            change.start(0.1f) { leaving = null }
        } else shown = np
    }
    val t = change.t

    // Play and pause (Figma "Play and pause").
    val toggle = rememberTimeline(0.4f)
    var wasPlaying by remember { mutableStateOf(playing) }
    LaunchedEffect(playing) {
        if (playing != wasPlaying) {
            toggle.start()
            wasPlaying = playing
        }
    }
    val paused = !playing && shown != null
    val coverScale by animateFloatAsState(if (paused) 0.94f else 1f, tween(340, easing = Gentle))
    val waveAlpha by animateFloatAsState(if (paused) 0.55f else 1f, tween(300, easing = EaseOut))
    val lightAlpha by animateFloatAsState(if (paused) 0.3f else 1f, tween(300, easing = EaseOut))

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(90.dp)
            .richShadow(c, 22.dp, RoundedCornerShape(0.dp), 0.06f)
            .background(c.surface)
            .drawBehind { drawRect(c.line, Offset.Zero, Size(size.width, 1.dp.toPx())) }
            .onGloballyPositioned { fx.playerTop = it.boundsInRoot().top }
            .testTag("player_bar"),
    ) {
        val narrow = maxWidth < 980.dp
        // The window at its smallest: the transport keeps all its buttons, the rest gives way.
        val tight = maxWidth < 860.dp
        val trackWidth = if (tight) 180.dp else if (narrow) 222.dp else if (maxWidth < 1150.dp) 250.dp else 286.dp
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            // The song.
            Row(Modifier.width(trackWidth), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).press(onOpenNowPlaying, enabled = shown != null, label = "Open Now Playing", tag = "bar_song"),
                ) {
                    leaving?.let { old ->
                        SongBlock(old, loader, c, Modifier.graphicsLayer {
                            alpha = seg(t, 0.15f, 0.30f, 1f, 0f)
                        }, coverMod = Modifier.graphicsLayer {
                            alpha = seg(t, 0.15f, 0.40f, 1f, 0f)
                            translationX = seg(t, 0.15f, 0.45f, 0f, -18f) * density
                            val k = seg(t, 0.15f, 0.45f, 1f, 0.92f) * coverScale
                            scaleX = k; scaleY = k
                        }, textMod = Modifier.graphicsLayer { translationY = seg(t, 0.15f, 0.32f, 0f, -8f) * density }, onArtist = null)
                    }
                    SongBlock(shown, loader, c, Modifier, coverMod = Modifier.graphicsLayer {
                        val k = (if (leaving != null || change.running) seg(t, 0.22f, 0.60f, 0.92f, 1f, Gentle) else 1f) * coverScale
                        scaleX = k; scaleY = k
                        if (change.running) {
                            alpha = seg(t, 0.22f, 0.50f, 0f, 1f)
                            translationX = seg(t, 0.22f, 0.55f, 18f, 0f) * density
                        }
                    }, textMod = Modifier.graphicsLayer {
                        if (change.running) {
                            alpha = seg(t, 0.28f, 0.50f, 0f, 1f)
                            translationY = seg(t, 0.28f, 0.52f, 8f, 0f) * density
                        }
                    }, onArtist = onOpenArtist, error = engine.error.takeIf { engine.status == com.harmony.desktop.engine.EngineStatus.ERROR && shown?.onPhone != true })
                }
                track?.let { tr ->
                    FavouriteButton(app.isFavorite(tr.path).also { settings.favorites }, { app.toggleFavorite(tr.path) })
                }
            }

            // Playback.
            Column(Modifier.weight(1f).padding(horizontal = if (narrow) 10.dp else 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tight) 6.dp else 14.dp)) {
                    ModeButton(RichIcons.Shuffle, "Shuffle", shuffle, app.deck::toggleShuffle, "bar_shuffle")
                    SkipButton(RichIcons.SkipBack, "Previous", app.deck::previous, "bar_previous")
                    PlayPause(playing, toggle, app.deck::togglePlay)
                    SkipButton(RichIcons.SkipForward, "Next", app.deck::next, "bar_next")
                    ModeButton(
                        if (repeat == Repeat.ONE) RichIcons.RepeatOne else RichIcons.Repeat,
                        when (repeat) { Repeat.OFF -> "Repeat"; Repeat.ALL -> "Repeat all"; Repeat.ONE -> "Repeat one" },
                        repeat != Repeat.OFF, app.deck::cycleRepeat, "bar_repeat",
                    )
                }
                SeekRow(
                    app, shown, position, playing, paused, t, change.running, leavingTimes, leavingBars, waveAlpha,
                    onTimes = { lastTimes = it },
                    onBars = { lastBars = it },
                    modifier = Modifier.padding(top = 7.dp).widthIn(max = 462.dp).fillMaxWidth(),
                )
            }

            // Output.
            Row(verticalAlignment = Alignment.CenterVertically) {
                SignalPill(
                    signalQuality(track, shown, settings.eq), formatShort(track, shown), leavingFormat, t, change.running, lightAlpha,
                    open = popover == PlayerPopover.SIGNAL, compact = narrow, lightOnly = tight,
                    onClick = { onPopover(if (popover == PlayerPopover.SIGNAL) null else PlayerPopover.SIGNAL) },
                )
                Spacer(Modifier.width(5.dp))
                val onPhone = shown?.onPhone == true
                DeviceCapsule(
                    name = when {
                        onPhone -> shown?.fromPhone ?: "Phone"
                        settings.outputDevice == null -> "This computer"
                        else -> shortOutput(settings.outputDevice)
                    },
                    volume = if (onPhone) (phoneVolume ?: 1f) else if (muted) 0f else settings.volume,
                    open = popover == PlayerPopover.VOLUME,
                    compact = narrow,
                    onVolume = { if (onPhone) app.setPhoneVolume(it) else app.setVolumeLimited(it) },
                    onClick = { onPopover(if (popover == PlayerPopover.VOLUME) null else PlayerPopover.VOLUME) },
                )
                Spacer(Modifier.width(12.dp))
                // The queue's page has it too.
                if (!tight) {
                    RadioButton(radio, shown?.title, onRadio)
                    Spacer(Modifier.width(8.dp))
                }
                val upcoming = shown?.upNext?.size ?: 0
                QueueButton(upcoming, queueOpen, onOpenQueue)
                Spacer(Modifier.width(8.dp))
                SmallRound(RichIcons.More, "More", { onPopover(if (popover == PlayerPopover.MORE) null else PlayerPopover.MORE) }, 30.dp, "bar_more", Modifier.onGloballyPositioned { fx.moreAnchor = it.boundsInRoot() })
            }
        }
    }
}

/** The cover and the three lines: title, artist in the accent, album. */
@Composable
private fun SongBlock(
    song: NowPlaying?,
    loader: ImageLoader,
    c: HarmonyColors,
    modifier: Modifier,
    coverMod: Modifier,
    textMod: Modifier,
    onArtist: ((String) -> Unit)?,
    error: String? = null,
) {
    Row(modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(coverMod.size(60.dp).richShadow(c, 12.dp, RoundedCornerShape(6.dp), 0.22f / 2.4f).clip(RoundedCornerShape(6.dp)).background(c.soft)) {
            if (song != null) ArtImage(song.art, loader, RoundedCornerShape(6.dp), Modifier.fillMaxSize())
            else Icon(RichIcons.Music, null, tint = c.muted, modifier = Modifier.align(Alignment.Center).size(20.dp))
        }
        Column(textMod.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Body(song?.title ?: "Nothing playing", size = 14.sp, weight = FontWeight.SemiBold, color = c.ink)
            if (song != null) {
                Body(
                    song.artist, size = 12.sp, weight = FontWeight.Medium, color = c.accent,
                    modifier = if (onArtist != null && song.fromPhone == null) Modifier.press({ onArtist(song.artist.split(",", " & ", " feat").first().trim()) }, label = song.artist) else Modifier,
                )
                Body(error ?: song.fromPhone?.let { "From $it" } ?: song.album, size = 12.sp, color = if (error != null) c.clip else c.muted)
            } else Body("Pick something to play", size = 12.sp)
        }
    }
}

/** The heart (Figma "Favourite"): filled in the accent with a ring and six dots bursting out. */
@Composable
private fun FavouriteButton(on: Boolean, onToggle: () -> Unit) {
    val c = LocalHarmonyColors.current
    val burst = rememberTimeline(0.6f)
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on && !was) burst.start()
        was = on
    }
    val off by animateFloatAsState(if (on) 1f else 0f, tween(140))
    val t = burst.t
    val running = burst.running
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(if (hovered) c.ink.copy(alpha = 0.05f) else Color.Transparent).hoverable(src)
            .press(onToggle, label = if (on) "Remove from favourites" else "Add to favourites", tag = "bar_favourite")
            .semantics { stateDescription = if (on) "Favourite" else "Not favourite" },
        contentAlignment = Alignment.Center,
    ) {
        // The burst, drawn past the button's edge.
        if (running) Canvas(Modifier.size(30.dp)) {
            val ctr = Offset(size.width / 2, size.height / 2)
            val ringA = seg2(t, 0.04f, 0.10f, 0.47f, 0f, 0.7f, 0f)
            val ringK = seg(t, 0.04f, 0.47f, 0.4f, 1.35f)
            val stroke = seg(t, 0.04f, 0.47f, 3f, 0.5f).dp.toPx()
            if (ringA > 0f) drawCircle(c.accent.copy(alpha = ringA), 17.dp.toPx() * ringK, ctr, style = Stroke(stroke))
            val dotA = seg2(t, 0.08f, 0.14f, 0.47f, 0f, 1f, 0f)
            val k = seg(t, 0.08f, 0.47f, 0f, 1f)
            val dk = seg(t, 0.08f, 0.47f, 1.2f, 0.4f)
            if (dotA > 0f) listOf(5.2f to 3f, 0f to 6f, -5.2f to 3f, -5.2f to -3f, 0f to -6f, 5.2f to -3f).forEach { (x, y) ->
                // Each dot goes on along its line, from about 6 out to about 22.
                val px = (x * (1f + 2.66f * k)).dp.toPx()
                val py = (y * (1f + 2.66f * k)).dp.toPx()
                drawCircle(c.accent.copy(alpha = dotA), 2.dp.toPx() * dk, ctr + Offset(px, py))
            }
        }
        Icon(
            RichIcons.Heart, null, tint = c.muted,
            modifier = Modifier.size(17.dp).graphicsLayer {
                val k = if (running) seg(t, 0f, 0.12f, 1f, 0.7f) else 1f - 0.3f * off
                scaleX = k; scaleY = k
                alpha = if (running) seg(t, 0.02f, 0.12f, 1f, 0f) else 1f - off
            },
        )
        Icon(
            RichIcons.HeartFilled, null, tint = c.accent,
            modifier = Modifier.size(17.dp).graphicsLayer {
                val k = if (running) seg2(t, 0.02f, 0.24f, 0.57f, 0.3f, 1.3f, 1f, EaseOut, Bouncy) else 0.7f + 0.3f * off
                scaleX = k; scaleY = k
                alpha = if (running) seg(t, 0.02f, 0.08f, 0f, 1f) else off
            },
        )
    }
}

/** Shuffle and repeat: 30 round, muted, in the accent on a lilac circle when on. */
@Composable
private fun ModeButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit, tag: String) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(
        Modifier.size(30.dp).clip(CircleShape)
            .background(if (on) c.selected else if (hovered) c.ink.copy(alpha = 0.05f) else Color.Transparent)
            .hoverable(src)
            .press(onClick, label = label, tag = tag)
            .semantics { stateDescription = if (on) "On" else "Off" },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (on) c.accent else c.muted, modifier = Modifier.size(16.dp)) }
}

/** Previous and next: 34 round, the 18 skip glyph; a press dips to 86 % and flashes soft (Figma "Track change", Next). */
@Composable
private fun SkipButton(icon: ImageVector, label: String, onClick: () -> Unit, tag: String) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val press = rememberTimeline(0.5f)
    val t = press.t
    Box(
        Modifier.size(34.dp)
            .graphicsLayer { val k = if (press.running) seg2(t, 0f, 0.10f, 0.34f, 1f, 0.86f, 1f, EaseOut, Bouncy) else 1f; scaleX = k; scaleY = k }
            .clip(CircleShape)
            .drawBehind {
                val a = if (press.running) seg2(t, 0f, 0.08f, 0.50f, 0f, 1f, 0f) else 0f
                if (hovered) drawCircle(c.ink.copy(alpha = 0.05f))
                if (a > 0f) drawCircle(c.soft.copy(alpha = a))
            }
            .hoverable(src)
            .press({ press.start(); onClick() }, label = label, tag = tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = c.ink, modifier = Modifier.size(18.dp)) }
}

/** Play and pause: the 42 ink circle; the glyphs turn and swap (Figma "Play and pause"). */
@Composable
private fun PlayPause(playing: Boolean, toggle: Timeline, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val t = toggle.t
    val running = toggle.running
    Box(
        Modifier.size(42.dp)
            .graphicsLayer { val k = if (running) seg2(t, 0f, 0.08f, 0.32f, 1f, 0.9f, 1f, EaseOut, Bouncy) else 1f; scaleX = k; scaleY = k }
            .richShadow(c, 8.dp, CircleShape, 0.25f / 2.4f)
            .clip(CircleShape)
            .background(if (hovered) lerpColor(c.inkFill, c.background, 0.12f) else c.inkFill)
            .hoverable(src)
            .press(onClick, label = if (playing) "Pause" else "Play", tag = "bar_play"),
        contentAlignment = Alignment.Center,
    ) {
        // The glyph that's leaving, then the one arriving.
        if (running) Glyph(!playing, c.onInkFill, Modifier.graphicsLayer {
            alpha = seg(t, 0f, 0.12f, 1f, 0f)
            rotationZ = seg(t, 0f, 0.14f, 0f, -60f)
            val k = seg(t, 0f, 0.14f, 1f, 0.4f); scaleX = k; scaleY = k
        })
        Glyph(playing, c.onInkFill, Modifier.graphicsLayer {
            if (running) {
                alpha = seg(t, 0f, 0.14f, 0f, 1f)
                rotationZ = seg(t, 0f, 0.20f, 60f, 0f)
                val k = seg(t, 0f, 0.26f, 0.4f, 1f, Bouncy); scaleX = k; scaleY = k
            }
        })
    }
}

/** Two 4 × 14 bars while playing; the triangle while paused. */
@Composable
private fun Glyph(pause: Boolean, color: Color, modifier: Modifier) {
    if (pause) Canvas(modifier.size(16.dp)) {
        val w = 4.dp.toPx(); val h = 14.dp.toPx(); val gap = 4.dp.toPx()
        val x0 = (size.width - 2 * w - gap) / 2; val y0 = (size.height - h) / 2
        drawRoundRect(color, Offset(x0, y0), Size(w, h), CornerRadius(1.5.dp.toPx()))
        drawRoundRect(color, Offset(x0 + w + gap, y0), Size(w, h), CornerRadius(1.5.dp.toPx()))
    } else Icon(RichIcons.PlaySolid, null, tint = color, modifier = modifier.padding(start = 2.dp).size(15.dp))
}

/** Elapsed, the waveform with the playhead, and what's left. A click or a drag on the waveform seeks. */
@Composable
private fun SeekRow(
    app: DesktopApp,
    song: NowPlaying?,
    positionState: State<Long>,
    playing: Boolean,
    paused: Boolean,
    t: Float,
    changing: Boolean,
    leavingTimes: Pair<String, String>,
    leavingBars: FloatArray?,
    waveAlpha: Float,
    onTimes: (Pair<String, String>) -> Unit,
    onBars: (FloatArray?) -> Unit,
    modifier: Modifier,
) {
    val positionMs = positionState.value
    val c = LocalHarmonyColors.current
    val duration = song?.durationMs ?: 0L
    val engine by app.player.engineState.collectAsState()
    val source = engine.source.takeIf { song?.onPhone != true && song?.fromPhone == null }
    val real by produceState(source?.let { com.harmony.desktop.engine.Waveforms.cached(it) }, source) {
        value = source?.let { com.harmony.desktop.engine.Waveforms.cached(it) ?: com.harmony.desktop.engine.Waveforms.of(it) }
    }
    val loaded by animateFloatAsState(if (real != null) 1f else 0f, tween(300))
    val seek by rememberUpdatedState<(Long) -> Unit>(app.deck::seek)
    var dragging by remember { mutableStateOf<Float?>(null) }
    // A seek recolours the bars one after another, 10 ms each (Figma "Seek").
    val seekAnim = rememberTimeline(10f)
    var seekFrom by remember { mutableFloatStateOf(0f) }
    var seekTo by remember { mutableFloatStateOf(0f) }
    var seekGen by remember { mutableIntStateOf(0) }
    var seekDur by remember { mutableFloatStateOf(0f) }
    fun seekAt(frac: Float, bars: Int) {
        if (duration <= 0) return
        val from = (positionMs.toFloat() / duration).coerceIn(0f, 1f)
        seekFrom = from; seekTo = frac
        seekDur = abs(frac - from) * bars * 0.01f + 0.06f
        seekGen++
        seekAnim.start(10f - seekDur - 0.12f)
        seek((frac * duration).toLong())
    }
    val elapsedText = if (song == null) "0:00" else clock(positionMs)
    val remainText = if (song == null) "0:00" else "−" + clock(duration - positionMs)
    LaunchedEffect(elapsedText, remainText) { onTimes(elapsedText to remainText) }
    LaunchedEffect(real) { onBars(real) }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ElapsedTimeText(paused, elapsedText, leavingTimes.first, t, changing, seekGen, seekAnim, Modifier.width(34.dp))
        BoxWithConstraints(Modifier.weight(1f).padding(horizontal = 8.dp).height(30.dp)) {
            val barsCount = ((maxWidth.value + 1.2f) / 3.2f).toInt().coerceIn(20, 140)
            Canvas(
                Modifier.fillMaxSize()
                    .pointerHoverIcon(if (duration > 0) PointerIcon.Hand else PointerIcon.Default)
                    .pointerInput(duration, barsCount) { detectTapGestures { o -> seekAt((o.x / size.width).coerceIn(0f, 1f), barsCount) } }
                    .pointerInput(duration, barsCount) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = (it.x / size.width).coerceIn(0f, 1f) },
                            onHorizontalDrag = { ch, _ -> ch.consume(); dragging = (ch.position.x / size.width).coerceIn(0f, 1f) },
                            onDragEnd = { dragging?.let { d -> dragging = null; seekAt(d, barsCount) } },
                            onDragCancel = { dragging = null },
                        )
                    }
                    .semantics { contentDescription = "Song position" }
                    .testTag("bar_progress"),
            ) {
                val step = size.width / barsCount
                val bw = 2.dp.toPx().coerceAtMost(step * 0.7f)
                val midY = size.height / 2
                val maxH = 22.dp.toPx()
                fun heightAt(src: FloatArray?, i: Int, n: Int): Float {
                    val fb = FallbackBars[(i * FallbackBars.size / n).coerceIn(0, FallbackBars.size - 1)] / 21f
                    val r = src?.let { it[(i * it.size / n).coerceIn(0, it.size - 1)].coerceIn(0f, 1f) }
                    val v = if (r != null) fb + (0.12f + 0.88f * r - fb) * loaded else fb
                    return (3.dp.toPx() + (maxH - 3.dp.toPx()) * v).coerceAtMost(maxH)
                }
                // The bars of the song before fade out first.
                if (changing && leavingBars != null || changing) {
                    val oa = seg(t, 0.15f, 0.32f, 1f, 0f) * waveAlpha
                    if (oa > 0f) for (i in 0 until barsCount) {
                        val h = heightAt(leavingBars, i, barsCount)
                        drawRoundRect(c.waveRest.copy(alpha = oa), Offset(i * step + (step - bw) / 2, midY - h / 2), Size(bw, h), CornerRadius(1.dp.toPx()))
                    }
                }
                val progress = when {
                    dragging != null -> dragging!!
                    seekAnim.running -> {
                        val s = 10f - seekDur - 0.12f
                        seekFrom + (seekTo - seekFrom) * seg(seekAnim.t, s, s + seekDur, 0f, 1f, LinearEasing)
                    }
                    duration > 0 -> (positionMs.toFloat() / duration).coerceIn(0f, 1f)
                    else -> 0f
                }
                val playedBars = progress * barsCount
                for (i in 0 until barsCount) {
                    var a = waveAlpha
                    var k = 1f
                    if (changing) {
                        val s = 0.32f + i * 0.0044f * (110f / barsCount)
                        a *= seg(t, s, s + 0.12f, 0f, 1f)
                        k = seg(t, s, s + 0.28f, 0.05f, 1f, Grow)
                    }
                    if (a <= 0f) continue
                    val h = heightAt(real, i, barsCount) * k
                    val fill = ((playedBars - i) / 1f).coerceIn(0f, 1f)
                    val col = lerpColor(c.waveRest, c.accentFill, fill)
                    drawRoundRect(col.copy(alpha = a), Offset(i * step + (step - bw) / 2, midY - h / 2), Size(bw, h), CornerRadius(1.dp.toPx()))
                }
                if (song != null && duration > 0) {
                    val pa = if (changing) seg(t, 0.60f, 0.80f, 0f, 1f) else 1f
                    val x = (size.width * progress).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                    drawRoundRect(c.ink.copy(alpha = pa), Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
                }
            }
        }
        TimeText(remainText, leavingTimes.second, t, changing, seekGen, seekAnim, Modifier.width(38.dp), alignEnd = false)
    }
}

/** Elapsed time: only runs the pause-blink infinite transition while playback is paused. */
@Composable
private fun ElapsedTimeText(paused: Boolean, text: String, old: String, t: Float, changing: Boolean, seekGen: Int, seekAnim: Timeline, modifier: Modifier) {
    val blinkAlpha = if (paused) {
        val blink = rememberInfiniteTransition()
        val a by blink.animateFloat(
            1f, 1f,
            infiniteRepeatable(keyframes { durationMillis = 1200; 1f at 0; 1f at 500; 0.3f at 800; 0.3f at 900; 1f at 1200 }, RepeatMode.Restart),
        )
        a
    } else 1f
    TimeText(text, old, t, changing, seekGen, seekAnim, modifier.graphicsLayer { alpha = blinkAlpha }, alignEnd = true)
}

/** A time beside the waveform: on a song change the old one rises out and the new one in; on a seek it slides up 5 (Figma "Seek"). */
@Composable
private fun TimeText(text: String, old: String, t: Float, changing: Boolean, seekGen: Int, seekAnim: Timeline, modifier: Modifier, alignEnd: Boolean) {
    val c = LocalHarmonyColors.current
    val slide = rememberTimeline(0.3f)
    var last by remember { mutableStateOf(text) }
    var before by remember { mutableStateOf("") }
    var gen by remember { mutableIntStateOf(seekGen) }
    LaunchedEffect(seekGen) {
        if (seekGen != gen) {
            before = last
            gen = seekGen
            slide.start()
        }
    }
    SideEffectText(text) { last = it }
    val st = slide.t
    Box(modifier, contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart) {
        if (changing) MonoText(old, Modifier.graphicsLayer { alpha = seg(t, 0.20f, 0.32f, 1f, 0f); translationY = seg(t, 0.20f, 0.32f, 0f, -6f) * density }, color = c.mono)
        if (slide.running && before.isNotEmpty()) MonoText(before, Modifier.graphicsLayer { alpha = seg(st, 0f, 0.12f, 1f, 0f); translationY = seg(st, 0f, 0.12f, 0f, -5f) * density }, color = c.mono)
        MonoText(text, Modifier.graphicsLayer {
            if (changing) {
                alpha = seg(t, 0.30f, 0.45f, 0f, 1f)
                translationY = seg(t, 0.30f, 0.45f, 6f, 0f) * density
            } else if (slide.running) {
                alpha = seg(st, 0.08f, 0.22f, 0f, 1f)
                translationY = seg(st, 0.08f, 0.22f, 5f, 0f) * density
            }
        }, color = c.mono)
    }
}

/** Remembers [text] after each composition, so a seek knows the time before it. */
@Composable
private fun SideEffectText(text: String, keep: (String) -> Unit) {
    androidx.compose.runtime.SideEffect { keep(text) }
}

/** The signal path's pill: the quality light, "Lossless" or "Enhanced", and the format (Figma "Signal path"). */
@Composable
private fun SignalPill(q: SignalQuality, format: String, oldFormat: String, t: Float, changing: Boolean, lightAlpha: Float, open: Boolean, compact: Boolean, lightOnly: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val press = rememberTimeline(0.4f)
    val ring by animateFloatAsState(if (open) 0.6f else 0f, tween(120))
    val col = q.color(c)
    Row(
        Modifier
            .onGloballyPositioned { fx.signalAnchor = it.boundsInRoot() }
            .height(27.dp)
            .graphicsLayer { val k = if (press.running) seg2(press.t, 0f, 0.08f, 0.34f, 1f, 0.95f, 1f, EaseOut, Bouncy) else 1f; scaleX = k; scaleY = k }
            .clip(RoundedCornerShape(15.dp))
            .background(q.soft(c))
            .border(1.dp, col.copy(alpha = ring), RoundedCornerShape(15.dp))
            .press({ press.start(); onClick() }, label = "Signal path: ${q.label}", tag = "bar_signal")
            .padding(start = 9.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SignalLight(col, lightAlpha, open)
        if (!lightOnly) Text(q.label.substringBefore(" quality").let { if (q == SignalQuality.HIGH || q == SignalQuality.LOW) q.label.substringBefore(" ") else it }, fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = if (q == SignalQuality.LOSSLESS) c.accent else col, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
        if (!compact && format.isNotBlank()) Box(Modifier.padding(start = 7.dp)) {
            if (changing) MonoText(oldFormat, Modifier.graphicsLayer { alpha = seg(t, 0.30f, 0.42f, 1f, 0f) }, color = (if (q == SignalQuality.LOSSLESS) c.accent else col).copy(alpha = 0.75f))
            MonoText(format, Modifier.graphicsLayer { if (changing) alpha = seg(t, 0.42f, 0.56f, 0f, 1f) }, color = (if (q == SignalQuality.LOSSLESS) c.accent else col).copy(alpha = 0.75f))
        }
    }
}

/** The signal quality dot: only pulses while the signal path popover is open. */
@Composable
private fun SignalLight(col: Color, lightAlpha: Float, open: Boolean) {
    val glow = if (open) {
        val pulse = rememberInfiniteTransition()
        val g by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(800, easing = EaseInOut), RepeatMode.Reverse))
        g
    } else 0f
    Canvas(Modifier.size(8.dp).graphicsLayer { alpha = lightAlpha; val k = if (open) 1f + 0.2f * glow else 1f; scaleX = k; scaleY = k }) {
        val g = (if (open) 5f + 7f * glow else 5f).dp.toPx()
        drawCircle(col.copy(alpha = 0.25f), size.minDimension / 2 + g * 0.4f)
        drawCircle(col)
    }
}

/** Where it plays and how loud: 138 × 44, the name over a 70-wide volume line (Figma "Device and volume"). */
@Composable
private fun DeviceCapsule(name: String, volume: Float, open: Boolean, compact: Boolean, onVolume: (Float) -> Unit, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val press = rememberTimeline(0.4f)
    val on by animateFloatAsState(if (open) 1f else 0f, tween(120))
    val change by rememberUpdatedState(onVolume)
    Box(
        Modifier
            .onGloballyPositioned { fx.volumeAnchor = it.boundsInRoot() }
            .width(if (compact) 120.dp else 138.dp).height(44.dp)
            .graphicsLayer { val k = if (press.running) seg2(press.t, 0f, 0.08f, 0.34f, 1f, 0.97f, 1f, EaseOut, Bouncy) else 1f; scaleX = k; scaleY = k }
            .clip(RoundedCornerShape(9.dp))
            .background(lerpColor(c.surface, c.selected, on))
            .border((1f + 0.5f * on).dp, lerpColor(c.line, c.accent, on), RoundedCornerShape(9.dp))
            .press({ press.start(); onClick() }, label = "Volume and sound", tag = "np_devices"),
    ) {
        Icon(RichIcons.Speaker, null, tint = c.muted, modifier = Modifier.offset(11.dp, 14.dp).size(16.dp))
        Column(Modifier.padding(start = 35.dp, end = 9.dp, top = 6.dp)) {
            Body(name, size = 12.sp, weight = FontWeight.SemiBold, color = c.ink)
            Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(
                    Modifier.weight(1f).height(12.dp)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .pointerInput(Unit) { detectTapGestures { if (size.width > 0) change((it.x / size.width).coerceIn(0f, 1f)) } }
                        .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> ch.consume(); if (size.width > 0) change((ch.position.x / size.width).coerceIn(0f, 1f)) } }
                        .semantics { contentDescription = "Volume" }
                        .testTag("bar_volume"),
                ) {
                    val h = 4.dp.toPx(); val mid = size.height / 2
                    drawRoundRect(c.soft, Offset(0f, mid - h / 2), Size(size.width, h), CornerRadius(2.dp.toPx()))
                    val x = size.width * volume.coerceIn(0f, 1f)
                    drawRoundRect(c.ink, Offset(0f, mid - h / 2), Size(x, h), CornerRadius(2.dp.toPx()))
                    val r = 5.dp.toPx()
                    val cx = x.coerceIn(r, size.width - r)
                    drawCircle(Color.White, r, Offset(cx, mid))
                    drawCircle(c.line, r, Offset(cx, mid), style = Stroke(1.dp.toPx()))
                }
                MonoText((volume * 100).roundToInt().toString(), Modifier.padding(start = 6.dp).width(18.dp), color = c.mono)
            }
        }
    }
}

/** Radio: songs like this one follow; on, the glyph turns accent and rings pulse out (Figma "Radio"). */
@Composable
private fun RadioButton(on: Boolean, title: String?, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val anim = rememberTimeline(1.6f)
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on && !was) {
            anim.start()
            fx.toast("Radio on · songs like ${title ?: "this"} will follow", RichIcons.Radio)
        }
        was = on
    }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val t = anim.t
    val running = anim.running
    val fillA = if (running) seg(t, 0.03f, 0.18f, 0f, 1f) else if (on) 1f else 0f
    val tint = if (running) lerpColor(c.muted, c.accent, seg(t, 0.03f, 0.20f, 0f, 1f)) else if (on) c.accent else c.muted
    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        if (running) Canvas(Modifier.size(34.dp)) {
            for (s in listOf(0.08f, 0.43f, 0.78f)) {
                val a = seg2(t, s, s + 0.05f, s + 0.8f, 0f, 0.55f, 0f)
                if (a <= 0f) continue
                val k = seg(t, s, s + 0.8f, 1f, 2.1f)
                drawCircle(c.accent.copy(alpha = a), size.minDimension / 2 * k, style = Stroke(1.5.dp.toPx()))
            }
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape)
                .background(if (fillA > 0f) c.selected.copy(alpha = fillA) else if (hovered) c.ink.copy(alpha = 0.05f) else Color.Transparent)
                .hoverable(src)
                .press(onClick, label = if (on) "Radio on" else "Radio", tag = "bar_radio")
                .semantics { stateDescription = if (on) "On" else "Off" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(RichIcons.Radio, null, tint = tint, modifier = Modifier.size(17.dp).graphicsLayer {
                val k = if (running) seg2(t, 0f, 0.08f, 0.38f, 1f, 0.85f, 1f, EaseOut, Bouncy) else 1f
                scaleX = k; scaleY = k
            })
        }
    }
}

/** The queue: the playlist glyph and the count; a song added wiggles it and bumps the count (Figma "Add to queue"). */
@Composable
private fun QueueButton(count: Int, open: Boolean, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    val fx = LocalPlayerFx.current
    val bump = rememberTimeline(0.8f)
    var seen by remember { mutableIntStateOf(fx.queueBump) }
    LaunchedEffect(fx.queueBump) {
        if (fx.queueBump != seen) {
            bump.start()
            seen = fx.queueBump
        }
    }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val t = bump.t
    val running = bump.running
    val flash = if (running) seg2(t, 0f, 0.06f, 0.79f, 0f, 1f, 0f) else 0f
    Box(Modifier.size(34.dp).onGloballyPositioned { fx.queueAnchor = it.boundsInRoot() }) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape)
                .background(
                    when {
                        open -> c.selected
                        flash > 0f -> c.selected.copy(alpha = flash)
                        hovered -> c.ink.copy(alpha = 0.05f)
                        else -> Color.Transparent
                    },
                )
                .hoverable(src)
                .press(onClick, label = "Queue", tag = "np_queue"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RichIcons.Playlist, null, tint = if (open) c.accent else c.ink, modifier = Modifier.size(17.dp).graphicsLayer {
                rotationZ = if (!running) 0f else when {
                    t < 0.09f -> seg(t, 0.02f, 0.09f, 0f, -14f)
                    t < 0.19f -> seg(t, 0.09f, 0.19f, -14f, 10f, EaseInOut)
                    t < 0.29f -> seg(t, 0.19f, 0.29f, 10f, -5f, EaseInOut)
                    else -> seg(t, 0.29f, 0.39f, -5f, 0f)
                }
            })
        }
        if (count > 0) Box(
            Modifier.offset(20.dp, (-2).dp).height(11.dp).width(if (count > 9) 18.dp else 14.dp)
                .graphicsLayer { val k = if (running) seg2(t, 0.04f, 0.16f, 0.51f, 1f, 1.45f, 1f, EaseOut, Bouncy) else 1f; scaleX = k; scaleY = k }
                .clip(RoundedCornerShape(7.dp)).background(c.accentFill),
            contentAlignment = Alignment.Center,
        ) {
            val old = (count - fx.queueAdded).coerceAtLeast(0)
            if (running && old != count) Text(old.toString(), fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, lineHeight = 11.sp, color = Color.White, modifier = Modifier.graphicsLayer {
                alpha = seg(t, 0.06f, 0.18f, 1f, 0f); translationY = seg(t, 0.06f, 0.18f, 0f, -4f) * density
            })
            Text(if (count > 99) "99" else count.toString(), fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, lineHeight = 11.sp, color = Color.White, modifier = Modifier.graphicsLayer {
                if (running && old != count) { alpha = seg(t, 0.14f, 0.28f, 0f, 1f); translationY = seg(t, 0.14f, 0.28f, 4f, 0f) * density }
            })
        }
    }
}

/** A small round button (More). */
@Composable
internal fun SmallRound(icon: ImageVector, label: String, onClick: () -> Unit, size: Dp, tag: String? = null, modifier: Modifier = Modifier, tint: Color? = null) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(
        modifier.size(size).clip(CircleShape).background(if (hovered) c.ink.copy(alpha = 0.05f) else Color.Transparent).hoverable(src).press(onClick, label = label, tag = tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint ?: c.muted, modifier = Modifier.size(17.dp)) }
}
