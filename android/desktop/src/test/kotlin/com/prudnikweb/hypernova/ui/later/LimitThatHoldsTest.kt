package com.prudnikweb.hypernova.ui.later

import com.prudnikweb.hypernova.data.Identity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Which of the account's limits holds a scheduled new session back (LaterHost.kt, [limitThatHolds]): the server names a
 * model's own window `llm_window` (the wire rename's batch wire-last), and that one doesn't hold, as another model can
 * start; nor does one paid on credits.
 */
class LimitThatHoldsTest {
    private val later = 1_000_000L

    private fun resting(window: String, credits: Boolean = false) =
        Identity(condition = Identity.CAPPED, cap = Identity.Cap(window, null, later, null, credits))

    @Test fun theSessionsWindowHolds() = assertEquals("short_window", limitThatHolds(resting("short_window"), 0L)?.bucket)

    @Test fun aModelsOwnWindowDoesNot() = assertNull(limitThatHolds(resting("llm_window"), 0L))

    @Test fun oneOnCreditsDoesNot() = assertNull(limitThatHolds(resting("weekly_window", credits = true), 0L))

    @Test fun theOldWordIsAnyOtherWindow() = assertEquals("model", limitThatHolds(resting("model"), 0L)?.bucket)
}
