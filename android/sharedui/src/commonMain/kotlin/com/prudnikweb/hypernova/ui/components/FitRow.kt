// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A row of short figures side by side that never clips or cuts one: when the row lacks room, figures are swapped
 * for shorter forms of themselves, or left out, in the order [giveWay] names them (see [RowFit.choose]).
 *
 * Each entry of [parts] is one part's variants, widest first (build them with [fitPart], or [NoPart] for nothing).
 * Every variant is composed and measured at its natural width; only the chosen ones are placed, side by side in
 * the parts' order, [gap] apart and centred on the row's height. With [end] and a bounded width, the row fills its
 * width and the parts sit against its end edge. Right-to-left layouts mirror it.
 */
@Composable
fun FitRow(
    parts: List<List<@Composable () -> Unit>>,
    giveWay: IntArray,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    end: Boolean = false,
) {
    Layout(
        content = {
            // One wrapper per variant, so each variant is exactly one measurable whatever it emits.
            for (part in parts) for (variant in part) Box { variant() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = Constraints(maxHeight = constraints.maxHeight)
        val placeables = ArrayList<Array<Placeable>>(parts.size)
        var next = 0
        for (part in parts) {
            placeables += Array(part.size) { measurables[next++].measure(loose) }
        }
        val gapPx = gap.roundToPx().coerceAtLeast(0)
        val room = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val widths = placeables.map { row -> IntArray(row.size) { row[it].width } }
        val chosen = RowFit.choose(widths, gapPx, room, giveWay)

        val shown = ArrayList<Placeable>(parts.size)
        for (p in chosen.indices) if (chosen[p] >= 0) shown += placeables[p][chosen[p]]

        val contentWidth = widthOf(shown.map { it.width }, gapPx).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val contentHeight = shown.maxOfOrNull { it.height } ?: 0
        val width = if (end && constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            contentWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        val height = contentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            // Against the end edge with [end]; a row still too wide keeps its start in view either way.
            var x = if (end) (width - contentWidth).coerceAtLeast(0) else 0
            for (pl in shown) {
                pl.placeRelative(x, (height - pl.height) / 2)
                x += pl.width + gapPx
            }
        }
    }
}

/** The total width of parts this wide, with [gap] between each two. */
private fun widthOf(widths: List<Int>, gap: Int): Long {
    if (widths.isEmpty()) return 0
    var sum = gap.toLong() * (widths.size - 1)
    for (w in widths) sum += w
    return sum
}

/** The rule [FitRow] uses to pick which form of each part shows. */
object RowFit {
    /**
     * Which variant of each part shows, given each part's variants' [widths] (px, widest first, possibly empty),
     * the [gap] between shown parts, and the [room] the row has. The answer has one entry per part: the index of
     * the variant shown, or −1 when the part is left out.
     *
     * Every part starts at its first variant. While the row is wider than [room], the next entry of [giveWay]
     * steps the part it names to its next variant, or out from its last; an entry naming a part already out, or no
     * part at all, is used up without effect. It stops once the row fits or [giveWay] runs out (the row may then
     * still be too wide).
     */
    fun choose(widths: List<IntArray>, gap: Int, room: Int, giveWay: IntArray): IntArray {
        val chosen = IntArray(widths.size) { if (widths[it].isEmpty()) -1 else 0 }
        fun total(): Long {
            var sum = 0L
            var count = 0
            for (p in chosen.indices) {
                if (chosen[p] < 0) continue
                sum += widths[p][chosen[p]]
                count++
            }
            if (count > 1) sum += gap.toLong() * (count - 1)
            return sum
        }
        var step = 0
        while (total() > room && step < giveWay.size) {
            val p = giveWay[step++]
            if (p !in chosen.indices || chosen[p] < 0) continue
            chosen[p] = if (chosen[p] + 1 < widths[p].size) chosen[p] + 1 else -1
        }
        return chosen
    }
}

/** One part of a [FitRow]: its [variants] in the order given, widest first. */
fun fitPart(vararg variants: @Composable () -> Unit): List<@Composable () -> Unit> = variants.toList()

/** A part of a [FitRow] with nothing to show: it takes no room and no gap. */
val NoPart: List<@Composable () -> Unit> = emptyList()
