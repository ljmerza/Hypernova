package com.prudnikweb.hypernova.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.console.ConsoleLook

/**
 * The Console look in Atlas's colours (docs/DESIGN.md, "The Console look"; owner, 2026-11-10): D's square boxes and one
 * face for words over the star chart that stays behind every screen: JetBrains Mono unless the Font setting chose another
 * ([Faces.words]). Everything comes from the tokens, so a theme moves it too.
 *
 * The boxes are bg900 at 90%: dark enough that the chart's stipple and lines don't show through under words (they show
 * faintly at the edges and between the cards), light enough to be seen as a box on the page's near-black. Their outline is
 * a line a little stronger than [Hue.rule], which on its own all but vanished over the chart's grid.
 */
@Composable
fun atlasConsoleLook(): ConsoleLook {
    // The Font setting's face for words (Faces.words): read here, so every piece follows a change at once.
    val words = Faces.words
    return remember(words) { lookWith(words) }
}

/**
 * [look] for code: the exact command in [com.prudnikweb.hypernova.ui.console.ConsoleCommand]'s box, which stays monospaced
 * whatever the Font setting gives the words ([Faces.code]). With Console the two are the same face.
 */
fun consoleCodeLook(look: ConsoleLook): ConsoleLook = if (look.mono == Faces.code) look else look.copy(mono = Faces.code)

private fun lookWith(words: FontFamily): ConsoleLook =
    ConsoleLook(
        ground = Hue.ground950,
        panel = Hue.ground900.copy(alpha = PANEL),
        pressed = Hue.ground700.copy(alpha = 0.96f),
        line = Hue.ruleStrong.copy(alpha = 0.55f).compositeOver(Hue.ground900),
        ink = Hue.text,
        muted = Hue.textMuted,
        dim = Hue.textDim,
        ask = Hue.caution,
        live = Hue.highlight,
        stop = Hue.alarm,
        idle = Hue.textDim,
        mono = words,
        textScale = 1f,
        side = Spacing.side,
    )

/** How much of the chart a box hides: see [atlasConsoleLook]. */
private const val PANEL = 0.9f

/**
 * Inside a pop-up (docs/DESIGN.md, "The Console look", pop-ups): the window is a solid box of the page's colour, so its
 * boxes are solid bg900, as Home's cards read over the page, and nothing under the window can be read through it. The
 * window's own padding is its edge, so the pieces' side margin is none.
 */
@Composable
fun popupConsoleLook(): ConsoleLook {
    val base = atlasConsoleLook()
    return remember(base) { base.copy(panel = Hue.ground900, pressed = Hue.ground700, side = 0.dp) }
}

/** The pop-up window's own fill: the page's colour, solid. */
val PopupGround get() = Hue.ground

/**
 * The Console look where it's provided, null elsewhere (Atlas). The pop-ups' window provides it, so the kit's parts inside one
 * (words, buttons, rows, choices, switches, fields) draw as the Console's pieces; the screens not yet moved keep Atlas's.
 */
val LocalConsole = staticCompositionLocalOf<ConsoleLook?> { null }

/**
 * Atlas's type in the Console look: the one monospaced face, no tracking or font features, and the sizes the pieces use
 * (docs/DESIGN.md, "The Console look"): display and title 17/22 bold, heading 14/19 bold, body 13/19, small and mono 12/17,
 * a label 11/14 bold. A weight of 600 or more stays bold; the rest is 400. A style already in the one face is left as it is.
 */
fun ConsoleLook.restyle(style: TextStyle): TextStyle {
    // Already the one face (Type.mono, a piece's own style): as it is.
    if (style.fontFamily == mono) return style
    val size = if (style.fontSize.isSp) style.fontSize.value else 15f
    val (to, line, bold) = when {
        style.letterSpacing.isEm && style.letterSpacing.value >= 0.1f -> Triple(11f, 14f, true)
        size >= 20f -> Triple(17f, 22f, true)
        size >= 16f -> Triple(14f, 19f, true)
        size >= 14f -> Triple(13f, 19f, false)
        size >= 12f -> Triple(12f, 17f, false)
        else -> Triple(11f, 16f, false)
    }
    val heavy = bold || (style.fontWeight?.weight ?: 400) >= 600
    return style.copy(
        fontFamily = mono,
        fontWeight = if (heavy) FontWeight.Bold else FontWeight.Normal,
        fontSize = (to * textScale).sp,
        lineHeight = (line * textScale).sp,
        letterSpacing = 0.em,
        fontFeatureSettings = null,
    )
}
