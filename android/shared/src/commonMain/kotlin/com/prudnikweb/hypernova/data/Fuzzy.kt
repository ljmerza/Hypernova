// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/**
 * Picking one entry out of many by typing a few of its letters.
 *
 * Scores come in five kinds, each band strictly above the one below it:
 *
 * | kind | match                                  | score                         |
 * |------|----------------------------------------|-------------------------------|
 * | 1    | the whole text is the word             | 4000                          |
 * | 2    | the text starts with the word          | 3000 + 100 − min(left, 100)   |
 * | 3    | found at the start of a word inside    | 2000 + 100 − min(at, 100)     |
 * | 4    | found anywhere inside                  | 1000 + 100 − min(at, 100)     |
 * | 5    | only its letters, in order             | 1 .. 901                      |
 *
 * Kinds 1 to 4 are at or above [STRONG] (1000); kind 5 is always below it.
 */
object Fuzzy {
    /** Kinds 1 to 4 (a word found as itself) score at or above this; kind 5 below it. */
    const val STRONG: Int = 1000

    private const val CAP = 100
    private const val EXACT = 4 * STRONG
    private const val PREFIX = 3 * STRONG
    private const val WORD_START = 2 * STRONG
    private const val INSIDE = STRONG

    // Kind 5's parts; their sum plus one stays below STRONG.
    private const val SPREAD_PART = 500
    private const val NEIGHBOUR_PART = 200
    private const val START_PART = 200

    private const val SEPARATORS = " -_./:~"

    /** The query trimmed, in lower case, split on runs of whitespace, without empty pieces. */
    fun words(query: String): List<String> =
        lower(query.trim()).split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** How well one query word [w] matches [text], higher is better; null when its letters aren't all in the text in order. */
    fun word(w: String, text: String): Int? {
        if (w.isEmpty()) return null
        val q = lower(w)
        val t = lower(text)
        if (t == q) return EXACT
        if (t.startsWith(q)) return PREFIX + CAP - minOf(t.length - q.length, CAP)
        var at = t.indexOf(q, 1)
        val firstInside = at
        while (at >= 0) {
            if (startsWord(text, at)) return WORD_START + CAP - minOf(at, CAP)
            at = t.indexOf(q, at + 1)
        }
        if (firstInside >= 0) return INSIDE + CAP - minOf(firstInside, CAP)
        return letters(q, t, text)
    }

    /** Kind 5: each letter as early as it can be; less skipped text, neighbouring letters and word starts score higher. */
    private fun letters(q: String, t: String, text: String): Int? {
        val n = q.length
        var from = 0
        var prev = -1
        var skipped = 0L
        var neighbours = 0
        var starts = 0
        for (i in 0 until n) {
            val p = t.indexOf(q[i], from)
            if (p < 0) return null
            if (prev >= 0) {
                if (p == prev + 1) neighbours++ else skipped += (p - prev - 1)
            }
            if (startsWord(text, p)) starts++
            prev = p
            from = p + 1
        }
        val spread = (SPREAD_PART.toLong() * n / (n + skipped)).toInt()
        val near = if (n > 1) NEIGHBOUR_PART * neighbours / (n - 1) else 0
        val begun = START_PART * starts / n
        return 1 + spread + near + begun
    }

    /** Whether a word starts at [i] in [text], judged on the text as it is (before case is set aside). */
    private fun startsWord(text: String, i: Int): Boolean {
        if (i == 0) return true
        val before = text[i - 1]
        if (before.isWhitespace() || before in SEPARATORS) return true
        return text[i].isUpperCase() && before.isLowerCase()
    }

    /** Lower case one character at a time, so positions in the result are positions in the original. */
    private fun lower(s: String): String {
        val b = StringBuilder(s.length)
        for (c in s) b.append(c.lowercaseChar())
        return b.toString()
    }

    /** 0 for a query with no words; null when any word misses; otherwise the sum of its words' scores. */
    fun score(query: String, text: String): Int? {
        var sum = 0
        for (w in words(query)) sum += word(w, text) ?: return null
        return sum
    }

    /** The candidates to list, in the order given: only those at or above [STRONG] when there are any, otherwise all. */
    fun <T> keepStrong(scored: List<Pair<T, Int>>): List<T> {
        val strong = scored.filter { it.second >= STRONG }
        return (if (strong.isNotEmpty()) strong else scored).map { it.first }
    }
}
