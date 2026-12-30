package com.harmony.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art

/*
 * The Rich design's building blocks (Figma "Harmony Desktop · Rich ·
 * Components"): buttons, chips, badges, cards, section headers and the page
 * scaffolding every Rich screen is laid out with.
 */

/** The page's side margins in the Rich frames. */
val RichGutter = 42.dp

/** A heading in Instrument Sans SemiBold ("Good evening" 44, "Recently played" 23). */
@Composable
fun Heading(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalHarmonyColors.current.ink, maxLines: Int = 1) {
    Text(text, fontFamily = InstrumentSans, fontWeight = FontWeight.SemiBold, fontSize = size, lineHeight = size * 1.2f, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** An album or song title in Instrument Serif. */
@Composable
fun SerifTitle(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalHarmonyColors.current.ink, maxLines: Int = 2) {
    Text(text, fontFamily = InstrumentSerif, fontWeight = FontWeight.Normal, fontSize = size, lineHeight = size * 1.02f, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** Inter, the body text: 12 regular in ink 2 unless told. */
@Composable
fun Body(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 12.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalHarmonyColors.current.muted,
    maxLines: Int = 1,
    align: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    Text(text, fontFamily = Inter, fontSize = size, fontWeight = weight, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier, textAlign = align, lineHeight = lineHeight)
}

/** IBM Plex Mono for counts, times and eyebrows ("FRIDAY · 5 DECEMBER"). */
@Composable
fun MonoText(text: String, modifier: Modifier = Modifier, size: TextUnit = 10.sp, color: Color = LocalHarmonyColors.current.mono, upper: Boolean = false) {
    Text(if (upper) text.uppercase() else text, fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = size, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier, letterSpacing = if (upper) 0.4.sp else 0.sp)
}

/** A soft drop shadow as Figma draws it: violet black in the light theme, black in the dark one. */
fun Modifier.richShadow(c: HarmonyColors, elevation: Dp, shape: androidx.compose.ui.graphics.Shape, alpha: Float = 0.06f): Modifier =
    shadow(elevation, shape, clip = false, ambientColor = c.shadow.copy(alpha = (alpha * c.shadowScale).coerceAtMost(0.6f)), spotColor = c.shadow.copy(alpha = (alpha * 2.4f * c.shadowScale).coerceAtMost(0.6f)))

/** Hover and press feedback for anything clickable: a hand, a light lift of the colour. */
@Composable
fun Modifier.press(onClick: () -> Unit, enabled: Boolean = true, role: Role = Role.Button, label: String? = null, tag: String? = null): Modifier {
    val src = remember { MutableInteractionSource() }
    return this
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .clickable(src, indication = null, enabled = enabled, role = role, onClick = onClick)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
}

enum class RKind { Primary, Soft, Ghost, Outline }

/** Figma "Button · primary / soft": 38 high, radius 7, a 16 icon and Inter SemiBold 13. */
@Composable
fun RButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    kind: RKind = RKind.Soft,
    enabled: Boolean = true,
    tag: String? = null,
    height: Dp = 38.dp,
    trailing: ImageVector? = null,
) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val pressed by src.collectIsPressedAsState()
    val (base, ink) = when (kind) {
        RKind.Primary -> c.accentFill to Color.White
        RKind.Soft -> c.soft to c.ink
        RKind.Ghost -> Color.Transparent to c.ink
        RKind.Outline -> c.surface to c.ink
    }
    val fill by animateColorAsState(
        when {
            !hovered -> base
            kind == RKind.Primary -> lerpColor(base, Color.Black, 0.1f)
            kind == RKind.Ghost -> c.ink.copy(alpha = 0.05f)
            else -> lerpColor(base, c.ink, 0.06f)
        },
        tween(120),
    )
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(0.6f, 900f))
    Row(
        modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(7.dp))
            .background(fill)
            .then(if (kind == RKind.Outline) Modifier.border(1.dp, c.line, RoundedCornerShape(7.dp)) else Modifier)
            .hoverable(src)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(src, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(16.dp))
        Text(label, fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ink, maxLines = 1)
        if (trailing != null) Icon(trailing, null, tint = ink, modifier = Modifier.size(14.dp))
    }
}

