package com.prudnikweb.hypernova.data

/**
 * Claude Code's own working word on a Working line (docs/DECISIONS.md, "Claude Code's own working words"): the word
 * the server sends for the turn ([Session.verb], read off the terminal's spinner, else picked from its list) with
 * "…" after it, as Claude Code draws it, in place of the generic words. A line that says something more (a tool, a
 * command, writing the reply) keeps its own words, and with no word nothing changes. The word changes only when the
 * server's does: nothing here picks or rotates one.
 */
object WorkingWord {
    /** The one ellipsis after the word (U+2026). */
    const val ELLIPSIS = "…"

    /** The word as shown, "Pondering…", or null when the session has none. */
    fun shown(verb: String?): String? = verb?.trim()?.takeIf { it.isNotEmpty() }?.let { it + ELLIPSIS }

    /**
     * What a Working line says for [activity] (the session's line as the hub made it): the word when the line is the
     * generic one ("Thinking", nothing, or [generic], the hub's own word for a working session with no line), else
     * [activity] as it is.
     */
    fun line(activity: String, verb: String?, generic: String): String {
        val word = shown(verb) ?: return activity
        val a = activity.trim()
        return if (a.isEmpty() || a.equals("Thinking", ignoreCase = true) || a == generic.trim()) word else activity
    }
}
