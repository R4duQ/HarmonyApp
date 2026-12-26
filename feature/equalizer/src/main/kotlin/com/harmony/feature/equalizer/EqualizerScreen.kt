package com.harmony.feature.equalizer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.harmony.clarity.rememberSessionBypassed
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.EqClarity
import com.harmony.core.model.EqPresets
import com.harmony.core.model.EqSettings
import com.harmony.core.model.ProEq
import com.harmony.core.model.StudioSession
import com.harmony.core.ui.component.EditorialCircleButton
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.component.EditorialSwitch
import com.harmony.core.ui.component.LocalFloatingChromeHeight
import com.harmony.core.ui.component.bluePalette
import com.harmony.core.ui.theme.Figtree
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomColors
import com.harmony.core.ui.theme.RoomType
import com.harmony.core.ui.theme.reducedMotion
import com.harmony.domain.playback.ConnectController
import com.harmony.domain.playback.EqLive
import com.harmony.domain.playback.EqOutput
import com.harmony.domain.playback.EqStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * All writes go to the DataStore only; SettingsApplier pushes the change into
 * the live audio chain.
 */
@HiltViewModel
class EqualizerViewModel @Inject constructor(
    private val settings: SettingsRepository,
    connect: ConnectController,
) : ViewModel() {
    val output = connect.state

    val eq: StateFlow<EqSettings> = settings.settings.map { it.eq }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EqSettings())

    /** What the engine is doing: the output, its rate, bit-perfect. */
    val status: StateFlow<EqStatus> = EqLive.status

    fun setEnabled(on: Boolean) = update { it.copy(enabled = on) }

    /** EQ ON. */
    fun toggle() = update { it.copy(enabled = !it.enabled) }

    /** AUTO LIVE; switching it on switches the equalizer on too. */
    fun toggleAuto() = update {
        val on = !it.autoActive
        it.copy(auto = on, enabled = it.enabled || on, pro = if (on) it.pro.copy(on = false) else it.pro)
    }

    fun setBand(index: Int, gainDb: Float) = update { current ->
        current.copy(
            enabled = true,
            pro = current.pro.copy(on = false),
            bandGainsDb = EqSettings.sanitize(
                current.bandGainsDb.toMutableList().also {
                    it[index] = gainDb.coerceIn(-EqSettings.MAX_GAIN_DB, EqSettings.MAX_GAIN_DB)
                },
            ),
        )
    }

    fun applyPreset(name: String) {
        val preset = EqPresets.named(name) ?: return
        update { it.copy(enabled = true, bandGainsDb = preset, pro = it.pro.copy(on = false)) }
    }

    /** FLAT: every slider and the preamp at 0. Auto keeps listening. */
    fun flat() = update { it.copy(bandGainsDb = EqSettings.FLAT, preampDb = 0f) }

    fun setBitPerfect(on: Boolean) = update { it.copy(bitPerfectUsb = on) }

    /** The card displays effective state. If the main EQ was turned off,
     * the first tap must restore Clarity even when its saved flag is true. */
    fun toggleClarity() = update { it.copy(enabled = true, clarity = !(it.enabled && it.clarity)) }

    fun setClarityIntensity(value: Float) = update { it.copy(clarityIntensity = EqClarity.intensity(value)) }

    fun setClarityBalance(value: Float) = update { it.copy(clarityBalance = EqClarity.balance(value)) }

    fun setStudio(studio: ClarityStudio) = update { it.copy(studio = studio.safe()) }

    /** Dragging a point changes this many times a second: only the newest is worth saving. */
    private val proEdits = Channel<ProEq>(Channel.CONFLATED)

    fun setPro(pro: ProEq) { proEdits.trySend(pro) }

    init {
        viewModelScope.launch {
            for (pro in proEdits) save { it.copy(pro = pro, enabled = it.enabled || pro.on) }
        }
    }

    private val updateMutex = Mutex()

    private fun update(transform: (EqSettings) -> EqSettings) {
        viewModelScope.launch { save(transform) }
    }

    private suspend fun save(transform: (EqSettings) -> EqSettings) = updateMutex.withLock {
        settings.setEq(transform(settings.settings.first().eq))
    }
}

// =====================================================================
//  Tile Definitions
// =====================================================================

internal enum class EqTile(
    val tag: String,
    val title: String,
    val originX: Float,
    val originY: Float,
) {
    GRAPHIC_EQ("eq_tile_graphic", "Graphic EQ", 0.24f, 0.30f),
    CLARITY("eq_tile_clarity", "Clarity", 0.76f, 0.30f),
    AUTO_LIVE("eq_tile_auto", "Auto live", 0.24f, 0.68f),
    OUTPUT("eq_tile_output", "Output", 0.76f, 0.68f),
    PRO("eq_tile_pro", "Pro", 0.5f, 0.92f),
}

// =====================================================================
//  Screen Entry Point
// =====================================================================

@Composable
fun EqualizerScreen(
    onBack: (() -> Unit)? = null,
    viewModel: EqualizerViewModel = hiltViewModel(),
) {
    val eq by viewModel.eq.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val output by viewModel.output.collectAsStateWithLifecycle()

    EqualizerContent(
        eq = eq,
        status = status,
        receiver = output.active?.name,
        onBack = onBack,
        onSetEnabled = viewModel::setEnabled,
        onToggleEq = viewModel::toggle,
        onToggleAuto = viewModel::toggleAuto,
        onBand = viewModel::setBand,
        onApplyPreset = viewModel::applyPreset,
        onFlat = viewModel::flat,
        onSetBitPerfect = viewModel::setBitPerfect,
        onToggleClarity = viewModel::toggleClarity,
        onClarityIntensity = viewModel::setClarityIntensity,
        onClarityBalance = viewModel::setClarityBalance,
        onStudio = viewModel::setStudio,
        onPro = viewModel::setPro,
    )
}

