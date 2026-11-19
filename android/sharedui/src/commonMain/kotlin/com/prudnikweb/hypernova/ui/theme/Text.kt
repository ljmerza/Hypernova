package com.prudnikweb.hypernova.ui.theme

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.prudnikweb.hypernova.ui.fx.Heat

/**
 * How much motion the drawing may afford: [reduced] draws still frames only, [powerSave] means fewer frames and a
 * still grain, and [heat] (a [Heat] level) steps effects down as the device warms.
 */
@Immutable
data class MotionPrefs(
    /** Animations are off (the system's setting or the app's Reduce Motion): draw still frames only. */
    val reduced: Boolean = false,
    /** Battery saver is on: fewer frames, and the grain holds still. */
    val powerSave: Boolean = false,
    /** How warm the device is, as a [Heat] level. */
    val heat: Int = Heat.COOL,
)

/** The current [MotionPrefs]; `MotionPrefs()` where nothing is provided. */
val LocalMotion: ProvidableCompositionLocal<MotionPrefs> = staticCompositionLocalOf { MotionPrefs() }

/** What a piece of text is finally drawn with, once the Console look's rules are applied. */
@Immutable
private class TextDress(val style: TextStyle, val maxLines: Int, val overflow: TextOverflow)

/**
 * Works out the style, lines and overflow: the given ones outside the Console look; inside it the look's version of
 * the style, every line wrapping and nothing cut with an ellipsis. The colour given always wins over the style's.
 */
@Composable
private fun dressText(style: TextStyle, color: Color, maxLines: Int, overflow: TextOverflow): TextDress {
    val look = LocalConsole.current
    val base = if (look != null) look.restyle(style) else style
    val coloured = if (color.isSpecified) base.copy(color = color) else base
    return if (look != null) {
        TextDress(coloured, Int.MAX_VALUE, TextOverflow.Clip)
    } else {
        TextDress(coloured, maxLines.coerceAtLeast(1), overflow)
    }
}

/**
 * Draws [text]: the one way words are drawn. Outside the Console look it uses [style], [maxLines] and [overflow] as
 * given; inside it, the look's version of [style], with every line wrapping and nothing cut off. [color] always wins.
 */
@Composable
fun HText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Type.body,
    color: Color = HN.ink,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val dress = dressText(style, color, maxLines, overflow)
    BasicText(
        text = text,
        modifier = modifier,
        style = dress.style,
        overflow = dress.overflow,
        softWrap = true,
        maxLines = dress.maxLines,
    )
}

/** Draws styled [text], by exactly the same rules as the plain-`String` form of HText. */
@Composable
fun HText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = Type.body,
    color: Color = HN.ink,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val dress = dressText(style, color, maxLines, overflow)
    BasicText(
        text = text,
        modifier = modifier,
        style = dress.style,
        overflow = dress.overflow,
        softWrap = true,
        maxLines = dress.maxLines,
    )
}
