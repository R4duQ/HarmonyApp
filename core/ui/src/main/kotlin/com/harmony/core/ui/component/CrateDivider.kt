package com.harmony.core.ui.component

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.harmony.core.ui.theme.Room
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Standard horizontal agenda tabs: "#" followed by A through Z. */
val AGENDA_LETTERS: List<String> = listOf("#") + ('A'..'Z').map { it.toString() }

/**
 * Precomputed letter section map over an alphabetically sorted collection.
 * Used both for small in-memory lists and for instant DB-indexed jumps in Paging.
 */
@Immutable
data class LetterSectionIndex(
    val letters: Set<String>,
    val firstItemIndexByLetter: Map<String, Int>,
    val headerCountBeforeLetter: Map<String, Int>,
)

/**
 * Builds a [LetterSectionIndex] from [orderedTitles] sorted the same way the
 * library list is displayed. Records each distinct [crateLetter] transition once.
 */
fun buildLetterSectionIndex(orderedTitles: List<String>): LetterSectionIndex {
    if (orderedTitles.isEmpty()) {
        return LetterSectionIndex(emptySet(), emptyMap(), emptyMap())
    }
    val firstItem = LinkedHashMap<String, Int>(28)
    val headersBefore = LinkedHashMap<String, Int>(28)
    var prevLetter: String? = null
    var headerCount = 0
    for (i in orderedTitles.indices) {
        val letter = crateLetter(orderedTitles[i])
        if (letter != prevLetter) {
            if (!firstItem.containsKey(letter)) {
                firstItem[letter] = i
                headersBefore[letter] = headerCount
            }
            headerCount++
            prevLetter = letter
        }
    }
    return LetterSectionIndex(
        letters = firstItem.keys,
        firstItemIndexByLetter = firstItem,
        headerCountBeforeLetter = headersBefore,
    )
}

