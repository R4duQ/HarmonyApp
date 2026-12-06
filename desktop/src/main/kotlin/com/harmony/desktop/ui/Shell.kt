package com.harmony.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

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
    /** Full screen (F11): the whole monitor, taskbar included; the maximize button then leaves it. */
    val fullScreen: Boolean = false,
    val onToggleFullScreen: () -> Unit = {},
)

val LocalWindowChrome = staticCompositionLocalOf<WindowChrome?> { null }

/**
 * The title bar (Figma "Rich / Title bar"): the app's mark and name, back and
 * forward, the library search in the middle, then bookmarks, the profile and
 * Windows' caption buttons.
 */
@Composable
fun TitleBar(
    onSearch: () -> Unit,
    canBack: Boolean = false,
    canForward: Boolean = false,
    onBack: () -> Unit = {},
    onForward: () -> Unit = {},
    bookmarksOpen: Boolean = false,
    onBookmarks: () -> Unit = {},
    onProfile: () -> Unit = {},
) {
    val c = LocalHarmonyColors.current
    val chrome = LocalWindowChrome.current
    // What the bar measures, told again whenever the window's chrome changes
    // (the native frame is installed after the first layout).
    var captionPx by remember { mutableStateOf(0) }
    var searchBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var buttonsBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var navBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var toolsBox by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    LaunchedEffect(chrome, captionPx) { if (captionPx > 0) chrome?.reportCaption?.invoke(captionPx) }
    LaunchedEffect(chrome, searchBox) { if (!searchBox.isEmpty) chrome?.reportHole?.invoke(com.harmony.desktop.NativeWindow.HOLE_SEARCH, searchBox) }
    LaunchedEffect(chrome, buttonsBox, toolsBox) {
        if (!buttonsBox.isEmpty) {
            // The bookmarks and profile buttons sit next to the captions: one hole covers them all.
            val all = if (toolsBox.isEmpty) buttonsBox else androidx.compose.ui.geometry.Rect(toolsBox.left, minOf(toolsBox.top, buttonsBox.top), buttonsBox.right, maxOf(toolsBox.bottom, buttonsBox.bottom))
            chrome?.reportHole?.invoke(com.harmony.desktop.NativeWindow.HOLE_CAPTION_BUTTONS, all)
        }
    }
    LaunchedEffect(chrome, navBox) { if (!navBox.isEmpty) chrome?.reportHole?.invoke(com.harmony.desktop.NativeWindow.HOLE_NAV, navBox) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Brush.linearGradient(0f to c.titleBar[0], 0.65f to c.titleBar[1], 1f to c.titleBar[2]))
            .onGloballyPositioned { captionPx = it.size.height },
    ) {
        // Under everything else: the part that moves the window.
        Box(Modifier.matchParentSize().then(chrome?.dragArea ?: Modifier))
        // Drawn, not a scaled-down picture: sharp at any size and display scale.
        HarmonyMark(Modifier.padding(start = 24.dp, top = 14.dp).size(24.dp))
        Text("Harmony", fontFamily = Inter, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.padding(start = 58.dp, top = 16.dp))
        Row(
            Modifier.padding(start = 152.dp, top = 12.dp).onGloballyPositioned { navBox = it.boundsInWindow() },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            NavArrow(RichIcons.Left, "Back", canBack, onBack, "title_back")
            NavArrow(RichIcons.Right, "Forward", canForward, onForward, "title_forward")
        }
        SearchPill(
            onSearch,
            Modifier.align(Alignment.TopCenter).padding(top = 9.dp)
                .onGloballyPositioned { searchBox = it.boundsInWindow() },
        )
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 170.dp).onGloballyPositioned { toolsBox = it.boundsInWindow() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RIconButton(RichIcons.Bookmark, "Bookmarks", onBookmarks, size = 32.dp, fill = if (bookmarksOpen) c.selected else Color.Transparent, tint = if (bookmarksOpen) c.accent else c.muted, tag = "title_bookmarks")
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(c.profile).press(onProfile, label = "Profile", tag = "title_profile"),
                contentAlignment = Alignment.Center,
            ) { Icon(RichIcons.User, null, tint = c.accent, modifier = Modifier.size(16.dp)) }
        }
        CaptionButtons(
            chrome,
            Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 18.dp)
                .onGloballyPositioned { buttonsBox = it.boundsInWindow() },
        )
        HLine(Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun NavArrow(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, tag: String) {
    val c = LocalHarmonyColors.current
    RIconButton(icon, label, onClick, size = 28.dp, iconSize = 16.dp, fill = c.ink.copy(alpha = 0.05f), tint = c.muted, tag = tag, enabled = enabled)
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
    val border by animateColorAsState(if (hovered) c.accent.copy(alpha = 0.55f) else c.line, tween(140))
    Box(modifier.width(SearchPillMax), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .width(332.dp + (SearchPillMax - 332.dp) * grow)
                .height(34.dp)
                .graphicsLayer { scaleX = press; scaleY = press }
                .clip(RoundedCornerShape(17.dp))
                .background(c.background)
                .border(1.dp, border, RoundedCornerShape(17.dp))
                .hoverable(hover)
                .pointerHoverIcon(PointerIcon.Text)
                .clickable(hover, indication = null, role = Role.Button, onClick = onSearch)
                .semantics { contentDescription = "Search your library" }
                .testTag("title_search")
                .padding(start = 13.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                RichIcons.Search, contentDescription = null, tint = lerpColor(c.muted, c.accent, grow),
                modifier = Modifier.size(16.dp).graphicsLayer {
                    translationX = 3.dp.toPx() * grow
                    rotationZ = -12f * grow
                    val k = 1f + 0.12f * grow
                    scaleX = k; scaleY = k
                },
            )
            Text(
                "Search your library", fontFamily = Inter, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.muted,
                modifier = Modifier.padding(start = 9.dp + 4.dp * grow).weight(1f),
            )
            Box(
                Modifier.size(24.dp).graphicsLayer { alpha = grow; translationX = (1f - grow) * -10.dp.toPx() }
                    .clip(RoundedCornerShape(12.dp)).background(c.accentFill),
                contentAlignment = Alignment.Center,
            ) { Icon(RichIcons.Arrow, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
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
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Caption(Glyphs.Minimize, "Minimize", { chrome?.onMinimize?.invoke() }, Color.Transparent)
        when {
            chrome?.fullScreen == true -> Caption(Glyphs.ExitFullScreen, "Exit full screen", { chrome.onToggleFullScreen() }, Color.Transparent)
            chrome?.maximized == true -> Caption(Glyphs.Restore, "Restore", { chrome.onToggleMaximize() }, Color.Transparent)
            else -> Caption(Glyphs.Maximize, "Maximize", { chrome?.onToggleMaximize?.invoke() }, Color.Transparent)
        }
        Box(Modifier.width(1.dp).height(20.dp).background(c.line))
        Caption(Glyphs.Close, "Close", { chrome?.onClose?.invoke() }, c.selected, close = true)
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
 * The sidebar (Figma "Rich / Sidebar"): Browse, Library, Yours and Devices,
 * and at the bottom the music folders, Settings and the appearance switch.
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
        // The frame's spacing when there's room; tighter in a shorter window, so
        // every item still shows in the smallest window (700 high) and on a
        // 1366x768 laptop. Shorter than that, the list scrolls.
        val roomy = maxHeight >= 840.dp
        val short = maxHeight < 720.dp
        val item = when {
            roomy -> 36.dp
            short -> 28.dp
            else -> 32.dp
        }
        val gap = if (short) 8.dp else 14.dp
        Column(Modifier.fillMaxSize().padding(bottom = if (short) 8.dp else 12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                NavLabel("Browse", if (roomy) 22.dp else gap)
                listOf(Section.HOME, Section.GENRES, Section.DISCOVER, Section.ONLINE).forEach { NavItem(it, current, onSelect, item) }
                NavLabel("Library", gap)
                listOf(Section.ALBUMS, Section.ARTISTS, Section.SONGS, Section.COMPOSERS, Section.WORKS).forEach { NavItem(it, current, onSelect, item) }
                NavLabel("Yours", gap)
                listOf(Section.PLAYLISTS, Section.TAGS, Section.HISTORY, Section.FAVORITES).forEach { NavItem(it, current, onSelect, item) }
                NavLabel("Devices", gap)
                NavItem(Section.PHONE, current, onSelect, item, badge = phoneBadge, label = phoneLabel)
                NavItem(Section.CONNECT, current, onSelect, item, badge = connectBadge)
                Spacer(Modifier.height(if (short) 6.dp else 12.dp))
            }
            HLine(Modifier.padding(horizontal = 24.dp))
            Spacer(Modifier.height(if (roomy) 13.dp else if (short) 4.dp else 6.dp))
            NavItem(Section.FOLDERS, current, onSelect, item, gap = 2.dp)
            NavItem(Section.SETTINGS, current, onSelect, item, gap = 2.dp)
            ThemeItem(dark, onToggleTheme, item)
        }
        Box(Modifier.align(Alignment.TopEnd).width(1.dp).fillMaxHeight().background(c.line))
    }
}

@Composable
private fun NavLabel(text: String, top: Dp) {
    MonoText(text.uppercase(), Modifier.padding(start = 26.dp, top = top, bottom = 6.dp), size = 11.sp, upper = true)
}

private fun Section.icon(): ImageVector = when (this) {
    Section.HOME -> RichIcons.Headphones
    Section.GENRES -> RichIcons.Genres
    Section.DISCOVER -> RichIcons.Compass
    Section.ONLINE -> RichIcons.Globe
    Section.ALBUMS -> RichIcons.Disc
    Section.ARTISTS -> RichIcons.User
    Section.SONGS -> RichIcons.Tracks
    Section.COMPOSERS -> RichIcons.Feather
    Section.WORKS -> RichIcons.Scroll
    Section.PLAYLISTS -> RichIcons.Playlist
    Section.TAGS -> RichIcons.Tag
    Section.HISTORY -> RichIcons.History
    Section.FAVORITES -> RichIcons.Heart
    Section.PHONE -> RichIcons.Phone
    Section.CONNECT -> RichIcons.Cast
    Section.FOLDERS -> RichIcons.Folder
    Section.SETTINGS -> RichIcons.Settings
}

@Composable
private fun NavItem(section: Section, current: Section?, onSelect: (Section) -> Unit, height: Dp, badge: Color? = null, label: String = section.label, gap: Dp = 0.dp) {
    val c = LocalHarmonyColors.current
    val selected = section == current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            selected -> c.navSelected
            hovered -> c.ink.copy(alpha = 0.045f)
            else -> Color.Transparent
        },
        tween(140),
    )
    val mark by animateFloatAsState(if (selected) 1f else 0f, spring(0.7f, 600f))
    Box(
        Modifier
            .padding(start = 12.dp, end = 12.dp, bottom = gap)
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Tab) { onSelect(section) }
            .semantics { contentDescription = label }
            .testTag("nav_${section.name.lowercase()}"),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (mark > 0.01f) Box(Modifier.padding(start = 2.dp).width(3.dp).height(16.dp * mark).clip(RoundedCornerShape(1.dp)).background(c.navMark))
        Row(Modifier.padding(start = 13.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(section.icon(), null, tint = if (selected) c.accent else c.ink, modifier = Modifier.size(16.dp))
            Text(
                label, fontFamily = Inter, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 11.dp).weight(1f),
            )
            if (badge != null) Box(Modifier.size(7.dp).clip(CircleShape).background(badge))
        }
    }
}

/** "Dark appearance" with the moon in the light theme, "Light appearance" with the sun in the dark one. */
@Composable
private fun ThemeItem(dark: Boolean, onToggle: () -> Unit, height: Dp) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val turn by animateFloatAsState(if (dark) 1f else 0f, spring(0.6f, 300f))
    Box(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(7.dp))
            .background(if (hovered) c.ink.copy(alpha = 0.045f) else Color.Transparent)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(hover, indication = null, role = Role.Switch, onClick = onToggle)
            .semantics { contentDescription = if (dark) "Light appearance" else "Dark appearance" }
            .testTag("theme_switch"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.padding(start = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (dark) RichIcons.Sun else RichIcons.Moon, null, tint = c.ink, modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = 90f * turn })
            Text(if (dark) "Light appearance" else "Dark appearance", fontFamily = Inter, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.ink, modifier = Modifier.padding(start = 11.dp))
        }
    }
}
