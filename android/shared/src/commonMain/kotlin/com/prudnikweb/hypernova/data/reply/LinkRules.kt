package com.prudnikweb.hypernova.data.reply

/** Links found in text, and where a tap on one goes. Everything about which text is a link lives here. */
object LinkRules {
    sealed interface Target {
        /** The web: url with its scheme, "www.x.org" given "https://". */
        data class Web(val url: String) : Target

        /** A development server on the server itself: its port. */
        data class Local(val port: Int) : Target

        /** Nowhere. */
        data object Never : Target
    }

    /** A link found in text: range in that text, url as written there (or as the rules shape it). */
    data class Found(val range: IntRange, val url: String)

    /** "[label](url)" starting at an index; end is the index just after it. */
    data class MarkdownLink(val label: String, val url: String, val end: Int)

    /** An address in parts, for the host's "open this?" question, so a lookalike shows. */
    data class Parts(val scheme: String, val userInfo: String, val host: String, val rest: String)

    /** The app's own ports: never opened as a development server. */
    private val ownPorts = setOf(47321, 47322, 47323)
    private val localNames = setOf("localhost", "127.0.0.1", "0.0.0.0", "[::1]")
    private val pictureName = Regex("^.+\\.(png|jpg|jpeg|gif|webp)$", RegexOption.IGNORE_CASE)
    private val trailing = ".,;:!?*_~'\""

    private fun isRunEnd(c: Char): Boolean =
        c.isWhitespace() || c == '<' || c == '>' || c == '"' || c == '\'' || c == '`'

    private fun isAsciiWordish(c: Char): Boolean =
        (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9')

    private fun runEnd(text: String, from: Int): Int {
        var j = from
        while (j < text.length && !isRunEnd(text[j])) j++
        return j
    }

    /** Bare web addresses. */
    fun find(text: String): List<Found> {
        if (!text.contains("://") && !text.contains("www.", ignoreCase = true)) return emptyList()
        val out = ArrayList<Found>()
        var i = 0
        while (i < text.length) {
            val starts = text.startsWith("http://", i, ignoreCase = true) ||
                text.startsWith("https://", i, ignoreCase = true) ||
                text.startsWith("www.", i, ignoreCase = true)
            if (!starts) { i++; continue }
            if (i > 0) {
                val p = text[i - 1]
                if (isAsciiWordish(p) || p == '_' || p == '@' || p == '/' || p == '.' || p == '-') { i++; continue }
            }
            val end = runEnd(text, i)
            if (end <= i) { i++; continue }
            val cut = trim(text.substring(i, end))
            val ok = cut.length > 4 && !cut.endsWith("://") &&
                !(cut.startsWith("www.", ignoreCase = true) && cut.indexOf('.', 4) < 0)
            if (ok) out += Found(i until i + cut.length, cut)
            i = end
        }
        return out
    }

    /** An address without what prose put after it. */
    fun trim(raw: String): String {
        var s = raw
        while (s.isNotEmpty()) {
            val c = s.last()
            val drop = when {
                c in trailing -> true
                c == ')' -> s.count { it == ')' } > s.count { it == '(' }
                c == ']' -> s.count { it == ']' } > s.count { it == '[' }
                else -> false
            }
            if (!drop) break
            s = s.dropLast(1)
        }
        return s
    }

    /** "[label](url)" exactly at [at], or null. */
    fun markdownLink(src: String, at: Int): MarkdownLink? {
        if (at < 0 || at >= src.length || src[at] != '[') return null
        var j = at + 1
        while (j < src.length && src[j] != ']' && src[j] != '\n' && src[j] != '\r') j++
        if (j >= src.length || src[j] != ']' || j == at + 1) return null
        val label = src.substring(at + 1, j)
        if (j + 1 >= src.length || src[j + 1] != '(') return null
        val urlStart = j + 2
        var k = urlStart
        while (k < src.length && src[k] != ')' && !src[k].isWhitespace()) k++
        if (k >= src.length || src[k] != ')' || k == urlStart) return null
        return MarkdownLink(label, src.substring(urlStart, k), k + 1)
    }

    /** raw itself when it's a picture's path on the server, else null. */
    fun picturePath(raw: String): String? {
        val rooted = (raw.startsWith("/") && !raw.startsWith("//")) || raw.startsWith("~/")
        if (!rooted) return null
        if (raw.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) return null
        val last = raw.substring(raw.lastIndexOf('/') + 1)
        return if (pictureName.matches(last)) raw else null
    }

    private val mention = Regex("@\"([^\"\\n\\r]+)\"")

    /** Pictures' paths in text: @"…" mentions and bare paths. */
    fun pictures(text: String): List<Found> {
        if (!text.contains('/')) return emptyList()
        val mentions = mention.findAll(text).mapNotNull { m ->
            val g = m.groups[1]!!
            if (picturePath(g.value) != null) Found(g.range, g.value) else null
        }.toList()
        val bare = ArrayList<Found>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val starts = (c == '~' && i + 1 < text.length && text[i + 1] == '/') ||
                (c == '/' && (i + 1 >= text.length || text[i + 1] != '/'))
            if (!starts) { i++; continue }
            if (i > 0) {
                val p = text[i - 1]
                if (isAsciiWordish(p) || p in "_@/.-~:$\\") { i++; continue }
            }
            val end = runEnd(text, i)
            val cut = trim(text.substring(i, end))
            if (cut.isNotEmpty() && picturePath(cut) != null) {
                val r = i until i + cut.length
                if (mentions.none { it.range.overlaps(r) }) bare += Found(r, cut)
            }
            i = maxOf(end, i + 1)
        }
        return (mentions + bare).sortedBy { it.range.first }
    }

