package com.prudnikweb.hypernova.data.web

import androidx.compose.runtime.Immutable

/** The two lines of the host's title bar. */
@Immutable
data class PageHeading(val title: String, val detail: String?)

/**
 * What the title bar says. A preview never shows the address it came through; any other page
 * shows its own title (or the label) over its address.
 */
fun headingFor(label: String, ownTitle: String?, address: String, preview: Boolean): PageHeading {
    val own = pageOwnTitle(label, ownTitle, address, preview)
    return if (preview) PageHeading(title = label, detail = own)
    else PageHeading(title = own ?: label, detail = address)
}

private fun pageOwnTitle(label: String, ownTitle: String?, address: String, preview: Boolean): String? {
    val t = ownTitle?.trim() ?: return null
    if (t.isEmpty()) return null
    if (t.startsWith("http", ignoreCase = true)) return null
    if (t == label) return null
    if (address.isNotEmpty() && t.startsWith(address)) return null
    if (preview && address.isNotEmpty()) {
        // A preview must never put the server's address on screen, wherever it sits in the title.
        if (t.contains(address, ignoreCase = true)) return null
        val shown = shownAddress(address)
        if (shown.isNotEmpty() && t.contains(shown, ignoreCase = true)) return null
    }
    return t
}

/** "host:port", or "host" when there is no port, or "" when there is no host. Never throws. */
fun shownAddress(url: String?): String {
    val a = WebAddress.parse(url) ?: return ""
    return if (a.port == null) a.host else "${a.host}:${a.port}"
}