/** Figma "Icon button": a 38 square, radius 7, soft fill, an 18 icon. */
@Composable
fun RIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    iconSize: Dp = 18.dp,
    fill: Color? = null,
    tint: Color? = null,
    round: Boolean = false,
    tag: String? = null,
    enabled: Boolean = true,
) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val base = fill ?: c.soft
    val bg by animateColorAsState(if (hovered) (if (base.alpha < 0.1f) c.ink.copy(alpha = 0.06f) else lerpColor(base, c.ink, 0.07f)) else base, tween(120))
    val shape = if (round) CircleShape else RoundedCornerShape(7.dp)
    Box(
        modifier
            .size(size)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(shape)
            .background(bg)
            .hoverable(src)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(src, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint ?: c.ink, modifier = Modifier.size(iconSize)) }
}

/** Figma "Chip" and "Chip · selected": 29 high, radius 16, Inter Medium 12, with an optional mono count. */
@Composable
fun RChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, count: String? = null, tag: String? = null, icon: ImageVector? = null) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            selected -> c.accentFill
            hovered -> lerpColor(c.soft, c.ink, 0.07f)
            else -> c.soft
        },
        tween(140),
    )
    val ink = if (selected) Color.White else c.ink
    Row(
        modifier
            .height(29.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .hoverable(src)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(src, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = label }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(14.dp))
        Text(label, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = ink, maxLines = 1)
        if (count != null) MonoText(count, color = if (selected) Color.White.copy(alpha = 0.8f) else c.mono)
    }
}

/** Figma "Filter chip": an applied filter, accent on the selected fill, with an × to remove it. */
@Composable
fun RFilterChip(label: String, onRemove: () -> Unit, modifier: Modifier = Modifier, negative: Boolean = false) {
    val c = LocalHarmonyColors.current
    val ink = if (negative) c.clip else c.accent
    Row(
        modifier
            .height(29.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (negative) c.clip.copy(alpha = 0.10f) else c.selected)
            .border(1.dp, ink.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(start = 13.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = ink, maxLines = 1)
        Icon(RichIcons.X, "Remove $label", tint = ink, modifier = Modifier.size(13.dp).clip(CircleShape).press(onRemove))
    }
}

/** Figma "Badge": "IN LIBRARY", "PICK", "PLAYING" over a cover. */
@Composable
fun RBadge(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val c = LocalHarmonyColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (accent) c.selected else c.surface.copy(alpha = 0.94f))
            .border(1.dp, if (accent) c.accent.copy(alpha = 0.3f) else c.line, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) { MonoText(text.uppercase(), size = 9.sp, color = if (accent) c.accent else c.ink) }
}

/** A white card with the hairline outline, radius 11 (the panels on every page). */
@Composable
fun RCard(modifier: Modifier = Modifier, fill: Color? = null, stroke: Color? = null, radius: Dp = 11.dp, padding: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    Column(
        modifier
            .clip(RoundedCornerShape(radius))
            .background(fill ?: c.surface)
            .border(1.dp, stroke ?: c.line, RoundedCornerShape(radius))
            .padding(padding),
        content = content,
    )
}

/** Figma "Section header": the title in Instrument Sans 23 and an accent "See all ›" at the end. */
@Composable
fun RSectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}, count: String? = null, size: TextUnit = 23.sp, subtitle: String? = null, icon: ImageVector? = null) {
    val c = LocalHarmonyColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Box(Modifier.padding(end = 12.dp).size(26.dp).clip(RoundedCornerShape(7.dp)).background(c.selected), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = c.accent, modifier = Modifier.size(15.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Heading(title, size)
                if (count != null) MonoText(count, Modifier.padding(start = 8.dp, bottom = 4.dp))
            }
            if (subtitle != null) Body(subtitle, Modifier.padding(top = 2.dp))
        }
        if (action != null) RLink(action, onAction)
    }
}

