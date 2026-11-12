package com.prudnikweb.hypernova.data.share

/** The shared text: a page's title, then its link. Null when there's nothing. */
fun sharedText(subject: String?, body: String?): String? {
    val s = subject?.trim().orEmpty()
    val b = body?.trim().orEmpty()
    val parts = ArrayList<String>(2)
    if (s.isNotEmpty() && !b.contains(s)) parts += s
    if (b.isNotEmpty()) parts += b
    val text = parts.joinToString("\n")
    return text.takeIf { it.isNotBlank() }
}

/** Whether a shared file's address may be accepted: another app's content, never this app's own. */
fun lentByAnotherApp(scheme: String?, authority: String?, ownId: String): Boolean {
    if (scheme != "content") return false
    if (authority == null) return false
    val host = authority.substringAfterLast('@')
    if (host.isEmpty()) return false
    // Refuse case-insensitively too: refusing a foreign file is harmless, accepting our own is not.
    return !host.startsWith(ownId, ignoreCase = true)
}
