package com.harmony.feature.player

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.IntrinsicSize
import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.model.OutputForm
import com.harmony.feature.player.neu.NeuAudioDetails
import com.harmony.feature.player.neu.NeuPreviousButton
import com.harmony.feature.player.neu.NeuTimeCard
import com.harmony.feature.player.neu.DetailsAnchor
import com.harmony.feature.player.neu.detailsAnchor
import com.harmony.feature.player.neu.rememberNowPlayingMotion
import com.harmony.feature.player.neu.FigmaEaseInOut
import com.harmony.feature.player.neu.FigmaEaseOut
import androidx.compose.animation.core.snap
import com.harmony.feature.player.neu.NeuFavoriteButton
import com.harmony.feature.player.neu.rememberPlayheadMs
import com.harmony.feature.player.neu.NeuFormatPill
import com.harmony.feature.player.neu.NeuGlyph
import com.harmony.feature.player.neu.NeuHeader
import com.harmony.feature.player.neu.NeuIcon
import com.harmony.feature.player.neu.NeuMixButton
import com.harmony.feature.player.neu.NeuPlayButton
import com.harmony.feature.player.neu.NeuPressButton
import com.harmony.feature.player.neu.NeuRecord
import com.harmony.feature.player.neu.NeuTitle
import com.harmony.feature.player.neu.NeuToggleButton
import com.harmony.feature.player.neu.NeuTool
import com.harmony.feature.player.neu.NeuTools
import com.harmony.feature.player.neu.asPlayerPalette
import com.harmony.feature.player.neu.audioFields
import com.harmony.feature.player.neu.AudioFact
import com.harmony.feature.player.neu.interStyle
import com.harmony.feature.player.neu.neuPalette
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.core.ui.component.formatDuration
import com.harmony.domain.playback.AudioLevels
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * The full-screen player.
 *
 * VISUAL: a single soft-lavender field, one hero (the sleeve with the record
 * drawn out behind it), and everything else kept quiet. See [PlayerLook] for
 * why this screen owns its palette instead of following dynamic colors.
 *
 * ORIENTATION: portrait stacks hero over text over controls. Landscape has
 * roughly a third of the vertical room, so the same stack would shrink the
 * record to a coin and crush the controls — instead the screen splits into
 * two halves, each vertically centred in itself: the record with the track
 * name directly beneath it on the left, the transport on the right. The
 * hero and its label stay together, which is the part that matters.
 *
 * Every gesture works in both orientations: swipe the artwork left/right to
 * change track, swipe down anywhere to dismiss, swipe up for the queue.
 *
 * MOTION, unchanged: artwork cross-fades between tracks and "breathes" while
 * paused, the record spins while playing and tucks in when stopped,
 * title/artist slide-fade on track change, play/pause morphs, mode tints
 * animate, favourite pops, the seek bar interpolates between the 500ms
 * position ticks and commits the seek once on release.
 */
/** Fraction of the artwork width a swipe must cross to commit a skip. */
private const val SWIPE_SKIP_FRACTION = 0.22f

/** Previous restarts the song after this much of it, as the player does (HarmonyPlayer.MAX_SEEK_TO_PREVIOUS_MS). */
private const val REPLAY_AFTER_MS = 5_000L

/** Widest the portrait player's column grows, in dp (tablets held upright). */
private const val PORTRAIT_MAX_CONTENT_DP = 600

