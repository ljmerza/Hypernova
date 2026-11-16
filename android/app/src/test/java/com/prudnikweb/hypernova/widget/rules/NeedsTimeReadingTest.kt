package com.prudnikweb.hypernova.widget.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NeedsTimeReadingTest {
    private val zone = TimeZone.getTimeZone("Europe/Berlin")
    private val day = 24 * 60 * 60 * 1000L

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(y, mo - 1, d, h, mi, s)
        }.timeInMillis

    @Test fun sameDayReadsTheTimeUntilMidnight() {
        val t = at(2026, 3, 10, 9, 15)
        val r = TimeReading.read(t, at(2026, 3, 10, 23, 59, 59), zone)
        assertEquals(TimeReading.Form.Clock, r.form)
        assertEquals(at(2026, 3, 11, 0, 0), r.nextAt)
    }

    @Test fun acrossMidnightReadsTheWeekday() {
        val t = at(2026, 3, 10, 23, 50)
        val r = TimeReading.read(t, at(2026, 3, 11, 0, 0), zone)
        assertEquals(TimeReading.Form.WeekdayClock, r.form)
        assertEquals(t + 6 * day, r.nextAt)
    }

    @Test fun justUnderSixDaysIsStillTheWeekday() {
        val t = at(2026, 3, 10, 12, 0)
        val r = TimeReading.read(t, t + 6 * day - 1, zone)
        assertEquals(TimeReading.Form.WeekdayClock, r.form)
        assertEquals(t + 6 * day, r.nextAt)
    }

    @Test fun atSixDaysItReadsTheDateForever() {
        val t = at(2026, 3, 10, 12, 0)
        val r = TimeReading.read(t, t + 6 * day, zone)
        assertEquals(TimeReading.Form.Date, r.form)
        assertNull(r.nextAt)
        assertEquals(TimeReading.Form.Date, TimeReading.read(t, t + 400 * day, zone).form)
    }

    @Test fun midnightFollowsTheZoneGiven() {
        val utc = TimeZone.getTimeZone("UTC")
        // 23:30 UTC on the 10th is 00:30 on the 11th in Berlin (winter time).
        val t = Calendar.getInstance(utc).apply { clear(); set(2026, 0, 10, 23, 30) }.timeInMillis
        val now = t + 20 * 60 * 1000L
        assertEquals(TimeReading.Form.Clock, TimeReading.read(t, now, utc).form)
        val berlin = TimeReading.read(t, now, zone)
        assertEquals(TimeReading.Form.Clock, berlin.form)
        assertEquals(at(2026, 1, 12, 0, 0), berlin.nextAt)
        // And the UTC midnight is an hour later than Berlin's 00:00 of the 11th.
        assertEquals(t + 30 * 60 * 1000L, TimeReading.read(t, now, utc).nextAt)
    }

    @Test fun midnightAcrossASummerTimeChange() {
        // Berlin moves to summer time on 29 March 2026: that day has 23 hours.
        val t = at(2026, 3, 29, 1, 0)
        val r = TimeReading.read(t, t, zone)
        assertEquals(at(2026, 3, 30, 0, 0), r.nextAt)
        assertEquals(23 * 60 * 60 * 1000L - 60 * 60 * 1000L, r.nextAt!! - t)
    }

    @Test fun sameDayInTheFutureStillReadsTheTime() {
        val now = at(2026, 3, 10, 9, 0)
        val r = TimeReading.read(now + 60_000, now, zone)
        assertEquals(TimeReading.Form.Clock, r.form)
        assertEquals(at(2026, 3, 11, 0, 0), r.nextAt)
    }
}
