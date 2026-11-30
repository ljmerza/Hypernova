package com.prudnikweb.hypernova.data

/**
 * The one rule for answering an ask away from its chat (a notification's Allow, the widget's, the desktop
 * card's): Allow is offered only beside the whole command, shown exactly as it will run.
 *
 * - [detail] says what an ask is about and whether that text is all of it ("whole").
 * - [exactText] accepts a text only when it can be shown exactly: not empty, not too long, nothing masked
 *   or cut by [Secrets.shown], and no character that hides, reorders or draws over its neighbours.
 * - [answerable] puts the two together, for tool asks only.
 */
object AllowRule {
    const val DETAIL_MAX = 400

    /**
     * The exact text to show beside an Allow button for [a], or null when Allow must not be offered
     * (Deny and Open instead). Only a tool's ask whose [detail] is whole, trimmed, and passing [exactText].
     */
    fun answerable(a: PermitRecord, max: Int = DETAIL_MAX): String? {
        if (a.category != "call") return null
        val (text, whole) = detail(a)
        if (!whole) return null
        return exactText(text.trim(), max)
    }

    /** [text] itself when it can be allowed exactly as it shows; otherwise null. */
    fun exactText(text: String, max: Int = DETAIL_MAX): String? {
        if (text.isEmpty() || text.length > max) return null
        if (!allCharactersShown(text)) return null
        if (Secrets.shown(text, command = true) != text) return null
        return text
    }

    /** What [a] is about, and whether that text is exactly what the tool will act on. */
    fun detail(a: PermitRecord): Pair<String, Boolean> {
        if (a.category == "inquiry" && a.inquiries.isNotEmpty()) return a.inquiries[0].inquiry to false
        if (a.category == "proposal") planHeadline(a.proposal)?.let { return it to false }
        if (a.category == "call") toolDetail(a)?.let { return it }
        a.toolArgs["command"]?.let { return it to false }
        val prefix = a.function + ": "
        val summary = if (a.gist.startsWith(prefix)) a.gist.substring(prefix.length) else a.gist
        return summary to false
    }

    /** [s] on one line: every run of whitespace becomes one space, surrounding whitespace removed. */
    fun oneLine(s: String): String {
        val out = StringBuilder(s.length)
        var pendingSpace = false
        for (c in s) {
            if (c.isWhitespace()) {
                pendingSpace = out.isNotEmpty()
            } else {
                if (pendingSpace) out.append(' ')
                pendingSpace = false
                out.append(c)
            }
        }
        return out.toString()
    }

    // ---- detail's rows ----

    /** The first line of [plan] with text once trimmed and stripped of leading `#` and spaces. */
    private fun planHeadline(plan: String?): String? {
        if (plan == null) return null
        for (line in plan.lines()) {
            val cleaned = line.trim().trimStart { it == '#' || it == ' ' }
            if (cleaned.isNotEmpty()) return cleaned
        }
        return null
    }

    /** The rows for the tools whose input is one exact thing; null when none applies. */
    private fun toolDetail(a: PermitRecord): Pair<String, Boolean>? {
        val input = a.toolArgs
        fun nonBlank(key: String): String? = input[key]?.takeIf { it.isNotBlank() }
        when (a.function) {
            "Bash" -> nonBlank("command")?.let { return it to true }
            "Read" -> nonBlank("file_path")?.let { return it to true }
            "Glob" -> input["pattern"]?.let { pattern ->
                val path = input["path"]
                val text = if (path != null) "$pattern in $path" else pattern
                // Whole only when neither the pattern nor a given path is blank (see NOTES.md).
                val whole = pattern.isNotBlank() && (path == null || path.isNotBlank())
                return text to whole
            }
            "Grep" -> input["pattern"]?.let { pattern ->
                val path = input["path"]
                val text = "“" + pattern + "”" + (if (path != null) " in $path" else "")
                return text to true
            }
            "WebFetch" -> nonBlank("url")?.let { return it to true }
            "WebSearch" -> nonBlank("query")?.let { return it to true }
        }
        return null
    }

    // ---- characters ----