/** Widest the landscape player's two halves grow together, in dp (tablets on their side). */
private const val LANDSCAPE_MAX_CONTENT_DP = 1040

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    onBack: () -> Unit = {},
    /**
     * Equalizer's primary entry point now that it isn't a bottom destination:
     * the place you are most likely to want it is while listening. Null hides
     * the menu item rather than showing a dead one.
     */
    onOpenEqualizer: (() -> Unit)? = null,
    /** Open with the Play on sheet up: Add › From your computer pairs from there. */
    openPlayOn: Boolean = false,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.playerState.collectAsStateWithLifecycle()
    val isFavorite by viewModel.isCurrentFavorite.collectAsStateWithLifecycle()
    val journeyProgress by viewModel.journeyProgress.collectAsStateWithLifecycle()
    val smartStyle by viewModel.smartShuffleStyle.collectAsStateWithLifecycle()
    val outputForms by viewModel.outputForms.collectAsStateWithLifecycle()
    val outputChoice = OutputChoice(
        form = com.harmony.core.model.OutputForms.effective(state.audioOutput, outputForms),
        chosen = state.audioOutput.name?.let { outputForms.containsKey(com.harmony.core.model.OutputForms.key(it)) } == true,
        pick = state.audioOutput.name?.takeIf { OutputIcons.canPickForm(state.audioOutput.type) && it.isNotBlank() }
            ?.let { name -> { form -> viewModel.setOutputForm(name, form) } },
    )

    var showQueue by remember { mutableStateOf(false) }
    var showShuffleSheet by remember { mutableStateOf(false) }
    val energy by viewModel.energySliderValue.collectAsStateWithLifecycle()
    val mood by viewModel.moodFilter.collectAsStateWithLifecycle()
    val activeJourneyMood by viewModel.activeJourneyMood.collectAsStateWithLifecycle()
    val brain by viewModel.brainTelemetry.collectAsStateWithLifecycle()
    var showLyrics by remember { mutableStateOf(false) }
    var showPlayOn by rememberSaveable { mutableStateOf(openPlayOn) }
    val connectState by viewModel.connectState.collectAsStateWithLifecycle()
    val linkVolumeFeedback by viewModel.linkVolumeFeedback.collectAsStateWithLifecycle()
    val mix by viewModel.mix.collectAsStateWithLifecycle()
    val showVinylSeekHint by viewModel.showVinylSeekHint.collectAsStateWithLifecycle()
    val activeVolumeText = remember(connectState.active, connectState.volumeFeedback, linkVolumeFeedback) {
        val fb = if (connectState.active != null) connectState.volumeFeedback else linkVolumeFeedback
        fb?.let {
            val text = if (connectState.active != null) {
                when (it.origin) {
                    com.harmony.domain.playback.VolumeOrigin.COMPUTER -> "Volum schimbat pe ${it.targetName}: ${it.percent}%"
                    com.harmony.domain.playback.VolumeOrigin.PHONE -> "Volum ${it.targetName}: ${it.percent}%"
                }
            } else {
                when (it.origin) {
                    com.harmony.domain.playback.VolumeOrigin.COMPUTER -> "Volum telefon: ${it.percent}% · din ${it.targetName}"
                    com.harmony.domain.playback.VolumeOrigin.PHONE -> "Volum telefon: ${it.percent}% · sincronizat cu ${it.targetName}"
                }
            }
            ((connectState.active != null) to it.seq) to text
        }
    }
    var lastShownVolumeKey by remember { mutableStateOf(activeVolumeText?.first) }
    var shownVolumeBanner by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeVolumeText?.first) {
        val current = activeVolumeText ?: return@LaunchedEffect
        if (current.first == lastShownVolumeKey) return@LaunchedEffect
        lastShownVolumeKey = current.first
        shownVolumeBanner = current.second
        kotlinx.coroutines.delay(2_200L)
        if (shownVolumeBanner == current.second) shownVolumeBanner = null
    }
    val onlineMix by viewModel.onlineMix.collectAsStateWithLifecycle()
    // A handoff that ended unsure asks where the music should be (Universal Queue, stage 10).
    val unsureHandoff = connectState.unsure
    LaunchedEffect(unsureHandoff) { if (unsureHandoff != null) showPlayOn = true }

    val song = state.currentSong
    val context = LocalContext.current
    val dolbyPlayable by viewModel.dolbyPlayable.collectAsStateWithLifecycle()
    // On a computer (Connect) the song's own file plays there, not the phone's Dolby version.
    val dolbyVersion = song?.takeIf { connectState.active == null }
        ?.let { dolbyPlayable[com.harmony.domain.library.dolby.DolbyKeys.song(it.uri)] }
    val audioInfo by produceState<MiniPlayerAudioInfo?>(
        initialValue = song?.let { MiniPlayerAudioInfo.initial(it) },
        key1 = song?.id,
        key2 = song?.uri,
        key3 = dolbyVersion,
    ) {
        // Show the metadata already stored on Song immediately, then refine
        // it off the main thread from the actual audio track/container.
        if (dolbyVersion != null) {
            value = MiniPlayerAudioInfo.dolby(dolbyVersion)
            return@produceState
        }
        value = song?.let { MiniPlayerAudioInfo.initial(it) }
        value = song?.let { resolveMiniPlayerAudioInfo(context, it) }
    }
    val palette = neuPalette().asPlayerPalette()
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        (configuration.screenWidthDp >= 840 && configuration.screenHeightDp >= 480)
    // A tablet held upright gets the portrait layout, which spans the whole
    // width on a phone. Across 800dp+ that blows the artwork up and spreads
    // the controls apart, so the column keeps to a phone-like width and the
    // page's tint fills the margins.
    val sidePadding = when {
        landscape && configuration.screenWidthDp > LANDSCAPE_MAX_CONTENT_DP + 48 ->
            ((configuration.screenWidthDp - LANDSCAPE_MAX_CONTENT_DP) / 2).dp
        landscape -> 24.dp
        configuration.screenWidthDp > PORTRAIT_MAX_CONTENT_DP + 40 ->
            ((configuration.screenWidthDp - PORTRAIT_MAX_CONTENT_DP) / 2).dp
        else -> 24.dp
    }

    // ---- YT-Music-style vertical gestures on the whole player ----
    // SWIPE DOWN (or the back button): the page follows your finger and, past
    // a fifth of the screen, slides away back to where you came from.
    // SWIPE UP: opens the queue sheet. The page itself doesn't move on an
    // upward drag — the queue rises over it, matching the sheet's motion.
    val gestureScope = rememberCoroutineScope()
    val dragOffsetY = remember { Animatable(0f) }
    var containerHeight by remember { mutableIntStateOf(1) }
    val upThresholdPx = with(LocalDensity.current) { 80.dp.toPx() }

    // Smoothly interpolate between the 500ms position ticks so the playhead
    // glides instead of stepping. While the user drags, their finger owns the
    // value; the seek commits once on release.
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val targetProgress = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else 0f
    // Two motions share this value and they want opposite curves, which a
    // single animateFloatAsState cannot express — hence the Animatable.
    //
    // Between position ticks the playhead should advance at a CONSTANT rate:
    // the old tween's default FastOutSlowIn eased in and out inside every
    // 500ms window, so the bar sped up and slowed down twice a second. At
    // this scale that reads as a stutter, not as easing. Linear is the only
    // curve that matches the thing being represented — time passing evenly.
    //
    // A jump is the opposite case: a seek, or a loop back to the start.
    // Crawling linearly across most of the bar looks broken, and snapping is
    // the harshness being complained about, so those settle on a spring
    // instead.
    //
    // A TRACK CHANGE is a third case again, handled before either, because
    // running it through the jump path sweeps the playhead backwards across
    // the whole bar — the new song's zero animated from the old song's
    // position, which reads as the bar rewinding rather than as one track
    // handing over to the next.
    val progressAnim = remember { Animatable(0f) }
    var hasStartedProgress by remember { mutableStateOf(false) }
    val currentTargetProgress by rememberUpdatedState(targetProgress)
    LaunchedEffect(song?.id) {
        if (hasStartedProgress) {
            // Only carry the outgoing bar to the end when it was ALREADY
            // near the end, i.e. the track finished on its own. A manual
            // skip from the middle should not pretend the rest played —
            // that would show progress the listener never heard.
            if (progressAnim.value > 0.5f) {
                progressAnim.animateTo(
                    1f,
                    tween(durationMillis = 220, easing = LinearEasing),
                )
            }
            // Straight to zero rather than animated: the fill has just run
            // off the right-hand end, so there is nothing on screen to
            // travel back from, and the waveform is morphing to the new
            // track's shape over the same moment.
            progressAnim.snapTo(0f)
        } else {
            hasStartedProgress = true
        }
        snapshotFlow { currentTargetProgress }.collectLatest { target ->
            val delta = abs(target - progressAnim.value)
            if (delta > 0.05f) {
                progressAnim.animateTo(
                    target,
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            } else {
                // Slightly longer than the 500ms tick interval so the animation
                // is still running when the next position arrives. Matching it
                // exactly leaves a gap at the end of each window where the bar
                // sits still, which is the stutter this is meant to remove.
                progressAnim.animateTo(
                    target,
                    tween(durationMillis = 560, easing = LinearEasing),
                )
            }
        }
    }

    // The frames draw the record at rest whether or not it plays.
    val playScale = 1f
    val waveform = rememberMorphingWaveform(song?.id)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentUpThresholdPx by rememberUpdatedState(upThresholdPx)

    val onSeekCommit: (Float) -> Unit = { fraction ->
        if (state.durationMs > 0) {
            viewModel.onSeek((fraction * state.durationMs).toLong())
        }
        // Move the animated value to where the finger left it BEFORE
        // clearing dragFraction. Clearing first hands the bar back to
        // animatedProgress while that still holds the PRE-seek position, so
        // for the few frames until the player reports its new one the
        // playhead snaps backwards and then jumps forward again — the jolt
        // on release. Snapping first means the handover is invisible.
        gestureScope.launch {
            progressAnim.snapTo(fraction)
            dragFraction = null
        }
    }

    // Large system text: the page scrolls and the record keeps a fixed size
    // (accessibility A4), so the transport is never pushed off screen.
    val largeText = LocalDensity.current.fontScale > 1.3f && !landscape
    val steer = SteerCallbacks(
        energy = energy,
        mood = mood,
        onEnergy = viewModel::onEnergySliderChange,
        onMood = viewModel::onMoodFilterSelected,
        onJourney = { viewModel.onStartJourneyToMood(it, 5) },
        onTune = { showShuffleSheet = true },
        onStartMix = viewModel::onStartMix,
    )
    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerHeight = it.height }
            .graphicsLayer { translationY = dragOffsetY.value.coerceAtLeast(0f) }
            .background(palette.background)
            // Applied AFTER background, deliberately: this only pushes the
            // column's own content up above the system nav bar, it doesn't
            // shrink what area the background paints — otherwise the strip
            // under the system bar would show through to whatever sits
            // behind this screen instead of this screen's own tint.
            //
            // This screen never sat behind the floating mini player/nav
            // bar — it's a full-screen destination with its own bottom
            // transport controls. It used to get its bottom clearance for
            // free from NavHost's shared padding, but that padding was
            // deliberately dropped so Library and friends could scroll
            // behind the floating chrome; this screen was never meant to
            // lose its own clearance in the process, so it claims its own
            // inset here instead.
            // Applied AFTER background so the tint still reaches the screen
            // edge and only the controls move up. Needed again now that
            // NavHost fills the full height and no longer reserves the
            // bottom inset for its content.
            .navigationBarsPadding()
            .pointerInput(Unit) {
                var totalDrag = 0f
                detectVerticalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onVerticalDrag = { change, amount ->
                        totalDrag += amount
                        if (totalDrag > 0f) {
                            change.consume()
                            gestureScope.launch { dragOffsetY.snapTo(totalDrag) }
                        }
                    },
                    onDragEnd = {
                        when {
                            totalDrag > containerHeight * 0.2f -> currentOnBack()
                            totalDrag < -currentUpThresholdPx -> {
                                showQueue = true
                                gestureScope.launch { dragOffsetY.animateTo(0f) }
                            }
                            else -> gestureScope.launch {
                                dragOffsetY.animateTo(
                                    0f,
                                    spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                                )
                            }
                        }
                    },
                    onDragCancel = { gestureScope.launch { dragOffsetY.animateTo(0f) } },
                )
            }
            .then(if (largeText) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = sidePadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NowPlayingBody(
            state = state,
            song = song,
            landscape = landscape,
            palette = palette,
            isFavorite = isFavorite,
            audioInfo = audioInfo,
            output = outputChoice,
            journeyProgress = journeyProgress,
            smartStyle = smartStyle,
            progress = dragFraction ?: targetProgress,
            dragFraction = dragFraction,
            waveform = waveform,
            playScale = playScale,
            mixOn = mix != null,
            mixStatus = mixStatusFor(mix, onlineMix, upcomingEmpty = state.queueIndex >= state.queue.lastIndex),
            reason = pickReason(brain.nowPlaying?.takeIf { it.trace.trackId == song?.id }),
            steer = steer,
            scrollable = largeText,
            progressProvider = { dragFraction ?: progressAnim.value },
            showVinylSeekHint = showVinylSeekHint,
            onVinylScrubUsed = viewModel::onVinylScrubUsed,
            activeJourneyMood = activeJourneyMood,
            mixSeedTitle = mix?.seedTitle,
            cb = NowPlayingCallbacks(
                onBack = onBack,
                onQueue = { showQueue = true },
                onMixSheet = { showShuffleSheet = true },
                onLyrics = { showLyrics = true },
                onEqualizer = onOpenEqualizer,
                onPlayOn = { showPlayOn = true },
                onToggleFavorite = viewModel::onToggleFavorite,
                onNext = viewModel::onNext,
                onPrevious = viewModel::onPrevious,
                onPlayPause = viewModel::onPlayPause,
                onRepeat = viewModel::cycleRepeatMode,
                onShuffle = viewModel::cycleShuffleMode,
                onScrub = { dragFraction = it },
                onScrubFinished = onSeekCommit,
                onScrubCancel = { dragFraction = null },
                onSteer = { showShuffleSheet = true },
            ),
        )
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = shownVolumeBanner != null,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(top = 56.dp, start = 20.dp, end = 20.dp),
    ) {
        shownVolumeBanner?.let { banner ->
            Text(
                text = banner,
                style = MaterialTheme.typography.labelLarge,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.control.copy(alpha = 0.94f))
                    .border(1.dp, palette.controlEdge, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
    }

    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            QueueSheet(
                viewModel = viewModel,
                onOpenSmartShuffle = {
                    showQueue = false
                    showShuffleSheet = true
                },
            )
        }
    }
    if (showPlayOn) {
        ModalBottomSheet(
            onDismissRequest = { showPlayOn = false },
            // Fully open: a code or an address gets typed in here, above the keyboard.
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            PlayOnSheet(
                connect = connectState,
                phoneOutput = state.audioOutput,
                output = outputChoice,
                actions = viewModel.playOnActions,
                diagnostics = viewModel.diagnosticsSaved.collectAsStateWithLifecycle().value,
                linkEnabled = viewModel.linkEnabled.collectAsStateWithLifecycle().value,
                link = viewModel.linkStatus.collectAsStateWithLifecycle().value,
            )
        }
    }
    if (showShuffleSheet) {
        ModalBottomSheet(onDismissRequest = { showShuffleSheet = false }) {
            SmartShuffleSheet(viewModel)
        }
    }
    val brainHud by viewModel.brainHudVisible.collectAsStateWithLifecycle()
    if (brainHud) {
        val brain by viewModel.brainTelemetry.collectAsStateWithLifecycle()
        val selfTestRunning by viewModel.brainSelfTestRunning.collectAsStateWithLifecycle()
        ShuffleBrainDebugOverlay(
            telemetry = brain,
            selfTestRunning = selfTestRunning,
            onRunSelfTest = viewModel::runBrainSelfTest,
            onClose = { viewModel.setBrainHudVisible(false) },
        )
    }
    if (showLyrics && song?.embeddedLyrics != null) {
        ModalBottomSheet(onDismissRequest = { showLyrics = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(song.embeddedLyrics!!, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** What Now Playing's layout does when tapped; the screen wires these to its ViewModel and sheets. */
internal class NowPlayingCallbacks(
    val onBack: () -> Unit = {},
    val onQueue: () -> Unit = {},
    val onMixSheet: () -> Unit = {},
    val onLyrics: () -> Unit = {},
    val onEqualizer: (() -> Unit)? = null,
    val onPlayOn: () -> Unit = {},
    val onToggleFavorite: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onPlayPause: () -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onShuffle: () -> Unit = {},
    val onScrub: (Float) -> Unit = {},
    val onScrubFinished: (Float) -> Unit = {},
    val onScrubCancel: () -> Unit = {},
    /** Opens the steering sheet: Calmer, Livelier, moods, Tune. */
    val onSteer: () -> Unit = {},
)

/**
 * Everything Now Playing draws, portrait and landscape: the top bar, the
 * record, the title, the format card, the output and the transport. It reads
 * plain state and reports taps through [cb], so it renders without a player
 * (the design screenshots draw it with fixed data).
 */
@Composable
internal fun ColumnScope.NowPlayingBody(
    state: PlayerState,
    song: Song?,
    landscape: Boolean,
    @Suppress("UNUSED_PARAMETER") palette: PlayerPalette,
    isFavorite: Boolean,
    audioInfo: MiniPlayerAudioInfo?,
    output: OutputChoice,
    journeyProgress: Float?,
    smartStyle: SmartShuffleStyle,
    progress: Float,
    dragFraction: Float?,
    waveform: FloatArray,
    @Suppress("UNUSED_PARAMETER") playScale: Float,
    cb: NowPlayingCallbacks,
    /** A mix is running: Steer shows it as on. */
    mixOn: Boolean = false,
    /** What the mix is doing with the next song, from the player's real state; null when nothing to say. */
    mixStatus: MixStatusUi? = null,
    /** Why the mix picked this song, in words; null when it did not. */
    reason: String? = null,
    /** Steering the mix; null hides the mix button. */
    steer: SteerCallbacks? = null,
    /** Large system text: the page scrolls and the record takes a fixed height. */
    scrollable: Boolean = false,
    /** Deferred draw-phase progress reader so the waveform glides without recomposing the screen. */
    progressProvider: (() -> Float)? = null,
    /** Shows the subtle first-time "Hold vinyl 1s to seek" hint until the listener completes one vinyl scrub. */
    showVinylSeekHint: Boolean = false,
    /** Called once a vinyl scrub gesture commits cleanly so the hint can be dismissed permanently. */
    onVinylScrubUsed: () -> Unit = {},
    /** Target mood of an active Journey, for live pill status. */
    activeJourneyMood: com.harmony.core.model.MoodFilter? = null,
    /** Seed song title when a Mix is active, for live pill status. */
    mixSeedTitle: String? = null,
) {
    val neu = neuPalette()
    val pp = neu.asPlayerPalette()
    var menuOpen by remember { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val tag = formatTagFor(audioInfo, song?.bitDepth)
    val fields = audioInfo?.let { info ->
        if (info.dolby != null) {
            // Dolby audio has no bit depth; its channels say more.
            audioFields(info.format, info.sampleRateHz, null, info.bitrateKbps).map { fact ->
                if (fact.label == "BIT DEPTH") AudioFact("CHANNELS", info.channels?.let(::channelLayout) ?: "—") else fact
            }
        } else audioFields(info.format, info.sampleRateHz, song?.bitDepth, info.bitrateKbps)
    }.orEmpty()
    val gestureScope = rememberCoroutineScope()
    val still = com.harmony.core.ui.theme.reducedMotion
    val anchor = remember { DetailsAnchor() }
    // The prototype opens the details as the key rises: down, 55 ms held, then the overlay.
    val openDetails: () -> Unit = {
        gestureScope.launch {
            if (!still) kotlinx.coroutines.delay(55)
            showDetails = true
        }
    }

    // The record, the words and the key follow the prototype's motion (NeuMotion.kt).
    val motion = rememberNowPlayingMotion(song, state.durationMs, state.isPlaying, state.positionMs, progress)
    // The time runs on the screen's clock between the player's half-second reports (NeuTime.kt).
    val playhead = rememberPlayheadMs(state.positionMs, state.durationMs, state.isPlaying, song?.id, still)
    val shownProgress = dragFraction ?: motion.progress(progress, song?.id)
    val shownProgressProvider: (() -> Float)? = progressProvider?.let { provider ->
        { dragFraction ?: motion.progress(provider(), song?.id) }
    }
    // Previous replays the song from five seconds in (as the player does), and says so with its arrow.
    val replaying = song != null && !motion.swapping && state.positionMs > REPLAY_AFTER_MS
    var restarted by remember { mutableStateOf(false) }
    val replay by animateFloatAsState(
        targetValue = if (replaying) 1f else 0f,
        animationSpec = when {
            still -> snap()
            restarted -> tween(240, easing = FigmaEaseInOut)
            else -> tween(170, easing = FigmaEaseOut)
        },
        finishedListener = { restarted = false },
        label = "previous-replay",
    )
    val onNext: () -> Unit = { motion.markTapped(); cb.onNext() }
    val onPrevious: () -> Unit = {
        if (replaying) restarted = true else motion.markTapped()
        cb.onPrevious()
    }

    // Short phones (a 640dp screen, or a large font) tighten the rhythm so the
    // transport and the tools stay on screen; the record gives way first.
    val config = LocalConfiguration.current
    val short = config.screenHeightDp < 720 || LocalDensity.current.fontScale > 1.2f
    val deviceIcon = OutputIcons.forOutput(state.audioOutput.type, output.form)
    val onComputer = state.audioOutput.type == com.harmony.core.model.AudioOutputType.COMPUTER
    val upcoming = (state.queue.size - state.queueIndex - 1).coerceAtLeast(0)
    val tools = buildList {
        add(NeuTool(if (upcoming > 0) "Queue · $upcoming" else "Queue", NeuGlyph.Queue, null, false, cb.onQueue, "Open the queue"))
        val phone = state.audioOutput.type == com.harmony.core.model.AudioOutputType.SPEAKER
        add(NeuTool(state.audioOutput.label, if (phone) NeuGlyph.Phone else null, if (phone) null else deviceIcon, onComputer, cb.onPlayOn, "Choose where to play"))
        cb.onEqualizer?.let { add(NeuTool("EQ", NeuGlyph.Sound, null, false, it, "Open the equalizer")) }
    }
    val liveLevelProvider: () -> Float = if (still) {
        { 0f }
    } else {
        rememberLiveAudioLevel(state.isPlaying)
    }

    val header = @Composable {
        NeuHeader(
            albumName = motion.face.album,
            outgoingAlbum = motion.outgoing?.let { it.album ?: "Nothing playing" },
            settle = motion.settle.value,
            palette = neu,
            onBack = cb.onBack,
            onMore = { menuOpen = true },
            compact = landscape,
            menu = {
                PlayerMenu(
                    open = menuOpen,
                    onOpenChange = { menuOpen = it },
                    hasLyrics = song?.embeddedLyrics != null,
                    onQueue = cb.onQueue,
                    onShuffleSheet = cb.onMixSheet,
                    onLyrics = cb.onLyrics,
                    onEqualizer = cb.onEqualizer,
                )
            },
        )
    }
    val formatRow = @Composable { modifier: Modifier, centered: Boolean ->
        Row(
            modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
        ) {
            if (tag != null) NeuFormatPill(tag.first, tag.second, neu, onClick = openDetails)
            if (reason != null) {
                Text(
                    reason,
                    style = interStyle(11f, FontWeight.Medium, neu.muted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = if (tag != null) 12.dp else 0.dp).weight(1f, fill = !centered),
                )
            }
        }
    }
    val record = @Composable { modifier: Modifier ->
        ArtworkPager(
            song = song,
            motion = motion,
            isPlaying = state.isPlaying,
            gestureScope = gestureScope,
            onNext = onNext,
            onPrevious = onPrevious,
            onPlayPause = cb.onPlayPause,
            onQueue = cb.onQueue,
            progress = shownProgress,
            progressProvider = shownProgressProvider,
            durationMs = motion.face.durationMs,
            onScrub = cb.onScrub,
            onScrubFinished = cb.onScrubFinished,
            onScrubCancel = cb.onScrubCancel,
            replay = replay > 0.5f,
            showVinylSeekHint = showVinylSeekHint,
            onVinylScrubUsed = onVinylScrubUsed,
            modifier = modifier,
        )
    }
    val transport = @Composable { height: Int ->
        NeuTransport(state, neu, smartStyle, journeyProgress, motion.playLook.value, replay, onPrevious, onNext, cb, height, liveLevelProvider)
    }
    val mixButton = @Composable {
        if (steer != null) {
            val (label, trailing) = nowPlayingMixPill(
                mode = state.shuffleMode,
                mixSeedTitle = mixSeedTitle,
                smartStyle = smartStyle,
                mood = steer.mood,
                energy = steer.energy,
                journeyProgress = journeyProgress,
                activeJourneyMood = activeJourneyMood,
            )
            NeuMixButton(
                text = label,
                trailingLabel = trailing,
                palette = neu,
                onClick = if (trailing != null) steer.onTune else steer.onStartMix,
            )
        }
    }

    if (landscape) {
        val tightHeight = config.screenHeightDp < 380
        val largeLandText = LocalDensity.current.fontScale > 1.25f
        header()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = if (tightHeight) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: pure hero vinyl stage taking the full vertical height.
            Box(
                modifier = Modifier
                    .weight(0.45f)
                    .fillMaxHeight()
                    .padding(end = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                record(Modifier.fillMaxSize())
            }

            Spacer(Modifier.width(if (tightHeight) 16.dp else 24.dp))

            // Right: cohesive editorial control console (Title/Artist/Heart -> Format -> Transport -> Status -> Dock).
            Box(
                modifier = Modifier
                    .weight(0.55f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 430.dp)
                        .then(if (largeLandText) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(if (tightHeight) 2.dp else 4.dp),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        NeuTitle(
                            face = motion.face,
                            outgoing = motion.outgoing,
                            settle = motion.settle.value,
                            palette = neu,
                            centered = false,
                            titleSize = if (tightHeight) 19f else 22f,
                            modifier = Modifier.padding(end = 48.dp),
                        )
                        NeuFavoriteButton(
                            isFavorite = isFavorite,
                            onToggle = cb.onToggleFavorite,
                            palette = neu,
                            size = if (tightHeight) 36.dp else 40.dp,
                            radius = if (tightHeight) 12.dp else 13.dp,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                    formatRow(Modifier.detailsAnchor(anchor), false)
                    transport(if (tightHeight) 76 else 84)
                    if (mixStatus != null) {
                        MixStatusLine(mixStatus, pp, centered = true, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(if (tightHeight) 1.dp else 2.dp))
                    NeuTools(tools, neu, compact = true)
                }
            }
        }
    } else {
        header()
        // The record is the centre of the screen and takes whatever height the
        // controls leave; on a short phone it shrinks rather than pushing the
        // transport off screen.
        record(
            (if (scrollable) Modifier.height(260.dp) else Modifier.weight(1f).heightIn(min = 180.dp)).fillMaxWidth(),
        )
        // Track details: title, artist, favourite, and the format key stacked
        // dynamically so Title/Artist and the format pill can never overlap.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = if (short) 8.dp else 12.dp, bottom = if (short) 8.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 6.dp else 8.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                NeuTitle(
                    face = motion.face,
                    outgoing = motion.outgoing,
                    settle = motion.settle.value,
                    palette = neu,
                    titleSize = if (short || LocalDensity.current.fontScale > 1.3f) 24f else 29f,
                    modifier = Modifier.padding(end = 54.dp),
                )
                NeuFavoriteButton(
                    isFavorite,
                    cb.onToggleFavorite,
                    neu,
                    Modifier.align(if (LocalDensity.current.fontScale > 1.3f) Alignment.TopEnd else Alignment.CenterEnd),
                )
            }
            formatRow(Modifier.detailsAnchor(anchor), false)
        }
        Spacer(Modifier.height(if (short) 4.dp else 8.dp))
        transport(if (short) 98 else 108)
        if (mixStatus != null) MixStatusLine(mixStatus, pp, centered = true, modifier = Modifier.padding(bottom = 6.dp))
        // "Start a mix from this song"; short screens reach it through Steer.
        if (!short && steer != null) {
            Box(Modifier.fillMaxWidth().height(if (mixStatus != null) 58.dp else 66.dp), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.padding(top = if (mixStatus != null) 0.dp else 6.dp)) { mixButton() }
            }
        }
        NeuTools(tools, neu, Modifier.padding(bottom = if (short) 6.dp else 10.dp))
    }
    NeuAudioDetails(showDetails, fields, neu, anchor, onDismiss = { showDetails = false })
}

/** The overflow menu: queue, Smart Shuffle, lyrics when there are some, the equalizer. */
@Composable
private fun PlayerMenu(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    hasLyrics: Boolean,
    onQueue: () -> Unit,
    onShuffleSheet: () -> Unit,
    onLyrics: () -> Unit,
    onEqualizer: (() -> Unit)?,
) {
    DropdownMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
        DropdownMenuItem(
            text = { Text("Queue") },
            leadingIcon = { Icon(Icons.Rounded.QueueMusic, contentDescription = null) },
            onClick = { onOpenChange(false); onQueue() },
        )
        DropdownMenuItem(
            text = { Text("Smart Shuffle") },
            leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
            onClick = { onOpenChange(false); onShuffleSheet() },
        )
        if (hasLyrics) {
            DropdownMenuItem(
                text = { Text("Lyrics") },
                leadingIcon = { Icon(Icons.Rounded.Lyrics, contentDescription = null) },
                onClick = { onOpenChange(false); onLyrics() },
            )
        }
        if (onEqualizer != null) {
            DropdownMenuItem(
                text = { Text("Equalizer") },
                leadingIcon = { Icon(Icons.Rounded.Equalizer, contentDescription = null) },
                onClick = { onOpenChange(false); onEqualizer() },
            )
        }
    }
}

/**
 * The time card: the elapsed time (held and faded while the record swaps,
 * cross-faded as it ticks), the waveform and the length. The music's level,
 * while playing, lifts the bars around the playhead.
 */
@Composable
private fun NeuTimeBlock(
    elapsedMs: Long,
    restarted: Boolean,
    elapsedAlpha: Float,
    motion: com.harmony.feature.player.neu.NowPlayingMotion,
    progress: Float,
    progressProvider: (() -> Float)?,
    waveform: FloatArray,
    playing: Boolean,
    dragging: Boolean,
    neu: com.harmony.feature.player.neu.NeuPalette,
    cb: NowPlayingCallbacks,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    // Only react while actually playing: paused on a loud peak would
    // otherwise leave the bars frozen mid-swell, which reads as a stuck UI.
    val liveLevelProvider = rememberLiveAudioLevel(playing)
    val still = com.harmony.core.ui.theme.reducedMotion
    val seconds = elapsedMs / 1000
    var lastSeconds by remember { mutableStateOf(seconds) }
    val forward = seconds >= lastSeconds
    SideEffect { lastSeconds = seconds }
    NeuTimeCard(
        elapsed = formatDuration(elapsedMs),
        forward = forward,
        elapsedAlpha = elapsedAlpha,
        // A tick rolls its digit in 260 ms; a restart rolls back with the prototype's 240 ms; a drag follows the finger.
        elapsedMs = when {
            still || dragging -> 0
            restarted -> 240
            else -> 260
        },
        duration = formatDuration(motion.face.durationMs),
        outgoingDuration = motion.outgoing?.let { formatDuration(it.durationMs) },
        settle = motion.settle.value,
        progress = progress,
        waveform = waveform,
        palette = neu,
        onScrub = cb.onScrub,
        onScrubFinished = cb.onScrubFinished,
        onScrubCancel = cb.onScrubCancel,
        compact = compact,
        level = 0f,
        playing = playing,
        progressProvider = progressProvider,
        levelProvider = liveLevelProvider,
        modifier = modifier,
    )
}

/**
 * Repeat · previous · play/pause in its ring · next · shuffle (106 dp in
 * the frame). Read in the order you use them (accessibility A12): previous,
 * play, next, then the two modes, though repeat and shuffle bracket the row.
 */
@Composable
private fun NeuTransport(
    state: PlayerState,
    neu: com.harmony.feature.player.neu.NeuPalette,
    smartStyle: SmartShuffleStyle,
    journeyProgress: Float?,
    playLook: Float,
    replay: Float,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    cb: NowPlayingCallbacks,
    height: Int,
    levelProvider: (() -> Float)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val mode = state.shuffleMode
    val label = shuffleBadgeLabel(mode, smartStyle, journeyProgress)
    val description = when (mode) {
        ShuffleMode.OFF -> "Shuffle off. Tap to turn on Smart Shuffle"
        ShuffleMode.SMART -> "Smart Shuffle on, ${label.lowercase(Locale.ROOT)} style. Tap to turn off"
        ShuffleMode.RANDOM -> "Random shuffle on. Tap to turn off"
        ShuffleMode.JOURNEY -> "$label. Tap to turn shuffle off"
    } + ", long press for shuffle options."
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(height.dp).semantics { isTraversalGroup = true },
        contentAlignment = Alignment.Center,
    ) {
        val tight = maxWidth < 332.dp
        if (tight) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NeuToggleButton(
                    on = state.repeatMode != RepeatMode.OFF,
                    glyph = NeuGlyph.Repeat,
                    contentDescription = "Repeat mode: ${state.repeatMode}",
                    palette = neu,
                    onClick = cb.onRepeat,
                    dot = neu.repeatDot,
                    badge = if (state.repeatMode == RepeatMode.ONE) "1" else null,
                    width = 40.dp, height = 38.dp, radius = 13.dp,
                    modifier = Modifier.semantics { traversalIndex = 4f },
                )
                NeuPreviousButton(
                    replay = replay,
                    onClick = onPrevious,
                    contentDescription = if (replay > 0.5f) "Back to the start" else "Previous",
                    palette = neu,
                    width = 48.dp, height = 46.dp, radius = 16.dp,
                    modifier = Modifier.semantics { traversalIndex = 0f },
                )
                NeuPlayButton(
                    look = playLook,
                    onClick = cb.onPlayPause,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    palette = neu,
                    compact = true,
                    levelProvider = levelProvider,
                    modifier = Modifier.semantics { traversalIndex = 1f },
                )
                NeuPressButton(
                    onClick = onNext, contentDescription = "Next",
                    width = 48.dp, height = 46.dp, radius = 16.dp, palette = neu,
                    timing = com.harmony.feature.player.neu.PressTiming.Skip,
                    pressedShiftX = 2.5.dp, pressedAlpha = 0.9f,
                    modifier = Modifier.semantics { traversalIndex = 2f },
                ) { NeuIcon(NeuGlyph.Next, neu.ink) }
                val isSmart = mode == ShuffleMode.SMART || mode == ShuffleMode.JOURNEY
                NeuToggleButton(
                    on = mode != ShuffleMode.OFF,
                    glyph = NeuGlyph.Shuffle,
                    contentDescription = description,
                    palette = neu,
                    dot = if (mode == ShuffleMode.RANDOM) neu.muted else neu.accent,
                    badgeGlyph = if (isSmart) NeuGlyph.Spark else null,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        cb.onShuffle()
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        cb.onMixSheet()
                    },
                    width = 40.dp, height = 38.dp, radius = 13.dp,
                    modifier = Modifier.testTag("shuffle-toggle-button").semantics { traversalIndex = 3f },
                )
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                NeuToggleButton(
                    on = state.repeatMode != RepeatMode.OFF,
                    glyph = NeuGlyph.Repeat,
                    contentDescription = "Repeat mode: ${state.repeatMode}",
                    palette = neu,
                    onClick = cb.onRepeat,
                    dot = neu.repeatDot,
                    badge = if (state.repeatMode == RepeatMode.ONE) "1" else null,
                    modifier = Modifier.align(Alignment.CenterStart).semantics { traversalIndex = 4f },
                )
                Row(
                    Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NeuPreviousButton(
                        replay = replay,
                        onClick = onPrevious,
                        contentDescription = if (replay > 0.5f) "Back to the start" else "Previous",
                        palette = neu,
                        modifier = Modifier.semantics { traversalIndex = 0f },
                    )
                    Spacer(Modifier.width(12.dp))
                    NeuPlayButton(
                        look = playLook,
                        onClick = cb.onPlayPause,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        palette = neu,
                        levelProvider = levelProvider,
                        modifier = Modifier.semantics { traversalIndex = 1f },
                    )
                    Spacer(Modifier.width(12.dp))
                    NeuPressButton(
                        onClick = onNext, contentDescription = "Next",
                        width = 56.dp, height = 52.dp, radius = 19.dp, palette = neu,
                        timing = com.harmony.feature.player.neu.PressTiming.Skip,
                        pressedShiftX = 2.5.dp, pressedAlpha = 0.9f,
                        modifier = Modifier.semantics { traversalIndex = 2f },
                    ) { NeuIcon(NeuGlyph.Next, neu.ink) }
                }
                val isSmart = mode == ShuffleMode.SMART || mode == ShuffleMode.JOURNEY
                NeuToggleButton(
                    on = mode != ShuffleMode.OFF,
                    glyph = NeuGlyph.Shuffle,
                    contentDescription = description,
                    palette = neu,
                    dot = if (mode == ShuffleMode.RANDOM) neu.muted else neu.accent,
                    badgeGlyph = if (isSmart) NeuGlyph.Spark else null,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        cb.onShuffle()
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        cb.onMixSheet()
                    },
                    modifier = Modifier.align(Alignment.CenterEnd).testTag("shuffle-toggle-button").semantics { traversalIndex = 3f },
                )
            }
        }
    }
}