/** Smooth 0..1 falloff curve used so the neon glow slides seamlessly across agenda tabs. */
fun computeNeonProximity(itemCenterX: Float, glowCenterX: Float, falloffPx: Float): Float {
    if (falloffPx <= 0f) return 0f
    val t = (1f - abs(itemCenterX - glowCenterX) / falloffPx).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Resolves which agenda tab index lies under content coordinate [contentX]. */
fun resolveAgendaLetterAt(
    contentX: Float,
    padStartPx: Float,
    stepPx: Float,
    letters: List<String> = AGENDA_LETTERS,
): Int {
    if (letters.isEmpty() || stepPx <= 0f) return 0
    return ((contentX - padStartPx) / stepPx).toInt().coerceIn(0, letters.lastIndex)
}

/**
 * Horizontal notebook-style agenda index strip pinned above the Library lists:
 * `# A B C D … Z` arranged side by side along a rule, with the active letter
 * lit green and inactive letters muted grey. Pressing or gliding across the
 * strip smoothly moves a bright neon glow with magnification and haptic ticks,
 * jumping the list directly to the touched letter.
 */
@Composable
fun AgendaIndexBar(
    activeLetter: String,
    availableLetters: Set<String>,
    onSelectLetter: (String) -> Unit,
    modifier: Modifier = Modifier,
    letters: List<String> = AGENDA_LETTERS,
) {
    if (letters.isEmpty()) return
    val r = Room
    val isDark = r.isDark
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scrollState = rememberScrollState()

    val tabWidthDp = 34.dp
    val tabSpacingDp = 4.dp
    val padStartDp = 14.dp
    val padEndDp = 14.dp
    val tabHeightDp = 30.dp
    val barHeightDp = 54.dp

    val tabWidthPx = with(density) { tabWidthDp.toPx() }
    val tabSpacingPx = with(density) { tabSpacingDp.toPx() }
    val stepPx = tabWidthPx + tabSpacingPx
    val padStartPx = with(density) { padStartDp.toPx() }
    val tabHeightPx = with(density) { tabHeightDp.toPx() }

    fun tabCenterX(index: Int): Float = padStartPx + index * stepPx + tabWidthPx / 2f

    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    var isTouching by remember { mutableStateOf(false) }
    var pointerViewportX by remember { mutableFloatStateOf(0f) }
    var touchedIndex by remember { mutableIntStateOf(-1) }

    val currentOnSelect by rememberUpdatedState(onSelectLetter)
    val currentAvailable by rememberUpdatedState(availableLetters)

    val activeIdx = letters.indexOf(activeLetter).let { if (it >= 0) it else 0 }
    val targetGlowX = if (isTouching) {
        (pointerViewportX + scrollState.value).coerceIn(
            padStartPx,
            padStartPx + letters.size * stepPx,
        )
    } else {
        tabCenterX(activeIdx)
    }

    val neonIntensity by animateFloatAsState(
        targetValue = if (isTouching) 1f else 0f,
        animationSpec = if (isTouching) tween(durationMillis = 90) else tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "agenda-neon-intensity",
    )
    val animatedGlowX by animateFloatAsState(
        targetValue = targetGlowX,
        animationSpec = if (isTouching) {
            spring(dampingRatio = 0.88f, stiffness = 950f)
        } else {
            spring(dampingRatio = 0.82f, stiffness = 320f)
        },
        label = "agenda-glow-x",
    )

    // Palette: muted chalk/slate resting, Sage & Chalk active, smooth glowing sage neon under finger.
    val ruleBaseColor = if (isDark) Color(0xFF2C342F) else Color(0xFFCFD6CC)
    val inactiveFill = if (isDark) Color(0xFF1C201D) else Color(0xFFE6EAE4)
    val inactiveBorder = if (isDark) Color(0xFF343D37) else Color(0xFFC2CAC0)
    val inactiveText = if (isDark) Color(0xFF8D9891) else Color(0xFF5D6861)

    val activeFill = if (isDark) Color(0xFF20362B) else Color(0xFFDCEAE1)
    val activeBorder = if (isDark) Color(0xFF84C4A2) else Color(0xFF3D7A5B)
    val activeText = if (isDark) Color(0xFF9BD4B6) else Color(0xFF2B5E44)

    val neonOuter = if (isDark) Color(0xFF6BBF96) else Color(0xFF3D7A5B)
    val neonCore = if (isDark) Color(0xFFB5E8CD) else Color(0xFF5BA17E)
    val neonFill = if (isDark) Color(0xFF294D3B) else Color(0xFFC2E2CE)
    val neonText = if (isDark) Color(0xFFF0F7F3) else Color(0xFF122C1F)

    val auraPaint = remember { Paint().apply { isAntiAlias = true } }
    val cardHaloPaint = remember { Paint().apply { isAntiAlias = true } }
    val coreHaloPaint = remember { Paint().apply { isAntiAlias = true } }

    // Smooth auto-scroll when the finger lingers near the left or right edge while gliding.
    LaunchedEffect(isTouching) {
        if (!isTouching) return@LaunchedEffect
        var lastNanos = 0L
        val edgeZonePx = with(density) { 46.dp.toPx() }
        val maxSpeedPxPerSec = with(density) { 480.dp.toPx() }
        while (isTouching) {
            val frameNanos = withFrameNanos { it }
            val dtSec = if (lastNanos == 0L) 0f else ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNanos = frameNanos
            if (dtSec > 0f && viewportWidthPx > edgeZonePx * 2f) {
                val delta = when {
                    pointerViewportX > viewportWidthPx - edgeZonePx -> {
                        val f = ((pointerViewportX - (viewportWidthPx - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                        f * f * maxSpeedPxPerSec * dtSec
                    }
                    pointerViewportX < edgeZonePx -> {
                        val f = ((edgeZonePx - pointerViewportX) / edgeZonePx).coerceIn(0f, 1f)
                        -f * f * maxSpeedPxPerSec * dtSec
                    }
                    else -> 0f
                }
                if (delta != 0f) {
                    val consumed = scrollState.dispatchRawDelta(delta)
                    if (consumed != 0f) {
                        val idx = resolveAgendaLetterAt(
                            contentX = pointerViewportX + scrollState.value,
                            padStartPx = padStartPx,
                            stepPx = stepPx,
                            letters = letters,
                        )
                        if (idx != touchedIndex) {
                            touchedIndex = idx
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val letter = letters[idx]
                            if (letter in currentAvailable) currentOnSelect(letter)
                        }
                    }
                }
            }
        }
    }

    // While scrolling the library normally, keep the active tab comfortably visible in the agenda strip.
    LaunchedEffect(activeLetter, isTouching, viewportWidthPx) {
        if (isTouching || viewportWidthPx <= 0f) return@LaunchedEffect
        val idx = letters.indexOf(activeLetter)
        if (idx < 0) return@LaunchedEffect
        val targetScroll = (tabCenterX(idx) - viewportWidthPx / 2f)
            .roundToInt()
            .coerceIn(0, scrollState.maxValue)
        if (abs(scrollState.value - targetScroll) > tabWidthPx * 0.6f) {
            scrollState.animateScrollTo(targetScroll)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeightDp)
            .background(r.ground)
            .onSizeChanged { viewportWidthPx = it.width.toFloat() }
            .pointerInput(letters, stepPx, padStartPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isTouching = true
                    try {
                        pointerViewportX = down.position.x.coerceIn(0f, viewportWidthPx.coerceAtLeast(1f))
                        val initialIdx = resolveAgendaLetterAt(
                            contentX = pointerViewportX + scrollState.value,
                            padStartPx = padStartPx,
                            stepPx = stepPx,
                            letters = letters,
                        )
                        touchedIndex = initialIdx
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val initialLetter = letters[initialIdx]
                        if (initialLetter in currentAvailable) currentOnSelect(initialLetter)

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) break
                            change.consume()
                            pointerViewportX = change.position.x.coerceIn(0f, viewportWidthPx.coerceAtLeast(1f))
                            val idx = resolveAgendaLetterAt(
                                contentX = pointerViewportX + scrollState.value,
                                padStartPx = padStartPx,
                                stepPx = stepPx,
                                letters = letters,
                            )
                            if (idx != touchedIndex) {
                                touchedIndex = idx
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val letter = letters[idx]
                                if (letter in currentAvailable) currentOnSelect(letter)
                            }
                        }
                    } finally {
                        isTouching = false
                        touchedIndex = -1
                    }
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeightDp)
                .horizontalScroll(scrollState, enabled = false)
                .drawBehind {
                    val ruleH = 1.5.dp.toPx()
                    val ruleTop = size.height - ruleH
                    // Baseline rule across the whole notebook agenda.
                    drawRect(
                        color = ruleBaseColor,
                        topLeft = Offset(0f, ruleTop),
                        size = Size(size.width, ruleH),
                    )

                    // Continuous ambient neon aura tracking the moving glow center.
                    val auraRadius = stepPx * 2.1f
                    val auraAlpha = 0.16f + 0.44f * neonIntensity
                    drawIntoCanvas { canvas ->
                        val blurPx = (14.dp.toPx() + 14.dp.toPx() * neonIntensity).coerceAtLeast(1f)
                        auraPaint.color = neonOuter.copy(alpha = auraAlpha).toArgb()
                        auraPaint.maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                        canvas.nativeCanvas.drawOval(
                            animatedGlowX - auraRadius,
                            size.height - tabHeightPx - 14.dp.toPx(),
                            animatedGlowX + auraRadius,
                            size.height + 6.dp.toPx(),
                            auraPaint,
                        )
                    }

                    // Luminous horizontal neon beam gliding along the baseline rule.
                    val beamHalfW = stepPx * 1.85f
                    val beamAlpha = 0.42f + 0.58f * neonIntensity
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.25f to neonOuter.copy(alpha = 0.45f * beamAlpha),
                            0.5f to neonCore.copy(alpha = beamAlpha),
                            0.75f to neonOuter.copy(alpha = 0.45f * beamAlpha),
                            1f to Color.Transparent,
                            startX = animatedGlowX - beamHalfW,
                            endX = animatedGlowX + beamHalfW,
                        ),
                        topLeft = Offset(animatedGlowX - beamHalfW, ruleTop - 0.5.dp.toPx()),
                        size = Size(beamHalfW * 2f, ruleH + 1.dp.toPx()),
                    )
                }
                .padding(PaddingValues(start = padStartDp, end = padEndDp)),
            horizontalArrangement = Arrangement.spacedBy(tabSpacingDp),
            verticalAlignment = Alignment.Bottom,
        ) {
            letters.forEachIndexed { index, letter ->
                val isActive = letter == activeLetter
                val isAvailable = letter in availableLetters
                val proximity = computeNeonProximity(
                    itemCenterX = tabCenterX(index),
                    glowCenterX = animatedGlowX,
                    falloffPx = stepPx * 1.45f,
                )
                val neonBoost = proximity * neonIntensity
                val activeWeight by animateFloatAsState(
                    targetValue = if (isActive) 1f else 0f,
                    animationSpec = tween(durationMillis = 180),
                    label = "agenda-active-$index",
                )
                val isPrimaryTouched = isTouching && index == touchedIndex
                val cardScale = 1f + 0.06f * activeWeight + 0.22f * neonBoost
                val liftPx = (1.5f * activeWeight + 6.5f * neonBoost) * density.density
                val availabilityAlpha = if (isAvailable || isActive || neonBoost > 0.15f) 1f else 0.42f

                val baseFill = lerp(inactiveFill, activeFill, activeWeight)
                val finalFill = lerp(baseFill, neonFill, neonBoost)
                val baseBorder = lerp(inactiveBorder, activeBorder, activeWeight)
                val finalBorder = lerp(baseBorder, neonCore, neonBoost)
                val baseText = lerp(inactiveText, activeText, activeWeight)
                val finalText = lerp(baseText, neonText, neonBoost).copy(alpha = availabilityAlpha)

                Box(
                    modifier = Modifier
                        .size(width = tabWidthDp, height = barHeightDp)
                        .zIndex(
                            when {
                                isPrimaryTouched -> 3f
                                neonBoost > 0.22f -> 2f
                                isActive -> 1f
                                else -> 0f
                            },
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = 1.5.dp)
                            .size(width = tabWidthDp, height = tabHeightDp)
                            .graphicsLayer {
                                scaleX = cardScale
                                scaleY = cardScale
                                translationY = -liftPx
                                transformOrigin = TransformOrigin(0.5f, 1f)
                            }
                            .drawWithCache {
                                val topR = 9.dp.toPx()
                                val bottomR = 4.dp.toPx()
                                val shapePath = android.graphics.Path().apply {
                                    addRoundRect(
                                        0f,
                                        0f,
                                        size.width,
                                        size.height,
                                        floatArrayOf(topR, topR, topR, topR, bottomR, bottomR, bottomR, bottomR),
                                        android.graphics.Path.Direction.CW,
                                    )
                                }
                                val fillPaint = Paint().apply {
                                    isAntiAlias = true
                                    style = Paint.Style.FILL
                                }
                                val strokePaint = Paint().apply {
                                    isAntiAlias = true
                                    style = Paint.Style.STROKE
                                }
                                onDrawBehind {
                                    val haloStrength = maxOf(activeWeight * 0.34f, neonBoost)
                                    if (haloStrength > 0.03f) {
                                        drawIntoCanvas { canvas ->
                                            val pad = 3.dp.toPx()
                                            cardHaloPaint.color = neonOuter.copy(alpha = (0.72f * haloStrength).coerceIn(0f, 0.85f)).toArgb()
                                            cardHaloPaint.maskFilter = BlurMaskFilter(
                                                (7.dp.toPx() + 11.dp.toPx() * neonBoost).coerceAtLeast(1f),
                                                BlurMaskFilter.Blur.NORMAL,
                                            )
                                            canvas.nativeCanvas.drawRoundRect(
                                                -pad,
                                                -pad,
                                                size.width + pad,
                                                size.height + pad,
                                                topR,
                                                topR,
                                                cardHaloPaint,
                                            )
                                            if (neonBoost > 0.08f) {
                                                coreHaloPaint.color = neonCore.copy(alpha = (0.85f * neonBoost).coerceIn(0f, 0.9f)).toArgb()
                                                coreHaloPaint.maskFilter = BlurMaskFilter(
                                                    4.dp.toPx().coerceAtLeast(1f),
                                                    BlurMaskFilter.Blur.NORMAL,
                                                )
                                                canvas.nativeCanvas.drawRoundRect(
                                                    0f,
                                                    0f,
                                                    size.width,
                                                    size.height,
                                                    topR,
                                                    topR,
                                                    coreHaloPaint,
                                                )
                                            }
                                        }
                                    }
                                    drawIntoCanvas { canvas ->
                                        fillPaint.color = finalFill.copy(alpha = if (isAvailable || isActive || neonBoost > 0.1f) 1f else 0.7f).toArgb()
                                        canvas.nativeCanvas.drawPath(shapePath, fillPaint)
                                        strokePaint.strokeWidth = (1.dp + 0.8.dp * neonBoost).toPx()
                                        strokePaint.color = finalBorder.copy(alpha = availabilityAlpha).toArgb()
                                        canvas.nativeCanvas.drawPath(shapePath, strokePaint)
                                    }
                                }
                            }
                            .semantics { contentDescription = "Letter $letter" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = letter,
                            fontSize = 13.sp,
                            fontWeight = if (isActive || neonBoost > 0.3f) FontWeight.Bold else FontWeight.SemiBold,
                            color = finalText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The record-crate divider: an emerald-green index tab carrying a letter,
 * standing on a subtle rule that runs across the list so in-list sections
 * match the top agenda strip cleanly.
 */
@Composable
fun CrateDivider(letter: String, modifier: Modifier = Modifier, gutter: Dp = 16.dp) {
    val r = Room
    val accent = if (r.isDark) Color(0xFF20362B) else Color(0xFF3D7A5B)
    val onAccent = if (r.isDark) Color(0xFF9BD4B6) else Color.White
    val ruleColor = if (r.isDark) Color(0xFF343D37) else Color(0xFFC5D5CB)
    Box(
        modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(r.ground)
            .semantics { heading() },
    ) {
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(1.5.dp)
                .background(ruleColor),
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = gutter)
                .size(width = 44.dp, height = 28.dp)
                .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(letter, style = MaterialTheme.typography.titleMedium, color = onAccent, maxLines = 1)
        }
    }
}

/**
 * The divider a title files under: its first letter, uppercased, accents
 * folded (Ăla files under A, Șarpe under S); digits and symbols under "#".
 * Leading "The " is kept: the library sorts by the title as written.
 */
fun crateLetter(title: String): String {
    val first = title.trimStart().firstOrNull() ?: return "#"
    val folded = Normalizer.normalize(first.toString(), Normalizer.Form.NFD)
        .firstOrNull { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        ?.uppercaseChar() ?: return "#"
    return if (folded in 'A'..'Z') folded.toString() else "#"
}
