package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF111111)
val Soft = Color(0xFF666666)
val Faint = Color(0xFFAAAAAA)
val Accent = Color(0xFF0055FF)
val Danger = Color(0xFFEE1122)
val Warn = Color(0xFFFF9900)
val Line = Color(0xFF333333)
val PanelFill = Color(0xFFFFFFFF)
val PanelSolid = Color(0xFF00CC00)
val NoteFill = Color(0xFF00CCCC)

fun testLook(reducedMotion: Boolean = false) = TalkLook(
    ink = Ink,
    soft = Soft,
    faint = Faint,
    accent = Accent,
    danger = Danger,
    warn = Warn,
    line = Line,
    panel = PanelFill,
    panelSolid = PanelSolid,
    noteFill = NoteFill,
    body = TextStyle(fontSize = 16.sp),
    label = TextStyle(fontSize = 12.sp),
    small = TextStyle(fontSize = 13.sp),
    figure = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace),
    reducedMotion = reducedMotion,
)

fun colorName(c: Color?): String = when (c) {
    null -> "plain"
    Ink -> "ink"
    Soft -> "soft"
    Faint -> "faint"
    Accent -> "accent"
    Danger -> "danger"
    Warn -> "warn"
    else -> "other"
}

/** Parts that say, through test tags, what they were asked to draw. */
val fakeParts = TalkParts(
    glyph = { glyph: TalkGlyph, tint: Color, size: Dp ->
        Box(Modifier.size(size).testTag("glyph:$glyph:${colorName(tint)}:${size.value.toInt()}"))
    },
    disc = { lit: Color?, filled: Boolean, content: @Composable () -> Unit ->
        val tag = "disc:${colorName(lit)}" + if (filled) ":filled" else ""
        Box(Modifier.size(44.dp).testTag(tag), contentAlignment = Alignment.Center) { content() }
    },
    spinner = { Box(Modifier.size(16.dp).testTag("spinner")) },
)