/** An accent link with a chevron: "See all ›", "History ›". */
@Composable
fun RLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: TextUnit = 13.sp, chevron: Boolean = true) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        modifier
            .hoverable(src)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(src, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = size, color = if (hovered) lerpColor(c.accent, c.ink, 0.25f) else c.accent)
        if (chevron) Icon(RichIcons.Right, null, tint = c.accent, modifier = Modifier.size(16.dp).offset(x = if (hovered) 2.dp else 0.dp))
    }
}

/** A cover with hover lift; the badge sits in its top-left corner. */
@Composable
fun Cover(
    art: Art?,
    loader: ImageLoader,
    size: Dp,
    modifier: Modifier = Modifier,
    radius: Dp = 6.dp,
    badge: String? = null,
    badgeAccent: Boolean = false,
    lift: Boolean = false,
    onPlay: (() -> Unit)? = null,
) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val up by animateFloatAsState(if (hovered && lift) 1f else 0f, spring(0.75f, 500f))
    Box(
        modifier
            .size(size)
            .graphicsLayer { translationY = -3.dp.toPx() * up }
            .then(if (lift) Modifier.richShadow(c, (4 + 8 * up).dp, RoundedCornerShape(radius), alpha = 0.05f + 0.07f * up) else Modifier)
            .hoverable(src),
    ) {
        ArtImage(art, loader, RoundedCornerShape(radius), Modifier.fillMaxSize().background(c.soft, RoundedCornerShape(radius)))
        if (badge != null) RBadge(badge, Modifier.padding(8.dp), accent = badgeAccent)
        if (onPlay != null && up > 0.01f) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(10.dp).size(38.dp).graphicsLayer { alpha = up; scaleX = 0.8f + 0.2f * up; scaleY = 0.8f + 0.2f * up }
                    .richShadow(c, 6.dp, CircleShape, 0.2f).clip(CircleShape).background(c.accentFill).press(onPlay, label = "Play"),
                contentAlignment = Alignment.Center,
            ) { Icon(RichIcons.PlaySolid, null, tint = Color.White, modifier = Modifier.padding(start = 2.dp).size(16.dp)) }
        }
    }
}

/** Figma "Album card": a 168 cover, the title in SemiBold 13 and a line in Regular 12. */
@Composable
fun AlbumCard(
    title: String,
    subtitle: String,
    art: Art?,
    loader: ImageLoader,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 168.dp,
    badge: String? = null,
    badgeAccent: Boolean = false,
    onPlay: (() -> Unit)? = null,
    tag: String? = null,
) {
    val c = LocalHarmonyColors.current
    Column(modifier.width(width).press(onClick, label = title, tag = tag ?: "card_$title"), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Cover(art, loader, width, badge = badge, badgeAccent = badgeAccent, lift = true, onPlay = onPlay)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Body(title, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            Body(subtitle)
        }
    }
}

/** Figma "Artist card": a round photo, the name and a line under it. */
@Composable
fun ArtistCircle(name: String, detail: String?, art: Art?, loader: ImageLoader, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 144.dp, imageUrl: String? = null) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val k by animateFloatAsState(if (hovered) 1.03f else 1f, spring(0.7f, 500f))
    Column(modifier.width(size).hoverable(src).press(onClick, label = name, tag = "card_$name"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size).graphicsLayer { scaleX = k; scaleY = k }.clip(CircleShape).background(c.soft)) {
            ArtImage(
                imageUrl?.let { Art.Url(it) } ?: art,
                loader,
                CircleShape,
                Modifier.fillMaxSize(),
                fallback = if (imageUrl != null) art else null,
            )
        }
        Body(name, Modifier.padding(top = 10.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink, align = TextAlign.Center)
        if (detail != null) Body(detail, Modifier.padding(top = 3.dp), align = TextAlign.Center)
    }
}

