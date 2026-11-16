package com.prudnikweb.hypernova.ui.fx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountdownRulesTest {
    private val t0 = 1_763_000_000_123L

    /** Compares as Longs, so an Int literal can be expected of a Long answer. */
    private fun assertEquals(expected: Long, actual: Long?) = org.junit.Assert.assertEquals(expected, actual)

    /** What a countdown with [s] seconds left reads, by the table: a band and a number within it. */
    private fun reading(s: Long): Pair<Int, Long> = when {
        s < 600 -> 0 to s
        s < 86_400 -> 1 to s / 60
        else -> 2 to s / 3_600
    }

    @Test
    fun secondsRoundUp() {
        val at = t0 + 5_000
        assertEquals(5, Countdown.seconds(at, t0))
        assertEquals(5, Countdown.seconds(at, t0 + 1))
        assertEquals(5, Countdown.seconds(at, t0 + 999))
        assertEquals(4, Countdown.seconds(at, t0 + 1_000))
        assertEquals(1, Countdown.seconds(at, at - 1_000))
        assertEquals(1, Countdown.seconds(at, at - 1))
        assertEquals(2, Countdown.seconds(at, at - 1_001))
    }

    @Test
    fun secondsAtAndAfterTheMoment() {
        val at = t0
        assertEquals(0, Countdown.seconds(at, at))
        assertEquals(0, Countdown.seconds(at, at + 1))
        assertEquals(0, Countdown.seconds(at, at + 3_600_000))
    }

    @Test
    fun nextChangeInTheSecondsBand() {
        // 186.4 s left reads 3:07 (rounded up), and reads 3:06 in 400 ms
        val at = t0 + 187_000 - 600
        assertEquals(187, Countdown.seconds(at, t0))
        val n = Countdown.nextChange(at, t0)!!
        assertEquals(400, n)
        assertEquals(186, Countdown.seconds(at, t0 + n))
        assertEquals(187, Countdown.seconds(at, t0 + n - 1))
        // exactly on a whole second: a full second until the next reading
        assertEquals(1_000, Countdown.nextChange(t0 + 42_000, t0))
    }

    @Test
    fun nextChangeInTheMinutesBand() {
        // 45m 30.5s left: reads 45m until 44m59s
        val at = t0 + (45 * 60 + 30) * 1_000L + 500
        val n = Countdown.nextChange(at, t0)!!
        assertEquals(31_500, n)
        assertEquals(45 * 60 - 1L, Countdown.seconds(at, t0 + n))
        assertEquals(45 * 60L, Countdown.seconds(at, t0 + n - 1))
        // hours and minutes: 6h 5m 0s exactly -> one second to 6h 4m 59s
        val at2 = t0 + (6 * 3_600 + 5 * 60) * 1_000L
        assertEquals(1_000, Countdown.nextChange(at2, t0))
    }

    @Test
    fun nextChangeInTheHoursBand() {
        // 3d 1h 20m left: reads 3d 1h until 3d 0h 59m 59s
        val at = t0 + (3 * 86_400 + 3_600 + 20 * 60) * 1_000L
        val n = Countdown.nextChange(at, t0)!!
        assertEquals(20 * 60 * 1_000L + 1_000, n)
        assertEquals(3 * 86_400 + 3_600 - 1L, Countdown.seconds(at, t0 + n))
        assertEquals(3 * 86_400 + 3_600L, Countdown.seconds(at, t0 + n - 1))
    }

    @Test
    fun edgeAtTenMinutes() {
        // exactly 600 s: reads 10m, the next reading is 9:59 one second later
        assertEquals(1_000, Countdown.nextChange(t0 + 600_000, t0))
        // 600.001 s rounds up to 601 s: still 10m, until 599 s
        assertEquals(1_001, Countdown.nextChange(t0 + 600_001, t0))
        // 599 s: the seconds band, one second at a time
        assertEquals(1_000, Countdown.nextChange(t0 + 599_000, t0))
        // 659 s still reads 10m
        assertEquals(60_000, Countdown.nextChange(t0 + 659_000, t0))
    }

    @Test
    fun edgeAtADay() {
        // exactly a day: 1d 0h, the next reading is 23h 59m one second later
        assertEquals(1_000, Countdown.nextChange(t0 + 86_400_000, t0))
        // a second under a day: 23h 59m, which holds 59 seconds more, until 23h 58m
        assertEquals(60_000, Countdown.nextChange(t0 + 86_399_000, t0))
        // a day and an hour less a second: still 1d 0h
        assertEquals(3_600_000, Countdown.nextChange(t0 + 86_400_000 + 3_599_000, t0))
    }

    @Test
    fun nullOnceAtZero() {
        assertNull(Countdown.nextChange(t0, t0))
        assertNull(Countdown.nextChange(t0, t0 + 1))
        assertNull(Countdown.nextChange(t0 - 99_999, t0))
        assertEquals(1, Countdown.nextChange(t0 + 1, t0))
    }

    @Test
    fun walkingDownToZero() {
        val at = t0 + (11 * 60 + 23) * 1_000L + 456 // over ten minutes
        var now = t0
        var jumps = 0
        while (true) {
            val n = Countdown.nextChange(at, now) ?: break
            assertTrue(n >= 1)
            val before = reading(Countdown.seconds(at, now))
            // held until a millisecond before
            assertEquals(before, reading(Countdown.seconds(at, now + n - 1)))
            now += n
            jumps++
            // and just changed
            assertNotEquals(before, reading(Countdown.seconds(at, now)))
            assertTrue(jumps < 10_000)
        }
        assertEquals(at, now)
        assertEquals(0, Countdown.seconds(at, now))
        assertNull(Countdown.nextChange(at, now))
        // 683.456 s left rounds to 684: 10m and 11m readings take 2 jumps (684->659, 659->599), then 599 seconds
        assertEquals(2 + 599, jumps)
    }

    @Test
    fun walkingFromDaysDownToZero() {
        val at = t0 + (2 * 86_400 + 3 * 3_600 + 7 * 60 + 9) * 1_000L + 1
        var now = t0
        while (true) {
            val n = Countdown.nextChange(at, now) ?: break
            val before = reading(Countdown.seconds(at, now))
            assertEquals(before, reading(Countdown.seconds(at, now + n - 1)))
            now += n
            assertNotEquals(before, reading(Countdown.seconds(at, now)))
        }
        assertEquals(at, now)
    }

    @Test
    fun severalSoonestWins() {
        val a = t0 + 5_300 // seconds band: 300 ms
        val b = t0 + 700_000 // minutes band: 700 - 659 = 41 s
        assertEquals(300, Countdown.nextChange(t0, listOf(b, a)))
        assertEquals(41_000, Countdown.nextChange(t0, listOf(b)))
    }

    @Test
    fun severalIgnoresNullsAndFinished() {
        val b = t0 + 700_000
        assertEquals(41_000, Countdown.nextChange(t0, listOf(null, t0, t0 - 50, b, null)))
    }

    @Test
    fun severalNothingLeftGivesMost() {
        assertEquals(60_000, Countdown.nextChange(t0, emptyList()))
        assertEquals(60_000, Countdown.nextChange(t0, listOf(null, null)))
        assertEquals(60_000, Countdown.nextChange(t0, listOf(t0 - 1, t0)))
        // a far countdown is still capped at a minute
        assertEquals(60_000, Countdown.nextChange(t0, listOf(t0 + 5 * 86_400_000L + 3_599_000)))
    }

    @Test
    fun severalCustomMost() {
        assertEquals(250, Countdown.nextChange(t0, listOf(t0 + 700_000), most = 250))
        assertEquals(250, Countdown.nextChange(t0, emptyList(), most = 250))
        assertEquals(300, Countdown.nextChange(t0, listOf(t0 + 5_300), most = 10_000))
        assertEquals(3_600_000, Countdown.nextChange(t0, listOf(t0 + 5 * 86_400_000L + 3_599_000), most = Long.MAX_VALUE))
    }

    @Test
    fun severalAtLeastOne() {
        assertEquals(1, Countdown.nextChange(t0, listOf(t0 + 1)))
        assertEquals(1, Countdown.nextChange(t0, emptyList(), most = 0))
        assertEquals(1, Countdown.nextChange(t0, listOf(t0 + 9_000), most = -40))
    }
}
