package com.prudnikweb.hypernova.ui.usage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LogicTest {
    private val reset = 1_000L * WEEK_MS
    private val start = reset - WEEK_MS

    private fun week(used: Float, kind: WindowKind = WindowKind.Week, resetsAt: Long? = reset, limited: Boolean = false) =
        UsageWindowRow(kind, "7 days", used, resetsAt, limited)

    @Test fun nullForShortOrUnknownReset() {
        assertNull(forecast(UsageWindowRow(WindowKind.Short, "5 hours", 0.5f, reset), start + DAY_MS))
        assertNull(forecast(week(0.5f, resetsAt = null), start + DAY_MS))
        assertNotNull(forecast(week(0.5f, kind = WindowKind.ModelWeek), start + DAY_MS))
    }

    @Test fun dayBoundaries() {
        assertEquals(1, forecast(week(0.1f), start)!!.dayOfWindow)
        assertEquals(1, forecast(week(0.1f), start + DAY_MS - 1)!!.dayOfWindow)
        assertEquals(2, forecast(week(0.1f), start + DAY_MS)!!.dayOfWindow)
        assertEquals(6, forecast(week(0.1f), start + 6 * DAY_MS - 1)!!.dayOfWindow)
        assertEquals(7, forecast(week(0.1f), start + 6 * DAY_MS)!!.dayOfWindow)
        assertEquals(7, forecast(week(0.1f), reset - 1)!!.dayOfWindow)
        assertEquals(7, forecast(week(0.1f), reset)!!.daysInWindow)
    }

    @Test fun clamping() {
        val before = forecast(week(0.3f), start - 5 * DAY_MS)!!
        assertEquals(1, before.dayOfWindow)
        assertEquals(30, before.overPercent)
        assertNull(before.runsOutAtMs)
        val after = forecast(week(0.3f), reset + 3 * DAY_MS)!!
        assertEquals(7, after.dayOfWindow)
        assertEquals(-70, after.overPercent)
    }

    @Test fun overPercentRounds() {
        // 2 days of 7 = 28.571% elapsed
        assertEquals(5, forecast(week(0.34f), start + 2 * DAY_MS)!!.overPercent)   // 5.43
        assertEquals(-5, forecast(week(0.24f), start + 2 * DAY_MS)!!.overPercent)  // -4.57
        assertEquals(0, forecast(week(0.5f), start + WEEK_MS / 2)!!.overPercent)
    }

    @Test fun under12HoursNoRunsOut() {
        assertNull(forecast(week(0.9f), start + 12 * HOUR_MS - 1)!!.runsOutAtMs)
        val p = forecast(week(0.9f), start + 12 * HOUR_MS)!!
        assertEquals(start + (12 * HOUR_MS / 0.9f.toDouble()).toLong(), p.runsOutAtMs)
    }

    @Test fun runsOutOnlyStrictlyBeforeReset() {
        // used 50% at half the window: runs out exactly at reset -> null
        assertNull(forecast(week(0.5f), start + WEEK_MS / 2)!!.runsOutAtMs)
        // under pace: after reset -> null
        assertNull(forecast(week(0.2f), start + 3 * DAY_MS)!!.runsOutAtMs)
        // over pace: 50% after 2 days -> runs out at day 4
        assertEquals(start + 4 * DAY_MS, forecast(week(0.5f), start + 2 * DAY_MS)!!.runsOutAtMs)
    }

    @Test fun zeroUsedNeverRunsOut() {
        val p = forecast(week(0f), start + 3 * DAY_MS)!!
        assertNull(p.runsOutAtMs)
        assertEquals(-43, p.overPercent)
    }

    @Test fun durations() {
        assertNull(durationWords(0))
        assertNull(durationWords(-5))
        assertEquals("in under a minute", durationWords(1))
        assertEquals("in under a minute", durationWords(MINUTE_MS - 1))
        assertEquals("in 1m", durationWords(MINUTE_MS))
        assertEquals("in 59m", durationWords(HOUR_MS - 1))
        assertEquals("in 1h 0m", durationWords(HOUR_MS))
        assertEquals("in 2h 50m", durationWords(2 * HOUR_MS + 50 * MINUTE_MS))
        assertEquals("in 23h 59m", durationWords(DAY_MS - 1))
        assertEquals("in 1d 0h", durationWords(DAY_MS))
        assertEquals("in 5d 1h", durationWords(5 * DAY_MS + HOUR_MS + 30 * MINUTE_MS))
    }

    @Test fun barTones() {
        fun t(u: Float, limited: Boolean = false) = barTone(UsageWindowRow(WindowKind.Short, "x", u, null, limited))
        assertEquals(BarTone.Normal, t(0.79f))
        assertEquals(BarTone.Warn, t(0.80f))
        assertEquals(BarTone.Danger, t(1.0f))
        assertEquals(BarTone.Danger, t(0.1f, limited = true))
    }

    @Test fun dayWords() {
        assertEquals("Sat", dayWordFrom("Sat 9:00 AM"))
        assertEquals("Thu", dayWordFrom("Thu, 9:00"))
        assertEquals("tomorrow", dayWordFrom("Tomorrow 9:00"))
        assertNull(dayWordFrom("8:40 PM"))
        assertNull(dayWordFrom(""))
        assertEquals("Runs out early at this pace", runsOutWords(0, 0) { _, _ -> "8:40 PM" })
        assertEquals("Runs out Sat at this pace", runsOutWords(0, 0) { _, _ -> "Sat 8:40 PM" })
    }

    @Test fun paceWording() {
        assertEquals("5% over pace", paceWords(5))
        assertEquals("2% over pace", paceWords(2))
        assertEquals("On pace", paceWords(1))
        assertEquals("On pace", paceWords(0))
        assertEquals("On pace", paceWords(-1))
        assertEquals("2% under pace", paceWords(-2))
    }
}
