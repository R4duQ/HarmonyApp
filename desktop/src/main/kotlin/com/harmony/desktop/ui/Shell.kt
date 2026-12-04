package com.harmony.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What the title bar needs from the window it sits in: Harmony draws its own
 * (the window has no system frame), so it moves, minimizes, maximizes and
 * closes the window itself. Absent in tests, where the buttons do nothing.
 */
class WindowChrome(
    val maximized: Boolean,
    val onMinimize: () -> Unit,
    val onToggleMaximize: () -> Unit,
    val onClose: () -> Unit,
    /** Dragging the bar moves the window; a double click maximizes it. */
    val dragArea: Modifier,
    /** The bar's height, in pixels, for a window Windows moves itself. */
    val reportCaption: (Int) -> Unit = {},
    /** Where the bar's own controls are, in window pixels, so Windows leaves them to the app. */
    val reportHole: (Int, androidx.compose.ui.geometry.Rect) -> Unit = { _, _ -> },
)

val LocalWindowChrome = staticCompositionLocalOf<WindowChrome?> { null }

/**
 * The title bar (Figma "Windows title bar"): the app's icon and name, the
 * library search in the middle, and Windows' caption buttons in a pill.
 */
@Composable
fun TitleBar(onSearch: () -> Unit) {
    val c = LocalHarmonyColors.current
    val chrome = LocalWindowChrome.current
    // What the bar measures, told again whenever the window's chrome changes
    // (the native frame is installed after the first layout).
    var captionPx by remember { mutableStateOf(0) }
    var searchBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var buttonsBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    LaunchedEffect(chrome, captionPx) { if (captionPx > 0) chrome?.reportCaption?.invoke(captionPx) }
    LaunchedEffect(chrome, searchBox) { if (!searchBox.isEmpty) chrome?.reportHole?.invoke(com.harmony.desktop.NativeWindow.HOLE_SEARCH, searchBox) }
    LaunchedEffect(chrome, buttonsBox) { if (!buttonsBox.isEmpty) chrome?.reportHole?.invoke(com.harmony.desktop.NativeWindow.HOLE_CAPTION_BUTTONS, buttonsBox) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Brush.horizontalGradient(0f to c.titleBar[0], 0.47f to c.titleBar[1], 1f to c.titleBar[2]))
            .onGloballyPositioned { captionPx = it.size.height },
    ) {
        // Under everything else: the part that moves the window.
        Box(Modifier.matchParentSize().then(chrome?.dragArea ?: Modifier))
        Image(
            painterResource("harmony-icon.png"), contentDescription = null,
            modifier = Modifier.padding(start = 24.dp, top = 14.dp).size(24.dp).clip(RoundedCornerShape(6.dp)),
        )
        Text("Harmony", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(start = 58.dp, top = 15.dp))
        SearchPill(
            onSearch,
            Modifier.align(Alignment.TopCenter).padding(top = 9.dp)
                .onGloballyPositioned { searchBox = it.boundsInWindow() },
        )
        CaptionButtons(
            chrome,
            Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 18.dp)
                .onGloballyPositioned { buttonsBox = it.boundsInWindow() },
        )
        HLine(Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * The title bar's search. It reaches out when the pointer is on it (it
 * widens, the ring turns accent, the glass nudges forward and a "Go"
 * arrow slides in) and gives under a press before the Search page opens.
 * The box around it is as wide as it grows, so the window's caption
 * "hole" for it never changes.
 */
@Composable
private fun SearchPill(onSearch: () -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val pressed by hover.collectIsPressedAsState()
    val spring = spring<Float>(dampingRatio = 0.72f, stiffness = 520f)
    val grow by animateFloatAsState(if (hovered) 1f else 0f, spring)
    val press by animateFloatAsState(if (pressed) 0.96f else 1f, spring<Float>(dampingRatio = 0.6f, stiffness = 900f))
    val border by animateColorAsState(if (hovered) c.accent.copy(alpha = 0.7f) else c.searchBorder, tween(140))
    Box(modifier.width(SearchPillMax), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .width(332.dp + (SearchPillMax - 332.dp) * grow)
                .height(34.dp)
                .graphicsLayer { scaleX = press; scaleY = press }
                .clip(RoundedCornerShape(17.dp))
                .background(c.searchFill)
                .border(1.dp, border, RoundedCornerShape(17.dp))
                .hoverable(hover)
                .pointerHoverIcon(PointerIcon.Text)
                .clickable(hover, indication = null, role = Role.Button, onClick = onSearch)
                .semantics { contentDescription = "Search your library" }
                .testTag("title_search")
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Glyphs.Search, contentDescription = null, tint = c.accent,
                modifier = Modifier.size(16.dp).graphicsLayer {
                    translationX = 3.dp.toPx() * grow
                    rotationZ = -12f * grow
                    val k = 1f + 0.12f * grow
                    scaleX = k; scaleY = k
                },
            )
            Text(
                "Search your library", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.searchText,
                modifier = Modifier.padding(start = 9.dp + 4.dp * grow).weight(1f),
            )
            Box(
                Modifier.size(24.dp).graphicsLayer { alpha = grow; translationX = (1f - grow) * -10.dp.toPx() }
                    .clip(RoundedCornerShape(12.dp)).background(c.accent),
                contentAlignment = Alignment.Center,
            ) { Text("→", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White) }
        }
    }
}

private val SearchPillMax = 364.dp

