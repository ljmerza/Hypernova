package com.prudnikweb.hypernova.widget

/** Builds failure lines: one line each, no line breaks, never much longer than [MAX_LINE]. */
internal object SecretsCheckReport {
    const val SNIPPET = 60
    const val MAX_LINE = 300

    fun mismatch(kind: String, note: String, input: String, got: String, want: String): String {
        val diff = firstDifference(got, want)
        val from = if (maxOf(got.length, want.length) > SNIPPET) maxOf(0, diff - 15) else 0
        val at = if (from > 0) " (from char $from)" else ""
        return cap(
            "${head(kind, note)}: in ${clip(input)} got ${clip(got, from)} want ${clip(want, from)}$at",
        )
    }

    fun leak(kind: String, note: String, input: String, got: String, why: String): String {
        // Show the end of what came out: that's where a leak at the cut sits.
        val from = maxOf(0, got.length - SNIPPET)
        return cap("${head(kind, note)}: $why; in ${clip(input)} got ${clip(got, from)} (${got.length} chars)")
    }

    fun slow(kind: String, note: String, input: String, ms: Long, budgetMs: Long): String =
        cap("${head(kind, note)}: took $ms ms > $budgetMs ms; in ${clip(input)} (${input.length} chars)")

    fun threw(kind: String, note: String, input: String?, t: Throwable): String {
        val name = t.javaClass.name
        val message = try {
            t.message
        } catch (_: Throwable) {
            null
        }
        val what = if (message.isNullOrEmpty()) name else "$name: ${clip(message, 0, 80)}"
        val shownInput = if (input == null) "" else "; in ${clip(input)}"
        return cap("${head(kind, note)}: threw $what$shownInput")
    }

    /**
     * [s] from [from], quoted, with line breaks and other control characters escaped, at most
     * about [max] characters; `…` marks text left out at either end.
     */
    fun clip(s: String, from: Int = 0, max: Int = SNIPPET): String {
        val out = StringBuilder("\"")
        if (from > 0) out.append('…')
        var i = from.coerceIn(0, s.length)
        var used = 0
        while (i < s.length && used < max) {
            val e = escape(s[i])
            out.append(e)
            used += e.length
            i++
        }
        out.append('"')
        if (i < s.length) out.append("…(+").append(s.length - i).append(')')
        return out.toString()
    }

    /** Never longer than [MAX_LINE], never more than one line. */
    fun cap(line: String): String {
        val one = if (line.any { isBreak(it) }) buildString { line.forEach { append(escape(it)) } } else line
        return if (one.length <= MAX_LINE) one else one.take(MAX_LINE - 1) + "…"
    }

    private fun head(kind: String, note: String) = if (note.isEmpty()) kind else "$kind [$note]"

    private fun firstDifference(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        for (i in 0 until n) if (a[i] != b[i]) return i
        return n
    }

    private fun isBreak(c: Char) = c < ' ' || c == '\u007F' || c == '\u0085' || c == '\u2028' || c == '\u2029'

    private fun escape(c: Char): String = when {
        c == '\n' -> "\\n"
        c == '\r' -> "\\r"
        c == '\t' -> "\\t"
        c == '\\' -> "\\\\"
        c == '"' -> "\\\""
        isBreak(c) -> "\\u" + c.code.toString(16).padStart(4, '0')
        else -> c.toString()
    }
}