@Composable
internal fun EqualizerContent(
    eq: EqSettings,
    status: EqStatus,
    receiver: String?,
    onBack: (() -> Unit)?,
    onSetEnabled: (Boolean) -> Unit,
    onToggleEq: () -> Unit,
    onToggleAuto: () -> Unit,
    onBand: (Int, Float) -> Unit,
    onApplyPreset: (String) -> Unit,
    onFlat: () -> Unit,
    onSetBitPerfect: (Boolean) -> Unit,
    onToggleClarity: () -> Unit,
    onClarityIntensity: (Float) -> Unit,
    onClarityBalance: (Float) -> Unit,
    onStudio: (ClarityStudio) -> Unit,
    onPro: (ProEq) -> Unit = {},
    telemetry: LiveDspTelemetry = rememberLiveDspTelemetry(),
    initialTile: EqTile? = null,
) {
    val room = Room
    val palette = bluePalette()
    val isReduced = reducedMotion
    val haptics = LocalHapticFeedback.current
    val sessionBypassed = rememberSessionBypassed()
    // Pro rests the ten bands and Auto without touching what's saved for them.
    val sliders = if (eq.pro.on) eq.copy(enabled = false, auto = false) else eq

    var selectedTile by remember { mutableStateOf(initialTile) }
    var lastTile by remember { mutableStateOf(initialTile) }
    var studioOpen by remember { mutableStateOf(false) }

    val modalProgress = remember { Animatable(if (initialTile != null) 1f else 0f) }
    LaunchedEffect(selectedTile, isReduced) {
        if (selectedTile != null) {
            lastTile = selectedTile
            if (isReduced) {
                modalProgress.animateTo(1f, tween(120))
            } else {
                modalProgress.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 460f))
            }
        } else {
            if (isReduced) {
                modalProgress.animateTo(0f, tween(100))
            } else {
                modalProgress.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 560f))
            }
        }
    }

    val bgScale by animateFloatAsState(
        targetValue = if (selectedTile != null && !isReduced) 0.94f else 1f,
        animationSpec = if (isReduced) tween(100) else spring(dampingRatio = 0.86f, stiffness = 460f),
        label = "eqBgScale",
    )

    BackHandler(enabled = selectedTile != null && !studioOpen) {
        selectedTile = null
    }

    val openTile: (EqTile) -> Unit = { tile ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        lastTile = tile
        selectedTile = tile
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(room.ground)
            .drawBehind {
                drawCircle(
                    Brush.radialGradient(
                        listOf(room.amber.copy(alpha = if (room.isDark) 0.14f else 0.08f), Color.Transparent),
                        center = Offset(size.width * 0.18f, 0f),
                        radius = size.width * 0.85f,
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.18f, 0f),
                )
                drawCircle(
                    Brush.radialGradient(
                        listOf(room.slate.copy(alpha = if (room.isDark) 0.09f else 0.05f), Color.Transparent),
                        center = Offset(size.width * 0.92f, size.height * 0.16f),
                        radius = size.width * 0.65f,
                    ),
                    radius = size.width * 0.65f,
                    center = Offset(size.width * 0.92f, size.height * 0.16f),
                )
            },
    ) {
        // ---- Base Screen: Header + Strip + 2×2 Square Bento Grid ----
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = bgScale
                    scaleY = bgScale
                }
                .verticalScroll(rememberScrollState())
                .padding(bottom = LocalFloatingChromeHeight.current),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 580.dp)
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    EditorialCircleButton(
                        onClick = onBack,
                        contentDescription = "Back",
                        palette = palette,
                        modifier = Modifier.padding(end = 14.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Equalizer",
                        style = RoomType.display,
                        color = room.ink,
                    )
                    Text(
                        text = when {
                            status.bitPerfect -> "Bit-perfect · DAC gets the file untouched"
                            !eq.enabled -> "Off · music plays flat"
                            sessionBypassed -> "Session bypassed · tap Clarity to restore"
                            eq.pro.on -> "Pro · ${proSummary(eq.pro)}"
                            eq.clarity -> "Clarity · ${if (eq.studio.classic) "Classic" else eq.studio.mode.name}"
                            eq.auto -> "Auto live · adaptive balance"
                            else -> EqPresets.matching(eq.bandGainsDb)?.let { "Preset · $it" } ?: "Active · custom curve"
                        },
                        style = RoomType.bodySmall,
                        color = if (eq.enabled || status.bitPerfect) room.ink else room.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                EditorialSwitch(
                    checked = eq.enabled,
                    onCheckedChange = onSetEnabled,
                    palette = palette,
                    modifier = Modifier.testTag("eq_master_switch"),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 580.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Live hardware & activity strip.
                HardwareActivityStrip(
                    eq = eq,
                    status = status,
                    telemetry = telemetry,
                    room = room,
                    onClick = { openTile(EqTile.OUTPUT) },
                )

                // Optional Session Bypassed quick-restore pill.
                if (sessionBypassed) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(room.amberSoft)
                            .border(1.dp, room.amber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) {
                                if (StudioSession.bypassed) StudioSession.toggle()
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Clarity session bypassed",
                            style = RoomType.labelSmall,
                            color = room.onAmberSoft,
                        )
                        Text(
                            "Restore",
                            style = RoomType.labelSmall,
                            color = room.amberText,
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))

                // 2×2 Square Bento Grid (2 top, 2 bottom).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GraphicEqTile(
                        eq = sliders,
                        proOn = eq.proActive,
                        status = status,
                        telemetry = telemetry,
                        room = room,
                        onClick = { openTile(EqTile.GRAPHIC_EQ) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                    ClarityTile(
                        eq = eq,
                        status = status,
                        sessionBypassed = sessionBypassed,
                        room = room,
                        onClick = { openTile(EqTile.CLARITY) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AutoLiveTile(
                        eq = sliders,
                        status = status,
                        room = room,
                        onClick = { openTile(EqTile.AUTO_LIVE) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                    OutputTile(
                        status = status,
                        room = room,
                        onClick = { openTile(EqTile.OUTPUT) },
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                    )
                }

                BentoSquareTile(
                    tag = EqTile.PRO.tag,
                    icon = Icons.Rounded.Tune,
                    title = EqTile.PRO.title,
                    subtitle = when {
                        status.bitPerfect -> "Bypassed"
                        eq.pro.bands.isEmpty() -> "Free bands · AutoEQ import"
                        else -> proSummary(eq.pro)
                    },
                    badge = if (eq.proActive && !status.bitPerfect) "ON" else "OFF",
                    active = eq.proActive && !status.bitPerfect,
                    accent = room.amberText,
                    room = room,
                    onClick = { openTile(EqTile.PRO) },
                    modifier = Modifier.fillMaxWidth().height(176.dp),
                ) {
                    ProPreview(eq.pro, eq.proActive && !status.bitPerfect, room)
                }

                Text(
                    text = "Tap any card to zoom in and tune",
                    style = RoomType.micro,
                    color = room.muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
                )
            }
        }

        // ---- Centered Origin-Aware Zoom-In Window ----
        val activeTile = selectedTile ?: lastTile
        val progress = modalProgress.value
        if (activeTile != null && (selectedTile != null || progress > 0.01f)) {
            ZoomedTileOverlay(
                tile = activeTile,
                progress = progress,
                isReduced = isReduced,
                eq = eq,
                sliders = sliders,
                onPro = onPro,
                status = status,
                receiver = receiver,
                palette = palette,
                room = room,
                telemetry = telemetry,
                onDismiss = { selectedTile = null },
                onSetEnabled = onSetEnabled,
                onToggleEq = onToggleEq,
                onToggleAuto = onToggleAuto,
                onBand = onBand,
                onApplyPreset = onApplyPreset,
                onFlat = onFlat,
                onSetBitPerfect = onSetBitPerfect,
                onToggleClarity = onToggleClarity,
                onClarityIntensity = onClarityIntensity,
                onClarityBalance = onClarityBalance,
                onStudio = onStudio,
                onOpenStudio = {
                    if (eq.studio.classic) onStudio(eq.studio.copy(classic = false))
                    studioOpen = true
                },
            )
        }

        if (studioOpen && !eq.studio.classic) {
            StudioDialog(
                eq = eq,
                on = eq.enabled && eq.clarity && !status.bitPerfect,
                bitPerfect = status.bitPerfect,
                receiver = receiver,
                palette = palette,
                change = onStudio,
                close = { studioOpen = false },
            )
        }
    }
}

// =====================================================================
//  Header Activity Strip
// =====================================================================

@Composable
private fun HardwareActivityStrip(
    eq: EqSettings,
    status: EqStatus,
    telemetry: LiveDspTelemetry,
    room: RoomColors,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val dotColor = when {
        status.bitPerfect -> room.moss
        eq.enabled -> room.amber
        else -> room.faint
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(room.surface)
            .border(1.dp, room.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Text(
            text = hardwareBadge(status),
            style = RoomType.caption,
            color = room.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // Compact 8-bar real-time activity indicator reading frameTick directly.
        Canvas(Modifier.width(34.dp).height(16.dp)) {
            telemetry.frameTick.longValue
            val barCount = 8
            val gap = 1.8.dp.toPx()
            val w = (size.width - gap * (barCount - 1)) / barCount
            val barColor = if (eq.enabled && !status.bitPerfect) room.amber else room.faint
            for (i in 0 until barCount) {
                val idx = (i * telemetry.bars.size / barCount).coerceIn(0, telemetry.bars.lastIndex)
                val level = if (telemetry.live) telemetry.bars[idx].coerceIn(0.15f, 1f) else 0.18f
                val h = size.height * level
                drawRoundRect(
                    color = barColor.copy(alpha = if (telemetry.live) 0.9f else 0.35f),
                    topLeft = Offset(i * (w + gap), size.height - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(w / 2f),
                )
            }
        }
    }
}

// =====================================================================
//  2×2 Square Bento Tiles
// =====================================================================

@Composable
private fun BentoSquareTile(
    tag: String,
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String,
    active: Boolean,
    accent: Color,
    room: RoomColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "tilePressScale",
    )
    val shape = RoundedCornerShape(24.dp)
    val surfaceTop = if (room.isDark) Color(0xFF222824) else Color(0xFFFFFFFF)
    val surfaceBottom = if (room.isDark) Color(0xFF171B18) else Color(0xFFEAEFE9)
    val borderColor = if (active) accent.copy(alpha = 0.55f) else room.line

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (room.isDark) 6.dp else 4.dp,
                shape = shape,
                ambientColor = if (active) accent.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = if (room.isDark) 0.40f else 0.12f),
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(surfaceTop, surfaceBottom)))
            .border(1.25.dp, borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = "$title, $subtitle" }
            .testTag(tag)
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // Top row: icon well + status pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) accent.copy(alpha = 0.16f) else room.raised)
                    .border(1.dp, if (active) accent.copy(alpha = 0.35f) else room.line.copy(alpha = 0.6f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) accent else room.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = badge,
                fontFamily = Figtree,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = if (active) accent else room.muted,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) accent.copy(alpha = 0.14f) else room.raised)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }

        // Inset dark Room.record instrument preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(room.record)
                .border(1.dp, room.line.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            preview()
        }

        // Bottom title + 1-line summary + expand glyph
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = RoomType.title,
                    color = room.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = RoomType.micro,
                    color = room.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.OpenInFull,
                contentDescription = null,
                tint = room.faint,
                modifier = Modifier.padding(bottom = 2.dp).size(13.dp),
            )
        }
    }
}

