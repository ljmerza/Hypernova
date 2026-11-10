package com.prudnikweb.hypernova.ui.console

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/** Everything the host decides: colours, the one font, the text scale and the side margin. */
data class ConsoleLook(
    val ground: Color,
    val panel: Color,
    val pressed: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val dim: Color,
    val ask: Color,
    val live: Color,
    val stop: Color,
    val idle: Color,
    val mono: FontFamily,
    val textScale: Float,
    val side: Dp,
)

private fun consoleStyle(look: ConsoleLook, weight: Int, size: Int, lineHeight: Int): TextStyle =
    TextStyle(
        fontFamily = look.mono,
        fontWeight = FontWeight(weight),
        fontSize = (size * look.textScale).sp,
        lineHeight = (lineHeight * look.textScale).sp,
    )

/** Most words: 400, 12 / 17. */
val ConsoleLook.body: TextStyle get() = consoleStyle(this, 400, 12, 17)

/** A state's words, a mark: 700, 12 / 17. */
val ConsoleLook.strong: TextStyle get() = consoleStyle(this, 700, 12, 17)

/** A session's name: 700, 14 / 19. */
val ConsoleLook.title: TextStyle get() = consoleStyle(this, 700, 14, 19)

/** A group's name: 700, 17 / 22. */
val ConsoleLook.heading: TextStyle get() = consoleStyle(this, 700, 17, 22)

/** The word in a tag: 700, 11 / 14. */
val ConsoleLook.tag: TextStyle get() = consoleStyle(this, 700, 11, 14)

/** Words on a button or a tab: 700, 13 / 18. */
val ConsoleLook.button: TextStyle get() = consoleStyle(this, 700, 13, 18)
