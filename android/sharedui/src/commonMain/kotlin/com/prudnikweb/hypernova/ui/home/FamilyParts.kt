package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.FamilyRow
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsolePair
import com.prudnikweb.hypernova.ui.console.ConsolePairs
import com.prudnikweb.hypernova.ui.platform.stringResource

/*
 * An isolated session under the one that started it, in either app's list (owner, 2026-12-15; docs/DESIGN.md, "A session's
 * children"): the line and the indent, and the "from" line of a child that stands by itself. Which row is which is
 * data/Family.kt's.
 */

/** How far a child's card starts after its starter's. */
private val INDENT = 16.dp

/** Where the line goes down, in the indent. */
private val LINE_AT = 6.dp

/** How far down the card the line turns to it: the middle of the card's first line. */
private val TURN_AT = 20.dp

/**
 * Goes round a row's card in the list, outside the card's own swipes: for a child under its starter the indent, and the
 * thin line from the row above to the card, on to the next child when there's one ([FamilyRow.goesOn]). [gap]: what the
 * list leaves between two rows, which the line crosses. Any other row stays exactly as it is. The line is in the quiet
 * words' colour: the cards' outline colour is lost among the star chart's own lines.
 */
fun Modifier.familyJoin(row: FamilyRow<*>, look: ConsoleLook, gap: Dp = 8.dp): Modifier = if (!row.under) this else drawBehind {
    val thin = 1.dp.roundToPx().coerceAtLeast(1).toFloat()
    val down = LINE_AT.roundToPx().toFloat()
    val turn = TURN_AT.roundToPx().toFloat().coerceAtMost(size.height / 2)
    val top = -gap.roundToPx().toFloat()
    val across = INDENT.roundToPx() - down
    val flip = layoutDirection == LayoutDirection.Rtl
    fun line(x: Float, y: Float, w: Float, h: Float) =
        drawRect(look.dim, Offset(if (flip) size.width - x - w else x, y), Size(w, h))
    line(down, top, thin, (if (row.goesOn) size.height else turn + thin) - top)
    line(down, turn, across, thin)
}.padding(start = INDENT)

/** The line of a child that stands by itself: "from" and its starter's [name], wrapping rather than cut; heard as [startedBySaid]. */
@Composable
fun StartedFrom(name: String, look: ConsoleLook, modifier: Modifier = Modifier) {
    val said = startedBySaid(name) + "."
    ConsolePairs(
        listOf(ConsolePair(stringResource(Str.iso_from), name)), look,
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said },
    )
}

/** "Started by Release notes": what a screen reader hears of a child, and the way to its starter from its details. */
@Composable
fun startedBySaid(name: String): String = stringResource(Str.iso_started_by, name)
