package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeLeftRulesTest {
    private val now = 1_700_000_000_000L

    // ---- remaining ----

    @Test
    fun remainingIsZeroAtTheMomentAndAfter() {
        assertEquals(0L, TimeLeft.remaining(now, now))
        assertEquals(0L, TimeLeft.remaining(now - 1, now))
        assertEquals(0L, TimeLeft.remaining(now - 123_456, now))
    }

    @Test
    fun remainingRoundsUpAroundWholeSeconds() {
        assertEquals(1L, TimeLeft.remaining(now + 1, now))
        assertEquals(1L, TimeLeft.remaining(now + 999, now))
        assertEquals(1L, TimeLeft.remaining(now + 1_000, now))
        assertEquals(2L, TimeLeft.remaining(now + 1_001, now))
        assertEquals(2L, TimeLeft.remaining(now + 2_000, now))
        assertEquals(3L, TimeLeft.remaining(now + 2_001, now))
        assertEquals(60L, TimeLeft.remaining(now + 59_001, now))
        assertEquals(60L, TimeLeft.remaining(now + 60_000, now))
        assertEquals(61L, TimeLeft.remaining(now + 60_001, now))
    }

    @Test
    fun remainingWithExtremeTimesDoesNotOverflow() {
        assertTrue(TimeLeft.remaining(Long.MAX_VALUE, Long.MIN_VALUE) > 0)
        assertEquals(0L, TimeLeft.remaining(Long.MIN_VALUE, Long.MAX_VALUE))
    }

    // ---- nextTick, one countdown ----

    @Test
    fun nextTickInTheSecondsBand() {
        assertEquals(500L, TimeLeft.nextTick(now + 3_500, now))
        assertEquals(1_000L, TimeLeft.nextTick(now + 7_000, now))
        assertEquals(1L, TimeLeft.nextTick(now + 4_001, now))
        assertEquals(250L, TimeLeft.nextTick(now + 250, now))
        assertEquals(1_000L, TimeLeft.nextTick(now + 1_000, now))
        // 9:59 (599 s) → 9:58
        assertEquals(1_000L, TimeLeft.nextTick(now + 599_000, now))
    }

    @Test
    fun nextTickIsNullOnceFinished() {
        assertNull(TimeLeft.nextTick(now, now))
        assertNull(TimeLeft.nextTick(now - 1, now))
        assertNull(TimeLeft.nextTick(now - 86_400_000, now))
    }

    @Test
    fun nextTickAtExactlyTenMinutes() {
        // 600 s reads "10m"; 599 s reads "9:59".
        assertEquals(1_000L, TimeLeft.nextTick(now + 600_000, now))
        // 600.001 s → 601 s, still "10m" until 599 s: 1.001 s.
        assertEquals(1_001L, TimeLeft.nextTick(now + 600_001, now))
    }

    @Test
    fun nextTickInTheMinutesBand() {
        // 700.5 s → 701 s, reads 11m (660..719), changes when 659 s remain.
        assertEquals(41_500L, TimeLeft.nextTick(now + 700_500, now))
        // 1,260 s exactly 21m, changes at 1,259.
        assertEquals(1_000L, TimeLeft.nextTick(now + 1_260_000, now))
        // 1,319 s still 21m, changes at 1,259: 60 s.
        assertEquals(60_000L, TimeLeft.nextTick(now + 1_319_000, now))
        // 3,599 s reads 59m (3,540..3,599): changes at 3,539.
        assertEquals(60_000L, TimeLeft.nextTick(now + 3_599_000, now))
    }

    @Test
    fun nextTickAtExactlyAnHour() {
        // 3,600 s reads "1h 0m"; 3,599 s reads "59m".
        assertEquals(1_000L, TimeLeft.nextTick(now + 3_600_000, now))
        assertEquals(60_000L, TimeLeft.nextTick(now + 3_659_000, now))
        assertEquals(1_200L, TimeLeft.nextTick(now + 3_600_200, now))
    }

    @Test
    fun nextTickInTheHoursBand() {
        // 6h 5m 30s = 21,930 s: reads 6h 5m (21,900..21,959), changes at 21,899.
        assertEquals(31_000L, TimeLeft.nextTick(now + 21_930_000, now))
        // 86,399 s reads 23h 59m (86,340..86,399).
        assertEquals(60_000L, TimeLeft.nextTick(now + 86_399_000, now))
    }

    @Test
    fun nextTickAtExactlyADay() {
        // 86,400 s reads "1d 0h"; 86,399 s reads "23h 59m".
        assertEquals(1_000L, TimeLeft.nextTick(now + 86_400_000, now))
        assertEquals(3_600_000L, TimeLeft.nextTick(now + 89_999_000, now))
    }

    @Test
    fun nextTickInTheDaysBand() {
        // 3d 1h 20m = 264,000 + 1,200 + ... = 3*86,400 + 3,600 + 1,200 = 264,000 s.
        val s = 3 * 86_400L + 3_600 + 1_200
        // Reads 3d 1h from 3*86,400+3,600 = 262,800; changes at 262,799.
        assertEquals((s - 262_799) * 1_000, TimeLeft.nextTick(now + s * 1_000, now))
        assertEquals(1L, TimeLeft.nextTick(now + 262_799_001, now))
    }

    @Test
    fun nextTickIsAlwaysAboveZeroAndLandsOnTheChange() {
        val lefts = listOf(1L, 999L, 1_000L, 1_001L, 599_999L, 600_000L, 600_001L, 659_999L, 3_599_999L,
            3_600_000L, 3_600_001L, 86_399_999L, 86_400_000L, 86_400_001L, 400_000_123L)
        for (left in lefts) {
            val at = now + left
            val tick = TimeLeft.nextTick(at, now)!!
            assertTrue("left=$left", tick > 0)
            assertNotEquals("left=$left", reading(at, now), reading(at, now + tick))
            assertEquals("left=$left", reading(at, now), reading(at, now + tick - 1))
        }
    }

    @Test
    fun walkingFromOverADayDownToZero() {
        val at = now + 2 * 86_400_000L + 5_000_123L
        var t = now
        var steps = 0
        while (true) {
            val tick = TimeLeft.nextTick(at, t) ?: break
            assertTrue(tick > 0)
            val before = reading(at, t)
            val justBefore = reading(at, t + tick - 1)
            val after = reading(at, t + tick)
            assertEquals("held until a millisecond before at t=$t", before, justBefore)
            assertNotEquals("changed at t=${t + tick}", before, after)
            // Nothing in between reads differently: the change is the first one.
            t += tick
            steps++
        }
        assertEquals(at, t)
        assertEquals(0L, TimeLeft.remaining(at, t))
        assertNull(TimeLeft.nextTick(at, t))
        // 2 days → 1 day: hours (49 hour changes down to "1d 0h"→ "23h 59m"), minutes, then seconds.
        assertTrue(steps > 600)
    }

    @Test
    fun walkingVisitsEverySecondInTheLastTenMinutes() {
        val at = now + 600_000L
        var t = now
        val readings = mutableListOf<Long>()
        while (true) {
            val tick = TimeLeft.nextTick(at, t) ?: break
            t += tick
            readings += TimeLeft.remaining(at, t)
        }
        assertEquals((599L downTo 0L).toList(), readings)
    }

    // ---- nextTick, several ----

    @Test
    fun severalTheSoonestWins() {
        val at = listOf(now + 3_500L, now + 700_500L, now + 1_250L)
        assertEquals(250L, TimeLeft.nextTick(now, at))
    }

    @Test
    fun severalIgnoresNullsAndFinished() {
        val at = listOf(null, now - 5_000L, now, now + 700_500L, null)
        assertEquals(41_500L, TimeLeft.nextTick(now, at))
    }

    @Test
    fun severalWithNothingLeftGivesMost() {
        assertEquals(60_000L, TimeLeft.nextTick(now, emptyList()))
        assertEquals(60_000L, TimeLeft.nextTick(now, listOf(null, null)))
        assertEquals(60_000L, TimeLeft.nextTick(now, listOf(now, now - 1)))
    }

    @Test
    fun severalIsCappedByMost() {
        // Over a day: next change in an hour, capped at a minute.
        // 91,800 s reads "1d 1h" until 89,999 s: 1,801 s away.
        assertEquals(1_801_000L, TimeLeft.nextTick(now, listOf(now + 91_800_000L), most = 86_400_000L))
        assertEquals(60_000L, TimeLeft.nextTick(now, listOf(now + 91_800_000L)))
        assertEquals(10_000L, TimeLeft.nextTick(now, listOf(now + 91_800_000L), most = 10_000L))
        assertEquals(10_000L, TimeLeft.nextTick(now, listOf(null), most = 10_000L))
        assertEquals(3_600_000L, TimeLeft.nextTick(now, listOf(now + 89_999_000L), most = 86_400_000L))
        assertEquals(500L, TimeLeft.nextTick(now, listOf(now + 3_500L), most = 10_000L))
    }

    @Test
    fun severalIsAtLeastOne() {
        assertEquals(1L, TimeLeft.nextTick(now, listOf(now + 4_001L)))
        assertEquals(1L, TimeLeft.nextTick(now, emptyList(), most = 0L))
        assertEquals(1L, TimeLeft.nextTick(now, listOf(now + 3_500L), most = -40L))
    }

    /** What a countdown reads, independently of the code under test: the band and the numbers it shows. */
    private fun reading(at: Long, t: Long): String {
        val left = at - t
        val s = if (left <= 0) 0 else (left + 999) / 1_000
        return when {
            s < 600 -> "s ${s / 60} ${s % 60}"
            s < 3_600 -> "m ${s / 60}"
            s < 86_400 -> "hm ${s / 3_600} ${s % 3_600 / 60}"
            else -> "dh ${s / 86_400} ${s % 86_400 / 3_600}"
        }
    }
}
