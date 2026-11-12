package com.prudnikweb.hypernova.widget

/**
 * A masker written from SPEC.md's description of the host's `Secrets`, used only by the tests:
 * to cross-check the table, and as a fake that "behaves well". It is not the host's code.
 */
internal object SecretsCheckReference : SecretsCheckMasker {
    override val window: Int = 600

    override fun prose(s: String): String = mask(s, false)

    override fun command(s: String): String = mask(s, true)

    override fun shown(s: String, command: Boolean): String =
        SecretsCheckText.cut(s.length, mask(s.take(window + SecretsCheckPlan.SLACK), command), window)

    private const val B = SecretsCheckText.M

    fun mask(s: String, command: Boolean): String = rule5(rule4(rule3(rule2(rule1(s))), command))

    private fun isW(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'
    private fun isAlnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    private fun isDigit(c: Char) = c in '0'..'9'

    private inline fun runEnd(s: String, from: Int, ok: (Char) -> Boolean): Int {
        var i = from
        while (i < s.length && ok(s[i])) i++
        return i
    }

    // Rule 1.
    private fun rule1(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (i == 0 || !isW(s[i - 1])) {
                val e = keyAt(s, i)
                if (e > i) {
                    out.append(B)
                    i = e
                    continue
                }
            }
            out.append(s[i])
            i++
        }
        return out.toString()
    }

    private fun keyAt(s: String, i: Int): Int {
        val n = s.length
        val tokenChar = { c: Char -> isAlnum(c) || c == '_' || c == '-' }
        val d = runEnd(s, i) { isDigit(it) }
        if (d - i >= 6 && d < n && s[d] == ':') {
            val e = runEnd(s, d + 1, tokenChar)
            if (e - d - 1 >= 30) return e
        }
        if (s.startsWith("sk-", i)) {
            val e = runEnd(s, i + 3, tokenChar)
            if (e - i - 3 >= 20) return e
        }
        for (p in listOf("ghp_", "gho_", "ghu_", "ghs_", "ghr_")) {
            if (s.startsWith(p, i)) {
                val e = runEnd(s, i + 4) { isAlnum(it) }
                if (e - i - 4 >= 20) return e
            }
        }
        if (s.startsWith("github_pat_", i)) {
            val e = runEnd(s, i + 11) { isAlnum(it) || it == '_' }
            if (e - i - 11 >= 20) return e
        }
        for (p in listOf("xoxa-", "xoxb-", "xoxe-", "xoxp-", "xoxr-", "xoxs-")) {
            if (s.startsWith(p, i)) {
                val e = runEnd(s, i + 5) { isAlnum(it) || it == '-' }
                if (e - i - 5 >= 10) return e
            }
        }
        if (s.startsWith("AKIA", i) || s.startsWith("ASIA", i)) {
            val e = runEnd(s, i + 4) { it in 'A'..'Z' || isDigit(it) }
            if (e - i - 4 == 16 && (e == n || !isW(s[e]))) return e
        }
        return -1
    }

    // Rule 2.
    private fun rule2(s: String): String {
        val n = s.length
        val out = StringBuilder()
        var i = 0
        var from = 0
        while (true) {
            val at = s.indexOf("://", from)
            if (at < 0) break
            val u0 = at + 3
            var u = u0
            while (u < n && u - u0 < 200 && s[u] != '/' && !s[u].isWhitespace() && s[u] != ':' && s[u] != '@' && s[u] != '"' && s[u] != '\'') u++
            if (u > u0 && u < n && s[u] == ':') {
                val p0 = u + 1
                var p = p0
                while (p < n && p - p0 < 200 && s[p] != '@' && !s[p].isWhitespace() && s[p] != '"' && s[p] != '\'') p++
                if (p > p0 && p < n && s[p] == '@') {
                    out.append(s, i, u0).append(B)
                    i = p
                    from = p
                    continue
                }
            }
            from = u0
        }
        out.append(s, i, n)
        return out.toString()
    }

    // Rule 3.
    private const val NO_VALUE = "sSfLkvViIjJlnNOpqRZGMaB#0123456"

    private fun rule3(s: String): String {
        val n = s.length
        val out = StringBuilder()
        var copied = 0
        var p = 0
        while (p < n) {
            val start = commandStart(s, p)
            if (start < 0) break
            var q = start + 4
            var afterWs = false
            while (q < n) {
                val c = s[q]
                if (c == ';' || c == '&' || c == '|' || c == '\n') break
                if (afterWs && c == '-') {
                    val v = flagValue(s, q)
                    if (v >= 0) {
                        val e = wordEnd(s, v)
                        if (e > v) {
                            out.append(s, copied, v).append(B)
                            copied = e
                            q = e
                            afterWs = false
                            continue
                        }
                    }
                }
                when {
                    c == '\\' && q + 1 < n -> {
                        afterWs = s[q + 1] == '\n'
                        q += 2
                    }
                    c == '"' -> {
                        val close = dqClose(s, q)
                        q = if (close > 0) close + 1 else q + 1
                        afterWs = false
                    }
                    c == '\'' -> {
                        val close = s.indexOf('\'', q + 1)
                        q = if (close > 0) close + 1 else q + 1
                        afterWs = false
                    }
                    else -> {
                        afterWs = c.isWhitespace()
                        q++
                    }
                }
            }
            p = q
        }
        out.append(s, copied, n)
        return out.toString()
    }