/** What a running mix is doing with the next song, in words, from the player's real state. */
internal class MixStatusUi(val text: String, val working: Boolean)

/**
 * The mix's line under the transport: "Preparing “Numb” · 45% · playback
 * starts by itself when it's ready", "Your library plays on · online songs
 * download on Wi-Fi only". Red while something is being prepared for the
 * music now; muted when the mix has fallen back.
 */
@Composable
internal fun MixStatusLine(status: MixStatusUi, palette: PlayerPalette, centered: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (status.working) Icons.Rounded.CloudDownload else Icons.Rounded.Info,
            contentDescription = null,
            tint = if (status.working) palette.live else palette.muted,
            modifier = Modifier.size(16.dp),
        )
        Text(
            status.text,
            style = MaterialTheme.typography.bodySmall,
            color = if (status.working) palette.ink else palette.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/**
 * The record, with swipe-to-skip scoped to it.
 *
 * Deliberately not page-wide: the seek bar is a horizontal drag too, and a
 * page-wide horizontal gesture would fight it. Confining the swipe to the
 * artwork keeps every other gesture working untouched, and matches where the
 * thumb naturally sits.
 */
@Composable
private fun ArtworkPager(
    song: Song?,
    motion: com.harmony.feature.player.neu.NowPlayingMotion,
    isPlaying: Boolean,
    gestureScope: CoroutineScope,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayPause: () -> Unit = {},
    onQueue: () -> Unit = {},
    progress: Float = 0f,
    progressProvider: (() -> Float)? = null,
    durationMs: Long = 0L,
    onScrub: ((Float) -> Unit)? = null,
    onScrubFinished: ((Float) -> Unit)? = null,
    onScrubCancel: (() -> Unit)? = null,
    replay: Boolean = false,
    showVinylSeekHint: Boolean = false,
    onVinylScrubUsed: () -> Unit = {},
) {
    val neu = neuPalette()
    val haptics = LocalHapticFeedback.current
    val offsetX = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    var crossedThreshold by remember { mutableStateOf(false) }
    var doubleTapDeltaSec by remember { mutableIntStateOf(0) }
    var doubleTapSide by remember { mutableIntStateOf(0) }
    var doubleTapToken by remember { mutableIntStateOf(0) }
    var doubleTapTargetMs by remember { mutableLongStateOf(-1L) }

    val currentOnPlayPause by rememberUpdatedState(onPlayPause)
    val currentOnNext by rememberUpdatedState(onNext)
    val currentOnPrevious by rememberUpdatedState(onPrevious)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentProgressProvider by rememberUpdatedState(progressProvider)
    val currentProgress by rememberUpdatedState(progress)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)

    LaunchedEffect(doubleTapToken) {
        if (doubleTapToken > 0) {
            kotlinx.coroutines.delay(680L)
            doubleTapDeltaSec = 0
            doubleTapSide = 0
            doubleTapTargetMs = -1L
        }
    }

    // The record is a control (accessibility A9): tap to play or pause, and
    // every swipe it answers is also an action a screen reader can pick.
    val playLabel = androidx.compose.ui.res.stringResource(if (isPlaying) R.string.player_pause else R.string.player_play)
    val nextLabel = androidx.compose.ui.res.stringResource(R.string.player_next)
    val previousLabel = androidx.compose.ui.res.stringResource(R.string.player_previous)
    val queueLabel = androidx.compose.ui.res.stringResource(R.string.np_open_queue)
    val cover = song?.album?.let { "Cover of $it" } ?: "Album cover"

    Box(
        modifier = modifier
            .onSizeChanged { width = it.width }
            .semantics {
                contentDescription = cover
                role = Role.Button
                onClick(playLabel) { onPlayPause(); true }
                customActions = listOf(
                    androidx.compose.ui.semantics.CustomAccessibilityAction(nextLabel) { onNext(); true },
                    androidx.compose.ui.semantics.CustomAccessibilityAction(previousLabel) { onPrevious(); true },
                    androidx.compose.ui.semantics.CustomAccessibilityAction(queueLabel) { onQueue(); true },
                )
            }
            .pointerInput(Unit) {
                // A double tap seeks 10 s; while its badge shows, every further tap adds another 10 s.
                fun seekBy(tapOffset: Offset, taps: Int) {
                    val dur = currentDurationMs
                    val commit = currentOnScrubFinished
                    if (dur <= 0L || commit == null) return
                    val side = if (tapOffset.x < width * 0.45f) -1 else 1
                    val going = doubleTapSide == side && doubleTapTargetMs >= 0L
                    val stepSec = side * 10 * (if (going) taps else 1)
                    val baseMs = if (going) {
                        doubleTapTargetMs
                    } else {
                        ((currentProgressProvider?.invoke() ?: currentProgress).coerceIn(0f, 1f) * dur).toLong()
                    }
                    val targetMs = (baseMs + stepSec * 1_000L).coerceIn(0L, dur)
                    doubleTapTargetMs = targetMs
                    doubleTapDeltaSec = if (going) doubleTapDeltaSec + stepSec else stepSec
                    doubleTapSide = side
                    doubleTapToken++
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    commit((targetMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f))
                }
                // The middle plays or pauses at once; only the sides wait to see if a second tap comes.
                var middle = false
                detectTapGestures(
                    onPress = {
                        middle = doubleTapSide == 0 && it.x / width.coerceAtLeast(1) in 0.32f..0.58f
                        if (doubleTapSide != 0) doubleTapToken++ // keeps the badge up until this tap is known
                        if (middle && tryAwaitRelease()) currentOnPlayPause()
                    },
                    onTap = { if (!middle) { if (doubleTapSide != 0) seekBy(it, taps = 1) else currentOnPlayPause() } },
                    onDoubleTap = { if (!middle) seekBy(it, taps = 2) },
                )
            }
            .pointerInput(Unit) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        total = 0f
                        crossedThreshold = false
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        total += amount
                        val threshold = width * SWIPE_SKIP_FRACTION
                        val nowCrossed = width > 1 && kotlin.math.abs(total) >= threshold
                        if (nowCrossed != crossedThreshold) {
                            crossedThreshold = nowCrossed
                            if (nowCrossed) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        gestureScope.launch { offsetX.snapTo(total) }
                    },
                    onDragEnd = {
                        val threshold = width * SWIPE_SKIP_FRACTION
                        crossedThreshold = false
                        gestureScope.launch {
                            when {
                                // Swipe RIGHT anywhere on the record -> skip to next song.
                                total >= threshold -> {
                                    currentOnNext()
                                    offsetX.animateTo(0f, tween(160, easing = com.harmony.feature.player.neu.FigmaEaseOut))
                                }
                                // Swipe LEFT anywhere on the record -> replay current song if >5s in, else previous song.
                                total <= -threshold -> {
                                    currentOnPrevious()
                                    offsetX.animateTo(0f, tween(160, easing = com.harmony.feature.player.neu.FigmaEaseOut))
                                }
                                // Not far enough: spring back, so a hesitant
                                // swipe is obviously cancellable.
                                else -> offsetX.animateTo(
                                    0f,
                                    spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        crossedThreshold = false
                        gestureScope.launch { offsetX.animateTo(0f) }
                    },
                )
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = offsetX.value
                    // Fade with distance so the card feels like it's being
                    // carried away rather than sliding under a mask.
                    alpha = 1f - (kotlin.math.abs(offsetX.value) /
                        (width * 1.6f)).coerceIn(0f, 0.65f)
                },
        ) {
            NeuRecord(
                artworkUri = motion.face.artworkUri,
                outgoingArt = motion.outgoing?.artworkUri,
                settle = 1f,
                labelArt = motion.labelArt,
                tuck = 0f,
                spin = 0f,
                gloss = 1f,
                albumName = motion.face.album,
                palette = neu,
                modifier = Modifier.fillMaxSize(),
                tuckProvider = { motion.tuck.value },
                spinProvider = { motion.spin.value },
                glossProvider = { motion.gloss.value },
                settleProvider = { motion.settle.value },
                progress = progress,
                progressProvider = progressProvider,
                durationMs = durationMs,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                onScrubCancel = onScrubCancel,
                showVinylSeekHint = showVinylSeekHint,
                onVinylScrubUsed = onVinylScrubUsed,
            )
        }

        // Directional swipe-to-skip peek pill anchored on the edge opposite the drag.
        if (kotlin.math.abs(offsetX.value) > 16f && width > 1) {
            val threshold = (width * SWIPE_SKIP_FRACTION).coerceAtLeast(1f)
            val isRight = offsetX.value > 0f
            val armed = kotlin.math.abs(offsetX.value) >= threshold
            val peekAlpha = ((kotlin.math.abs(offsetX.value) - 16f) / (threshold * 0.65f)).coerceIn(0f, 1f)
            val label = if (isRight) "Next" else if (replay) "Replay" else "Previous"
            val glyph = if (isRight) NeuGlyph.Next else if (replay) NeuGlyph.Replay else NeuGlyph.Previous
            val tint = if (armed) neu.accent else neu.ink
            Row(
                Modifier
                    .align(if (isRight) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 8.dp)
                    .testTag("swipe-peek-badge")
                    .graphicsLayer { alpha = peekAlpha }
                    .background(
                        color = if (armed) neu.pressed else neu.surface.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(50),
                    )
                    .border(1.dp, if (armed) neu.accent else neu.line, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NeuIcon(glyph, tint, size = 16.dp)
                Text(
                    label,
                    style = com.harmony.feature.player.neu.spaceStyle(11.5f, FontWeight.SemiBold, tint),
                    maxLines = 1,
                )
            }
        }

        // Ephemeral double-tap -10s / +10s seek badge.
        if (doubleTapDeltaSec != 0 && doubleTapSide != 0) {
            val deltaText = if (doubleTapDeltaSec > 0) "+${doubleTapDeltaSec}s" else "${doubleTapDeltaSec}s"
            Text(
                deltaText,
                style = com.harmony.feature.player.neu.spaceStyle(12.5f, FontWeight.Bold, neu.accent, tabular = true),
                modifier = Modifier
                    .align(if (doubleTapSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 18.dp)
                    .testTag("double-tap-seek-badge")
                    .background(neu.surface.copy(alpha = 0.92f), RoundedCornerShape(50))
                    .border(1.dp, neu.accent, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * The format card: the file as it is, set like the fields of a catalogue
 * card under a red header rule (red because this is the file playing now).
 * Format, lossless or not, resolution and bitrate, each a small label over
 * its value in tabular figures. It consumes the same resolver as the mini
 * player, so the two can never report different formats.
 */
@Composable
internal fun NowPlayingAudioQuality(
    info: MiniPlayerAudioInfo?,
    bitDepth: Int?,
    palette: PlayerPalette,
    @Suppress("UNUSED_PARAMETER") centered: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = info,
        transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(140))) },
        label = "now-playing-audio-quality",
        modifier = modifier.fillMaxWidth(),
    ) { resolved ->
        if (resolved == null) {
            Spacer(Modifier.height(0.dp))
        } else {
            val shape = RoundedCornerShape(10.dp)
            val fontScale = LocalDensity.current.fontScale
            val rate = resolved.sampleRateHz?.takeIf { it > 0 }
            val khz = rate?.let { if (it % 1000 == 0) "${it / 1000}" else "%.1f".format(Locale.ROOT, it / 1000.0) }
            val fields = buildList {
                add("Format" to (resolved.format ?: "Audio"))
                add("Quality" to if (resolved.isLossless) "Lossless" else "Lossy")
                when {
                    bitDepth != null && khz != null -> add("Bit/kHz" to "$bitDepth/$khz")
                    khz != null -> add("Rate" to "$khz kHz")
                }
                resolved.bitrateKbps?.takeIf { it > 0 }?.let { add("Kbps" to "$it") }
            }
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, palette.controlEdge, shape)
                    .semantics(mergeDescendants = true) {
                        contentDescription = fields.joinToString(", ") { (k, v) -> "$k $v" }
                    },
            ) {
              // Too narrow for a labelled field each (a small phone, a large font,
              // half a landscape screen): the same facts on one line.
              val compact = maxWidth / fields.size < 80.dp * fontScale
              Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(palette.live))
                if (compact) {
                    Text(
                        fields.joinToString("  ·  ") { (k, v) -> if (k == "Kbps") "$v kbps" else v },
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink,
                        maxLines = 2,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    fields.forEachIndexed { i, (label, value) ->
                        if (i > 0) Box(Modifier.fillMaxHeight().width(1.dp).background(palette.controlEdge))
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Text(label.uppercase(Locale.ROOT), style = MaterialTheme.typography.labelSmall, color = palette.muted, maxLines = 1)
                            Text(
                                value,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
              }
            }
        }
    }
}

/** The device kind to draw, whether the listener picked it, and how to pick one (null when it can't apply). */
internal class OutputChoice(val form: OutputForm?, val chosen: Boolean, val pick: ((OutputForm?) -> Unit)?)

/**
 * The music's level, read from the EQ engine's analyser once per frame into an
 * array allocated once (see AudioLevels), with a fast-rise, slow-fall meter on
 * top. Returned as a lambda so only the waveform Canvas redraws at frame rate.
 */
@Composable
private fun rememberLiveAudioLevel(playing: Boolean): () -> Float {
    val bars = remember { FloatArray(AudioLevels.SPECTRUM_BARS) }
    val shown = remember { mutableFloatStateOf(0f) }
    DisposableEffect(playing) {
        if (playing) {
            AudioLevels.startWatching()
            onDispose { AudioLevels.stopWatching() }
        } else {
            onDispose { }
        }
    }
    LaunchedEffect(playing) {
        if (!playing) {
            var level = shown.floatValue
            while (level > 0.004f) {
                withFrameNanos {
                    level *= 0.82f
                    shown.floatValue = if (level <= 0.004f) 0f else level
                }
            }
            shown.floatValue = 0f
            return@LaunchedEffect
        }
        var level = shown.floatValue
        while (true) {
            withFrameNanos {
                val now = AudioLevels.levelOf(bars, AudioLevels.poll(bars, null))
                level += (now.level - level) * if (now.level > level) 0.5f else 0.12f
                if (kotlin.math.abs(level - shown.floatValue) > 0.004f) {
                    shown.floatValue = level
                }
            }
        }
    }
    return { shown.floatValue }
}

/** Short, human name for what shuffle is doing — shown under the button. */
private fun shuffleBadgeLabel(
    mode: ShuffleMode,
    smartStyle: SmartShuffleStyle,
    journeyProgress: Float?,
): String = when (mode) {
    ShuffleMode.OFF -> "Off"
    ShuffleMode.RANDOM -> "Random"
    ShuffleMode.JOURNEY -> journeyProgress
        ?.let { "Journey ${(it * 100).toInt().coerceIn(0, 100)}%" }
        ?: "Journey"
    // The sparkle glyph already says "Smart", so a non-default style is
    // named on its own. Kept short on purpose: the pill hangs off the
    // row's last button and must stay inside the screen gutter.
    ShuffleMode.SMART -> when (smartStyle) {
        SmartShuffleStyle.BALANCED -> "Smart"
        SmartShuffleStyle.FAMILIAR -> "Familiar"
        SmartShuffleStyle.DISCOVER -> "Discover"
        SmartShuffleStyle.FLOW -> "Flow"
    }
}

/** Human-readable mood label aligned with SteerMoods (e.g. DARK → "Late night"). */
internal fun moodDisplayName(mood: com.harmony.core.model.MoodFilter): String = when (mood) {
    com.harmony.core.model.MoodFilter.CALM -> "Calm"
    com.harmony.core.model.MoodFilter.FOCUS -> "Focus"
    com.harmony.core.model.MoodFilter.WORKOUT -> "Energy"
    com.harmony.core.model.MoodFilter.HAPPY -> "Happy"
    com.harmony.core.model.MoodFilter.DARK -> "Late night"
    com.harmony.core.model.MoodFilter.PARTY -> "Party"
    com.harmony.core.model.MoodFilter.RELAXING -> "Relaxed"
    com.harmony.core.model.MoodFilter.SAD -> "Melancholy"
    com.harmony.core.model.MoodFilter.EPIC -> "Epic"
    com.harmony.core.model.MoodFilter.EMOTIONAL -> "Emotional"
    com.harmony.core.model.MoodFilter.AGGRESSIVE -> "Intense"
}

/** Concise style name for status pills and chips. */
internal fun smartStyleShortName(style: SmartShuffleStyle): String = when (style) {
    SmartShuffleStyle.BALANCED -> "Balanced"
    SmartShuffleStyle.FAMILIAR -> "Familiar"
    SmartShuffleStyle.DISCOVER -> "Discover"
    SmartShuffleStyle.FLOW -> "Flow"
}

/**
 * Text and optional trailing action label for the single Now Playing mix /
 * Smart Shuffle pill. Returns ("Start a mix from this song", null) when idle,
 * and a concise live summary with "Tune" when Smart Shuffle, Journey, or Mix
 * is active.
 */
internal fun nowPlayingMixPill(
    mode: ShuffleMode,
    mixSeedTitle: String?,
    smartStyle: SmartShuffleStyle,
    mood: com.harmony.core.model.MoodFilter?,
    energy: Float?,
    journeyProgress: Float?,
    activeJourneyMood: com.harmony.core.model.MoodFilter?,
): Pair<String, String?> {
    if (journeyProgress != null) {
        val target = activeJourneyMood ?: mood
        val pct = (journeyProgress * 100).toInt().coerceIn(0, 100)
        val label = if (target != null) "Journey → ${moodDisplayName(target)} · $pct%" else "Journey · $pct%"
        return label to "Tune"
    }
    if (mixSeedTitle != null) {
        val label = if (mood != null) "Mix · ${moodDisplayName(mood)}" else "Mix · $mixSeedTitle"
        return label to "Tune"
    }
    if (mode == ShuffleMode.SMART) {
        val moodName = mood?.let(::moodDisplayName)
        val energyHint = when {
            energy == null -> null
            energy < 0.34f -> "Calm"
            energy > 0.66f -> "Livelier"
            else -> null
        }?.takeUnless { it.equals(moodName, ignoreCase = true) }
        val label = listOfNotNull(
            "Smart",
            smartStyleShortName(smartStyle),
            moodName,
            energyHint,
        ).joinToString(" · ")
        return label to "Tune"
    }
    return "Start a mix from this song" to null
}