@Composable
private fun GraphicEqTile(
    eq: EqSettings,
    proOn: Boolean,
    status: EqStatus,
    telemetry: LiveDspTelemetry,
    room: RoomColors,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val active = eq.enabled && !status.bitPerfect
    val preset = EqPresets.matching(eq.bandGainsDb)
    val subtitle = when {
        status.bitPerfect -> "Bypassed"
        proOn -> "Resting · Pro is on"
        !eq.enabled -> "Flat · 10 bands"
        preset != null -> preset
        else -> "Custom curve"
    }
    BentoSquareTile(
        tag = EqTile.GRAPHIC_EQ.tag,
        icon = Icons.Rounded.Equalizer,
        title = EqTile.GRAPHIC_EQ.title,
        subtitle = subtitle,
        badge = if (active) "ON" else "OFF",
        active = active,
        accent = room.amberText,
        room = room,
        onClick = onClick,
        modifier = modifier,
    ) {
        val gains = eq.bandGainsDb
        val curveColor = if (active) room.recordLive else room.onRecordMuted.copy(alpha = 0.45f)
        val gridLine = room.onRecord.copy(alpha = 0.14f)
        val barColor = room.recordLive.copy(alpha = if (active) 0.28f else 0.10f)
        Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
            telemetry.frameTick.longValue
            val mid = size.height / 2f
            drawLine(gridLine, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
            // Subtle live spectrum backdrop
            val bars = 12
            val gap = 2.dp.toPx()
            val bw = (size.width - gap * (bars - 1)) / bars
            for (i in 0 until bars) {
                val idx = (i * telemetry.bars.size / bars).coerceIn(0, telemetry.bars.lastIndex)
                val level = if (telemetry.live) telemetry.bars[idx].coerceIn(0f, 1f) else 0f
                val h = level * size.height * 0.72f
                if (h > 1f) {
                    drawRoundRect(barColor, Offset(i * (bw + gap), size.height - h), Size(bw, h), CornerRadius(2f))
                }
            }
            // Smooth Catmull-Rom curve of the 10 sliders
            val n = gains.size.coerceAtLeast(2)
            val xs = FloatArray(n) { size.width * (it + 0.5f) / n }
            val ys = FloatArray(n) {
                mid - (gains[it] / EqSettings.MAX_GAIN_DB).coerceIn(-1f, 1f) * size.height * 0.36f
            }
            val path = Path().apply {
                moveTo(xs[0], ys[0])
                for (i in 0 until n - 1) {
                    val i0 = (i - 1).coerceAtLeast(0)
                    val i3 = (i + 2).coerceAtMost(n - 1)
                    cubicTo(
                        xs[i] + (xs[i + 1] - xs[i0]) / 6f, ys[i] + (ys[i + 1] - ys[i0]) / 6f,
                        xs[i + 1] - (xs[i3] - xs[i]) / 6f, ys[i + 1] - (ys[i3] - ys[i]) / 6f,
                        xs[i + 1], ys[i + 1],
                    )
                }
            }
            if (active) drawPath(path, curveColor.copy(alpha = 0.25f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, curveColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun ClarityTile(
    eq: EqSettings,
    status: EqStatus,
    sessionBypassed: Boolean,
    room: RoomColors,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val active = eq.enabled && eq.clarity && !status.bitPerfect
    val classic = eq.studio.classic
    val badge = when {
        sessionBypassed && active -> "BYPASS"
        !active -> "OFF"
        classic -> "CLASSIC"
        else -> "STUDIO"
    }
    val subtitle = when {
        status.bitPerfect -> "Paused"
        !active -> "Adaptive balance"
        sessionBypassed -> "Session bypassed"
        classic -> "Int ${(eq.clarityIntensity * 100).roundToInt()}%"
        else -> "R ${eq.studio.recover.roundToInt()} · T ${eq.studio.tame.roundToInt()}"
    }
    BentoSquareTile(
        tag = EqTile.CLARITY.tag,
        icon = Icons.Rounded.GraphicEq,
        title = EqTile.CLARITY.title,
        subtitle = subtitle,
        badge = badge,
        active = active,
        accent = if (sessionBypassed && active) room.slate else room.amberText,
        room = room,
        onClick = onClick,
        modifier = modifier,
    ) {
        val recoverScale = if (active) {
            if (classic) eq.clarityIntensity.coerceIn(0.25f, 1f) else (eq.studio.recover / 120f).coerceIn(0.2f, 1f)
        } else 0.22f
        val tameScale = if (active) {
            if (classic) (1f - eq.clarityBalance * 0.4f).coerceIn(0.25f, 1f) else (eq.studio.tame / 120f).coerceIn(0.2f, 1f)
        } else 0.18f
        val recoverColor = if (active) room.recordLive else room.onRecordMuted.copy(alpha = 0.35f)
        val tameColor = if (active) room.slate else room.onRecordMuted.copy(alpha = 0.22f)
        val gridLine = room.onRecord.copy(alpha = 0.14f)
        Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
            val mid = size.height / 2f
            drawLine(gridLine, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
            val steps = 40
            val p1 = Path()
            val p2 = Path()
            for (i in 0..steps) {
                val t = i / steps.toFloat()
                val x = t * size.width
                val env = sin(t * PI).toFloat()
                val y1 = mid - sin(t * PI * 3.0).toFloat() * env * size.height * 0.36f * recoverScale
                val y2 = mid + sin(t * PI * 2.5 + 0.8).toFloat() * env * size.height * 0.32f * tameScale
                if (i == 0) {
                    p1.moveTo(x, y1)
                    p2.moveTo(x, y2)
                } else {
                    p1.lineTo(x, y1)
                    p2.lineTo(x, y2)
                }
            }
            if (active) {
                drawPath(p1, recoverColor.copy(alpha = 0.24f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            }
            drawPath(p2, tameColor, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
            drawPath(p1, recoverColor, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun AutoLiveTile(
    eq: EqSettings,
    status: EqStatus,
    room: RoomColors,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val active = eq.enabled && eq.auto && !status.bitPerfect
    val resting = active && eq.clarity
    val badge = when {
        resting -> "RESTING"
        active -> "AUTO"
        else -> "OFF"
    }
    val subtitle = when {
        resting -> "Yields to Clarity"
        active -> if (status.output == EqOutput.PHONE_SPEAKER) "Midrange target" else "−4.5 dB/oct"
        else -> "Spectral balance"
    }
    BentoSquareTile(
        tag = EqTile.AUTO_LIVE.tag,
        icon = Icons.Rounded.AutoAwesome,
        title = EqTile.AUTO_LIVE.title,
        subtitle = subtitle,
        badge = badge,
        active = active,
        accent = if (resting) room.muted else room.slate,
        room = room,
        onClick = onClick,
        modifier = modifier,
    ) {
        val isSpeaker = status.output == EqOutput.PHONE_SPEAKER
        val strokeColor = if (active && !resting) room.slate else room.onRecordMuted.copy(alpha = 0.42f)
        val gridLine = room.onRecord.copy(alpha = 0.14f)
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            val mid = size.height / 2f
            drawLine(gridLine, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
            val pts = if (isSpeaker) {
                listOf(0.82f, 0.72f, 0.48f, 0.34f, 0.36f, 0.46f, 0.62f)
            } else {
                listOf(0.24f, 0.34f, 0.44f, 0.52f, 0.58f, 0.64f, 0.70f)
            }
            val xs = FloatArray(pts.size) { size.width * it / (pts.size - 1) }
            val ys = FloatArray(pts.size) { size.height * pts[it] }
            val path = Path().apply {
                moveTo(xs[0], ys[0])
                for (i in 0 until xs.size - 1) {
                    val cx = (xs[i] + xs[i + 1]) / 2f
                    cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
                }
            }
            if (active && !resting) {
                drawPath(path, strokeColor.copy(alpha = 0.25f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            }
            drawPath(path, strokeColor, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
            for (i in listOf(0, 3, 6)) {
                drawCircle(
                    color = if (active && !resting) strokeColor else room.onRecordMuted.copy(alpha = 0.4f),
                    radius = 3.dp.toPx(),
                    center = Offset(xs[i], ys[i]),
                )
            }
        }
    }
}

@Composable
private fun OutputTile(
    status: EqStatus,
    room: RoomColors,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val icon = when (status.output) {
        EqOutput.USB_DAC -> Icons.Rounded.Usb
        EqOutput.BLUETOOTH -> Icons.Rounded.Bluetooth
        EqOutput.WIRED_HEADPHONES -> Icons.Rounded.Headphones
        EqOutput.PHONE_SPEAKER -> Icons.Rounded.Speaker
    }
    val rateText = when {
        status.sampleRate <= 0 -> "--"
        status.sampleRate % 1000 == 0 -> "${status.sampleRate / 1000} kHz"
        else -> "${"%.1f".format(Locale.US, status.sampleRate / 1000.0)} kHz"
    }
    BentoSquareTile(
        tag = EqTile.OUTPUT.tag,
        icon = icon,
        title = EqTile.OUTPUT.title,
        subtitle = status.output.label,
        badge = if (status.bitPerfect) "DIRECT" else "FLOAT",
        active = status.bitPerfect,
        accent = if (status.bitPerfect) room.moss else room.amberText,
        room = room,
        onClick = onClick,
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 6.dp),
        ) {
            Text(
                text = rateText,
                style = RoomType.nameL.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                color = if (status.bitPerfect) room.moss else room.onRecord,
                maxLines = 1,
            )
            Text(
                text = if (status.bitPerfect) "Bit-perfect USB" else "32-bit float DSP",
                fontFamily = Figtree,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Medium,
                color = room.onRecordMuted,
                maxLines = 1,
            )
                Text(
                    text = "${status.output.highPassHz} Hz · ${fmtMinus("%.1f".format(Locale.US, status.output.ceilingDb))} dB",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    lineHeight = 12.sp,
                    color = room.onRecordMuted.copy(alpha = 0.72f),
                    maxLines = 1,
                )
        }
    }
}

// =====================================================================
//  Centered Zoom-In Modal Window
// =====================================================================

@Composable
private fun ZoomedTileOverlay(
    tile: EqTile,
    progress: Float,
    isReduced: Boolean,
    eq: EqSettings,
    sliders: EqSettings,
    onPro: (ProEq) -> Unit,
    status: EqStatus,
    receiver: String?,
    palette: EditorialPalette,
    room: RoomColors,
    telemetry: LiveDspTelemetry,
    onDismiss: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onToggleEq: () -> Unit,
    onToggleAuto: () -> Unit,
    onBand: (Int, Float) -> Unit,
    onApplyPreset: (String) -> Unit,
    onFlat: () -> Unit,
    onSetBitPerfect: (Boolean) -> Unit,
    onToggleClarity: () -> Unit,
    onClarityIntensity: (Float) -> Unit,
    onClarityBalance: (Float) -> Unit,
    onStudio: (ClarityStudio) -> Unit,
    onOpenStudio: () -> Unit,
) {
    val maxHeightDp = (LocalConfiguration.current.screenHeightDp * 0.84f).dp
    val clamped = progress.coerceIn(0f, 1f)

    Box(Modifier.fillMaxSize()) {
        // Scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f * clamped))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        // Centered zooming card
        val windowShape = RoundedCornerShape(28.dp)
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = maxHeightDp)
                .graphicsLayer {
                    val s = if (isReduced) 1f else 0.72f + 0.28f * progress
                    scaleX = s
                    scaleY = s
                    alpha = clamped
                    transformOrigin = TransformOrigin(tile.originX, tile.originY)
                }
                .shadow(24.dp, windowShape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(windowShape)
                .background(room.surface)
                .border(1.dp, room.line, windowShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .testTag("eq_modal_window"),
        ) {
            // Modal header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val (icon, subtitle) = when (tile) {
                    EqTile.GRAPHIC_EQ -> Icons.Rounded.Equalizer to "10 bands · ±12 dB"
                    EqTile.CLARITY -> Icons.Rounded.GraphicEq to (if (eq.studio.classic) "Classic · 24 bands" else "Studio · 40 bands")
                    EqTile.AUTO_LIVE -> Icons.Rounded.AutoAwesome to (if (status.output == EqOutput.PHONE_SPEAKER) "Target: midrange" else "Target: −4.5 dB/oct")
                    EqTile.OUTPUT -> when (status.output) {
                        EqOutput.USB_DAC -> Icons.Rounded.Usb
                        EqOutput.BLUETOOTH -> Icons.Rounded.Bluetooth
                        EqOutput.WIRED_HEADPHONES -> Icons.Rounded.Headphones
                        EqOutput.PHONE_SPEAKER -> Icons.Rounded.Speaker
                    } to status.output.label
                    EqTile.PRO -> Icons.Rounded.Tune to "Up to 10 free bands · ±12 dB"
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(room.amberSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = room.amberText, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(tile.title, style = RoomType.nameL, color = room.ink, maxLines = 1)
                    Text(subtitle, style = RoomType.micro, color = room.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when (tile) {
                    EqTile.GRAPHIC_EQ -> EditorialSwitch(
                        checked = sliders.enabled,
                        // Under Pro this hands the sound back to the sliders.
                        onCheckedChange = {
                            if (eq.pro.on) onPro(eq.pro.copy(on = false))
                            onSetEnabled(it)
                        },
                        palette = palette,
                        modifier = Modifier.testTag("eq_graphic_switch"),
                    )
                    EqTile.CLARITY -> EditorialSwitch(
                        checked = eq.enabled && eq.clarity && !status.bitPerfect,
                        onCheckedChange = { if (!status.bitPerfect) onToggleClarity() },
                        palette = palette,
                        modifier = Modifier.testTag("eq_clarity_switch"),
                    )
                    EqTile.AUTO_LIVE -> EditorialSwitch(
                        checked = eq.autoActive,
                        onCheckedChange = { onToggleAuto() },
                        palette = palette,
                        modifier = Modifier.testTag("eq_auto_switch"),
                    )
                    EqTile.OUTPUT -> Unit
                    EqTile.PRO -> EditorialSwitch(
                        checked = eq.proActive && !status.bitPerfect,
                        onCheckedChange = { if (!status.bitPerfect) onPro(eq.pro.copy(on = !eq.proActive)) },
                        palette = palette,
                        modifier = Modifier.testTag("eq_pro_switch"),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(room.raised)
                        .border(1.dp, room.line, CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close" }
                        .testTag("eq_modal_close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = room.ink, modifier = Modifier.size(18.dp))
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(room.line.copy(alpha = 0.7f)))

            // Scrollable body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (tile) {
                    EqTile.GRAPHIC_EQ -> {
                        if (eq.proActive) {
                            Text(
                                "Pro is on and takes the place of these bands. Moving one turns Pro off; its bands stay saved.",
                                style = RoomType.bodySmall,
                                color = room.amberText,
                            )
                        }
                        LiveEqualizerPanel(
                            eq = sliders,
                            status = status,
                            telemetry = telemetry,
                            onToggleEq = onToggleEq,
                            onToggleAuto = onToggleAuto,
                            onBand = onBand,
                            onFlat = onFlat,
                            showEqToggle = false,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Presets", style = RoomType.nameM, color = room.ink)
                                Text("${EqPresets.ALL.size} curves", style = RoomType.micro, color = room.muted)
                            }
                            PresetGallery(eq.bandGainsDb, room, onApplyPreset)
                        }
                        Text(
                            "Drag a band to adjust, tap to jump, double-tap to centre at 0 dB. The white marker is yours; the glowing one is what plays.",
                            style = RoomType.bodySmall,
                            color = room.muted,
                        )
                    }

                    EqTile.CLARITY -> ClarityModalContent(
                        eq = eq,
                        status = status,
                        onIntensity = onClarityIntensity,
                        onBalance = onClarityBalance,
                        onStudio = onStudio,
                        onOpenStudio = onOpenStudio,
                        receiver = receiver,
                    )

                    EqTile.AUTO_LIVE -> AutoModalContent(
                        eq = sliders,
                        status = status,
                        room = room,
                    )

                    EqTile.PRO -> ProModalContent(
                        eq = eq,
                        bitPerfect = status.bitPerfect,
                        palette = palette,
                        room = room,
                        onPro = onPro,
                    )

                    EqTile.OUTPUT -> OutputModalContent(
                        eq = eq,
                        status = status,
                        palette = palette,
                        room = room,
                        onSetBitPerfect = onSetBitPerfect,
                    )
                }
            }
        }
    }
}

// =====================================================================
//  Graphic EQ Modal: Preset Gallery
// =====================================================================

@Composable
private fun PresetGallery(gains: List<Float>, room: RoomColors, onPreset: (String) -> Unit) {
    val current = EqPresets.matching(gains)
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(current) {
        val index = EqPresets.ALL.indexOfFirst { it.first == current }
        if (index > 0) scroll.animateScrollTo(with(density) { ((116 + 10) * index - 36).dp.roundToPx() }.coerceAtLeast(0))
    }
    Row(
        Modifier.horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EqPresets.ALL.forEach { (name, preset) ->
            val selected = name == current
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .width(116.dp)
                    .clip(shape)
                    .background(if (selected) room.amberSoft else room.raised)
                    .border(if (selected) 1.5.dp else 1.dp, if (selected) room.amber else room.line, shape)
                    .clickable(role = Role.Button) { onPreset(name) }
                    .testTag("eq_preset_$name")
                    .padding(10.dp),
            ) {
                MiniCurve(preset, selected, room, Modifier.fillMaxWidth().height(40.dp))
                Spacer(Modifier.height(8.dp))
                Text(
                    text = name,
                    style = RoomType.labelSmall,
                    color = if (selected) room.onAmberSoft else room.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MiniCurve(gains: List<Float>, selected: Boolean, room: RoomColors, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).background(room.record)) {
        val mid = size.height / 2f
        drawLine(room.onRecord.copy(alpha = 0.14f), Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
        val n = gains.size
        val xs = FloatArray(n) { size.width * (it + 0.5f) / n }
        val ys = FloatArray(n) { mid - (gains[it] / EqSettings.MAX_GAIN_DB).coerceIn(-1f, 1f) * size.height * 0.40f }
        val path = Path().apply {
            moveTo(xs[0], ys[0])
            for (i in 0 until n - 1) {
                val i0 = (i - 1).coerceAtLeast(0)
                val i3 = (i + 2).coerceAtMost(n - 1)
                cubicTo(
                    xs[i] + (xs[i + 1] - xs[i0]) / 6f, ys[i] + (ys[i + 1] - ys[i0]) / 6f,
                    xs[i + 1] - (xs[i3] - xs[i]) / 6f, ys[i + 1] - (ys[i3] - ys[i]) / 6f,
                    xs[i + 1], ys[i + 1],
                )
            }
        }
        drawPath(
            path,
            if (selected) room.recordLive else room.onRecord.copy(alpha = 0.72f),
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

// =====================================================================
//  Auto Live Modal Content
// =====================================================================

@Composable
private fun AutoModalContent(
    eq: EqSettings,
    status: EqStatus,
    room: RoomColors,
) {
    val on = eq.enabled && eq.auto && !status.bitPerfect
    val resting = on && eq.clarity
    val isSpeaker = status.output == EqOutput.PHONE_SPEAKER

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (on && !resting) room.amberSoft else room.raised)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (on && !resting) room.slate else room.faint),
        )
        Text(
            text = when {
                status.bitPerfect -> "Paused while Bit-perfect USB is active"
                resting -> "Resting while Clarity sets the bands"
                on -> "Listening · aiming at ${autoTarget(status.output)}"
                else -> "Off · your sliders play unchanged"
            },
            style = RoomType.caption,
            color = if (on && !resting) room.onAmberSoft else room.muted,
        )
    }

    // Visual target curve with annotated spectral zones.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(room.record)
            .border(1.dp, room.line.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(126.dp)) {
            val mid = size.height / 2f
            drawLine(room.onRecord.copy(alpha = 0.14f), Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
            val pts = if (isSpeaker) {
                listOf(0.84f, 0.72f, 0.44f, 0.30f, 0.32f, 0.46f, 0.62f)
            } else {
                listOf(0.22f, 0.33f, 0.42f, 0.50f, 0.58f, 0.66f, 0.74f)
            }
            val xs = FloatArray(pts.size) { size.width * it / (pts.size - 1) }
            val ys = FloatArray(pts.size) { size.height * pts[it] }
            val path = Path().apply {
                moveTo(xs[0], ys[0])
                for (i in 0 until xs.size - 1) {
                    val cx = (xs[i] + xs[i + 1]) / 2f
                    cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
                }
            }
            val color = if (on && !resting) room.slate else room.onRecordMuted
            if (on && !resting) {
                drawPath(path, color.copy(alpha = 0.24f), style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
            }
            drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            for (i in pts.indices) {
                drawCircle(color, radius = if (i == 3) 4.dp.toPx() else 2.5.dp.toPx(), center = Offset(xs[i], ys[i]))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("Sub-bass", "Mud", "Anchor", "Harsh", "Air").forEach { label ->
                Text(label, style = RoomType.micro, color = room.onRecordMuted)
            }
        }
    }

    // 2×2 key behaviour tiles
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SignalTile("Window", "1.2 s", "slow tonal envelope", room, Modifier.weight(1f))
            SignalTile("Gate", "−42 dBFS", "freezes in silence", room, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SignalTile("Correction", "±4.5 dB", "glides over sliders", room, Modifier.weight(1f))
            SignalTile("Tamer", "Fast duck", "kicks & sibilance", room, Modifier.weight(1f))
        }
    }

    Text(
        "Auto measures the live audio balance across ten bands without ever reading tags or genres. " +
            "It gently lifts thin sub-bass and air, reduces boxy mid-bass and harshness, and pauses automatically during quiet intros.",
        style = RoomType.bodySmall,
        color = room.muted,
    )
}

private fun proSummary(pro: ProEq): String {
    val n = pro.bands.count { it.on }
    return (if (n == 1) "1 band" else "$n bands") + if (pro.autoPreamp) " · auto preamp" else ""
}

private fun fmtMinus(text: String): String = text.replace('-', '−')

private fun autoTarget(output: EqOutput): String = when (output) {
    EqOutput.PHONE_SPEAKER -> "midrange-focused, no sub-bass lift"
    else -> "warm −4.5 dB/octave (${output.label.lowercase(Locale.ROOT)})"
}

// =====================================================================
//  Output & Signal Path Modal Content
// =====================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutputModalContent(
    eq: EqSettings,
    status: EqStatus,
    palette: EditorialPalette,
    room: RoomColors,
    onSetBitPerfect: (Boolean) -> Unit,
) {
    // Hardware path pill
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(room.record)
            .border(1.dp, room.line.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = hardwareBadge(status),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (status.bitPerfect) room.moss else room.recordLive,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = status.outputName.ifBlank { "This device" },
            style = RoomType.micro,
            color = room.onRecordMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    // 2×2 readout grid
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SignalTile("High-pass", "${status.output.highPassHz} Hz", "rumble filter", room, Modifier.weight(1f))
            SignalTile("Ceiling", fmtMinus("%.2f dBFS".format(Locale.US, status.output.ceilingDb)), "look-ahead limiter", room, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SignalTile(
                "Auto target",
                if (status.output == EqOutput.PHONE_SPEAKER) "Midrange" else "−4.5 dB/oct",
                if (status.output == EqOutput.PHONE_SPEAKER) "no sub-bass lift" else "warm, full sub-bass",
                room,
                Modifier.weight(1f),
            )
            SignalTile(
                "Processing",
                if (status.bitPerfect) "Direct" else "32-bit float",
                if (status.bitPerfect) "EQ bypassed" else "internal headroom",
                room,
                Modifier.weight(1f),
            )
        }
    }

    // Bit-perfect USB control
    if (status.bitPerfectAvailable) {
        BitPerfectRow(eq.bitPerfectUsb, status.bitPerfect, onSetBitPerfect, palette, room)
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(room.raised)
                .border(1.dp, room.line, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Bit-perfect USB", style = RoomType.title, color = room.ink)
            Text(
                "Connect a compatible USB DAC on Android 14+ to send audio untouched, bypassing all DSP.",
                style = RoomType.bodySmall,
                color = room.muted,
            )
        }
    }

    // Visual DSP signal chain
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("SIGNAL PATH", style = RoomType.micro, color = room.muted, letterSpacing = 0.8.sp)
        val steps = if (status.bitPerfect) {
            listOf("Input PCM", "Direct USB", "DAC")
        } else {
            buildList {
                add("Input")
                add("High-pass")
                add("Preamp")
                if (eq.enabled && eq.clarity) add("Clarity") else if (eq.enabled) add("10-band EQ")
                add("Limiter")
                add(status.output.label)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            steps.forEachIndexed { idx, step ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = step,
                        style = RoomType.micro,
                        color = if (idx == steps.lastIndex) room.amberText else room.ink,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (idx == steps.lastIndex) room.amberSoft else room.raised)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                    if (idx < steps.lastIndex) {
                        Text("→", style = RoomType.micro, color = room.faint)
                    }
                }
            }
        }
    }
}

@Composable
private fun BitPerfectRow(
    wanted: Boolean,
    active: Boolean,
    onChange: (Boolean) -> Unit,
    palette: EditorialPalette,
    room: RoomColors,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) room.moss.copy(alpha = 0.12f) else room.raised)
            .border(1.dp, if (active) room.moss.copy(alpha = 0.5f) else room.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Bit-perfect USB", style = RoomType.title, color = room.ink)
            Text(
                when {
                    active -> "On: the DAC gets the file untouched; the EQ steps aside"
                    wanted -> "This DAC or Android build doesn't offer it"
                    else -> "Send the file to the DAC untouched instead of equalizing it"
                },
                style = RoomType.micro,
                color = room.muted,
            )
        }
        Spacer(Modifier.width(12.dp))
        EditorialSwitch(
            checked = wanted,
            onCheckedChange = onChange,
            palette = palette,
            modifier = Modifier.testTag("eq_bit_perfect_switch"),
        )
    }
}

@Composable
private fun SignalTile(label: String, value: String, detail: String, room: RoomColors, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(room.raised)
            .border(1.dp, room.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            label.uppercase(Locale.ROOT),
            style = RoomType.micro,
            letterSpacing = 0.8.sp,
            color = room.muted,
            maxLines = 1,
        )
        Text(
            value,
            style = RoomType.nameM.copy(fontFeatureSettings = "tnum"),
            color = room.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            detail,
            style = RoomType.micro,
            color = room.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
