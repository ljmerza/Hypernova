// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * The kind of server that is paired, and the app's Mac sentences said for a server that isn't a Mac.
 */
object HostWords {
    /** What a server that isn't a Mac is called in the app's sentences. */
    const val DEFAULT = "server"

    private const val PREFS = "hypernova"
    private const val KEY = "computerPlatform"

    /** [Computer.DARWIN] or [Computer.LINUX]. Compose state; changed only by [recall], [set] and [reset]. */
    var os: String by mutableStateOf(Computer.DARWIN)
        private set

    /** Strings replaced whole on Linux: each key to its replacement. */
    val SWAPS: Map<Str, Str> = mapOf(
        Str.problem_not_running to Str.problem_not_running_linux,
        Str.problem_tls to Str.problem_tls_linux,
        Str.unpaired_body to Str.unpaired_body_linux,
        Str.problem_unpaired to Str.problem_unpaired_linux,
        Str.problem_code_expired to Str.problem_code_expired_linux,
    )

    /** [os] becomes the kept value as it is, or [Computer.DARWIN] when nothing (or no text) is kept. */
    fun recall(storage: Storage) {
        val kept = try {
            storage.prefs(PREFS).getString(KEY, null)
        } catch (_: ClassCastException) {
            null // Something other than text under the key: as if nothing were kept.
        }
        os = kept ?: Computer.DARWIN
    }

    /** The server said what it is. True when that changed [os] (and it was kept). */
    fun set(storage: Storage, p: String): Boolean {
        val now = if (p == Computer.LINUX) Computer.LINUX else Computer.DARWIN
        if (now == os) return false
        os = now
        storage.prefs(PREFS).edit().putString(KEY, now).apply()
        return true
    }

    /** The phone was unpaired. */
    fun reset(storage: Storage): Boolean = set(storage, Computer.DARWIN)

    private val ARTICLES = setOf("your", "Your", "the", "The", "this", "This", "a", "A")
    private const val MAC = "Mac"

    private fun isWordChar(cp: Int): Boolean = Character.isLetterOrDigit(cp) || cp == '_'.code

    /** Whether there is no letter, digit or underscore right before [index] in [s]. */
    private fun wordStartsAt(s: String, index: Int): Boolean =
        index == 0 || !isWordChar(Character.codePointBefore(s, index))

    /** Whether there is no letter, digit or underscore at [index] in [s]. */
    private fun wordEndsAt(s: String, index: Int): Boolean =
        index >= s.length || !isWordChar(Character.codePointAt(s, index))

    private fun startsWithVowel(word: String): Boolean =
        word.isNotEmpty() && word[0].lowercaseChar() in "aeiou"

    private fun capitalized(word: String): String =
        if (word.isEmpty()) word else word[0].uppercaseChar() + word.substring(1)

    /** A sentence written for a Mac, said for a server called [word]. */
    fun swap(text: String, word: String = DEFAULT): String {
        if (!text.contains(MAC)) return text
        val out = StringBuilder(text.length + 16)
        var copied = 0 // Text before this index is already in [out].
        var i = text.indexOf(MAC)
        while (i >= 0) {
            val end = i + MAC.length
            if (wordStartsAt(text, i) && wordEndsAt(text, end)) {
                // Whitespace, then possibly an article as a whole word.
                var ws = i
                while (ws > 0 && Character.isWhitespace(text[ws - 1])) ws--
                var art = ws
                while (art > 0 && Character.isLetter(text[art - 1])) art--
                val article = text.substring(art, ws)
                if (ws < i && ws > art && article in ARTICLES && wordStartsAt(text, art)) {
                    out.append(text, copied, art)
                    val said = when {
                        article == "a" && startsWithVowel(word) -> "an"
                        article == "A" && startsWithVowel(word) -> "An"
                        else -> article
                    }
                    out.append(said).append(' ').append(word)
                } else {
                    out.append(text, copied, i)
                    var before = i - 1
                    while (before >= 0 && Character.isWhitespace(text[before])) before--
                    val opens = before < 0 || text[before] in ".!?:("
                    out.append(if (opens) capitalized(word) else word)
                }
                copied = end
                i = text.indexOf(MAC, end)
            } else {
                i = text.indexOf(MAC, i + 1)
            }
        }
        out.append(text, copied, text.length)
        return out.toString()
    }

    /** The app's strings for a server of the kind [computer]. */
    fun wordedFor(base: Strings, computer: String): Strings =
        if (computer == Computer.LINUX) Swapped(base.plain) else base.plain

    /** [p]'s strings as said for a Linux server. */
    private class Swapped(private val p: Strings) : Strings {
        override fun text(key: Str): String {
            val instead = SWAPS[key]
            return if (instead != null) p.text(instead) else swap(p.text(key))
        }

        override fun quantityText(key: Plural, quantity: Int): String = swap(p.quantityText(key, quantity))
        override val locale: Locale get() = p.locale
        override val plain: Strings get() = p
        override fun timePattern(withDay: Boolean): String = p.timePattern(withDay)
    }
}
