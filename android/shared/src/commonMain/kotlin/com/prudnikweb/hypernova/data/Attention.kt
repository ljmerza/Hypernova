// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/**
 * Rules for warning cards on the home screen that the person may swipe away: a short Undo window, then the
 * card stays hidden until its state (its message) changes. Pure functions over the screen's immutable map from
 * card id to [Hidden]; none of them changes the map it is given.
 */
object Callout {
    /** How long, in milliseconds, the Undo row is offered after a swipe. */
    const val REVERT_MS: Long = 6_000L

    /** A swiped-away card: its [condition] when swiped, the time [moment] it was swiped, and whether Undo is over. */
    data class Hidden(val condition: String, val moment: Long, val final: Boolean = false)

    /** What the screen shows in a card's place. */
    enum class Display { Panel, Revert, Blank }

    fun display(gone: Map<String, Hidden>, id: String, state: String, now: Long): Display {
        val entry = gone[id] ?: return Display.Panel
        if (entry.condition != state) return Display.Panel
        if (entry.final) return Display.Blank
        // A clock set back (now before moment) gives a negative difference, which counts as "less".
        return if (now - entry.moment < REVERT_MS) Display.Revert else Display.Blank
    }

    fun wave(gone: Map<String, Hidden>, id: String, state: String, now: Long): Map<String, Hidden> =
        gone + (id to Hidden(state, now))

    fun revert(gone: Map<String, Hidden>, id: String): Map<String, Hidden> = gone - id

    fun fix(gone: Map<String, Hidden>, id: String): Map<String, Hidden> {
        val entry = gone[id] ?: return gone
        return gone + (id to entry.copy(final = true))
    }

    fun dropChanged(gone: Map<String, Hidden>, id: String, state: String): Map<String, Hidden> {
        val entry = gone[id] ?: return gone
        return if (entry.condition != state) gone - id else gone
    }
}
