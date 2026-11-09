package com.prudnikweb.hypernova.ui.term

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** The host's colours and type; nothing in this library decides a colour or a font. */
@Immutable data class TermLook(
    val background: Color, val keyFill: Color, val keyFillAccent: Color, val ink: Color, val inkMuted: Color, val inkDisabled: Color, val accent: Color, val scrim: Color,
    val body: TextStyle, val keyLabel: TextStyle,
)
