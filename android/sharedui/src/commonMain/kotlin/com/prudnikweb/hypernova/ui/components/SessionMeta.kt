// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.theme.HN
import kotlin.math.max

// A session's quiet marks: small facts on cards and sheets. Words are in the look's body style and wrap when there's no
// room (never cut). None of them says anything of its own to a screen reader beyond its words.

/** The room between a mark and its words. */
private val MARK_GAP = 4.dp

/** Words in the look's body style in [color], wrapping at spaces when the room they're given is too narrow. */
@Composable
private fun QuietWords(text: String, color: Color, modifier: Modifier = Modifier) {
    BasicText(AnnotatedString(text), modifier, style = kitLook().body.copy(color = color), softWrap = true)
}

/**
 * A mark, then (when [text] is given) a small gap and the words: the row every quiet figure is made of. The words take
 * their own width when the room allows, else all the room left after the mark, wrapping at spaces inside it; with no
 * limit on the width (a scrolling row, a parent asking for the natural size) they take their whole width. Never a
 * weighted `Row`: one measured without a width limit gives weighted words no room at all.
 */
@Composable
private fun MarkedWords(text: String?, color: Color, modifier: Modifier, mark: @Composable () -> Unit) {
    val wordsPart: @Composable () -> Unit = { if (text != null) QuietWords(text, color) }
    Layout(contents = listOf(mark, wordsPart), modifier = modifier) { (markMs, wordsMs), c ->
        val markPs = markMs.map { it.measure(Constraints(maxHeight = c.maxHeight)) }
        val markW = markPs.sumOf { it.width }
        val wordsM = wordsMs.firstOrNull()
        val gap = if (wordsM != null && markW > 0) MARK_GAP.roundToPx() else 0
        val room = if (c.hasBoundedWidth) (c.maxWidth - markW - gap).coerceAtLeast(0) else Constraints.Infinity
        val wordsP = wordsM?.measure(Constraints(maxWidth = room, maxHeight = c.maxHeight))
        val natural = markW + gap + (wordsP?.width ?: 0)
        val width = if (c.hasBoundedWidth) natural.coerceIn(c.minWidth, c.maxWidth) else max(natural, c.minWidth)
        val height = maxOf(markPs.maxOfOrNull { it.height } ?: 0, wordsP?.height ?: 0, c.minHeight)
        layout(width, height) {
            var x = 0
            markPs.forEach { p ->
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width
            }
            wordsP?.placeRelative(x + gap, (height - wordsP.height) / 2)
        }
    }
}

/**
 * A model's name in a box: exactly [TagChip] ([name] as given in a square outline). Whoever places it says the whole of
 * it to a screen reader; it adds nothing.
 */
@Composable
fun ModelChip(name: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    TagChip(name, modifier, compact)
}

/**
 * A name (a model, an effort; never a state) in a square 1dp outline of the look's `line`: [text] as given in the look's
 * `ink`, with a little room inside, less above and below when [compact]. It adds nothing for a screen reader.
 */
@Composable
fun TagChip(text: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    val look = kitLook()
    Box(
        modifier
            .border(1.dp, look.line)
            .padding(horizontal = 6.dp, vertical = if (compact) 1.dp else 3.dp),
    ) {
        QuietWords(text, look.ink)
    }
}

/** A quiet figure: [glyph] (when given) at about 10dp in [color], a small gap, then [text] in [color]. */
@Composable
fun Stamp(glyph: Glyph?, text: String, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    if (glyph == null) {
        QuietWords(text, color, modifier)
        return
    }
    MarkedWords(text, color, modifier) { Icon(glyph, size = 10.dp, color = color) }
}

/** Quiet words for a heading's end: [text] in [color]. */
@Composable
fun SeamWords(text: String, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    QuietWords(text, color, modifier)
}

/** A count with its state's point: a small solid square (about 6dp) in [color], a small gap, then [text] in [color]. */
@Composable
fun CountMark(text: String, color: Color, modifier: Modifier = Modifier) {
    MarkedWords(text, color, modifier) { Spacer(Modifier.size(6.dp).drawBehind { drawRect(color) }) }
}

/**
 * "Can't reply for a while": a struck diamond in [color] at about 90%, filling most of [size] square, its line 1dp.
 * No semantics.
 */
@Composable
fun EclipseMark(color: Color, modifier: Modifier = Modifier, size: Dp = 12.dp) {
    Canvas(modifier.size(size)) {
        val line = 1.dp.toPx()
        struckDiamond(center, this.size.minDimension / 2f * 0.85f - line / 2f, color, line, alpha = 0.9f)
    }
}

/** A permission mode: its glyph (by [mode]) at about 12dp in [color], then, when [label] is given, a small gap and [label]. */
@Composable
fun ModeTag(mode: String, label: String?, modifier: Modifier = Modifier, color: Color = HN.inkDim) {
    MarkedWords(label, color, modifier) { Icon(modeGlyph(mode), size = 12.dp, color = color) }
}

/**
 * A figure after its glyph: [glyph] at [size] in the look's `dim` colour (a step quieter than the figure), a small gap,
 * then [text] in [color].
 */
@Composable
fun GlyphFigure(glyph: Glyph, text: String, modifier: Modifier = Modifier, color: Color = HN.inkMuted, size: Dp = 12.dp) {
    val dim = kitLook().dim
    MarkedWords(text, color, modifier) { Icon(glyph, size = size, color = dim) }
}