@Composable
private fun CaptionButtons(chrome: WindowChrome?, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    Row(
        modifier
            .width(126.dp)
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(c.captionFill)
            .border(1.dp, c.captionBorder, RoundedCornerShape(17.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Caption(Glyphs.Minimize, "Minimize", { chrome?.onMinimize?.invoke() }, Color.Transparent)
        Caption(if (chrome?.maximized == true) Glyphs.Restore else Glyphs.Maximize, if (chrome?.maximized == true) "Restore" else "Maximize", { chrome?.onToggleMaximize?.invoke() }, Color.Transparent)
        Box(Modifier.width(1.dp).height(20.dp).background(c.captionBorder))
        Caption(Glyphs.Close, "Close", { chrome?.onClose?.invoke() }, c.captionClose, close = true)
    }
}

@Composable
private fun Caption(icon: ImageVector, label: String, onClick: () -> Unit, fill: Color, close: Boolean = false) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    // Close turns red under the mouse, as Windows' own does.
    val bg by animateColorAsState(
        when {
            hovered && close -> Color(0xFFC42B1C)
            hovered -> c.ink.copy(alpha = 0.07f)
            else -> fill
        },
        tween(100),
    )
    Box(
        Modifier
            .width(if (close) 41.dp else 42.dp)
            .fillMaxHeight()
            .background(bg)
            .hoverable(hover)
            .clickable(hover, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("caption_" + label.lowercase()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (hovered && close) Color.White else c.ink, modifier = Modifier.size(16.dp))
    }
}

/**
 * The sidebar (Figma "Sidebar"): Listen; the library; playback; devices; and
 * at the bottom, the music folders and the appearance switch.
 */
@Composable
fun Sidebar(
    current: Section?,
    /** The linked phone's dot: green while it answers, amber while it's awaited, none without one. */
    connectBadge: Color?,
    phoneBadge: Color?,
    phoneLabel: String,
    dark: Boolean,
    onSelect: (Section) -> Unit,
    onToggleTheme: () -> Unit,
) {
    val c = LocalHarmonyColors.current
    BoxWithConstraints(Modifier.width(216.dp).fillMaxHeight().background(c.sidebar)) {
        // The frame's spacing at 900 high; a little tighter in a shorter window.
        val roomy = maxHeight >= 860.dp
        val top = if (roomy) 54.dp else 22.dp
        val labelGap = if (roomy) 28.dp else 16.dp
        Column(Modifier.fillMaxSize().padding(bottom = if (roomy) 47.dp else 16.dp)) {
            Spacer(Modifier.height(top))
            NavItem(Section.HOME, current, onSelect)
            NavLabel("Library", labelGap)
            listOf(Section.SONGS, Section.ALBUMS, Section.ARTISTS, Section.FAVORITES).forEach { NavItem(it, current, onSelect) }
            NavLabel("Playback", labelGap + 2.dp)
            listOf(Section.NOW_PLAYING, Section.EQUALIZER).forEach { NavItem(it, current, onSelect) }
            NavLabel("Devices", labelGap + 2.dp)
            NavItem(Section.PHONE, current, onSelect, badge = phoneBadge, label = phoneLabel)
            NavItem(Section.CONNECT, current, onSelect, badge = connectBadge)
            Spacer(Modifier.weight(1f))
            HLine(Modifier.padding(horizontal = 24.dp))
            Spacer(Modifier.height(7.dp))
            NavItem(Section.FOLDERS, current, onSelect, small = true)
            Spacer(Modifier.height(15.dp))
            ThemeItem(dark, onToggleTheme)
        }
    }
}

@Composable
private fun NavLabel(text: String, gap: Dp) {
    Mono(text, modifier = Modifier.padding(start = 26.dp, top = gap, bottom = 16.dp))
}

@Composable
private fun NavItem(section: Section, current: Section?, onSelect: (Section) -> Unit, badge: Color? = null, label: String = section.label, small: Boolean = false) {
    val c = LocalHarmonyColors.current
    val selected = section == current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            selected -> c.selectedNav
            hovered -> c.ink.copy(alpha = 0.04f)
            else -> Color.Transparent
        },
        tween(140),
    )
    Box(
        Modifier
            .padding(bottom = 4.dp)
            .fillMaxWidth()
            .height(if (small) 42.dp else 40.dp)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Tab) { onSelect(section) }
            .semantics { contentDescription = label }
            .testTag("nav_${section.name.lowercase()}"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.padding(start = 12.dp).width(192.dp).height(38.dp).clip(RoundedCornerShape(11.dp)).background(bg))
        if (selected) Box(Modifier.padding(start = 18.dp).width(4.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
        Row(Modifier.padding(start = 34.dp, end = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, fontSize = if (small) 14.sp else 16.sp, fontWeight = FontWeight.Medium, color = c.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (badge != null) Box(Modifier.size(7.dp).clip(CircleShape).background(badge))
        }
    }
}

/** "Dark appearance" in the light theme, "Light appearance" in the dark one. */
@Composable
private fun ThemeItem(dark: Boolean, onToggle: () -> Unit) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Switch, onClick = onToggle)
            .testTag("theme_switch"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.padding(start = 12.dp).width(192.dp).height(38.dp).clip(RoundedCornerShape(11.dp)).background(if (hovered) c.ink.copy(alpha = 0.04f) else Color.Transparent))
        Row(Modifier.padding(start = 34.dp, end = 26.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (dark) "Light appearance" else "Dark appearance", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.ink, modifier = Modifier.weight(1f))
            // A small switch, on in the dark theme.
            Box(Modifier.width(28.dp).height(16.dp).clip(RoundedCornerShape(8.dp)).background(if (dark) c.accent else c.line)) {
                Box(Modifier.offset(x = if (dark) 14.dp else 2.dp, y = 2.dp).size(12.dp).clip(CircleShape).background(if (dark) c.onPrimary else c.surface))
            }
        }
    }
}
