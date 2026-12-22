package com.prudnikweb.hypernova.ui.term

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt

// Box drawing (U+2500 to U+257F) and block elements (U+2580 to U+259F), drawn to the cell's own edges so that
// neighbours meet: a font's glyphs stop short of them.

internal const val BOX_FIRST = '\u2500'
internal const val BLOCK_LAST = '\u259f'

/**
 * The lines from a cell's middle to its left, right, top and bottom edges, a digit each: 0 none, 1 light,
 * 2 heavy, 3 double. In the code points' order from U+2500; the dashed, the arcs and the diagonals are apart.
 */
private val ARMS = (
    "1100 2200 0011 0022 1100 2200 0011 0022 1100 2200 0011 0022 " +
        // ┌ ┐ └ ┘, each light, then the two halves heavy, then heavy.
        "0101 0201 0102 0202 1001 2001 1002 2002 0110 0210 0120 0220 1010 2010 1020 2020 " +
        // ├ and ┤
        "0111 0211 0121 0112 0122 0221 0212 0222 1011 2011 1021 1012 1022 2021 2012 2022 " +
        // ┬ and ┴
        "1101 2101 1201 2201 1102 2102 1202 2202 1110 2110 1210 2210 1120 2120 1220 2220 " +
        // ┼
        "1111 2111 1211 2211 1121 1112 1122 2121 1221 2112 1212 2221 2212 2122 1222 2222 " +
        // dashed (╌ to ╏)
        "1100 2200 0011 0022 " +
        // double
        "3300 0033 0301 0103 0303 3001 1003 3003 0310 0130 0330 3010 1030 3030 " +
        "0311 0133 0333 3011 1033 3033 3301 1103 3303 3310 1130 3330 3311 1133 3333 " +
        // arcs and diagonals, drawn apart
        "0000 0000 0000 0000 0000 0000 0000 " +
        // half lines
        "1000 0010 0100 0001 2000 0020 0200 0002 1200 0012 2100 0021"
    ).split(' ')

/** How many pieces a dashed line is in. */
private fun dashes(cp: Int): Int = when (cp) {
    in 0x2504..0x2507 -> 3
    in 0x2508..0x250b -> 4
    in 0x254c..0x254f -> 2
    else -> 0
}

