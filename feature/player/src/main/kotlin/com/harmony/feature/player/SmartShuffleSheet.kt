package com.harmony.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.model.MixSource
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.ShuffleBrainTelemetry
import com.harmony.core.model.ShuffleMode
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomType
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import java.util.Locale

/**
 * Unified Smart Shuffle & Mix control sheet (2-tier UI):
 *
 *  - **Tier 1 (always visible when Smart is active):** Mode (`Off / Smart / Random`),
 *    Source (`Library / Combined / Online` when available), Style (`Balanced / Familiar /
 *    Discover / Flow`), quick `Calmer / Livelier` energy buttons, and ONE mood selector
 *    with a `Now` vs `Ease in` (5-song Journey) toggle.
 *  - **Tier 2 (collapsed by default):** `Fine tune` accordion holding the continuous
 *    Familiarity, Discovery, Variety, and Energy target sliders.
 *
 * The duplicated `Coming up` queue preview (now live in `QueueSheet`) and the
 * developer `Diagnostic Brain` controls (moved to Settings → Tools via
 * [ShuffleBrainDiagnosticsSetting]) are deliberately excluded from this sheet.
 */
@Composable
fun SmartShuffleSheet(viewModel: PlayerViewModel) {
    val state by viewModel.playerState.collectAsStateWithLifecycle()
    val smartStyle by viewModel.smartShuffleStyle.collectAsStateWithLifecycle()
    val familiarity by viewModel.smartFamiliarity.collectAsStateWithLifecycle()
    val discovery by viewModel.smartDiscovery.collectAsStateWithLifecycle()
    val variety by viewModel.smartVariety.collectAsStateWithLifecycle()
    val energy by viewModel.energySliderValue.collectAsStateWithLifecycle()
    val selectedMood by viewModel.moodFilter.collectAsStateWithLifecycle()
    val journeyProgress by viewModel.journeyProgress.collectAsStateWithLifecycle()
    val activeJourneyMood by viewModel.activeJourneyMood.collectAsStateWithLifecycle()
    val mix by viewModel.mix.collectAsStateWithLifecycle()
    val mixSourceChoice by viewModel.mixSourceChoice.collectAsStateWithLifecycle()

    SmartShuffleSheetContent(
        mode = state.shuffleMode,
        smartStyle = smartStyle,
        familiarity = familiarity,
        discovery = discovery,
        variety = variety,
        energy = energy,
        selectedMood = selectedMood,
        journeyProgress = journeyProgress,
        activeJourneyMood = activeJourneyMood,
        mixSourceChoice = mixSourceChoice,
        activeMixSource = mix?.source,
        onSelectMode = viewModel::setShuffleMode,
        onChooseMixSource = viewModel::onChooseMixSource,
        onStyleSelected = viewModel::onSmartStyleSelected,
        onFamiliarityChange = viewModel::onSmartFamiliarityChange,
        onDiscoveryChange = viewModel::onSmartDiscoveryChange,
        onVarietyChange = viewModel::onSmartVarietyChange,
        onEnergyChange = viewModel::onEnergySliderChange,
        onMoodFilterSelected = viewModel::onMoodFilterSelected,
        onStartJourneyToMood = viewModel::onStartJourneyToMood,
        onCancelJourney = viewModel::onCancelJourney,
        onRegenerateSmartQueue = viewModel::onRegenerateSmartQueue,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartShuffleSheetContent(
    mode: ShuffleMode,
    smartStyle: SmartShuffleStyle,
    familiarity: Float,
    discovery: Float,
    variety: Float,
    energy: Float?,
    selectedMood: MoodFilter?,
    journeyProgress: Float?,
    activeJourneyMood: MoodFilter?,
    mixSourceChoice: MixSource? = null,
    activeMixSource: MixSource? = null,
    onSelectMode: (ShuffleMode) -> Unit = {},
    onChooseMixSource: (MixSource) -> Unit = {},
    onStyleSelected: (SmartShuffleStyle) -> Unit = {},
    onFamiliarityChange: (Float) -> Unit = {},
    onDiscoveryChange: (Float) -> Unit = {},
    onVarietyChange: (Float) -> Unit = {},
    onEnergyChange: (Float?) -> Unit = {},
    onMoodFilterSelected: (MoodFilter?) -> Unit = {},
    onStartJourneyToMood: (MoodFilter, Int) -> Unit = { _, _ -> },
    onCancelJourney: () -> Unit = {},
    onRegenerateSmartQueue: () -> Unit = {},
) {
    val palette = playerPalette()
    // Journey is a Smart variant, so Smart stays lit during one.
    val smartActive = mode == ShuffleMode.SMART || mode == ShuffleMode.JOURNEY
    var easeIn by rememberSaveable { mutableStateOf(false) }
    var fineTuneOpen by rememberSaveable { mutableStateOf(false) }
    val showSource = mixSourceChoice != null || activeMixSource != null
    val effectiveSource = activeMixSource ?: mixSourceChoice ?: MixSource.OFFLINE
    val chevronRotation by animateFloatAsState(
        targetValue = if (fineTuneOpen) 180f else 0f,
        label = "fine-tune-chevron",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        // ---- Header -------------------------------------------------------
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "Smart Shuffle",
                    fontSize = 24.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = palette.ink,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (smartActive) {
                Surface(
                    onClick = onRegenerateSmartQueue,
                    shape = RoundedCornerShape(50),
                    color = Color.Transparent,
                    contentColor = palette.ink,
                    border = BorderStroke(1.dp, palette.controlEdge),
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .semantics { contentDescription = "Refresh upcoming picks" },
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            "Refresh",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 5.dp),
                        )
                    }
                }
            }
        }
        Text(
            summaryLine(smartActive, mode, smartStyle, familiarity, discovery, selectedMood),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = palette.muted,
            modifier = Modifier.padding(top = 3.dp, bottom = 16.dp),
        )

        // ---- Card 1: Mode (& Source when available) -----------------------
        SheetCard(palette) {
            CardLabel("Mode", palette)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ShufflePill("Off", mode == ShuffleMode.OFF, palette) {
                    onSelectMode(ShuffleMode.OFF)
                }
                ShufflePill("Smart", smartActive, palette) {
                    onSelectMode(ShuffleMode.SMART)
                }
                ShufflePill("Random", mode == ShuffleMode.RANDOM, palette) {
                    onSelectMode(ShuffleMode.RANDOM)
                }
            }
            if (!smartActive) {
                Text(
                    if (mode == ShuffleMode.RANDOM) {
                        "Random picks any track with equal odds. Smart weighs your " +
                            "history, the current song and how often you skip."
                    } else {
                        "Shuffle is off — the queue plays in order."
                    },
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = palette.muted,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            if (showSource) {
                Spacer(Modifier.height(14.dp))
                CardLabel("Source", palette)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShufflePill("Library", effectiveSource == MixSource.OFFLINE, palette) {
                        onChooseMixSource(MixSource.OFFLINE)
                    }
                    ShufflePill("Combined", effectiveSource == MixSource.COMBINED, palette) {
                        onChooseMixSource(MixSource.COMBINED)
                    }
                    ShufflePill("Online", effectiveSource == MixSource.ONLINE, palette) {
                        onChooseMixSource(MixSource.ONLINE)
                    }
                }
                Text(
                    mixSourceSummary(effectiveSource),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = palette.muted,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = smartActive,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                // ---- Card 2: Style ----------------------------------------
                SheetCard(palette) {
                    CardLabel("Style", palette)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SmartShuffleStyle.entries.forEach { style ->
                            ShufflePill(styleLabel(style), smartStyle == style, palette) {
                                onStyleSelected(style)
                            }
                        }
                    }
                    Text(
                        styleDescription(smartStyle),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = palette.muted,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                // ---- Card 3: Energy & Mood (single unified selector) ------
                SheetCard(palette) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardLabel("Energy", palette, modifier = Modifier.padding(bottom = 0.dp))
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (energy == null) "Auto"
                            else describe(energy, "Calm", "Balanced", "Energetic"),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (energy == null) palette.muted else palette.accent,
                        )
                        if (energy != null) {
                            Text(
                                "Reset",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.muted,
                                modifier = Modifier
                                    .padding(start = 10.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { onEnergyChange(null) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EnergyStepButton(
                            label = "Calmer",
                            icon = Icons.Rounded.Bedtime,
                            active = energy != null && energy < 0.4f,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                            onClick = { onEnergyChange(steppedEnergy(energy, livelier = false)) },
                        )
                        EnergyStepButton(
                            label = "Livelier",
                            icon = Icons.Rounded.Bolt,
                            active = energy != null && energy > 0.6f,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                            onClick = { onEnergyChange(steppedEnergy(energy, livelier = true)) },
                        )
                    }

                    Spacer(Modifier.height(18.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardLabel("Mood", palette, modifier = Modifier.padding(bottom = 0.dp))
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactTogglePill("Now", !easeIn, palette) { easeIn = false }
                            CompactTogglePill("Ease in", easeIn, palette) { easeIn = true }
                        }
                    }
                    Text(
                        if (easeIn) "Drift toward the mood over the next 5 songs."
                        else "Tap a mood to steer upcoming picks right away.",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = palette.muted,
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                    )

                    Crossfade(targetState = journeyProgress != null, label = "journey-banner") { inProgress ->
                        if (inProgress) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.accent.copy(alpha = 0.12f))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "Drifting toward " +
                                            (activeJourneyMood?.let(::moodDisplayName) ?: "a mood") +
                                            " · ${((journeyProgress ?: 0f) * 100).toInt().coerceIn(0, 100)}%",
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "Cancel",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(role = Role.Button, onClick = onCancelJourney)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Box(
                                    Modifier
                                        .padding(top = 8.dp)
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(palette.controlEdge),
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth((journeyProgress ?: 0f).coerceIn(0f, 1f))
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(palette.accent),
                                    )
                                }
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ShufflePill(
                            label = "Any",
                            selected = selectedMood == null && journeyProgress == null,
                            palette = palette,
                        ) {
                            onMoodFilterSelected(null)
                            if (journeyProgress != null) onCancelJourney()
                        }
                        SteerMoods.forEach { (mood, labelRes) ->
                            val isSelected = if (easeIn) {
                                journeyProgress != null && activeJourneyMood == mood
                            } else {
                                selectedMood == mood
                            }
                            ShufflePill(
                                label = stringResource(labelRes),
                                selected = isSelected,
                                palette = palette,
                            ) {
                                if (easeIn) {
                                    onStartJourneyToMood(mood, 5)
                                } else {
                                    onMoodFilterSelected(if (selectedMood == mood) null else mood)
                                }
                            }
                        }
                    }
                }

                // ---- Card 4: Collapsible Fine tune ------------------------
                SheetCard(palette) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag("fine-tune-toggle")
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { fineTuneOpen = !fineTuneOpen }
                            .heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            CardLabel("Fine tune", palette, modifier = Modifier.padding(bottom = 0.dp))
                            Text(
                                "Familiarity · Discovery · Variety",
                                fontSize = 12.sp,
                                color = palette.muted,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = if (fineTuneOpen) "Collapse fine tune" else "Expand fine tune",
                            tint = palette.muted,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer { rotationZ = chevronRotation },
                        )
                    }
                    AnimatedVisibility(
                        visible = fineTuneOpen,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(Modifier.padding(top = 14.dp)) {
                            SmartSlider(
                                title = "Familiarity",
                                readout = describe(familiarity, "Mostly fresh", "Even mix", "Mostly favourites"),
                                value = familiarity,
                                startLabel = "Fresh",
                                endLabel = "Favourites",
                                palette = palette,
                                onValueChange = onFamiliarityChange,
                            )
                            SmartSlider(
                                title = "Discovery",
                                readout = describe(discovery, "Stick to known", "Even mix", "Dig deep"),
                                value = discovery,
                                startLabel = "Known",
                                endLabel = "Forgotten gems",
                                palette = palette,
                                onValueChange = onDiscoveryChange,
                            )
                            SmartSlider(
                                title = "Variety",
                                readout = describe(variety, "Tight and focused", "Balanced", "Adventurous"),
                                value = variety,
                                startLabel = "Focused",
                                endLabel = "Adventurous",
                                palette = palette,
                                onValueChange = onVarietyChange,
                            )
                            if (energy != null) {
                                SmartSlider(
                                    title = "Energy target",
                                    readout = describe(energy, "Calm", "Middle ground", "Energetic"),
                                    value = energy,
                                    startLabel = "Calm",
                                    endLabel = "Energetic",
                                    palette = palette,
                                    onValueChange = { onEnergyChange(it) },
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

/**
 * Developer diagnostics row for Settings → Tools (moved out of the player's
 * Smart Shuffle sheet). Uses the Listening Room palette to blend seamlessly
 * with SettingsScreen.
 */
@Composable
fun ShuffleBrainDiagnosticsSetting(viewModel: PlayerViewModel) {
    val brain by viewModel.brainTelemetry.collectAsStateWithLifecycle()
    val brainHud by viewModel.brainHudVisible.collectAsStateWithLifecycle()
    val r = Room

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .toggleable(
                    value = brainHud,
                    role = Role.Switch,
                    onValueChange = { viewModel.setBrainHudVisible(it) },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Smart Shuffle diagnostics", style = RoomType.title, color = r.ink)
                Text(brainSummary(brain), style = RoomType.bodySmall, color = r.muted)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = brainHud,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = r.amber,
                    checkedThumbColor = r.onAmber,
                    uncheckedTrackColor = r.raised,
                    uncheckedBorderColor = r.outline,
                    uncheckedThumbColor = r.outline,
                ),
            )
        }
        AnimatedVisibility(visible = brainHud) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                Surface(
                    onClick = {
                        viewModel.setBrainHudVisible(true)
                        viewModel.runBrainSelfTest()
                    },
                    shape = RoundedCornerShape(50),
                    color = r.raised,
                    contentColor = r.ink,
                    border = BorderStroke(1.dp, r.outline),
                    modifier = Modifier.heightIn(min = 40.dp),
                ) {
                    Box(
                        Modifier.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Run self-test", style = RoomType.labelSmall, color = r.ink)
                    }
                }
            }
        }
    }
}

/** One line on the brain's state: the last audit's verdict and how much of the library it can hear. */
private fun brainSummary(t: ShuffleBrainTelemetry): String {
    if (!t.engineAvailable) return "The native engine is not available on this device; Smart Shuffle picks at random."
    val audit = t.audit ?: return "Show the live Smart Shuffle overlay and run the 5-check queue audit."
    val verdict = when {
        !audit.healthy -> "Last audit: ${audit.verdict.lowercase(Locale.ROOT)}"
        audit.healedCount > 0 -> "Last audit: all checks pass, ${audit.healedCount} auto-healed"
        else -> "Last audit: all 5 checks pass"
    }
    return "$verdict · ${"%.0f".format(Locale.ROOT, audit.realVectorPct)}% of ${t.librarySize} songs measured in 24-D"
}

// ---------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------

@Composable
private fun SheetCard(palette: PlayerPalette, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(palette.control)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        content()
    }
}