    /** Addresses and pictures' paths, in order; a path overlapping an address is left out. */
    fun findAll(text: String): List<Found> {
        val addresses = find(text)
        val paths = pictures(text).filter { p -> addresses.none { it.range.overlaps(p.range) } }
        return (addresses + paths).sortedBy { it.range.first }
    }

    private class Split(val scheme: String, val schemeText: String, val authority: String, val rest: String)

    private fun split(url: String): Split? {
        val sep = url.indexOf("://")
        if (sep < 0) return null
        val scheme = url.substring(0, sep)
        if (!scheme.equals("http", true) && !scheme.equals("https", true)) return null
        val from = sep + 3
        var j = from
        while (j < url.length && url[j] != '/' && url[j] != '?' && url[j] != '#' && !url[j].isWhitespace()) j++
        return Split(scheme.lowercase(), url.substring(0, from), url.substring(from, j), url.substring(j))
    }

    /** Where a tap on [raw] goes. */
    fun target(raw: String): Target {
        var s = raw.trim()
        if (s.startsWith("www.", ignoreCase = true)) s = "https://$s"
        val sp = split(s) ?: return Target.Never
        val hostPort = sp.authority.substring(sp.authority.lastIndexOf('@') + 1)
        val name: String
        val port: String?
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return Target.Never
            name = hostPort.substring(0, close + 1)
            val after = hostPort.substring(close + 1)
            port = if (after.isEmpty()) null else after.removePrefix(":")
        } else {
            val colon = hostPort.indexOf(':')
            if (colon < 0) { name = hostPort; port = null } else {
                name = hostPort.substring(0, colon); port = hostPort.substring(colon + 1)
            }
        }
        if (name.isEmpty() || name == "[]") return Target.Never
        var portNumber: Int? = null
        if (port != null) {
            if (port.isEmpty() || !port.all { it in '0'..'9' }) return Target.Never
            val digits = port.trimStart('0')
            if (digits.length > 5) return Target.Never
            val n = if (digits.isEmpty()) 0 else digits.toInt()
            if (n !in 1..65535) return Target.Never
            portNumber = n
        }
        if (name.lowercase() in localNames) {
            val p = portNumber ?: if (sp.scheme == "http") 80 else 443
            return if (p in ownPorts) Target.Never else Target.Local(p)
        }
        return Target.Web(s)
    }

    /** An http(s) address in parts; null for anything else. */
    fun parts(url: String): Parts? {
        val sp = split(url) ?: return null
        val at = sp.authority.lastIndexOf('@')
        val userInfo = if (at < 0) "" else sp.authority.substring(0, at + 1)
        val host = sp.authority.substring(at + 1)
        return Parts(sp.schemeText, userInfo, host, sp.rest)
    }

    /** True when [found] should be drawn as a link: a picture's path, or an address that goes somewhere. */
    fun isLink(url: String): Boolean = picturePath(url) != null || target(url) != Target.Never

    private fun IntRange.overlaps(o: IntRange): Boolean = first <= o.last && o.first <= last
}
