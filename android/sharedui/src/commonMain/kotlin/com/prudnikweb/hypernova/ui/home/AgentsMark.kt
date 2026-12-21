package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.FoldCount
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.PillKey
import com.prudnikweb.hypernova.ui.components.diamond
import com.prudnikweb.hypernova.ui.components.hollowDiamond
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/*
 * The mark on a session's row that says it has agents (owner, 2026-12-17; docs/DESIGN.md, "The agents mark"), in two forms.
 * [AgentsPill], the desktop's: a pill with a glyph and a count for its isolated sessions and a glyph and a count for its
 * agents, a click folds them. [AgentsMark], the phone's (owner, 2026-12-20: "instead of a button just have a setting", "a small
 * little thing"): a glyph and one number, no button. Which rows have one, and what is listed under it, is data/AgentFold.kt's.
 */

/** The mark's reach: no smaller than a finger's, though what it takes of a line is much less. */
private val TARGET = 48.dp

/** The pill's own size: at least this wide (it grows with its counts) and this tall. */
private val PILL_WIDE = 48.dp
private val PILL_TALL = 32.dp

/**
 * The most height the mark takes in a layout: the least a line it ends is tall (a card's last line holds a 14dp shield).
 * The pill is 32dp, so it spills over each side of that, centred, into the card's own spacing; the line is never made
 * taller by it.
 */
private val LINE = 14.dp

/** How far a pill that spills over its line is raised: still inside the reach of a card's guard (HomeCards.kt), which is 24dp each way of the line. */
private val LIFT = 2.dp

/**
 * The agents mark on the phone's card: a small glyph and one number, the isolated sessions and agents in progress together,
 * and nothing to tap. Quiet: the dim colour of the card's other small words, and at most [LINE] tall, as the glyph-and-number
 * mark was before the pill, so a card with agents is no taller than one without. The glyph's branches end in solid diamonds
 * while the list shows the agents under the row ([open]) and in hollow ones while it doesn't (the setting "Show agents in the
 * session list"): a shape, not a button. Heard as plain text, "3 agents in progress" ([agentsInProgressSaid]), with no role
 * and no action. [onToggle] is not used: it stays only so a caller written for the pill still fits; the phone's list (sealed
 * to this piece of work) passes it.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun AgentsMark(count: FoldCount, open: Boolean, onToggle: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val said = agentsInProgressSaid(count.total)
    val tint = Hue.textDim
    Layout(
        content = {
            Canvas(Modifier.size(16.dp)) { agentsGlyph(tint, open) }
            Spacer(Modifier.width(4.dp))
            Prose(count.total.toString(), style = Lettering.codeSmall, color = tint, maxLines = 1)
        },
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = said }.padding(horizontal = 6.dp),
    ) { parts, constraints ->
        val placed = parts.map { it.measure(Constraints()) }
        val natural = placed.sumOf { it.width }
        val width = natural.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = placed.maxOf { it.height }.coerceAtMost(LINE.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = Alignment.CenterHorizontally.align(natural, width, layoutDirection)
            for (p in placed) {
                p.place(x, Alignment.CenterVertically.align(p.height, height))
                x += p.width
            }
        }
    }
}

/** "3 agents in progress": what the phone's mark says to a screen reader, for isolated sessions and agents together. */
@Composable
fun agentsInProgressSaid(total: Int): String = pluralStringResource(Plural.agents_mark_said, total, total)

/**
 * The agents pill: a glyph and a count for the isolated sessions a row started that go on, and a glyph and a count for its
 * agents (only the kinds it has), calling [onToggle]. The pill, at least 48dp wide and 32dp tall with its own outline and fill,
 * is the target: a click on any of it toggles, and a pointer over it lights its fill ([pill] is for what only a pointer
 * has: the hand). On the phone its reach is a finger's, 48dp each way, and that is the touch bounds of its pointer node, not
 * its layout: the hit test and a screen reader's focus reach there (inside whatever holds it) and the line it sits on is
 * no taller for them. Shut, the branches end in hollow diamonds and the isolated glyph is an outline; open, they are solid
 * and in the highlight colour: a shape as well as a colour. Heard as "2 isolated sessions, 3 agents, show" or "…, hide".
 * A pointer's words for it ([agentsMarkSaid]) are the desktop's, over this.
 */