@Composable
private fun CardLabel(
    text: String,
    palette: PlayerPalette,
    modifier: Modifier = Modifier.padding(bottom = 10.dp),
) {
    Text(
        text.uppercase(Locale.ROOT),
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.5.sp,
        color = palette.muted,
        modifier = modifier,
    )
}

@Composable
private fun EnergyStepButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    palette: PlayerPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (active) palette.accent.copy(alpha = 0.16f) else Color.Transparent,
        contentColor = if (active) palette.accent else palette.ink,
        border = BorderStroke(1.dp, if (active) palette.accent else palette.controlEdge),
        modifier = modifier.heightIn(min = 44.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactTogglePill(
    label: String,
    selected: Boolean,
    palette: PlayerPalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) palette.accent else Color.Transparent,
        contentColor = if (selected) palette.onPrimaryControl else palette.muted,
        border = if (selected) null else BorderStroke(1.dp, palette.controlEdge),
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        Box(
            Modifier.padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** Selectable pill in the player's palette; replaces Material's FilterChip. */
@Composable
private fun ShufflePill(
    label: String,
    selected: Boolean,
    palette: PlayerPalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) palette.accent else Color.Transparent,
        contentColor = if (selected) palette.onPrimaryControl else palette.ink,
        border = if (selected) null else BorderStroke(1.dp, palette.controlEdge),
        modifier = Modifier
            .heightIn(min = 40.dp)
            .semantics { contentDescription = if (selected) "$label, selected" else label },
    ) {
        Box(
            Modifier.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun sliderColors(palette: PlayerPalette) = SliderDefaults.colors(
    thumbColor = palette.accent,
    activeTrackColor = palette.accent,
    inactiveTrackColor = palette.controlEdge,
)

@Composable
private fun SmartSlider(
    title: String,
    readout: String,
    value: Float,
    startLabel: String,
    endLabel: String,
    palette: PlayerPalette,
    onValueChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
            modifier = Modifier.weight(1f),
        )
        Text(readout, fontSize = 12.sp, lineHeight = 16.sp, color = palette.accent)
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        colors = sliderColors(palette),
        modifier = Modifier.semantics { contentDescription = "$title, $readout" },
    )
    EndLabels(startLabel, endLabel, palette)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun EndLabels(start: String, end: String, palette: PlayerPalette) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, fontSize = 11.sp, lineHeight = 15.sp, color = palette.muted)
        Text(end, fontSize = 11.sp, lineHeight = 15.sp, color = palette.muted)
    }
}

