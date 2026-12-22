package com.prudnikweb.hypernova.data.vt

// Lines that wrapped by themselves, laid out again for a new width.

/** A place to keep on its text through a reflow: a row among all of them, and a column; [waiting] to wrap. */
internal class VtMark(var row: Int, var col: Int, var waiting: Boolean)

private class Cell(val code: Int, val style: VtStyle, val text: String?)

/** [rows] (history and screen, each [oldCols] wide or cut short) at [cols] wide; [marks] move with their text. */
internal fun reflow(rows: List<VtLine>, oldCols: Int, cols: Int, marks: List<VtMark>): MutableList<VtLine> {
    val out = ArrayList<VtLine>(rows.size)
    // A mark's row becomes its row in the result, so which line it's on is read before any of that.
    val was = marks.map { it.row }
    var start = 0
    while (start < rows.size) {
        var end = start
        while (end < rows.lastIndex && rows[end].wrapped) end++
        rewrap(rows, start, end, oldCols, cols, marks.filterIndexed { i, _ -> was[i] in start..end }, was.filter { it in start..end }, out)
        start = end + 1
    }
    return out
}

private fun rewrap(rows: List<VtLine>, start: Int, end: Int, oldCols: Int, cols: Int, marks: List<VtMark>, markRows: List<Int>, out: MutableList<VtLine>) {
    val cells = ArrayList<Cell>()
    // Each mark's place as a number of cells into the whole line.
    val places = IntArray(marks.size)
    for (r in start..end) {
        val line = rows[r]
        val wraps = r < end
        var n = if (wraps) oldCols else line.codes.size
        // The column a wide character didn't fit in is no part of the line.
        val next = rows.getOrNull(r + 1)
        if (wraps && next != null && next.codes.size > 1 && next.codes[1] == TAIL && n <= line.codes.size && line.codes[n - 1] == 0) n--
        marks.forEachIndexed { i, m -> if (markRows[i] == r) places[i] = cells.size + m.col + if (m.waiting) 1 else 0 }
        for (col in 0 until n) {
            cells.add(
                if (col < line.codes.size) Cell(line.codes[col], line.styles[col], line.clusters?.get(col)) else Cell(0, VtStyle.Plain, null),
            )
        }
    }
    var length = cells.size
    while (length > 0 && cells[length - 1].code == 0 && cells[length - 1].style == VtStyle.Plain) length--

    var line = VtLine(cols, VtStyle.Plain)
    out.add(line)
    var col = 0
    fun another() {
        line.wrapped = true
        line = VtLine(cols, VtStyle.Plain)
        out.add(line)
        col = 0
    }
    var i = 0
    while (i < length) {
        val cell = cells[i]
        val wide = i + 1 < length && cells[i + 1].code == TAIL
        val width = if (wide && cols > 1) 2 else 1
        if (col + width > cols) another()
        marks.forEachIndexed { k, m ->
            if (places[k] == i || (wide && places[k] == i + 1)) {
                m.row = out.lastIndex
                m.col = col + (places[k] - i).coerceAtMost(width - 1)
                m.waiting = false
            }
        }
        line.set(col, cell.code, cell.style)
        cell.text?.let { line.cluster(col, it) }
        if (width == 2) line.set(col + 1, TAIL, cells[i + 1].style)
        col += width
        i += if (wide) 2 else 1
    }
    // Marks after the line's text.
    var atEnd = col
    var lastRow = out.lastIndex
    marks.forEachIndexed { k, m ->
        if (places[k] < length) return@forEachIndexed
        val at = atEnd + (places[k] - length)
        if (at == cols && m.waiting) {
            m.row = lastRow
            m.col = cols - 1
        } else {
            if (at >= cols && atEnd == cols) {
                another()
                lastRow = out.lastIndex
                atEnd = 0
            }
            m.row = lastRow
            m.col = (atEnd + (places[k] - length)).coerceIn(0, cols - 1)
            m.waiting = false
        }
    }
}
