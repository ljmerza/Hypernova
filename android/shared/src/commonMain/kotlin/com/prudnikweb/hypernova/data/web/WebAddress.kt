package com.prudnikweb.hypernova.data.web

/**
 * A small, strict reading of a hierarchical address: `scheme://[userinfo@]host[:port][rest]`.
 *
 * The authority ends at the first `/`, `\`, `?` or `#` (as web browsers read http and https
 * addresses), and the user information is everything before the last `@` in it. Anything odd
 * (whitespace or control characters in the authority, a bad port, a missing host) means "can't be
 * parsed", which every caller treats as the safe answer.
 */
internal class WebAddress private constructor(
    val scheme: String,     // lowercased
    val host: String,       // as written; IPv6 keeps its brackets
    val port: Int?,         // null when not written
    val rest: String,       // path, query and fragment, as written
) {
    /** The host without brackets, lowercased. */
    val bareHost: String get() = bareHostOf(host)

    /** The written port, or the scheme's own for http and https. */
    val effectivePort: Int? get() = port ?: defaultPort(scheme)

    companion object {
        private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")

        fun parse(url: String?): WebAddress? {
            try {
                if (url == null) return null
                val s = url.trim()
                val colon = s.indexOf(':')
                if (colon <= 0) return null
                val scheme = s.substring(0, colon)
                if (!SCHEME.matches(scheme)) return null
                val afterScheme = s.substring(colon + 1)
                if (!afterScheme.startsWith("//")) return null
                val body = afterScheme.substring(2)
                val end = body.indexOfFirst { it == '/' || it == '\\' || it == '?' || it == '#' }
                    .let { if (it < 0) body.length else it }
                val authority = body.substring(0, end)
                val rest = body.substring(end)
                if (authority.any { it.isWhitespace() || it.isISOControl() }) return null
                val hostPort = authority.substring(authority.lastIndexOf('@') + 1)
                val host: String
                val portText: String?
                if (hostPort.startsWith("[")) {
                    val close = hostPort.indexOf(']')
                    if (close < 0) return null
                    host = hostPort.substring(0, close + 1)
                    val tail = hostPort.substring(close + 1)
                    portText = when {
                        tail.isEmpty() -> null
                        tail.startsWith(":") -> tail.substring(1)
                        else -> return null
                    }
                    val inner = host.substring(1, host.length - 1)
                    if (inner.isEmpty() || !inner.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '%' }) return null
                } else {
                    val c = hostPort.lastIndexOf(':')
                    if (c >= 0) {
                        host = hostPort.substring(0, c)
                        portText = hostPort.substring(c + 1)
                    } else {
                        host = hostPort
                        portText = null
                    }
                    if (host.any { it == '[' || it == ']' || it == ':' || it == '@' }) return null
                }
                if (host.isEmpty()) return null
                val port = when {
                    portText.isNullOrEmpty() -> null
                    portText == "-1" -> null
                    portText.length > 5 || !portText.all { it in '0'..'9' } -> return null
                    else -> portText.toInt().also { if (it > 65535) return null }
                }
                return WebAddress(scheme.lowercase(), host, port, rest)
            } catch (_: RuntimeException) {
                return null
            }
        }

        fun bareHostOf(host: String): String =
            host.trim().replace("[", "").replace("]", "").lowercase()

        fun defaultPort(scheme: String): Int? = when (scheme.lowercase()) {
            "https" -> 443
            "http" -> 80
            else -> null
        }
    }
}

/** The scheme of [url], lowercased, or null when it has none (nothing before a `:`). */
internal fun schemeOf(url: String?): String? {
    if (url == null) return null
    val s = url.trim()
    val colon = s.indexOf(':')
    if (colon <= 0) return null
    val scheme = s.substring(0, colon)
    if (!Regex("^[A-Za-z][A-Za-z0-9+.-]*$").matches(scheme)) return null
    return scheme.lowercase()
}

internal fun isWebAddress(url: String?): Boolean = schemeOf(url).let { it == "http" || it == "https" }
