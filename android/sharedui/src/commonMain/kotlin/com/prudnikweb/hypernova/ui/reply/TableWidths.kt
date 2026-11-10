package com.prudnikweb.hypernova.ui.reply

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A table's column widths in whole pixels, and whether the table scrolls sideways. */
data class ColumnFit(val widths: List<Int>, val scrolls: Boolean) {
    val total: Int get() = widths.sum()
}

/**
 * The column width rules ("Drawing a table"), as a plain function.
 *
 * least: each column's least width (its widest word, padding included; a number's whole width).
 * most: its widest cell on one line, padding included. text: false for a column measured as numbers.
 * visible: the width there is. dp: pixels per dp. fontScale: the font scale, which grows 96 dp and 208 dp.
 */
fun fitColumns(
    least: List<Float>,
    most: List<Float>,
    text: List<Boolean>,
    visible: Float,
    dp: Float,
    fontScale: Float,
): ColumnFit {
    val n = most.size
    if (n == 0) return ColumnFit(emptyList(), false)
    val lo = 96f * dp * fontScale
    val hi = 208f * dp * fontScale
    val mostW = List(n) { max(most[it], least[it]) }
    val sumMost = mostW.sum()
    if (sumMost <= visible + 0.01f) {
        val extra = max(0f, visible - sumMost)
        val takers = if (text.any { it }) text else List(n) { true }
        val weightSum = (0 until n).filter { takers[it] }.sumOf { mostW[it].toDouble() }.toFloat()
        val count = takers.count { it }
        val w = List(n) { c ->
            if (!takers[c]) mostW[c]
            else mostW[c] + if (weightSum > 0f) extra * mostW[c] / weightSum else extra / count
        }
        return ColumnFit(roundRunning(w), false)
    }
    val floors = List(n) { c ->
        if (!text[c]) least[c]
        else least[c].coerceIn(min(lo, mostW[c]), max(min(lo, mostW[c]), min(mostW[c], hi)))
    }
    val sumFloors = floors.sum()
    if (sumFloors <= visible + 0.01f) {
        val extra = max(0f, visible - sumFloors)
        val want = List(n) { max(0f, mostW[it] - floors[it]) }
        val wantSum = want.sum()
        val w = List(n) { c -> floors[c] + if (wantSum > 0f) extra * want[c] / wantSum else 0f }
        return ColumnFit(roundRunning(w), false)
    }
    val w = List(n) { c -> min(mostW[c], max(floors[c], hi)) }
    return ColumnFit(roundRunning(w), true)
}

/** Whole pixels that add up: each column ends where the running total rounds to. */
internal fun roundRunning(widths: List<Float>): List<Int> {
    var sum = 0f
    var prev = 0
    return widths.map { w ->
        sum += w
        val end = sum.roundToInt()
        val out = end - prev
        prev = end
        out
    }
}
