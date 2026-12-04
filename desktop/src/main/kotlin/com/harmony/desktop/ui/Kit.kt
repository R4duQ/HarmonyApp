package com.harmony.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The desktop design's building blocks (Figma, "Desktop components"): the
 * mono eyebrows, the pill buttons, the cards and the page header.
 */

/** The page's side margins: 44 from the sidebar, as in every frame. */
val PageGutter = 44.dp

/** An uppercase IBM Plex Mono label: "YOUR LIBRARY", "OUTPUT", "SIDE A". */
@Composable
fun Mono(text: String, color: Color = LocalHarmonyColors.current.muted, modifier: Modifier = Modifier, size: TextUnit = 11.sp, upper: Boolean = true) {
    Text(if (upper) text.uppercase() else text, fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = size, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

enum class PillKind { Primary, Tonal, Surface }

/** A 44-high pill: dark Primary ("Open album"), accent Tonal ("Queue") or a quiet Surface one. */
@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tag: String? = null,
    height: Dp = 44.dp,
) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val (fill, ink) = when (kind) {
        PillKind.Primary -> c.primary to c.onPrimary
        PillKind.Tonal -> c.accentSoft to c.accent
        PillKind.Surface -> c.surface to c.ink
    }
    val bg by animateColorAsState(if (hovered && enabled) lerpColor(fill, ink, 0.08f) else fill, tween(120))
    Row(
        modifier
            .height(height)
            .widthIn(min = 72.dp)
            .clip(RoundedCornerShape(50))
            .background(if (enabled) bg else fill.copy(alpha = 0.5f))
            .then(if (kind == PillKind.Surface) Modifier.border(1.dp, c.line, RoundedCornerShape(50)) else Modifier)
            .hoverable(hover, enabled)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(hover, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink.copy(alpha = if (enabled) 1f else 0.5f), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ink.copy(alpha = if (enabled) 1f else 0.5f), maxLines = 1)
    }
}

fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

/** A card on the page: the surface colour, rounded 12. */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    color: Color = LocalHarmonyColors.current.surface,
    radius: Dp = 12.dp,
    padding: PaddingValues = PaddingValues(22.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.clip(RoundedCornerShape(radius)).background(color).padding(padding), content = content)
}

/** A clickable surface that brightens a little under the mouse. */
@Composable
fun Modifier.hoverClick(onClick: () -> Unit, role: Role = Role.Button, enabled: Boolean = true): Modifier {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val tint by animateColorAsState(if (hovered && enabled) c.ink.copy(alpha = 0.04f) else Color.Transparent, tween(120))
    return this
        .background(tint)
        .hoverable(hover, enabled)
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .clickable(hover, indication = null, enabled = enabled, role = role, onClick = onClick)
}

/** The page's head: the accent eyebrow, the 56 title, and room for actions on the right. */
@Composable
fun PageTop(eyebrow: String, title: String, modifier: Modifier = Modifier, eyebrowColor: Color = LocalHarmonyColors.current.accent, actions: @Composable RowScope.() -> Unit = {}) {
    val c = LocalHarmonyColors.current
    Row(modifier.fillMaxWidth().padding(top = 46.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Mono(eyebrow, eyebrowColor)
            Text(
                title, fontSize = 56.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 9.dp).testTag("page_title"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp, start = 16.dp), content = actions)
    }
}

/** "Jump back in", "Tracks in your library": Bold 27. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = LocalHarmonyColors.current.ink, modifier = modifier)
}

/** A one-pixel divider in the line colour. */
@Composable
fun HLine(modifier: Modifier = Modifier, color: Color = LocalHarmonyColors.current.line) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/** A small mono label with a value under it: "OUTPUT / This computer". */
@Composable
fun LabelValue(label: String, value: String, modifier: Modifier = Modifier, valueSize: TextUnit = 14.sp, valueWeight: FontWeight = FontWeight.Medium, valueColor: Color = LocalHarmonyColors.current.ink) {
    Column(modifier) {
        Mono(label)
        Text(value, fontSize = valueSize, fontWeight = valueWeight, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A box that fills its cell and centres what it holds. */
@Composable
fun Centered(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) = Box(modifier, contentAlignment = Alignment.Center, content = content)
