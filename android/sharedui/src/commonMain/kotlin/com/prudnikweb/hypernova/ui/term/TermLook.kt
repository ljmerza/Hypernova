package com.prudnikweb.hypernova.ui.term

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp

/**
 * The host's colours, type and side margin; nothing in this library decides a colour or a font.
 * [side] is the screen's side margin that every screen in the host lines up on.
 */
@Immutable data class TermLook(
    val background: Color, val keyFill: Color, val keyFillAccent: Color, val ink: Color, val inkMuted: Color, val inkDisabled: Color, val accent: Color, val scrim: Color,
    val body: TextStyle, val keyLabel: TextStyle,
    val side: Dp,
)
