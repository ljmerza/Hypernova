package com.prudnikweb.hypernova.data

/**
 * The first line of prose in [text] with its Markdown marks taken off, or null when there is
 * nothing to read. A reply that is only a table (or was cut short inside one) reads as that
 * table's header, its cells joined with ", ".
 */
fun readableLine(text: String): String? = ReadableLineReader.read(text)

private object ReadableLineReader {

    fun read(text: String): String? {
        val lines = splitLines(text)
        val n = lines.size
        // Index of the last non-blank line, for the "everything after is blank" test.
        var lastNonBlank = -1
        for (k in n - 1 downTo 0) {
            if (lines[k].isNotEmpty()) { lastNonBlank = k; break }
        }

        var header: String? = null
        var tableSeen = false
        var inFence = false
        var i = 0
        while (i < n) {
            val line = lines[i]
            if (inFence) {
                if (line.startsWith(FENCE)) inFence = false
                i++; continue
            }
            if (line.startsWith(FENCE)) { inFence = true; i++; continue }
            if (line.isEmpty() || isRule(line) || isSeparatorRow(line)) { i++; continue }

            if (line.indexOf('|') >= 0 && i + 1 < n) {
                val next = lines[i + 1]
                val nextIsSeparator = next.isNotEmpty() && isSeparatorRow(next)
                val nextIsPartial = next.isNotEmpty() && (nextIsSeparator || isPartialSeparator(next))
                if (nextIsPartial) {
                    val cells = splitCells(line)
                    val whole = nextIsSeparator &&
                        countCells(next) == cells.size &&
                        (next.indexOf('|') >= 0 || cells.size > 1)
                    val arriving = !whole && line.startsWith("|") && lastNonBlank <= i + 1
                    if (whole || arriving) {
                        if (!tableSeen) {
                            val h = headerOf(cells)
                            if (h != null) { header = h; tableSeen = true }
                        }
                        if (arriving) return header
                        var j = i + 2
                        while (j < n) {
                            val body = lines[j]
                            if (body.isEmpty() || body.indexOf('|') < 0 || body.startsWith(FENCE)) break
                            j++
                        }
                        i = j
                        continue
                    }
                }
            }

            if (line.startsWith("|")) { i++; continue }

            val readable = inline(stripPrefixes(line))
            if (readable.isNotEmpty()) return readable
            i++
        }
        return header
    }

    private const val FENCE = "```"

    // ---- lines ----

    /** Splits at `\n`, `\r\n` or `\r`; each line has its surrounding whitespace removed. */
    private fun splitLines(text: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var k = 0
        val len = text.length
        while (k < len) {
            val c = text[k]
            if (c == '\n' || c == '\r') {
                out.add(text.substring(start, k).trim())
                if (c == '\r' && k + 1 < len && text[k + 1] == '\n') k++
                start = k + 1
            }
            k++
        }
        out.add(text.substring(start).trim())
        return out
    }

    private fun isSpaceOrTab(c: Char) = c == ' ' || c == '\t'

    /** Three or more of the same `-`, `*` or `_`, each optionally followed by spaces or tabs. */
    private fun isRule(line: String): Boolean {
        if (line.isEmpty()) return false
        val mark = line[0]
        if (mark != '-' && mark != '*' && mark != '_') return false
        var count = 0
        for (c in line) {
            when {
                c == mark -> count++
                isSpaceOrTab(c) -> {}
                else -> return false
            }
        }
        return count >= 3
    }

    /** The parts of a row once one leading and one trailing `|` are dropped (no escapes). */
    private fun rawParts(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|")) s = s.substring(0, s.length - 1)
        return s.split('|')
    }

    /** One or more cells of dashes, each optionally with a colon at either end. */
    private fun isSeparatorRow(line: String): Boolean {
        for (c in line) if (c != '|' && c != '-' && c != ':' && !isSpaceOrTab(c)) return false
        return rawParts(line).all { isSeparatorCell(it.trim(' ', '\t')) }
    }

    private fun isSeparatorCell(cell: String): Boolean {
        var a = 0
        var b = cell.length
        if (a < b && cell[a] == ':') a++
        if (b > a && cell[b - 1] == ':') b--
        if (a >= b) return false
        for (k in a until b) if (cell[k] != '-') return false
        return true
    }

    private fun countCells(separator: String): Int = rawParts(separator).size

