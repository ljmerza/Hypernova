package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class WordsForClockTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val utc = ZoneId.of("UTC")
    private val auckland = ZoneId.of("Pacific/Auckland")

    private fun ms(text: String, zone: ZoneId): Long =
        LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun say(t: String, now: String, zone: ZoneId = berlin, locale: Locale = Locale.US): String =
        dayClock(ms(t, zone), ms(now, zone), zone, locale, { clockTime(it, true, locale) }, { d, c -> "$d|$c" })

    // ── clockTime ──

    @Test fun twentyFourHour() {
        assertEquals("7:05", clockTime(LocalTime.of(7, 5), true, Locale.US))
        assertEquals("19:05", clockTime(LocalTime.of(19, 5), true, Locale.US))
        assertEquals("0:00", clockTime(LocalTime.MIDNIGHT, true, Locale.GERMANY))
        assertEquals("23:59", clockTime(LocalTime.of(23, 59, 59), true, Locale.GERMANY))
        assertEquals("12:00", clockTime(LocalTime.NOON, true, Locale.GERMANY))
        assertEquals("12:30", clockTime(LocalTime.of(12, 30), true, Locale.US))
    }

    @Test fun twelveHourUs() {
        assertEquals("7:05 PM", clockTime(LocalTime.of(19, 5), false, Locale.US))
        assertEquals("7:05 AM", clockTime(LocalTime.of(7, 5), false, Locale.US))
        assertEquals("12:00 AM", clockTime(LocalTime.MIDNIGHT, false, Locale.US))
        assertEquals("12:59 AM", clockTime(LocalTime.of(0, 59), false, Locale.US))
        assertEquals("1:00 AM", clockTime(LocalTime.of(1, 0), false, Locale.US))
        assertEquals("11:59 AM", clockTime(LocalTime.of(11, 59), false, Locale.US))
        assertEquals("12:00 PM", clockTime(LocalTime.NOON, false, Locale.US))
        assertEquals("12:01 PM", clockTime(LocalTime.of(12, 1), false, Locale.US))
        assertEquals("11:59 PM", clockTime(LocalTime.of(23, 59), false, Locale.US))
    }

    @Test fun twelveHourOtherLocaleUsesItsMarker() {
        val ko = Locale.KOREA
        assertEquals("12:00 오전", clockTime(LocalTime.MIDNIGHT, false, ko))
        assertEquals("12:00 오후", clockTime(LocalTime.NOON, false, ko))
        assertEquals("7:05 오후", clockTime(LocalTime.of(19, 5), false, ko))
        assertEquals("0:00", clockTime(LocalTime.MIDNIGHT, true, ko))
    }

    // ── dayClock ──

    @Test fun today() {
        assertEquals("9:15", say("2026-11-16T09:15", "2026-11-16T18:00"))
        assertEquals("0:00", say("2026-11-16T00:00", "2026-11-16T23:59"))
        assertEquals("23:59", say("2026-11-16T23:59", "2026-11-16T00:00"))
    }

    @Test fun yesterdayAndTomorrow() {
        assertEquals("Sun|23:59", say("2026-11-15T23:59", "2026-11-16T00:01"))
        assertEquals("Tue|0:01", say("2026-11-17T00:01", "2026-11-16T23:59"))
    }

    @Test fun sixDaysEitherWay() {
        assertEquals("Tue|8:00", say("2026-11-10T08:00", "2026-11-16T23:00"))
        assertEquals("Sun|20:00", say("2026-11-22T20:00", "2026-11-16T01:00"))
    }

    @Test fun sevenDaysEitherWay() {
        assertEquals("9 Nov|23:00", say("2026-11-09T23:00", "2026-11-16T00:30"))
        assertEquals("23 Nov|0:30", say("2026-11-23T00:30", "2026-11-16T23:00"))
        assertEquals("1 Jan|12:00", say("2027-01-01T12:00", "2026-11-16T12:00"))
    }

    @Test fun otherLocaleNames() {
        assertEquals("Mo.|8:00", say("2026-11-16T08:00", "2026-11-18T08:00", locale = Locale.GERMANY))
        assertEquals("5 Nov.|8:00", say("2026-11-05T08:00", "2026-11-18T08:00", locale = Locale.GERMANY))
    }

    @Test fun acrossChangeOfClocks() {
        // Berlin's clocks went forward at 2:00 on 29 March 2026: under 24 hours apart, yet yesterday.
        assertEquals("Sun|1:30", say("2026-03-29T01:30", "2026-03-30T00:15"))
        // Same day on either side of the change.
        assertEquals("3:30", say("2026-03-29T03:30", "2026-03-29T00:30"))
        // And back at 3:00 on 25 October 2026: a 25-hour day is still one day.
        assertEquals("0:10", say("2026-10-25T00:10", "2026-10-25T23:50"))
        assertEquals("Sat|23:30", say("2026-10-24T23:30", "2026-10-25T23:50"))
        assertEquals("Mon|0:30", say("2026-03-23T00:30", "2026-03-29T23:00"))
        assertEquals("22 Mar|23:30", say("2026-03-22T23:30", "2026-03-29T00:30"))
    }

    @Test fun twoZonesWhereTheDateDiffers() {
        val t = ms("2026-11-16T10:00", utc)
        val now = ms("2026-11-16T12:00", utc)
        val time = { lt: LocalTime -> clockTime(lt, true, Locale.US) }
        val dayAnd = { d: String, c: String -> "$d|$c" }
        assertEquals("10:00", dayClock(t, now, utc, Locale.US, time, dayAnd))
        // In Auckland (UTC+13) t is 23:00 on Monday and now is 1:00 on Tuesday.
        assertEquals("Mon|23:00", dayClock(t, now, auckland, Locale.US, time, dayAnd))
    }

    @Test fun timeGetsTheTimeOfDayInTheZone() {
        val seen = ArrayList<LocalTime>()
        val t = ms("2026-11-16T10:00", utc)
        dayClock(t, t, auckland, Locale.US, { seen.add(it); "x" }, { _, c -> c })
        assertEquals(listOf(LocalTime.of(23, 0)), seen)
    }
}
