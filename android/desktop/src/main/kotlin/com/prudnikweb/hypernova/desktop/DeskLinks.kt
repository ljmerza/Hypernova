package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.EnrolUrl
import com.prudnikweb.hypernova.data.EnrolUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/*
 * A `hypernova://` link from outside the app: the first argument of a start, or one a second start left for the window that's
 * there. It only ever puts the question on the pairing page (Shell.offerLink): nothing is paired without Add.
 */

/** The longest a pairing link can be: a few hundred characters, so no more is ever read as one. */
internal const val MAX_LINK = 4_096

/** How often the window looks for a link left for it, and how old one may be: a code lasts ten minutes. */
private const val LOOK_MS = 300L
private const val STALE_MS = 10 * 60_000L

/** [text] read as a pairing link of this app's own, the whole of it and nothing else; null for anything else. */
internal fun readAppLink(text: String?): EnrolUrl? {
    if (text == null || text.length > MAX_LINK || text.any { it.isWhitespace() }) return null
    if (EnrolUrls.sortOf(text) == null) return null
    return EnrolUrls.read(text)
}

/** The link a start was given, which is its first argument or none. */
internal fun appLink(args: Array<String>): String? = args.firstOrNull()?.takeIf { readAppLink(it) != null }

/**
 * Where a second start leaves its link for the window that's there: a folder in the app's own, which only this user can
 * get into. A file each, made whole and owner-only ([OwnerOnly.write]), and gone as soon as it's read.
 */
internal class LinkInbox(private val home: Path) {
    private fun dir(): Path = OwnerOnly.dir(home.resolve("links"))

    fun leave(link: String) = OwnerOnly.write(dir().resolve("${UUID.randomUUID()}.link"), link.toByteArray())

    /** What was left since the last look. A file too big or too old is deleted unread. */
    fun take(): List<String> {
        val left = Files.list(dir()).use { all -> all.filter { it.toString().endsWith(".link") }.toList() }
        return left.mapNotNull { file ->
            val fresh = Files.size(file) <= MAX_LINK && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() < STALE_MS
            val text = if (fresh) String(Files.readAllBytes(file)) else null
            Files.delete(file)
            text
        }
    }
}

/** True: this is the one copy, so the start goes on. False: another has the folder, and [link] was left for it. */
internal fun startOrHandOver(home: Path, link: String?): Boolean {
    if (oneCopy(home)) return true
    link?.let { LinkInbox(home).leave(it) }
    return false
}

/** For as long as the window is up: the start's own link, then each one left for it. */
internal suspend fun Shell.takeLinks(inbox: LinkInbox, first: String?) {
    offerLink(first)
    while (true) {
        withContext(Dispatchers.IO) { runCatching { inbox.take() }.getOrDefault(emptyList()) }.forEach(::offerLink)
        delay(LOOK_MS)
    }
}
