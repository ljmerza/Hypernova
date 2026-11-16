package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.ComputerWords
import com.prudnikweb.hypernova.data.Mac
import com.prudnikweb.hypernova.data.id
import java.util.Locale

/**
 * Which text a reworded `Resources` gives: [instead] maps a string id to the id whose text replaces it
 * whole (not reworded further); every other text is passed through [reword].
 */
class Rewording(private val instead: Map<Int, Int>, private val reword: (String) -> String) {

    fun text(id: Int, read: (Int) -> CharSequence): CharSequence {
        val other = instead[id]
        return if (other != null) read(other) else reword(read(id).toString())
    }

    fun quantityText(id: Int, quantity: Int, read: (Int, Int) -> CharSequence): CharSequence =
        reword(read(id, quantity).toString())

    /** [read] gives null for an id that doesn't exist; then the [default], as it is. */
    fun textOr(id: Int, default: CharSequence?, read: (Int) -> CharSequence?): CharSequence? {
        val other = instead[id]
        if (other != null) return read(other) ?: default
        return read(id)?.let { reword(it.toString()) } ?: default
    }

    /** The (already reworded) [text] formatted with [locale]. */
    fun format(text: CharSequence, locale: Locale, args: Array<out Any?>): String =
        String.format(locale, text.toString(), *args)

    companion object {
        /** Whether the app's text is reworded for the paired computer's [platform]. */
        fun applies(platform: String): Boolean = platform == Mac.LINUX

        /** The host's words for a Linux server. */
        fun forComputer(): Rewording = Rewording(
            ComputerWords.INSTEAD.entries.associate { (from, to) -> from.id to to.id },
        ) { ComputerWords.reword(it) }
    }
}