/** A row of cards, as many as fit, spaced 26 like the frames' rows. */
@Composable
fun <T> CardRow(items: List<T>, modifier: Modifier = Modifier, cardWidth: Dp = 168.dp, gap: Dp = 26.dp, rows: Int = 1, content: @Composable (T, Dp) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val per = maxOf(1, ((maxWidth + gap) / (cardWidth + gap)).toInt())
        val w = (maxWidth - gap * (per - 1)) / per
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            items.take(per * rows).chunked(per).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) { row.forEach { content(it, w) } }
            }
        }
    }
}

/** The page: scrolls, with the Rich scrollbar on the right. */
@Composable
fun RichPage(modifier: Modifier = Modifier, tag: String? = null, state: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    Box(modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize().verticalScroll(state).then(if (tag != null) Modifier.testTag(tag) else Modifier), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp))
    }
}

/** The page header's wash: the theme's lilac fading into the page. */
@Composable
fun HeaderWash(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(c.headerWash, c.background))), content = content)
}

/** A page's title row: "Albums  1,284 IN LIBRARY" and its buttons on the right. */
@Composable
fun RichTitle(title: String, count: String? = null, modifier: Modifier = Modifier, eyebrow: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val c = LocalHarmonyColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (eyebrow != null) MonoText(eyebrow, Modifier.padding(bottom = 6.dp), size = 11.sp, color = c.accent, upper = true)
            Row(verticalAlignment = Alignment.Bottom) {
                Heading(title, 36.sp)
                if (count != null) MonoText(count, Modifier.padding(start = 12.dp, bottom = 8.dp), size = 11.sp, upper = true)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Underlined tabs: "Overview  Discography 134  Credits 212". */
@Composable
fun RTabs(tabs: List<Pair<String, String?>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    val c = LocalHarmonyColors.current
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            tabs.forEachIndexed { i, (label, count) ->
                val on = i == selected
                Column(Modifier.padding(end = 24.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max).press({ onSelect(i) }, role = Role.Tab, label = label, tag = "tab_" + label.lowercase())) {
                    Row(Modifier.height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontFamily = Inter, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, fontSize = 14.sp, color = if (on) c.ink else c.muted)
                        if (count != null) MonoText(count, Modifier.padding(start = 6.dp))
                    }
                    Box(Modifier.height(2.dp).fillMaxWidth().background(if (on) c.accent else Color.Transparent))
                }
            }
            Spacer(Modifier.weight(1f))
            trailing()
        }
        HLine()
    }
}

/** The small filter field: a search glyph, a hint, and "/" in a key cap. */
@Composable
fun RFilterField(value: String, onChange: (String) -> Unit, hint: String = "Filter", modifier: Modifier = Modifier, width: Dp = 200.dp, tag: String? = null) {
    val c = LocalHarmonyColors.current
    val focus = remember { FocusRequester() }
    DisposableEffect(focus) {
        val open = { focus.requestFocus() }
        Shortcuts.filter = open
        onDispose { if (Shortcuts.filter === open) Shortcuts.filter = null }
    }
    Row(
        modifier.width(width).height(32.dp).clip(RoundedCornerShape(8.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RichIcons.Search, null, tint = c.muted, modifier = Modifier.size(14.dp))
        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            if (value.isEmpty()) Body(hint, size = 13.sp)
            BasicTextField(
                value, onChange, singleLine = true,
                textStyle = TextStyle(fontFamily = Inter, fontSize = 13.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).typingField().then(if (tag != null) Modifier.testTag(tag) else Modifier),
            )
        }
        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(c.soft).padding(horizontal = 5.dp, vertical = 1.dp)) { MonoText("/") }
    }
}

