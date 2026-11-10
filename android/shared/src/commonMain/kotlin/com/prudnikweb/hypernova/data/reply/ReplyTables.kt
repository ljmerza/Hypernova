package com.prudnikweb.hypernova.data.reply

import androidx.compose.runtime.Immutable

enum class ColumnAlign { Left, Center, Right }

/**
 * A table. header and rows keep each cell's Markdown, every row padded with "" or cut to the header's width.
 * marks: each column's alignment as the separator row set it, null where it didn't. numeric: a column of numbers.
 * source: the table's lines as written (each trimmed, joined with "\n"), for copying.
 * live: a streaming reply ends inside it. headerOpen: its header line itself is still arriving.
 */
@Immutable
data class ReplyTable(
    val header: List<String>,
    val marks: List<ColumnAlign?>,
    val numeric: List<Boolean>,
    val rows: List<List<String>>,
    val source: String,
    val live: Boolean = false,
    val headerOpen: Boolean = false,
) {
    val columns: Int get() = header.size
    val aligns: List<ColumnAlign>
        get() = List(columns) { c ->
            marks.getOrNull(c) ?: if (numeric.getOrElse(c) { false }) ColumnAlign.Right else ColumnAlign.Left
        }
}

/** The table that starts at lines[start], and the index of the first line after it; table is null for one only just begun. */
class TableFound(val table: ReplyTable?, val end: Int)

private val separatorCell = Regex("^:?-+:?$")
private val separatorTyping = Regex("^[|\\-: ]*$")

private fun separatorCells(line: String): List<String>? {
    val t = line.trim()
    if (t.isEmpty()) return null
    var s = t
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    val cells = s.split('|').map { it.trim() }
    if (cells.any { !separatorCell.matches(it) }) return null
    return cells
}

private fun pad(cells: List<String>, width: Int): List<String> =
    if (cells.size >= width) cells.take(width) else cells + List(width - cells.size) { "" }

fun tableAt(lines: List<String>, start: Int, streaming: Boolean = false): TableFound? {
    if (start !in lines.indices) return null
    val first = lines[start].trim()
    if (!first.contains('|')) return null
    val header = tableCells(first)
    val width = header.size
    val next = lines.getOrNull(start + 1)
    val sep = next?.let { separatorCells(it) }
    if (next != null && sep != null && (next.contains('|') || width > 1) && sep.size == width) {
        var end = start + 2
        while (end < lines.size) {
            val t = lines[end].trim()
            if (t.isEmpty() || !t.contains('|') || t.startsWith("```")) break
            end++
        }
        val raw = (start + 2 until end).map { tableCells(lines[it]) }
        val rows = raw.map { pad(it, width) }.toMutableList()
        val live = streaming && (end until lines.size).all { lines[it].isBlank() }
        var typing: Pair<Int, Int>? = null
        if (live && rows.isNotEmpty()) {
            val lastLine = lines[end - 1].trim()
            val open = end - 1 == lines.size - 1 && (!lastLine.endsWith("|") || lastLine.endsWith("\\|"))
            val last = rows.last()
            if (last.all { it.isBlank() } || (open && separatorTyping.matches(lastLine))) {
                rows.removeAt(rows.size - 1)
            } else if (open) {
                val n = raw.last().size
                if (n in 1..width) typing = (rows.size - 1) to (n - 1)
            }
        }
        val marks = sep.map { cell ->
            when {
                cell.length > 1 && cell.startsWith(":") && cell.endsWith(":") -> ColumnAlign.Center
                cell.endsWith(":") -> ColumnAlign.Right
                cell.startsWith(":") -> ColumnAlign.Left
                else -> null
            }
        }
        val numeric = List(width) { c ->
            var any = false
            var all = true
            rows.forEachIndexed { r, row ->
                if (isDividerRow(row)) return@forEachIndexed
                if (typing != null && typing.first == r && typing.second == c) return@forEachIndexed
                val cell = row[c]
                if (isQuantity(cell)) any = true else if (!isBlankCell(cell)) all = false
            }
            any && all
        }
        val source = (start until end).joinToString("\n") { lines[it].trim() }
        return TableFound(ReplyTable(header, marks, numeric, rows, source, live = live), end)
    }
    if (!streaming || !first.startsWith("|")) return null
    val after = (start + 1 until lines.size)
    val restBlank = after.all { lines[it].isBlank() }
    val typingSeparator = next != null && separatorTyping.matches(next.trim()) &&
        (start + 2 until lines.size).all { lines[it].isBlank() }
    if (!restBlank && !typingSeparator) return null
    val source = (start until lines.size).joinToString("\n") { lines[it].trim() }
    if (header.all { it.isBlank() }) return TableFound(null, lines.size)
    val table = ReplyTable(
        header = header,
        marks = List(width) { null },
        numeric = List(width) { false },
        rows = emptyList(),
        source = source,
        live = true,
        headerOpen = restBlank,
    )
    return TableFound(table, lines.size)
}