@Composable
fun AgentsPill(count: FoldCount, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, pill: Modifier = Modifier) {
    val said = agentsMarkSaid(count, open)
    val tint = if (open) Hue.highlight else Hue.textDim
    val base = LocalViewConfiguration.current
    val fingers = remember(base) { FingerTarget(base) }
    CompositionLocalProvider(LocalViewConfiguration provides fingers) {
        Layout(
            content = {
                PillKey(said, onToggle, pill, tint, lit = open, minWidth = PILL_WIDE, minHeight = PILL_TALL) {
                    if (count.isolated > 0) MarkCount(count.isolated, tint) { isolatedGlyph(tint, open) }
                    if (count.agents > 0) MarkCount(count.agents, tint) { agentsGlyph(tint, open) }
                }
            },
            modifier = modifier,
        ) { parts, constraints ->
            val placed = parts.single().measure(Constraints())
            val width = placed.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val height = LINE.roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
            // Spilling over a short line, it sits a little high: a card has less room under its last line than above it.
            val spill = if (placed.height > height) LIFT.roundToPx() else 0
            layout(width, height) {
                placed.place(Alignment.CenterHorizontally.align(placed.width, width, layoutDirection), Alignment.CenterVertically.align(placed.height, height) - spill)
            }
        }
    }
}

/** A glyph and its count, side by side. */
@Composable
private fun MarkCount(n: Int, tint: Color, glyph: DrawScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp)) { glyph() }
        Spacer(Modifier.width(3.dp))
        Prose(n.toString(), style = Lettering.codeSmall, color = tint, maxLines = 1)
    }
}

/** What's there, with a finger's minimum touch target: Compose's hit test reaches that far from a pointer node's layout. */
private class FingerTarget(base: ViewConfiguration) : ViewConfiguration by base {
    override val minimumTouchTargetSize: DpSize = DpSize(TARGET, TARGET)
}

/**
 * "2 isolated sessions, 3 agents, show" while it's shut and "…, hide" while it's open (only the kinds it has): what the mark says to a
 * screen reader and on hover.
 */
@Composable
fun agentsMarkSaid(count: FoldCount, open: Boolean): String {
    val parts = listOfNotNull(
        if (count.isolated > 0) pluralStringResource(Plural.agents_fold_isolated, count.isolated, count.isolated) else null,
        if (count.agents > 0) pluralStringResource(Plural.agents_fold_agents, count.agents, count.agents) else null,
    )
    val what = if (parts.size == 2) stringResource(Str.agents_fold_both, parts[0], parts[1]) else parts.firstOrNull().orEmpty()
    return stringResource(if (open) Str.agents_fold_hide_said else Str.agents_fold_show_said, what)
}

/** The glyph on a 16-unit square: a diamond with a spine and two branches, each to a smaller diamond. */
private fun DrawScope.agentsGlyph(color: Color, open: Boolean) {
    val u = size.width / 16f
    val line = (1f * u).coerceAtLeast(1f)
    fun at(x: Float, y: Float) = Offset(x * u, y * u)
    diamond(at(3.5f, 3.5f), 2.6f * u, color)
    drawLine(color, at(3.5f, 6.1f), at(3.5f, 13f), strokeWidth = line)
    for (y in listOf(8.5f, 13f)) {
        drawLine(color, at(3.5f, y), at(9.5f, y), strokeWidth = line)
        if (open) diamond(at(12f, y), 2.1f * u, color) else hollowDiamond(at(12f, y), 2.1f * u, color, line)
    }
}

/** The isolated glyph on a 16-unit square: two squares, one behind the other; the front one filled while the row is open. */
private fun DrawScope.isolatedGlyph(color: Color, open: Boolean) {
    val u = size.width / 16f
    val line = (1f * u).coerceAtLeast(1f)
    drawRect(color, Offset(1.5f * u, 1.5f * u), Size(8f * u, 8f * u), style = Stroke(line))
    val front = Offset(6.5f * u, 6.5f * u)
    val side = Size(8f * u, 8f * u)
    if (open) drawRect(color, front, side) else {
        drawRect(color.copy(alpha = 0.25f), front, side)
        drawRect(color, front, side, style = Stroke(line))
    }
}