/** The Rich switch: 34 × 20, accent when on. */
@Composable
fun RToggle(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null) {
    val c = LocalHarmonyColors.current
    val t by animateFloatAsState(if (on) 1f else 0f, spring(0.7f, 700f))
    Box(
        modifier
            .width(34.dp).height(20.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(RoundedCornerShape(10.dp))
            .background(lerpColor(c.line, c.accentFill, t))
            .press({ if (enabled) onChange(!on) }, enabled = enabled, role = Role.Switch, tag = tag),
    ) {
        Box(Modifier.offset(x = 3.dp + 14.dp * t, y = 3.dp).size(14.dp).richShadow(c, 1.dp, CircleShape, 0.2f).clip(CircleShape).background(Color.White))
    }
}

/** A segmented choice: "Off  Track  Album  Auto". */
@Composable
fun RSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val c = LocalHarmonyColors.current
    Row(modifier.height(28.dp).clip(RoundedCornerShape(7.dp)).background(c.soft).padding(2.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(5.dp))
                    .then(if (on) Modifier.richShadow(c, 1.dp, RoundedCornerShape(5.dp), 0.1f).background(c.surface) else Modifier)
                    .press({ onSelect(i) }, role = Role.RadioButton, label = o)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Body(o, size = 12.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) c.ink else c.muted) }
        }
    }
}

/** A drop-down look-alike: "Play now ⌄"; it steps through [options] on click. */
@Composable
fun RSelect(value: String, options: List<String>, onSelect: (String) -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val c = LocalHarmonyColors.current
    Row(
        modifier.height(30.dp).clip(RoundedCornerShape(7.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(7.dp))
            .press({ val i = options.indexOf(value); onSelect(options[(i + 1) % options.size]) }, label = value)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = c.ink, modifier = Modifier.size(14.dp))
        Body(value, size = 12.sp, weight = FontWeight.Medium, color = c.ink)
        Icon(RichIcons.Down, null, tint = c.muted, modifier = Modifier.size(13.dp))
    }
}

/** A thin bar for counts in lists: accent to [t], the rest soft. */
@Composable
fun MeterBar(t: Float, modifier: Modifier = Modifier, color: Color? = null, height: Dp = 4.dp) {
    val c = LocalHarmonyColors.current
    Box(modifier.height(height).clip(RoundedCornerShape(2.dp)).background(c.soft)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(t.coerceIn(0f, 1f)).clip(RoundedCornerShape(2.dp)).background(color ?: c.accentFill))
    }
}

/** The quiet empty state: a glyph, a line and what to do. */
@Composable
fun RichEmpty(icon: ImageVector, title: String, detail: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val c = LocalHarmonyColors.current
    Column(modifier.fillMaxWidth().padding(vertical = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(c.selected), contentAlignment = Alignment.Center) { Icon(icon, null, tint = c.accent, modifier = Modifier.size(22.dp)) }
        Heading(title, 19.sp, Modifier.padding(top = 14.dp))
        Body(detail, Modifier.padding(top = 6.dp).width(420.dp), size = 13.sp, maxLines = 3, align = TextAlign.Center)
        if (action != null) RButton(action, onAction, Modifier.padding(top = 16.dp), kind = RKind.Primary)
    }
}

/** A cover from a library song. */
fun LocalTrack.art(): Art = Art.Local(this)

/** A key/value line in an info card: "BORN" over the value. */
@Composable
fun InfoPair(label: String, value: String, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    Column(modifier.fillMaxWidth()) {
        MonoText(label, size = 9.sp, upper = true)
        Body(value, Modifier.padding(top = 4.dp), size = 13.sp, color = c.ink, maxLines = 3)
    }
}

/** A row in a list that lights up under the mouse. */
@Composable
fun HoverRow(modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null, radius: Dp = 8.dp, content: @Composable RowScope.(Boolean) -> Unit) {
    val c = LocalHarmonyColors.current
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            selected -> c.selected
            hovered -> c.ink.copy(alpha = 0.035f)
            else -> Color.Transparent
        },
        tween(120),
    )
    Row(
        modifier.clip(RoundedCornerShape(radius)).background(bg).hoverable(src)
            .then(if (onClick != null) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(src, indication = null, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) { content(hovered) }
}