internal fun DrawScope.box(cp: Int, x: Float, y: Float, w: Float, h: Float, colour: Color) {
    if (cp >= 0x2580) {
        block(cp, x, y, w, h, colour)
        return
    }
    val light = maxOf(1f, (w / 8).roundToInt().toFloat())
    val heavy = light * 2 + 1
    val cx = x + ((w - light) / 2).toInt()
    val cy = y + ((h - light) / 2).toInt()
    fun rect(l: Float, t: Float, r: Float, b: Float) = drawRect(colour, Offset(l, t), Size(r - l, b - t))
    // How far a line of this width starts before a light one: whole pixels, or heavy lines have notched joints.
    fun off(t: Float) = ((t - light) / 2).toInt().toFloat()
    if (cp in 0x256d..0x2570) {
        // ╭ ╮ ╯ ╰: a quarter turn from the top or bottom edge to a side.
        val mx = cx + light / 2
        val my = cy + light / 2
        val ex = if (cp == 0x256d || cp == 0x2570) x + w else x
        val ey = if (cp == 0x256d || cp == 0x256e) y + h else y
        val r = minOf(w, h) / 2
        val path = Path().apply {
            moveTo(mx, ey)
            lineTo(mx, my + if (ey > my) r else -r)
            quadraticTo(mx, my, mx + if (ex > mx) r else -r, my)
            lineTo(ex, my)
        }
        drawPath(path, colour, style = Stroke(light))
        return
    }
    if (cp in 0x2571..0x2573) {
        if (cp != 0x2572) drawLine(colour, Offset(x, y + h), Offset(x + w, y), light)
        if (cp != 0x2571) drawLine(colour, Offset(x, y), Offset(x + w, y + h), light)
        return
    }
    val n = dashes(cp)
    if (n > 0) {
        val arms = ARMS[cp - 0x2500]
        val across = arms[0] != '0'
        val t = if (maxOf(arms[0], arms[2]) == '2') heavy else light
        val step = (if (across) w else h) / n
        for (i in 0 until n) {
            val from = (i * step).roundToInt().toFloat()
            val to = from + maxOf(1f, (step * 0.6f).roundToInt().toFloat())
            if (across) rect(x + from, cy - off(t), x + to, cy - off(t) + t)
            else rect(cx - off(t), y + from, cx - off(t) + t, y + to)
        }
        return
    }
    val arms = ARMS[cp - 0x2500]
    val left = arms[0] - '0'
    val right = arms[1] - '0'
    val up = arms[2] - '0'
    val down = arms[3] - '0'
    fun thick(a: Int) = if (a == 2) heavy else light
    // Half the widest line across and down, so that arms meet in a full corner.
    val tallest = maxOf(if (left in 1..2) thick(left) else 0f, if (right in 1..2) thick(right) else 0f)
    val widest = maxOf(if (up in 1..2) thick(up) else 0f, if (down in 1..2) thick(down) else 0f)
    val gap = light + 1
    // How far past the middle a single line's arm goes: over a crossing line, so corners are whole. Beside a double
    // line it stops at the nearer of the two, or turns the corner on the further; a line that goes on goes on.
    fun reach(opposite: Int, a: Int, b: Int, wide: Float): Float = when {
        a != 3 && b != 3 -> off(maxOf(wide, light))
        opposite != 0 -> 0f
        a == 3 && b == 3 -> -gap
        else -> gap
    }
    // Past the middle a line is as long as the other side of the one it turns into, which an odd width makes a pixel more.
    fun beyond(reach: Float, wide: Float) = if (wide > light && reach == off(wide)) wide - light - reach else reach
    if (left in 1..2) {
        val t = thick(left)
        rect(x, cy - off(t), cx + light + beyond(reach(right, up, down, widest), widest), cy - off(t) + t)
    }
    if (right in 1..2) {
        val t = thick(right)
        rect(cx - reach(left, up, down, widest), cy - off(t), x + w, cy - off(t) + t)
    }
    if (up in 1..2) {
        val t = thick(up)
        rect(cx - off(t), y, cx - off(t) + t, cy + light + beyond(reach(down, left, right, tallest), tallest))
    }
    if (down in 1..2) {
        val t = thick(down)
        rect(cx - off(t), cy - reach(up, left, right, tallest), cx - off(t) + t, y + h)
    }
    // Double lines: two strokes each, ending where they'd meet the crossing pair, so corners nest.
    for (side in intArrayOf(-1, 1)) {
        val oy = cy + side * gap
        val ox = cx + side * gap
        // Whether the crossing arm on this stroke's own side is double, or only the other one.
        if (left == 3) {
            val near = if (side < 0) up else down
            val far = if (side < 0) down else up
            val end = if (near == 3) cx - gap else if (far == 3) cx + gap else cx
            rect(x, oy, end + light, oy + light)
        }
        if (right == 3) {
            val near = if (side < 0) up else down
            val far = if (side < 0) down else up
            val start = if (near == 3) cx + gap else if (far == 3) cx - gap else cx
            rect(start, oy, x + w, oy + light)
        }
        if (up == 3) {
            val near = if (side < 0) left else right
            val far = if (side < 0) right else left
            val end = if (near == 3) cy - gap else if (far == 3) cy + gap else cy
            rect(ox, y, ox + light, end + light)
        }
        if (down == 3) {
            val near = if (side < 0) left else right
            val far = if (side < 0) right else left
            val start = if (near == 3) cy + gap else if (far == 3) cy - gap else cy
            rect(ox, start, ox + light, y + h)
        }
    }
}

private fun DrawScope.block(cp: Int, x: Float, y: Float, w: Float, h: Float, colour: Color) {
    fun across(eighths: Int) = (w * eighths / 8).roundToInt().toFloat()
    fun down(eighths: Int) = (h * eighths / 8).roundToInt().toFloat()
    fun part(l: Int, t: Int, r: Int, b: Int, c: Color = colour) =
        drawRect(c, Offset(x + across(l), y + down(t)), Size(across(r) - across(l), down(b) - down(t)))
    when (cp) {
        0x2580 -> part(0, 0, 8, 4)
        in 0x2581..0x2588 -> part(0, 8 - (cp - 0x2580), 8, 8)
        in 0x2589..0x258f -> part(0, 0, 0x2590 - cp, 8)
        0x2590 -> part(4, 0, 8, 8)
        in 0x2591..0x2593 -> part(0, 0, 8, 8, colour.copy(alpha = colour.alpha * (cp - 0x2590) / 4))
        0x2594 -> part(0, 0, 8, 1)
        0x2595 -> part(7, 0, 8, 8)
        else -> {
            // ▖▗▘▙▚▛▜▝▞▟, their quarters as bits: upper left 1, upper right 2, lower left 4, lower right 8.
            val q = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)[cp - 0x2596]
            if (q and 1 != 0) part(0, 0, 4, 4)
            if (q and 2 != 0) part(4, 0, 8, 4)
            if (q and 4 != 0) part(0, 4, 4, 8)
            if (q and 8 != 0) part(4, 4, 8, 8)
        }
    }
}
