package com.prudnikweb.hypernova.data

/**
 * Searching Home's sessions (idea HM8): History's search ([PastSearch]) over the live ones, by
 * title, project, the folder's own name, last line and short hex id, any case; from 3 characters
 * merged with the Mac's full-text hits on them. Home then groups what's left as ever (empty groups
 * hide, the counts are the matches). Pure, unit-tested; ui/home/StartScreen.kt draws it.
 */
object HomeSearch {
    /** What a Home session is searched by; the folder only when its name isn't the project's. */
    fun text(s: Chat): String {
        val folder = s.workFolder?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() && it != s.workspace }
        return listOfNotNull(s.name, s.workspace, folder, s.busyWith, s.tag).joinToString(" ")
    }

    /** [sessions] that [query] finds (all of them for a blank one), with [hits]' sessions among them added. */
    fun find(sessions: List<Chat>, query: String, hits: TextHits? = null): List<Chat> {
        val local = PastSearch.seek(sessions, query, by = ::text)
        if (query.isBlank()) return local
        return PastSearch.merge(sessions, local, hits)
    }
}