    /** Every code point of [text] is one that shows as itself (see [shownCodePoint]). */
    private fun allCharactersShown(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            // A lone surrogate comes back as itself, and its type is SURROGATE.
            val cp = text.codePointAt(i)
            if (!shownCodePoint(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun shownCodePoint(cp: Int): Boolean {
        if (cp == '\n'.code) return true
        when (Character.getType(cp)) {
            Character.CONTROL.toInt(),
            Character.FORMAT.toInt(),
            Character.LINE_SEPARATOR.toInt(),
            Character.PARAGRAPH_SEPARATOR.toInt(),
            Character.NON_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.PRIVATE_USE.toInt(),
            Character.UNASSIGNED.toInt(),
            Character.SURROGATE.toInt(),
            -> return false
        }
        when (Character.getDirectionality(cp)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
            -> return false
        }
        // Hangul fillers: filed as letters, drawn as nothing.
        if (cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0) return false
        return true
    }
}

/**
 * The credential masker: hides token-like text behind `•••`. [mask] treats its text as prose, [command]
 * (and [maskCommand], the same) as a command line. Five rules run in order, each over the whole output of
 * the one before; each is a hand-written left-to-right scanner with bounded look-ahead, so the whole
 * thing is linear in the text and never recurses.
 */
object Secrets {
    const val WINDOW = AllowRule.DETAIL_MAX + 200

    /** Raw characters masked past [WINDOW], then dropped unless the text ends in them. */
    private const val TAIL = 420
    private const val MASK = "•••"

    /** What the home screen shows of [s]: masked first, then cut to at most [WINDOW] characters. */
    fun shown(s: String, command: Boolean): String {
        val slice = WINDOW + TAIL
        val longer = s.length > slice
        val raw = if (longer) s.substring(0, slice) else s
        val m = if (command) command(raw) else mask(raw)
        val keep = if (longer) (m.length - TAIL).coerceIn(0, WINDOW) else minOf(m.length, WINDOW)
        if (keep == m.length) return m
        val kept = m.substring(0, keep)
        var ws = keep - 1
        while (ws >= 0 && !kept[ws].isWhitespace()) ws--
        return if (ws >= 0 && ws >= keep / 2) kept.substring(0, ws) else kept
    }

    /** [s] masked as prose. */
    fun mask(s: String): String = all(s, false)

    /** [s] masked as a command line (same as [command]). */
    fun maskCommand(s: String): String = all(s, true)

    /** [s] masked as a command line. */
    fun command(s: String): String = all(s, true)

    private fun all(s: String, command: Boolean): String {
        var t = knownKeys(s)
        t = addressPasswords(t)
        t = curlCredentials(t)
        t = keyValues(t, command)
        t = longRuns(t)
        return t
    }

    // ---- shared character classes (ASCII only, except whitespace) ----

    private fun letter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
    private fun digit(c: Char) = c in '0'..'9'
    private fun alnum(c: Char) = letter(c) || digit(c)
    private fun wordChar(c: Char) = alnum(c) || c == '_'
    private fun ws(c: Char) = c.isWhitespace()

    /** No ASCII letter, digit or `_` right before [i]. */
    private fun wordStart(s: String, i: Int) = i == 0 || !wordChar(s[i - 1])

    /** No ASCII letter, digit or `_` at [i] (the character after a word ending before [i]). */
    private fun wordEnd(s: String, i: Int) = i >= s.length || !wordChar(s[i])

    /** The end of the run of characters matching [ok] starting at [from]. */
    private inline fun runEnd(s: String, from: Int, ok: (Char) -> Boolean): Int {
        var j = from
        while (j < s.length && ok(s[j])) j++
        return j
    }

    /** How many whitespace characters start at [from], counting at most [cap]. */
    private fun wsRun(s: String, from: Int, cap: Int): Int {
        var j = from
        while (j < s.length && j - from < cap && ws(s[j])) j++
        return j - from
    }

    /** Builds an output from replacements given left to right; null until the first one. */
    private class Edits(private val s: String) {
        private var out: StringBuilder? = null
        private var last = 0

        fun replace(from: Int, to: Int, with: String) {
            val b = out ?: StringBuilder(s.length).also { out = it }
            b.append(s, last, from).append(with)
            last = to
        }

        fun result(): String {
            val b = out ?: return s
            b.append(s, last, s.length)
            return b.toString()
        }
    }

    // ---- rule 1: known key shapes ----

    private fun knownKeys(s: String): String {
        val e = Edits(s)
        var i = 0
        while (i < s.length) {
            if (wordStart(s, i)) {
                val end = keyShapeEnd(s, i)
                if (end > i) {
                    e.replace(i, end, MASK)
                    i = end
                    continue
                }
            }
            i++
        }
        return e.result()
    }

    /**
     * The end of a known key shape starting at [i], or -1. Every failed attempt reads at most a bounded
     * number of characters past its prefix, except the digit run, which only starts at a word start and so
     * is read once; a match is consumed. Linear.
     */
    private fun keyShapeEnd(s: String, i: Int): Int {
        val n = s.length
        val c = s[i]
        fun atLeast(from: Int, min: Int, ok: (Char) -> Boolean): Int {
            val end = runEnd(s, from, ok)
            return if (end - from >= min) end else -1
        }
        val key = { ch: Char -> alnum(ch) || ch == '_' || ch == '-' }
        when {
            digit(c) -> {
                val d = runEnd(s, i) { digit(it) }
                if (d - i >= 6 && d < n && s[d] == ':') return atLeast(d + 1, 30, key)
            }
            s.startsWith("sk-", i) -> return atLeast(i + 3, 20, key)
            s.startsWith("github_pat_", i) -> return atLeast(i + 11, 20) { wordChar(it) }
            s.startsWith("gh", i) && i + 3 < n && s[i + 2] in "pousr" && s[i + 3] == '_' ->
                return atLeast(i + 4, 20) { alnum(it) }
            s.startsWith("xox", i) && i + 4 < n && s[i + 3] in "abeprs" && s[i + 4] == '-' ->
                return atLeast(i + 5, 10) { alnum(it) || it == '-' }
            s.startsWith("AKIA", i) || s.startsWith("ASIA", i) -> {
                val end = i + 20
                if (end > n) return -1
                for (j in i + 4 until end) if (!(s[j] in 'A'..'Z' || digit(s[j]))) return -1
                return if (wordEnd(s, end)) end else -1
            }
        }
        return -1
    }

    // ---- rule 2: a password in an address ----

    private fun addressPasswords(s: String): String {
        val n = s.length
        val e = Edits(s)
        var i = s.indexOf("://")
        while (i >= 0) {
            var next = i + 1
            val u = i + 3
            // Each read stops after 201 characters: at most about 400 per "://".
            var j = u
            while (j < n && j - u <= 200 && userChar(s[j])) j++
            if (j > u && j - u <= 200 && j < n && s[j] == ':') {
                val p = j + 1
                var k = p
                while (k < n && k - p <= 200 && passwordChar(s[k])) k++
                if (k > p && k - p <= 200 && k < n && s[k] == '@') {
                    e.replace(i, k + 1, "://$MASK@")
                    next = k + 1
                }
            }
            i = s.indexOf("://", next)
        }
        return e.result()
    }

    private fun userChar(c: Char) = !(c == '/' || ws(c) || c == ':' || c == '@' || c == '"' || c == '\'')
    private fun passwordChar(c: Char) = !(c == '@' || ws(c) || c == '"' || c == '\'')

    // ---- rule 3: curl's and wget's credentials ----

    private const val COMMAND_PIECES = 600
    private const val COMMAND_QUOTE = 600
    private const val VALUE_PIECES = 100
    private const val VALUE_QUOTE = 200
    private const val CLUSTER = "sSfLkvigGIjJlnNOpqRaBZM#0123456789"

    private fun curlCredentials(s: String): String {
        val n = s.length
        val e = Edits(s)
        var i = 0
        while (i + 4 <= n) {
            val c = s[i]
            if ((c == 'c' && s.startsWith("curl", i) || c == 'w' && s.startsWith("wget", i)) &&
                wordStart(s, i) && wordEnd(s, i + 4)
            ) {
                val from = i + 4
                val end = commandEnd(s, from)
                maskFlags(s, from, end, e)
                // Commands don't overlap: the next search starts after this one.
                i = maxOf(end, from)
                continue
            }
            i++
        }
        return e.result()
    }

    /**
     * Where the command whose text starts at [from] ends: at `;`, `&`, `|` or a line break outside a
     * string or escape, at a backslash with nothing after it, or after [COMMAND_PIECES] pieces. Each piece
     * is read in at most [COMMAND_QUOTE] + 1 characters.
     */
    private fun commandEnd(s: String, from: Int): Int {
        val n = s.length
        var j = from
        var pieces = 0
        while (j < n && pieces < COMMAND_PIECES) {
            when (s[j]) {
                ';', '&', '|', '\n' -> return j
                '"', '\'' -> {
                    val close = quoteClose(s, j, COMMAND_QUOTE)
                    j = if (close >= 0) close + 1 else j + 1
                }
                '\\' -> {
                    if (j + 1 >= n) return j
                    j += 2
                }
                else -> j++
            }
            pieces++
        }
        return j
    }

    /**
     * The index of the quote closing the string opened at [open] (`"` with backslash escapes inside, or
     * `'` without), when it is at most [limit] characters after [open]; otherwise -1.
     */
    private fun quoteClose(s: String, open: Int, limit: Int): Int {
        val q = s[open]
        val last = minOf(s.length - 1, open + limit)
        var k = open + 1
        while (k <= last) {
            val c = s[k]
            if (c == q) return k
            k += if (q == '"' && c == '\\') 2 else 1
        }
        return -1
    }

    /** Masks the value of every credential flag found in [from, end), left to right. */
    private fun maskFlags(s: String, from: Int, end: Int, e: Edits) {
        var p = from
        while (p < end) {
            if (s[p] == '-' && p > 0 && ws(s[p - 1])) {
                val vs = flagValueStart(s, p)
                if (vs in (p + 1) until end) {
                    val ve = shellWordEnd(s, vs)
                    if (ve > vs) {
                        e.replace(vs, ve, MASK)
                        p = ve
                        continue
                    }
                }
            }
            p++
        }
    }

    /** Where a credential flag starting at [p] (a `-`) leaves off and its value begins, or -1. */
    private fun flagValueStart(s: String, p: Int): Int {
        val n = s.length
        if (p + 1 < n && s[p + 1] == '-') {
            for (name in LONG_FLAGS) {
                if (!s.startsWith(name, p + 2)) continue
                val q = p + 2 + name.length
                if (q < n && s[q] == '=') return q + 1
                val w = wsRun(s, q, 9)
                return if (w in 1..8) q + w else -1
            }
            return -1
        }
        var q = p + 1
        while (q < n && q - (p + 1) <= 6 && s[q] in CLUSTER) q++
        if (q - (p + 1) > 6 || q >= n || (s[q] != 'u' && s[q] != 'U')) return -1
        q++
        val w = wsRun(s, q, 9)
        return if (w <= 8) q + w else -1
    }

    private val LONG_FLAGS = arrayOf("user", "proxy-user", "oauth2-bearer")

    /** The end of one shell word starting at [vs] (1 to [VALUE_PIECES] pieces), or [vs] when there's none. */
    private fun shellWordEnd(s: String, vs: Int): Int {
        val n = s.length
        var j = vs
        var pieces = 0
        while (j < n && pieces < VALUE_PIECES) {
            val c = s[j]
            when {
                c == '"' || c == '\'' -> {
                    val close = quoteClose(s, j, VALUE_QUOTE)
                    if (close < 0) return j
                    j = close + 1
                }
                c == '\\' -> {
                    if (j + 1 >= n || s[j + 1] == '\n') return j
                    j += 2
                }
                ws(c) || c == ';' || c == '&' || c == '|' -> return j
                else -> j++
            }
            pieces++
        }
        return j
    }

    // ---- rule 4: a value after a key's name ----

    private const val AROUND = 40
    private const val VALUE_MAX = 400
    private const val NAME_MAX = AROUND + 13 + AROUND // the longest key word is AUTHORIZATION

    private val KEY_WORDS = arrayOf("token", "secret", "password", "passwd", "apikey", "api_key", "api-key", "authorization")
    private val FLAG_NAMES = arrayOf("--token", "--password", "--api-key", "--secret", "--http-password", "--proxy-password")
    private val SCHEMES = arrayOf("bearer", "basic", "token", "bot", "digest", "oauth", "apikey")

    private const val WORD = 0
    private const val FLAG = 1
    private const val BEARER = 2

    private fun nameChar(c: Char) = wordChar(c) || c == '-'
    private fun tokenChar(c: Char) = alnum(c) || c == '.' || c == '_' || c == '~' || c == '+' || c == '/' || c == '=' || c == '-'
    private fun curlyQuote(c: Char) = c == '“' || c == '”' || c == '‘' || c == '’'
    private fun valueChar(c: Char) = !(ws(c) || c == '"' || c == '\'' || curlyQuote(c))
    private fun endPunct(c: Char) = c in ".,;:!?)]}>"

    private fun at(s: String, i: Int, word: String) = s.regionMatches(i, word, 0, word.length, ignoreCase = true)

    /** One match of rule 4: what's hidden, [vs] until [hideEnd], and where the search goes on, [end]. */
    private class KeyMatch(val vs: Int, val hideEnd: Int, val end: Int, val hide: Boolean)

    private fun keyValues(s: String, command: Boolean): String {
        val n = s.length
        val e = Edits(s)
        var i = 0
        while (i < n) {
            if (!nameChar(s[i])) {
                i++
                continue
            }
            // Every name (word, flag or Bearer) is a run of name characters ending where the run ends,
            // since what follows a name is never a name character. So one run is tried once.
            val runEnd = runEnd(s, i) { nameChar(it) }
            val m = matchInRun(s, i, runEnd, command)
            if (m == null) {
                i = runEnd
                continue
            }
            if (m.hide) e.replace(m.vs, m.hideEnd, MASK)
            i = m.end
        }
        return e.result()
    }

    /** The leftmost rule-4 match starting in [from, end), the rest of a run of name characters, or null. */
    private fun matchInRun(s: String, from: Int, end: Int, command: Boolean): KeyMatch? {
        val lo = maxOf(from, end - NAME_MAX)
        val follow = wordNameFollow(s, end)
        val names = if (follow >= 0) WordNames(s, lo, end) else null
        for (p in lo until end) {
            if (names != null && wordStart(s, p) && names.isName(p)) {
                val tokens = end - p >= 6 && at(s, end - 6, "tokens")
                afterName(s, follow, WORD, tokens, command)?.let { return it }
            }
            if (end - p <= 16 && (p == 0 || !nameChar(s[p - 1])) && FLAG_NAMES.any { it.length == end - p && at(s, p, it) }) {
                val start = when {
                    end < s.length && s[end] == '=' -> end + 1
                    else -> wsRun(s, end, 9).let { if (it in 1..8) end + it else -1 }
                }
                if (start >= 0) afterName(s, start, FLAG, false, command)?.let { return it }
            }
            if (end - p == 6 && wordStart(s, p) && at(s, p, "bearer")) {
                val w = wsRun(s, end, 9)
                if (w in 1..8) value(s, end + w, BEARER, false, false, command)?.let { return it }
            }
        }
        return null
    }

    /**
     * After a word name ending at [end]: an optional straight quote, up to 8 whitespace, `=` or `:`, up
     * to 8 whitespace, an optional opening curly quote. Where that leaves off, or -1.
     */
    private fun wordNameFollow(s: String, end: Int): Int {
        val n = s.length
        var j = end
        if (j < n && (s[j] == '"' || s[j] == '\'')) j++
        var w = wsRun(s, j, 9)
        if (w > 8) return -1
        j += w
        if (j >= n || (s[j] != '=' && s[j] != ':')) return -1
        j++
        w = wsRun(s, j, 9)
        if (w > 8) return -1
        j += w
        if (j < n && (s[j] == '“' || s[j] == '‘')) j++
        return j
    }

    /**
     * Which positions of [lo, end) start a word name running to [end]. Built once per run in time
     * proportional to `end - lo` (at most [NAME_MAX]); each question then costs O(1).
     */
    private class WordNames(private val s: String, private val lo: Int, private val end: Int) {
        // nextKey[k - lo]: the least index >= k where a key word starts and ends no more than 40 before end.
        private val nextKey = IntArray(end - lo + 1)
        // nextAuth[k - lo]: the least index >= k where `_AUTH` / `-AUTH` ends a name or goes on with
        // `_`/`-` and at most 40 more characters (the index is AUTH's).
        private val nextAuth = IntArray(end - lo + 1)

        init {
            nextKey[end - lo] = Int.MAX_VALUE
            nextAuth[end - lo] = Int.MAX_VALUE
            for (k in end - 1 downTo lo) {
                var key = false
                for (w in KEY_WORDS) {
                    val e = k + w.length
                    if (e <= end && end - e <= AROUND && at(s, k, w)) {
                        key = true
                        break
                    }
                }
                nextKey[k - lo] = if (key) k else nextKey[k - lo + 1]
                val auth = k > lo && (s[k - 1] == '_' || s[k - 1] == '-') && k + 4 <= end && at(s, k, "auth") &&
                    (k + 4 == end || ((s[k + 4] == '_' || s[k + 4] == '-') && end - (k + 5) <= AROUND))
                nextAuth[k - lo] = if (auth) k else nextAuth[k - lo + 1]
            }
        }

        fun isName(p: Int): Boolean {
            // Up to 40 characters, a key word, up to 40 characters.
            if (nextKey[p - lo] <= p + AROUND) return true
            // Up to 40 characters, `_` or `-`, AUTH, then optionally `_` or `-` and up to 40 characters.
            if (p + 1 <= end && nextAuth[minOf(p + 1, end) - lo] <= p + AROUND + 1) return true
            // AUTH, `_` or `-`, up to 40 characters.
            return p + 5 <= end && at(s, p, "auth") && (s[p + 4] == '_' || s[p + 4] == '-') && end - (p + 5) <= AROUND
        }
    }

    /** After a word or flag name, from [start]: an optional scheme, then a value. */
    private fun afterName(s: String, start: Int, kind: Int, tokens: Boolean, command: Boolean): KeyMatch? {
        for (scheme in SCHEMES) {
            if (!at(s, start, scheme)) continue
            val w = wsRun(s, start + scheme.length, 9)
            if (w in 1..8) value(s, start + scheme.length + w, kind, true, tokens, command)?.let { return it }
            break // schemes don't share a prefix followed by whitespace
        }
        return value(s, start, kind, false, tokens, command)
    }

    /** The value at [vs] and whether it is hidden; null when there is no value there. */
    private fun value(s: String, vs: Int, kind: Int, scheme: Boolean, tokens: Boolean, command: Boolean): KeyMatch? {
        val n = s.length
        if (vs >= n) return null
        val q = s[vs]
        val coreStart: Int
        val coreEnd: Int
        val hideEnd: Int
        val end: Int
        if (q == '"' || q == '\'') {
            val inner = vs + 1
            var j = inner
            while (j < n && j - inner <= VALUE_MAX && valueChar(s[j])) j++
            if (j == inner || j - inner > VALUE_MAX || j >= n || s[j] != q) return null
            // A quoted value is a literal: its core is all of its inside (see NOTES.md).
            coreStart = inner
            coreEnd = j
            hideEnd = j + 1
            end = j + 1
        } else {
            var j = vs
            while (j < n && j - vs < VALUE_MAX && valueChar(s[j])) j++
            if (j == vs) return null
            var c = j
            while (c > vs && endPunct(s[c - 1])) c--
            coreStart = vs
            coreEnd = c
            hideEnd = c
            end = j
        }
        val hide = hidden(s, coreStart, coreEnd, kind, scheme, tokens, command)
        return KeyMatch(vs, hideEnd, end, hide)
    }

    private fun hidden(s: String, from: Int, to: Int, kind: Int, scheme: Boolean, tokens: Boolean, command: Boolean): Boolean {
        val len = to - from
        if (len == 0) return false
        var digits = false
        var lower = false
        var upper = false
        var allToken = true
        var count = digit(s[from])
        for (k in from until to) {
            val c = s[k]
            if (digit(c)) digits = true
            if (c in 'a'..'z') lower = true
            if (c in 'A'..'Z') upper = true
            if (!tokenChar(c)) allToken = false
            if (!(digit(c) || c == ',' || c == '.' || c == '_')) count = false
        }
        if (kind == BEARER) return allToken && len >= 16 && (digits || (lower && upper))
        if (!scheme && kind == WORD && tokens && count) return false
        if (len >= 8 && digits) return true
        if (len >= 16 && allToken && lower && upper) return true
        if (scheme && len >= 8 && allToken) return true
        return command && s[from] != '$'
    }

    // ---- rule 5: long random runs ----

    private fun runChar(c: Char) = alnum(c) || c == '+' || c == '/' || c == '=' || c == '_' || c == '-'

    private fun longRuns(s: String): String {
        val e = Edits(s)
        var i = 0
        while (i < s.length) {
            if (!runChar(s[i])) {
                i++
                continue
            }
            val j = runEnd(s, i) { runChar(it) }
            if (j - i >= 32 && randomRun(s, i, j)) e.replace(i, j, MASK)
            i = j
        }
        return e.result()
    }

    private fun randomRun(s: String, from: Int, to: Int): Boolean {
        var hex = true
        var digits = false
        var changes = 0
        var previous = -1
        for (k in from until to) {
            val c = s[k]
            val cls = when (c) {
                in 'a'..'z' -> 0
                in 'A'..'Z' -> 1
                in '0'..'9' -> 2
                else -> -1
            }
            if (!(c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F')) hex = false
            if (cls < 0) continue
            if (cls == 2) digits = true
            if (previous >= 0 && cls != previous) changes++
            previous = cls
        }
        return hex || (digits && changes * 3 >= to - from)
    }
}
