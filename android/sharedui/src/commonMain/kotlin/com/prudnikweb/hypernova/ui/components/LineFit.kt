package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp

/** The rule for which form of each figure in a row still fits in the room the row has. */
object LineFit {
    /**
     * Which variant of each part shows: for each part, the index into its [widths] (widest first), or −1 when the part
     * is left out. Every part starts at its first variant; while the row (the shown widths plus [gap] between each two
     * shown parts) is wider than [room], the next entry of [giveWay] moves the part it names one variant shorter, or
     * out from its last. Entries naming no part, or a part already out, are used up without effect. Stops as soon as
     * the row fits or [giveWay] runs out. Neither input is changed.
     */
    fun pick(widths: List<IntArray>, gap: Int, room: Int, giveWay: IntArray): IntArray {
        val chosen = IntArray(widths.size) { p -> if (widths[p].isEmpty()) OUT else 0 }
        var step = 0
        while (rowWidth(widths, chosen, gap) > room && step < giveWay.size) {
            val p = giveWay[step++]
            if (p < 0 || p >= chosen.size || chosen[p] == OUT) continue
            chosen[p] = if (chosen[p] + 1 < widths[p].size) chosen[p] + 1 else OUT
        }
        return chosen
    }
}

/** The index meaning "this part is left out". */
private const val OUT = -1

/** The width of the row with the [chosen] variants of [widths] shown, [gap] apart, added in 64 bits. */
private fun rowWidth(widths: List<IntArray>, chosen: IntArray, gap: Int): Long {
    var total = 0L
    var shown = 0
    for (p in chosen.indices) {
        val v = chosen[p]
        if (v == OUT) continue
        if (shown > 0) total += gap.toLong()
        total += widths[p][v].toLong()
        shown++
    }
    return total
}

/** A part made of the given [variants], widest first, in the order given. */
fun shrinkVariants(vararg variants: @Composable () -> Unit): List<@Composable () -> Unit> = variants.toList()

/** A part with nothing to show: it takes no room and no gap. */
val EmptyParts: List<@Composable () -> Unit> = emptyList()

/**
 * A row of short figures that never clips: each of [parts] is a list of variants, widest first, and when the row has
 * too little room, parts are swapped for shorter variants or dropped, in the order [giveWay] names them (see
 * [LineFit.pick]). The shown variants sit side by side, [gap] apart, centred on the row's height. With [end], and a
 * bounded width, the row takes all its room and the figures sit against its end edge (unless still too wide, when they
 * start at its start edge). Right-to-left layouts mirror it.
 */
@Composable
fun ShrinkRow(
    parts: List<List<@Composable () -> Unit>>,
    giveWay: IntArray,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    end: Boolean = false,
) {
    Layout(
        content = {
            for (part in parts) {
                for (variant in part) {
                    // Whatever the variant emits, it is one measured child.
                    Box { variant() }
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val gapPx = gap.roundToPx().coerceAtLeast(0)
        val free = Constraints(maxHeight = constraints.maxHeight)
        val placeables = measurePerPart(parts, measurables, free)
        val widths = placeables.map { variants -> IntArray(variants.size) { variants[it].width } }
        val bounded = constraints.hasBoundedWidth
        val chosen = if (bounded) {
            LineFit.pick(widths, gapPx, constraints.maxWidth, giveWay)
        } else {
            LineFit.pick(widths, gapPx, Int.MAX_VALUE, IntArray(0))
        }
        val shown = chosen.indices.filter { chosen[it] != OUT }.map { placeables[it][chosen[it]] }

        var contentWidth = 0L
        shown.forEachIndexed { i, pl -> contentWidth += pl.width.toLong() + if (i > 0) gapPx.toLong() else 0L }
        val content = contentWidth.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val width = if (end && bounded) constraints.maxWidth else constraints.constrainWidth(content)
        val height = constraints.constrainHeight(shown.maxOfOrNull { it.height } ?: 0)
        val startX = if (end && bounded) (width - content).coerceAtLeast(0) else 0

        layout(width, height) {
            var x = startX.toLong()
            for (pl in shown) {
                val px = x.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                pl.placeRelative(px, (height - pl.height) / 2)
                x += pl.width.toLong() + gapPx
            }
        }
    }
}

/** Measures every variant of every part once against [free], grouped back into the parts. */
private fun measurePerPart(
    parts: List<List<@Composable () -> Unit>>,
    measurables: List<Measurable>,
    free: Constraints,
): List<List<Placeable>> {
    var next = 0
    return parts.map { part -> List(part.size) { measurables[next++].measure(free) } }
}
