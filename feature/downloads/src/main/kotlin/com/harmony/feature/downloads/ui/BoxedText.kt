package com.harmony.feature.downloads.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle

/**
 * A Room text style laid out in its whole line box, the way Figma draws text.
 *
 * Compose trims the half-leading above the first line and below the last
 * (LineHeightStyle.Trim.Both), so a 16/22 line takes 19 dp; Figma keeps all
 * 22. The redesigned download screens are spaced in Figma, against whole
 * boxes, so their text is set the same way and lands where the frame puts it.
 */
internal fun TextStyle.boxed(): TextStyle = copy(
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