    /**
     * A separator still being typed: only `|`, `-`, `:` and spaces, every cell between pipes
     * being spaces, at most one colon, dashes (maybe none), at most one colon, spaces.
     */
    private fun isPartialSeparator(line: String): Boolean {
        for (c in line) if (c != '|' && c != '-' && c != ':' && !isSpaceOrTab(c)) return false
        for (part in line.split('|')) {
            val cell = part.trim(' ', '\t')
            var a = 0
            var b = cell.length
            if (a < b && cell[a] == ':') a++
            if (b > a && cell[b - 1] == ':') b--
            for (k in a until b) if (cell[k] != '-') return false
        }
        return true
    }

    // ---- cells ----

    private fun splitCells(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        val len = s.length
        var k = 0
        while (k < len) {
            val c = s[k]
            when {
                c == '\\' && k + 1 < len && s[k + 1] == '|' -> { cur.append('|'); k += 2 }
                c == '`' -> {
                    val runEnd = runEnd(s, k)
                    val runLen = runEnd - k
                    val close = closingRun(s, runEnd, runLen)
                    if (close < 0) {
                        cur.append(s, k, runEnd)
                        k = runEnd
                    } else {
                        val spanEnd = close + runLen
                        cur.append(s.substring(k, spanEnd).replace("\\|", "|"))
                        k = spanEnd
                    }
                }
                c == '|' -> { cells.add(cur.toString().trim()); cur.setLength(0); k++ }
                else -> { cur.append(c); k++ }
            }
        }
        cells.add(cur.toString().trim())
        return cells
    }

    private fun runEnd(s: String, from: Int): Int {
        var e = from
        while (e < s.length && s[e] == '`') e++
        return e
    }

    /** Start of the next run of exactly [runLen] backticks at or after [from], or -1. */
    private fun closingRun(s: String, from: Int, runLen: Int): Int {
        var k = s.indexOf('`', from)
        while (k >= 0) {
            val e = runEnd(s, k)
            if (e - k == runLen) return k
            k = s.indexOf('`', e)
        }
        return -1
    }

    private fun headerOf(cells: List<String>): String? {
        val parts = cells.map { inline(it) }.filter { it.isNotEmpty() }
        return if (parts.isEmpty()) null else parts.joinToString(", ")
    }

    // ---- marks ----

    private val HEADING = Regex("^#{1,6}\\s+")
    private val QUOTE = Regex("^>\\s?")
    private val BULLET = Regex("^[-*+]\\s+(?:\\[[ xX]\\]\\s+)?")
    private val NUMBERED = Regex("^\\d+[.)]\\s+")
    private val PREFIXES = listOf(HEADING, QUOTE, BULLET, NUMBERED)
    private val BREAK = Regex("<br[ \\t]*/?>", RegexOption.IGNORE_CASE)

    private fun stripPrefixes(line: String): String {
        var s = line
        while (true) {
            var removed = false
            for (p in PREFIXES) {
                val m = p.find(s) ?: continue
                if (m.value.isEmpty()) continue
                s = s.substring(m.value.length)
                removed = true
                break
            }
            if (!removed) return s
        }
    }

    private fun inline(text: String): String {
        var s = BREAK.replace(text, " ")
        s = links(s)
        s = s.replace("**", "").replace("~~", "").replace("`", "")
        s = s.replace("\\|", "|")
        return collapseWhitespace(s)
    }

    /** `[text](address)` and `![text](address)` become their text. Linear time. */
    private fun links(s: String): String {
        if (s.indexOf('[') < 0) return s
        val out = StringBuilder(s.length)
        val len = s.length
        var k = 0
        while (k < len) {
            val c = s[k]
            val open = when {
                c == '[' -> k
                c == '!' && k + 1 < len && s[k + 1] == '[' -> k + 1
                else -> -1
            }
            if (open < 0) { out.append(c); k++; continue }
            val close = s.indexOf(']', open + 1)
            if (close < 0) { out.append(s, k, len); break }
            if (close + 1 < len && s[close + 1] == '(') {
                val paren = s.indexOf(')', close + 2)
                if (paren < 0) { out.append(s, k, len); break }
                out.append(s, open + 1, close)
                k = paren + 1
            } else {
                // Every '[' up to `close` shares this `]`, so none of them starts a link.
                out.append(s, k, close + 1)
                k = close + 1
            }
        }
        return out.toString()
    }

    private fun collapseWhitespace(s: String): String {
        val out = StringBuilder(s.length)
        var pendingSpace = false
        for (c in s) {
            if (c.isWhitespace()) {
                pendingSpace = true
            } else {
                if (pendingSpace && out.isNotEmpty()) out.append(' ')
                pendingSpace = false
                out.append(c)
            }
        }
        return out.toString()
    }
}
