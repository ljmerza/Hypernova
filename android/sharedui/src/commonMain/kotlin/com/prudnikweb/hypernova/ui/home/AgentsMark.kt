package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** The mark's target: no smaller than a finger's, though a row on the desktop has room to spare. */
private val TARGET = 48.dp

/**
 * The agents glyph and [count], one target of at least 48dp that calls [onToggle]. Shut, the branches end in hollow diamonds;
 * open, in solid ones and in the highlight colour: a shape as well as a colour. Heard as "3 agents, show" or "…, hide".
 * A pointer's words for it ([said]) and its cursor are the desktop's, over this.
 */
@Composable
fun AgentsMark(count: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val said = agentsMarkSaid(count, open)
    val tint = if (open) Hue.highlight else Hue.textDim
    Row(
        modifier
            .defaultMinSize(TARGET, TARGET)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = said, onClick = onToggle)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) { agentsGlyph(tint, open) }
        Spacer(Modifier.width(4.dp))
        Prose(count.toString(), style = Lettering.codeSmall, color = tint, maxLines = 1)
    }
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
