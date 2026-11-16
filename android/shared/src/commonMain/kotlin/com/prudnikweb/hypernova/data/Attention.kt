// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/**
 * Rules for warning cards on the home screen that the person may swipe away: a short Undo window, then the
 * card stays hidden until its state (its message) changes. Pure functions over the screen's immutable map from
 * card id to [Gone]; none of them changes the map it is given.
 */
object Attention {
    /** How long, in milliseconds, the Undo row is offered after a swipe. */
    const val UNDO_MS: Long = 6_000L

    /** A swiped-away card: its [state] when swiped, the time [at] it was swiped, and whether Undo is over. */
    data class Gone(val state: String, val at: Long, val settled: Boolean = false)

    /** What the screen shows in a card's place. */
    enum class Show { Card, Undo, Nothing }

    fun show(gone: Map<String, Gone>, id: String, state: String, now: Long): Show {
        val entry = gone[id] ?: return Show.Card
        if (entry.state != state) return Show.Card
        if (entry.settled) return Show.Nothing
        // A clock set back (now before at) gives a negative difference, which counts as "less".
        return if (now - entry.at < UNDO_MS) Show.Undo else Show.Nothing
    }

    fun dismiss(gone: Map<String, Gone>, id: String, state: String, now: Long): Map<String, Gone> =
        gone + (id to Gone(state, now))

    fun undo(gone: Map<String, Gone>, id: String): Map<String, Gone> = gone - id

    fun settle(gone: Map<String, Gone>, id: String): Map<String, Gone> {
        val entry = gone[id] ?: return gone
        return gone + (id to entry.copy(settled = true))
    }

    fun forgetChanged(gone: Map<String, Gone>, id: String, state: String): Map<String, Gone> {
        val entry = gone[id] ?: return gone
        return if (entry.state != state) gone - id else gone
    }
}