// ---------------------------------------------------------------------------
// Copy
// ---------------------------------------------------------------------------

private fun describe(value: Float, low: String, mid: String, high: String): String = when {
    value < 0.34f -> low
    value < 0.67f -> mid
    else -> high
}

private fun styleLabel(style: SmartShuffleStyle): String = smartStyleShortName(style)

private fun styleDescription(style: SmartShuffleStyle): String = when (style) {
    SmartShuffleStyle.BALANCED -> "A natural mix of favourites, forgotten tracks and smooth transitions."
    SmartShuffleStyle.FAMILIAR -> "Leans into favourites and songs you usually finish."
    SmartShuffleStyle.DISCOVER -> "Surfaces tracks you rarely play or haven't heard in a long time."
    SmartShuffleStyle.FLOW -> "Prioritises energy, genre continuity and fewer abrupt vibe changes."
}

private fun mixSourceSummary(source: MixSource): String = when (source) {
    MixSource.OFFLINE -> "Your own songs only — works completely offline."
    MixSource.COMBINED -> "Your library blended with YouTube Music picks."
    MixSource.ONLINE -> "YouTube Music recommendations tailored to the song."
}

/** One line describing the live configuration, shown under the title. */
private fun summaryLine(
    smartActive: Boolean,
    mode: ShuffleMode,
    style: SmartShuffleStyle,
    familiarity: Float,
    discovery: Float,
    mood: MoodFilter?,
): String {
    if (!smartActive) {
        return if (mode == ShuffleMode.RANDOM) "Random — every track equally likely."
        else "Off — playing the queue in order."
    }
    val lean = when {
        familiarity >= 0.67f -> "leaning familiar"
        discovery >= 0.67f -> "digging for forgotten tracks"
        familiarity < 0.34f -> "leaning fresh"
        else -> "evenly balanced"
    }
    val moodPart = mood?.let { ", ${moodDisplayName(it).lowercase(Locale.ROOT)} only" } ?: ""
    return "${styleLabel(style)} · $lean$moodPart."
}
