package io.github.ljmerza.nebrio.data.vt

// Selecting and finding, over one snapshot. A logical line is a row and the rows it wrapped onto by itself.

/** A cell: the line's number ([VtSnapshot.firstLine]) and the column. */
data class VtPoint(val line: Long, val col: Int) : Comparable<VtPoint> {
    override fun compareTo(other: VtPoint): Int = if (line != other.line) line.compareTo(other.line) else col.compareTo(other.col)
}

/** From [start] to [end], both inside. */
data class VtSelection(val start: VtPoint, val end: VtPoint)

/** From cell to cell, whichever comes first; a wide character is taken whole. */
fun VtSnapshot.select(a: VtPoint, b: VtPoint): VtSelection {
    val (first, second) = if (a <= b) a to b else b to a
    var from = first.col.coerceIn(0, cols - 1)
    var to = second.col.coerceIn(0, cols - 1)
    if (line(first.line)?.width(from) == 0) from--
    if (line(second.line)?.width(to) == 2) to++
    return VtSelection(VtPoint(first.line, from), VtPoint(second.line, to))
}

/** The word at a cell: a run of letters, digits and what paths and addresses are made of, or of blanks; else the one cell. */
fun VtSnapshot.selectWord(at: VtPoint): VtSelection {
    val cells = logical(at.line) ?: return select(at, at)
    val here = cells.indexOfLast { it.point <= at }
    if (here < 0) return select(at, at)
    val kind = kindOf(cells[here].text)
    var from = here
    var to = here
    if (kind != Kind.Other) {
        while (from > 0 && kindOf(cells[from - 1].text) == kind) from--
        while (to < cells.lastIndex && kindOf(cells[to + 1].text) == kind) to++
    }
    return select(cells[from].point, cells[to].point)
}

/** The whole line at a cell, with the rows it wrapped onto. */
fun VtSnapshot.selectLine(at: VtPoint): VtSelection {
    var first = at.line
    var last = at.line
    while (line(first - 1)?.wrapped == true) first--
    while (line(last)?.wrapped == true && line(last + 1) != null) last++
    return VtSelection(VtPoint(first, 0), VtPoint(last, cols - 1))
}

/** The selected words: wrapped rows joined, a line break between lines, no blanks at the end of a line. */
fun VtSnapshot.textOf(selection: VtSelection): String {
    val out = StringBuilder()
    var from = selection.start.line
    var startCol = selection.start.col
    if (from < firstLine) {
        from = firstLine
        startCol = 0
    }
    val to = minOf(selection.end.line, endLine - 1)
    var started = 0
    fun trim() {
        while (out.length > started && out.last() == ' ') out.setLength(out.length - 1)
    }
    for (number in from..to) {
        val row = line(number) ?: continue
        val a = if (number == from) startCol else 0
        val b = if (number == selection.end.line) selection.end.col + 1 else cols
        for (col in a until minOf(b, end(number, row))) {
            if (row.width(col) != 0) out.append(row.text(col).ifEmpty { " " })
        }
        if (number < to && !row.wrapped) {
            trim()
            out.append('\n')
            started = out.length
        }
    }
    trim()
    return out.toString()
}

/** Every place [words] stands, oldest first, also across a wrap. */
fun VtSnapshot.find(words: String, ignoreCase: Boolean = true): List<VtSelection> {
    if (words.isEmpty()) return emptyList()
    val found = ArrayList<VtSelection>()
    var number = firstLine
    val text = StringBuilder()
    while (number < endLine) {
        val cells = logical(number)!!
        var rows = 1
        while (line(number + rows - 1)?.wrapped == true && number + rows < endLine) rows++
        number += rows
        text.setLength(0)
        for (cell in cells) text.append(cell.text)
        var at = text.indexOf(words, 0, ignoreCase)
        if (at < 0) continue
        // Which cell each character of the text is in.
        val cellAt = IntArray(text.length)
        var i = 0
        cells.forEachIndexed { n, cell -> repeat(cell.text.length) { cellAt[i++] = n } }
        while (at >= 0) {
            found.add(select(cells[cellAt[at]].point, cells[cellAt[at + words.length - 1]].point))
            at = text.indexOf(words, at + words.length, ignoreCase)
        }
    }
    return found
}

private class At(val text: String, val point: VtPoint)

/** How many columns of a row belong to its line: all of a wrapped one, but not one a wide character didn't fit in. */
private fun VtSnapshot.end(number: Long, row: VtRow): Int {
    if (!row.wrapped) return row.length
    val last = cols - 1
    return if (line(number + 1)?.width(0) == 2 && row.text(last).isEmpty() && row.width(last) == 1) last else cols
}

/** The cells of the logical line that holds line [number]. */
private fun VtSnapshot.logical(number: Long): List<At>? {
    if (line(number) == null) return null
    var n = number
    while (line(n - 1)?.wrapped == true) n--
    val cells = ArrayList<At>()
    while (true) {
        val row = line(n) ?: break
        for (col in 0 until end(n, row)) {
            if (row.width(col) != 0) cells.add(At(row.text(col).ifEmpty { " " }, VtPoint(n, col)))
        }
        if (!row.wrapped) break
        n++
    }
    return cells
}

private enum class Kind { Blank, Word, Other }

private const val IN_WORDS = "_-./~:@?&=%+#"

private fun kindOf(text: String): Kind {
    val cp = text.codePointAt(0)
    return when {
        cp == ' '.code || cp == 0xa0 -> Kind.Blank
        Character.isLetterOrDigit(cp) || (cp < 128 && IN_WORDS.indexOf(cp.toChar()) >= 0) -> Kind.Word
        else -> Kind.Other
    }
}
