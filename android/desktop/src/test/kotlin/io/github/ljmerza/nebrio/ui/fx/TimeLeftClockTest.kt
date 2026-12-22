package io.github.ljmerza.nebrio.ui.fx

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TimeLeftClockTest {
    @get:Rule
    val rule = createComposeRule()

    /** A clock of the test's own: an epoch of its choosing plus the test's virtual time, so the two never drift. */
    private val epoch = 5_000_000L
    private val fake: Long get() = epoch + rule.mainClock.currentTime
    private var reads = 0
    private val clock: () -> Long = { reads++; fake }

    private fun advance(ms: Long) {
        rule.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
        rule.waitForIdle()
    }

    /**
     * Moves both clocks by 20 ms, more than a frame. With autoAdvance off, the test's composition only recomposes on
     * a frame, so this is how a new reading (or new moments) reaches the screen. Never used across a deadline.
     */
    private fun settle() = advance(20)

    @Test
    fun wallClockAtFirstCompositionThenMovesOn() {
        val before = System.currentTimeMillis()
        var seen = 0L
        rule.setContent { seen = rememberTimeLeftNow(before + 300L, null) }
        rule.waitForIdle()
        val after = System.currentTimeMillis()
        val first = seen
        assertTrue("first=$first in $before..$after", first in before..after)
        Thread.sleep(20)
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        assertTrue("moved on: $seen > $first", seen > first)
        assertTrue(seen <= System.currentTimeMillis())
    }

    @Test
    fun wallClockStartsOverWhenTheMomentsChange() {
        val start = System.currentTimeMillis()
        var target by mutableStateOf<Long?>(null)
        var seen = 0L
        rule.setContent { seen = rememberTimeLeftNow(target) }
        rule.waitForIdle()
        val first = seen
        Thread.sleep(20)
        target = start + 30_000L
        rule.waitForIdle()
        assertTrue("restarted: $seen > $first", seen > first)
    }

    @Test
    fun firstReading() {
        rule.mainClock.autoAdvance = false
        var seen = 0L
        rule.setContent { seen = rememberCountdownNowWith(clock, listOf(fake + 3_500L)) }
        rule.waitForIdle()
        assertEquals(5_000_000L, seen)
        assertEquals(1, reads)
    }

    @Test
    fun readsAgainJustAfterTheSoonestChangePlusFive() {
        rule.mainClock.autoAdvance = false
        val start = fake
        var seen = 0L
        // Soonest change: 500 ms (3.5 s left); the other one changes in 41.5 s.
        rule.setContent { seen = rememberCountdownNowWith(clock, listOf(null, start + 700_500L, start + 3_500L)) }
        rule.waitForIdle()
        assertEquals(start, seen)
        assertEquals(1, reads)
        advance(504)
        assertEquals(1, reads)
        assertEquals(start, seen)
        advance(1)
        assertEquals(2, reads)
        settle()
        assertEquals(start + 505, seen)
        // From 505 ms in, 2,995 ms are left: reads 3, changes in 995 ms, so the next reading is at 1,505 ms.
        advance(979)
        assertEquals(2, reads)
        assertEquals(start + 505, seen)
        advance(1)
        assertEquals(3, reads)
        settle()
        assertEquals(start + 1_505, seen)
    }

    @Test
    fun atMostAMinuteWithNothingToCount() {
        rule.mainClock.autoAdvance = false
        val start = fake
        var seen = 0L
        rule.setContent { seen = rememberCountdownNowWith(clock, listOf(null, start - 10L, start)) }
        rule.waitForIdle()
        advance(60_004)
        assertEquals(1, reads)
        advance(1)
        assertEquals(2, reads)
        settle()
        assertEquals(start + 60_005, seen)
    }

    @Test
    fun atMostAMinuteWithAFarCountdown() {
        rule.mainClock.autoAdvance = false
        val start = fake
        // 3 days and 30 minutes: reads "3d 0h" for another 30 minutes, but the screen looks after a minute.
        rule.setContent { rememberCountdownNowWith(clock, listOf(start + 3 * 86_400_000L + 1_800_000L)) }
        rule.waitForIdle()
        advance(60_004)
        assertEquals(1, reads)
        advance(1)
        assertEquals(2, reads)
    }

    @Test
    fun startsOverAtOnceWhenTheMomentsChange() {
        rule.mainClock.autoAdvance = false
        val start = fake
        val far = start + 1_000_000_000L
        var moments by mutableStateOf(listOf<Long?>(far))
        var seen = 0L
        rule.setContent { seen = rememberCountdownNowWith(clock, moments) }
        rule.waitForIdle()
        assertEquals(1, reads)
        advance(300)
        // An equal list is not a change.
        moments = listOf(far)
        settle()
        assertEquals(1, reads)
        assertEquals(start, seen)
        // A different list: read at once (on the next frame, before 340 ms), then wait from there.
        moments = listOf(far, start + 1_000L)
        settle()
        assertEquals(2, reads)
        assertTrue("read on the change: $seen", seen in start + 321..start + 340)
        // Under a second left from the new reading: the next change is when it reaches 0, so a reading at 1,005 ms.
        advance(664)
        assertEquals(2, reads)
        advance(1)
        assertEquals(3, reads)
        settle()
        assertEquals(start + 1_005, seen)
        // Now only the far one is left: a minute (plus 5 ms) from the last reading, at 61,010 ms.
        advance(59_984)
        assertEquals(3, reads)
        advance(1)
        assertEquals(4, reads)
    }

    @Test
    fun aNewClockAloneDoesNotStartOverButIsUsedNext() {
        rule.mainClock.autoAdvance = false
        val start = fake
        var otherReads = 0
        val other: () -> Long = { otherReads++; fake + 1_000_000L }
        var useOther by mutableStateOf(false)
        var seen = 0L
        rule.setContent { seen = rememberCountdownNowWith(if (useOther) other else clock, listOf(start + 3_500L)) }
        rule.waitForIdle()
        advance(100)
        useOther = true
        settle()
        assertEquals(1, reads)
        assertEquals(0, otherReads)
        assertEquals(start, seen)
        advance(384)
        assertEquals(0, otherReads)
        advance(1)
        assertEquals(1, otherReads)
        assertEquals(1, reads)
        settle()
        assertEquals(start + 505 + 1_000_000L, seen)
    }

    @Test
    fun stopsWhenItLeavesTheComposition() {
        rule.mainClock.autoAdvance = false
        val start = fake
        var shown by mutableStateOf(true)
        rule.setContent { if (shown) rememberCountdownNowWith(clock, listOf(start + 3_500L)) }
        rule.waitForIdle()
        advance(200)
        shown = false
        settle()
        advance(120_000)
        assertEquals(1, reads)
    }
}