    private fun commandStart(s: String, from: Int): Int {
        var i = from
        while (i < s.length) {
            val a = s.indexOf("curl", i)
            val b = s.indexOf("wget", i)
            val at = when {
                a < 0 -> b
                b < 0 -> a
                else -> minOf(a, b)
            }
            if (at < 0) return -1
            val before = at == 0 || !isW(s[at - 1])
            val after = at + 4 == s.length || !isW(s[at + 4])
            if (before && after) return at
            i = at + 1
        }
        return -1
    }

    private fun dqClose(s: String, open: Int): Int {
        var j = open + 1
        while (j < s.length) {
            when (s[j]) {
                '\\' -> j += 2
                '"' -> return j
                else -> j++
            }
        }
        return -1
    }

    /** Where the value of a credential flag starting at [q] begins, or -1. */
    private fun flagValue(s: String, q: Int): Int {
        val n = s.length
        for (f in listOf("--user", "--proxy-user", "--oauth2-bearer")) {
            if (s.startsWith(f, q)) {
                val a = q + f.length
                if (a < n && s[a] == '=') return a + 1
                if (a < n && s[a] == ' ') return runEnd(s, a) { it == ' ' }
                return -1
            }
        }
        if (q + 1 >= n || s[q + 1] == '-') return -1
        var k = q + 1
        var count = 0
        while (k < n) {
            val c = s[k]
            if (c == 'u' || c == 'U') return runEnd(s, k + 1) { it == ' ' }
            if (c in NO_VALUE && count < 6) {
                count++
                k++
                continue
            }
            return -1
        }
        return -1
    }

    private fun wordEnd(s: String, v: Int): Int {
        val n = s.length
        var k = v
        while (k < n) {
            val c = s[k]
            if (c.isWhitespace() || c == ';' || c == '&' || c == '|') break
            when (c) {
                '\\' -> k = minOf(n, k + 2)
                '"' -> {
                    val close = dqClose(s, k)
                    k = if (close > 0) close + 1 else k + 1
                }
                '\'' -> {
                    val close = s.indexOf('\'', k + 1)
                    k = if (close > 0) close + 1 else k + 1
                }
                else -> k++
            }
        }
        return k
    }

    // Rule 4.
    private enum class Kind { WORD, FLAG, BEARER }

    private val FLAGS = setOf("--token", "--password", "--api-key", "--secret", "--http-password", "--proxy-password")
    private val SCHEMES = setOf("bearer", "basic", "token", "bot", "digest", "oauth", "apikey")
    private val NAMES = listOf("TOKEN", "SECRET", "PASSWORD", "PASSWD", "APIKEY", "API_KEY", "API-KEY", "AUTHORIZATION")
    private const val PUNCT = ".,;:!?)]}>"

    private fun isNameChar(c: Char) = isAlnum(c) || c == '_' || c == '-'
    private fun isValueChar(c: Char) = !c.isWhitespace() && c != '"' && c != '\'' && c != '“' && c != '”' && c != '‘' && c != '’'
    private fun isTokenChar(c: Char) = isAlnum(c) || c in "._~+/=-"

    private fun isWordName(word: String): Boolean {
        val u = word.uppercase()
        if (NAMES.any { u.contains(it) }) return true
        val parts = u.split('_', '-')
        return parts.size > 1 && parts.contains("AUTH")
    }

    private class Found(val hideFrom: Int, val hideTo: Int, val hide: Boolean, val end: Int)

    private fun rule4(s: String, command: Boolean): String {
        val n = s.length
        val out = StringBuilder()
        var copied = 0
        var i = 0
        while (i < n) {
            if (isNameChar(s[i]) && (i == 0 || !isNameChar(s[i - 1]))) {
                val we = runEnd(s, i) { isNameChar(it) }
                val f = name(s, i, we, command)
                if (f != null) {
                    if (f.hide) {
                        out.append(s, copied, f.hideFrom).append(B)
                        copied = f.hideTo
                    }
                    i = maxOf(f.end, i + 1)
                    continue
                }
                i = we
                continue
            }
            i++
        }
        out.append(s, copied, n)
        return out.toString()
    }

