package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.components.diamond
import com.prudnikweb.hypernova.ui.components.hollowDiamond
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/*
 * The mark on a session's row that folds its agents (owner, 2026-12-17; docs/DESIGN.md, "The agents mark"): a diamond with
 * two branches, and how many there are. Which rows have one, and what opens under it, is data/AgentFold.kt's.
 */

/** The mark's target: no smaller than a finger's, though what it takes of a line is much less. */
private val TARGET = 48.dp

/**
 * The most height the mark takes in a layout: the least a line it ends is tall (a card's last line holds a 14dp shield).
 * The glyph is 16dp, so it spills a dp over each side, centred; the line is never made taller by it.
 */
private val LINE = 14.dp

/**
 * The agents glyph and [count], at most a line tall, centred on it, with a target of 48dp for a finger that calls [onToggle].
 * The target is the touch bounds of its pointer node, not its layout: the hit test and a screen reader's focus reach 48dp
 * round the mark (inside whatever holds it) and the line it sits on is no taller for them. Shut, the branches end in hollow
 * diamonds; open, in solid ones and in the highlight colour: a shape as well as a colour. Heard as "3 agents, show" or
 * "…, hide". A pointer's words for it ([said]) and its cursor are the desktop's, over this.
 */
@Composable
fun AgentsMark(count: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val said = agentsMarkSaid(count, open)
    val tint = if (open) Hue.highlight else Hue.textDim
    val base = LocalViewConfiguration.current
    val fingers = remember(base) { FingerTarget(base) }
    CompositionLocalProvider(LocalViewConfiguration provides fingers) {
        Layout(
            content = {
                Canvas(Modifier.size(16.dp)) { agentsGlyph(tint, open) }
                Spacer(Modifier.width(4.dp))
                Prose(count.toString(), style = Lettering.codeSmall, color = tint, maxLines = 1)
            },
            modifier = modifier
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = said, onClick = onToggle)
                .semantics(mergeDescendants = true) { contentDescription = said }
                .padding(horizontal = 6.dp),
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
}

/** What's there, with a finger's minimum touch target: Compose's hit test reaches that far from a pointer node's layout. */
private class FingerTarget(base: ViewConfiguration) : ViewConfiguration by base {
    override val minimumTouchTargetSize: DpSize = DpSize(TARGET, TARGET)
}

/** "3 agents, show" while it's shut and "3 agents, hide" while it's open: what the mark says to a screen reader and on hover. */
@Composable
fun agentsMarkSaid(count: Int, open: Boolean): String =
    pluralStringResource(if (open) Plural.agents_fold_hide else Plural.agents_fold_show, count, count)

/** The glyph on a 16-unit square: a diamond with a spine and two branches, each to a smaller diamond. */
private fun DrawScope.agentsGlyph(color: androidx.compose.ui.graphics.Color, open: Boolean) {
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