/** A row's cells. */
fun tableCells(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
    val cells = ArrayList<String>()
    val cur = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '\\' && i + 1 < s.length && s[i + 1] == '|' -> { cur.append('|'); i += 2 }
            c == '`' -> {
                var n = 0
                while (i + n < s.length && s[i + n] == '`') n++
                val close = closingRun(s, i + n, n)
                if (close < 0) {
                    cur.append(s, i, i + n); i += n
                } else {
                    cur.append(s.substring(i, close + n).replace("\\|", "|"))
                    i = close + n
                }
            }
            c == '|' -> { cells += cur.toString().trim(); cur.clear(); i++ }
            else -> { cur.append(c); i++ }
        }
    }
    cells += cur.toString().trim()
    return cells
}

/** Index of the next run of exactly [n] backticks at or after [from], or -1. */
internal fun closingRun(s: String, from: Int, n: Int): Int {
    var j = from
    while (j < s.length) {
        if (s[j] == '`') {
            var m = 0
            while (j + m < s.length && s[j + m] == '`') m++
            if (m == n) return j
            j += m
        } else j++
    }
    return -1
}

private val dividerCell = Regex("^:?-{3,}:?$")

fun isDividerRow(row: List<String>): Boolean =
    row.any { it.isNotEmpty() } && row.all { it.isEmpty() || dividerCell.matches(it) }

private val brTag = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val linkOrImage = Regex("!?\\[([^\\]\\n]*)]\\([^)\\s]*\\)")
private val spaces = Regex("\\s+")

/** Inline marks taken off, for screen readers. */
fun plainText(md: String): String {
    var s = brTag.replace(md, " ")
    s = linkOrImage.replace(s) { it.groupValues[1] }
    s = s.replace("**", "").replace("~~", "").replace("`", "").replace("\\|", "|")
    return spaces.replace(s, " ").trim()
}

private const val SIGN = "(?:[~≈<>≤≥±+\\-−]\\s?)?"
private const val CUR = "[$€£¥₽]?"
private const val NUM = "\\d(?:[\\d,.:]|[ \\u00A0\\u202F]\\d{3}(?!\\d))*"
private const val UNIT = "(?:\\s?%|\\s?(?!ago(?!\\p{L}))[\\p{L}×]{1,3}(?!\\p{L}))?"
private const val WORD = "(?: (?!ago(?!\\p{L}))\\p{L}{1,12}(?!\\p{L}))?"
private const val SECOND = "(?:\\s?/\\s?$CUR$NUM$UNIT$CUR)?"
private const val BRACKET = "(?:\\s?[(\\[][+\\-−]?\\d[^()\\[\\]]{0,16}[)\\]])?"
private val quantity = Regex("^$SIGN$CUR$NUM$UNIT$CUR$WORD$SECOND$BRACKET$")

fun isQuantity(cell: String): Boolean {
    if (cell.contains('`')) return false
    val p = plainText(cell)
    return p.isNotEmpty() && quantity.matches(p)
}

private val placeholder = Regex("^[-–—?…·]+$")

fun isBlankCell(cell: String): Boolean {
    val p = plainText(cell)
    if (p.isEmpty()) return true
    if (cell.contains('`')) return false
    return placeholder.matches(p) || p.equals("n/a", true) || p.equals("na", true)
}

/** A cell's Markdown for drawing: <br> as line breaks (not in code); while typing, an unpaired last mark dropped. */
fun cellMarkdown(md: String, typing: Boolean = false): String {
    val out = StringBuilder()
    var i = 0
    while (i < md.length) {
        if (md[i] == '`') {
            var n = 0
            while (i + n < md.length && md[i + n] == '`') n++
            val close = closingRun(md, i + n, n)
            if (close >= 0) {
                out.append(md, i, close + n); i = close + n
            } else {
                out.append(md, i, i + n); i += n
            }
            continue
        }
        val m = brTag.matchAt(md, i)
        if (m != null) {
            out.append('\n'); i = m.range.last + 1; continue
        }
        out.append(md[i]); i++
    }
    var s = out.toString()
    if (typing) {
        val bolds = Regex("\\*\\*").findAll(s).toList()
        if (bolds.size % 2 == 1) {
            val last = bolds.last().range.first
            s = s.removeRange(last, last + 2)
        }
        if (s.count { it == '`' } % 2 == 1) {
            val last = s.lastIndexOf('`')
            s = s.removeRange(last, last + 1)
        }
    }
    return s
}