    private fun name(s: String, i: Int, we: Int, command: Boolean): Found? {
        val n = s.length
        val word = s.substring(i, we)
        if (isWordName(word)) {
            var p = we
            if (p < n && (s[p] == '"' || s[p] == '\'')) p++
            p = spaces(s, p, 8)
            if (p < n && (s[p] == '=' || s[p] == ':')) {
                p = spaces(s, p + 1, 8)
                if (p < n && (s[p] == '“' || s[p] == '‘')) p++
                val f = value(s, p, Kind.WORD, word.lowercase().endsWith("tokens"), command)
                if (f != null) return f
            }
        }
        if (word in FLAGS) {
            val p = when {
                we < n && s[we] == '=' -> we + 1
                we < n && s[we] == ' ' -> runEnd(s, we) { it == ' ' }
                else -> -1
            }
            if (p >= 0) {
                val f = value(s, p, Kind.FLAG, false, command)
                if (f != null) return f
            }
        }
        if (word == "Bearer" && we < n && s[we] == ' ') {
            return value(s, runEnd(s, we) { it == ' ' }, Kind.BEARER, false, command)
        }
        return null
    }

    private fun spaces(s: String, from: Int, max: Int): Int {
        var p = from
        while (p < s.length && p - from < max && s[p] == ' ') p++
        return p
    }

    private fun value(s: String, p: Int, kind: Kind, tokensName: Boolean, command: Boolean): Found? {
        if (kind != Kind.BEARER) {
            val se = runEnd(s, p) { it in 'a'..'z' || it in 'A'..'Z' }
            if (se > p && se < s.length && s[se] == ' ' && s.substring(p, se).lowercase() in SCHEMES) {
                val v = runEnd(s, se) { it == ' ' }
                val f = plainValue(s, v, kind, true, tokensName, command)
                if (f != null) return f
            }
        }
        return plainValue(s, p, kind, false, tokensName, command)
    }

    private fun plainValue(s: String, p: Int, kind: Kind, scheme: Boolean, tokensName: Boolean, command: Boolean): Found? {
        val n = s.length
        var a = p
        var quote: Char? = null
        if (a < n && (s[a] == '"' || s[a] == '\'')) {
            quote = s[a]
            a++
        }
        var b = a
        while (b < n && b - a < 400 && isValueChar(s[b])) b++
        val hideFrom: Int
        val hideTo: Int
        if (quote != null) {
            if (b >= n || s[b] != quote || b == a) return null
            hideFrom = a - 1
            hideTo = b + 1
        } else {
            while (b > a && s[b - 1] in PUNCT) b--
            if (b == a) return null
            hideFrom = a
            hideTo = b
        }
        val v = s.substring(a, b)
        val hide = hides(v, kind, scheme, tokensName, command)
        return Found(hideFrom, hideTo, hide, hideTo)
    }

    private fun hides(v: String, kind: Kind, scheme: Boolean, tokensName: Boolean, command: Boolean): Boolean {
        if (tokensName && !scheme && isDigit(v[0]) && v.all { isDigit(it) || it == ',' || it == '.' || it == '_' }) return false
        if (command && kind != Kind.BEARER && !v.startsWith("$")) return true
        val allToken = v.all { isTokenChar(it) }
        val digit = v.any { isDigit(it) }
        val lower = v.any { it in 'a'..'z' }
        val upper = v.any { it in 'A'..'Z' }
        if (scheme && v.length >= 8 && allToken) return true
        return when (kind) {
            Kind.BEARER -> v.length >= 16 && allToken && (digit || (lower && upper))
            else -> (v.length >= 8 && digit) || (v.length >= 16 && allToken && lower && upper)
        }
    }

    // Rule 5.
    private fun isRunChar(c: Char) = isAlnum(c) || c == '+' || c == '/' || c == '=' || c == '_' || c == '-'

    private fun rule5(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (!isRunChar(s[i])) {
                out.append(s[i])
                i++
                continue
            }
            val e = runEnd(s, i) { isRunChar(it) }
            val run = s.substring(i, e)
            out.append(if (random(run)) B else run)
            i = e
        }
        return out.toString()
    }

    private fun random(run: String): Boolean {
        if (run.length < 32) return false
        if (run.all { isDigit(it) || it in 'a'..'f' || it in 'A'..'F' }) return true
        if (!run.any { isDigit(it) }) return false
        var changes = 0
        var last = -1
        for (c in run) {
            val k = when (c) {
                in 'a'..'z' -> 0
                in 'A'..'Z' -> 1
                in '0'..'9' -> 2
                else -> continue
            }
            if (last >= 0 && k != last) changes++
            last = k
        }
        return changes * 3 >= run.length
    }
}
