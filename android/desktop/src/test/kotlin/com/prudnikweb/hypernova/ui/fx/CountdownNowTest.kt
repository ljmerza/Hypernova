package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CountdownNowTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun givesTheWallClockAtFirstComposition() {
        val before = System.currentTimeMillis()
        var seen = -1L
        rule.setContent { seen = rememberCountdownNow(before + 60_000) }
        rule.waitForIdle()
        val after = System.currentTimeMillis()
        assertTrue("$before <= $seen <= $after", seen in before..after)
    }

    @Test
    fun movesOnAfterAChange() {
        val start = System.currentTimeMillis()
        var seen = -1L
        // 300 ms to the moment: it changes (to 0:00) within half a second
        rule.setContent { seen = rememberCountdownNow(null, start + 300) }
        rule.waitForIdle()
        val first = seen
        rule.waitUntil(timeoutMillis = 2_000) { seen > first }
        assertTrue(seen > first)
    }

    @Test
    fun readsAgainAtTheSoonestChangePlusAFewMilliseconds() {
        // with a clock of our own, so nothing depends on real time
        var clock = 1_000_000L
        var seen = -1L
        rule.mainClock.autoAdvance = false
        rule.setContent { seen = rememberCountdownNowWith({ clock }, listOf(1_000_000L + 2_400)) }
        rule.waitForIdle()
        assertEquals(1_000_000L, seen)
        clock = 1_000_777L
        // the next change is 400 ms away; the clock is read again 5 ms after it
        rule.mainClock.advanceTimeBy(380)
        rule.waitForIdle()
        assertEquals(1_000_000L, seen)
        rule.mainClock.advanceTimeBy(100)
        rule.waitForIdle()
        assertEquals(1_000_777L, seen)
    }

    @Test
    fun startsAgainWhenTheMomentsChange() {
        var clock = 5_000L
        var seen = -1L
        var moments by mutableStateOf(listOf<Long?>(null))
        rule.mainClock.autoAdvance = false
        rule.setContent { seen = rememberCountdownNowWith({ clock }, moments) }
        rule.waitForIdle()
        assertEquals(5_000L, seen)
        // nothing to count: the next look is a minute away, but new moments start it over at once
        clock = 6_234L
        moments = listOf(null, 90_000L)
        rule.mainClock.advanceTimeByFrame() // recomposes with the new moments, starting the reading over
        rule.mainClock.advanceTimeByFrame() // recomposes with the new reading
        rule.waitForIdle()
        assertEquals(6_234L, seen)
    }

    @Test
    fun startsAgainWithTheWallClock() {
        var moments by mutableStateOf(listOf<Long?>(null))
        var seen = -1L
        rule.setContent { seen = rememberCountdownNow(*moments.toTypedArray()) }
        rule.waitForIdle()
        val first = seen
        Thread.sleep(20)
        moments = listOf(System.currentTimeMillis() + 3_600_000)
        rule.waitUntil(timeoutMillis = 2_000) { seen > first }
    }
}
