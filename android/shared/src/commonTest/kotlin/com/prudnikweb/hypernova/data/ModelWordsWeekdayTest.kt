package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class ModelWordsWeekdayTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val tokyo = TimeZone.getTimeZone("Asia/Tokyo") // UTC+9, no daylight saving

    // Thursday 2026-11-19 09:05 UTC.
    private val thuMorning = 1_795_079_100_000L
    // Thursday 2026-11-19 00:05 UTC.
    private val thuJustAfterMidnight = thuMorning - 9 * 3_600_000L
    // Wednesday 2026-11-18 23:55 UTC.
    private val wedJustBeforeMidnight = thuJustAfterMidnight - 10 * 60_000L
    // Thursday 2026-11-19 12:00 UTC and 11:59 UTC.
    private val thuNoon = thuJustAfterMidnight + (12 * 60 - 5) * 60_000L
    private val thuBeforeNoon = thuNoon - 60_000L

    @Test fun englishUtc() {
        val en = Locale.ENGLISH
        assertEquals("Thu 09:05", LlmWeeks.dayAndTime(thuMorning, true, en, utc))
        assertEquals("Thu 9:05 AM", LlmWeeks.dayAndTime(thuMorning, false, en, utc))
        assertEquals("Thursday" to "09:05", LlmWeeks.dayAndTimeSpoken(thuMorning, true, en, utc))
        assertEquals("Thursday" to "9:05 AM", LlmWeeks.dayAndTimeSpoken(thuMorning, false, en, utc))
    }

    @Test fun englishAroundMidnight() {
        val en = Locale.US
        assertEquals("Thu 00:05", LlmWeeks.dayAndTime(thuJustAfterMidnight, true, en, utc))
        assertEquals("Thu 12:05 AM", LlmWeeks.dayAndTime(thuJustAfterMidnight, false, en, utc))
        assertEquals("Wed 23:55", LlmWeeks.dayAndTime(wedJustBeforeMidnight, true, en, utc))
        assertEquals("Wed 11:55 PM", LlmWeeks.dayAndTime(wedJustBeforeMidnight, false, en, utc))
        assertEquals("Wednesday" to "11:55 PM", LlmWeeks.dayAndTimeSpoken(wedJustBeforeMidnight, false, en, utc))
    }

    @Test fun englishAroundNoon() {
        val en = Locale.US
        assertEquals("Thu 12:00", LlmWeeks.dayAndTime(thuNoon, true, en, utc))
        assertEquals("Thu 12:00 PM", LlmWeeks.dayAndTime(thuNoon, false, en, utc))
        assertEquals("Thu 11:59 AM", LlmWeeks.dayAndTime(thuBeforeNoon, false, en, utc))
        assertEquals("Thursday" to "12:00 PM", LlmWeeks.dayAndTimeSpoken(thuNoon, false, en, utc))
    }

    @Test fun anotherZoneMovesTheDay() {
        val en = Locale.ENGLISH
        // 23:55 Wednesday UTC is 08:55 Thursday in Tokyo; 12:00 UTC is 21:00.
        assertEquals("Thu 08:55", LlmWeeks.dayAndTime(wedJustBeforeMidnight, true, en, tokyo))
        assertEquals("Thu 8:55 AM", LlmWeeks.dayAndTime(wedJustBeforeMidnight, false, en, tokyo))
        assertEquals("Thu 9:00 PM", LlmWeeks.dayAndTime(thuNoon, false, en, tokyo))
        assertEquals("Thursday" to "21:00", LlmWeeks.dayAndTimeSpoken(thuNoon, true, en, tokyo))
        // 15:05 UTC Thursday is 00:05 Friday in Tokyo.
        val fri = thuJustAfterMidnight + 15 * 3_600_000L
        assertEquals("Fri 00:05", LlmWeeks.dayAndTime(fri, true, en, tokyo))
        assertEquals("Fri 12:05 AM", LlmWeeks.dayAndTime(fri, false, en, tokyo))
        assertEquals("Friday" to "12:05 AM", LlmWeeks.dayAndTimeSpoken(fri, false, en, tokyo))
    }

    @Test fun german() {
        val de = Locale.GERMAN
        assertEquals("Do. 09:05", LlmWeeks.dayAndTime(thuMorning, true, de, utc))
        assertEquals("Donnerstag" to "09:05", LlmWeeks.dayAndTimeSpoken(thuMorning, true, de, utc))
        assertEquals("Mittwoch" to "23:55", LlmWeeks.dayAndTimeSpoken(wedJustBeforeMidnight, true, de, utc))
        assertEquals("Do. 21:00", LlmWeeks.dayAndTime(thuNoon, true, de, tokyo))
        assertEquals("Fr. 00:05", LlmWeeks.dayAndTime(thuJustAfterMidnight + 15 * 3_600_000L, true, de, tokyo))
        // German on a 12-hour clock: the hour without a leading zero and the locale's own marker.
        val (day, time) = LlmWeeks.dayAndTimeSpoken(thuNoon, false, de, utc)
        assertEquals("Donnerstag", day)
        assertEquals("12:00 " + pm(de), time)
        assertEquals("Do. 12:05 " + am(de), LlmWeeks.dayAndTime(thuJustAfterMidnight, false, de, utc))
    }

    private fun am(l: Locale) = java.time.format.DateTimeFormatter.ofPattern("a", l).format(java.time.LocalTime.of(1, 0))
    private fun pm(l: Locale) = java.time.format.DateTimeFormatter.ofPattern("a", l).format(java.time.LocalTime.of(13, 0))
}
