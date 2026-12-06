package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * Strings that say which string was used with which quantity and arguments:
 * plurals read `name[quantity](%1$s)`, tally_spoken_hm `%1$s + %2$s`, the units `%1$s<unit>`.
 */
private class WordsForCountsStrings(override val locale: Locale = Locale.US) : Strings {
    override fun text(key: Str): String = when (key) {
        Str.tally_spoken_hm -> "%1\$s + %2\$s"
        Str.tally_k -> "%1\$sk"
        Str.tally_mn -> "%1\$sM"
        Str.tally_bn -> "%1\$sB"
        else -> key.name
    }
    override fun quantityText(key: Plural, quantity: Int): String = "${key.name}[$quantity](%1\$s)"
    override fun timePattern(withDay: Boolean): String = "H:mm"
}

class WordsForCountsTest {
    private val res = WordsForCountsStrings()
    private val minute = 60_000L
    private val hour = 60 * minute

    private fun said(ms: Long) = spokenHours(res, ms)

    // ── spokenHours ──

    @Test fun zeroAndNegative() {
        assertEquals("tally_spoken_minutes[0](0)", said(0))
        assertEquals("tally_spoken_minutes[0](0)", said(-1))
        assertEquals("tally_spoken_minutes[0](0)", said(-5 * hour))
        assertEquals("tally_spoken_minutes[0](0)", said(Long.MIN_VALUE))
    }

    @Test fun underAMinute() {
        assertEquals("tally_spoken_minutes[0](0)", said(59_000))
        assertEquals("tally_spoken_minutes[0](0)", said(59_999))
        assertEquals("tally_spoken_minutes[1](1)", said(60_000))
    }

    @Test fun minutesOnly() {
        assertEquals("tally_spoken_minutes[1](1)", said(minute + 59_999))
        assertEquals("tally_spoken_minutes[2](2)", said(2 * minute))
        assertEquals("tally_spoken_minutes[59](59)", said(hour - 1))
    }

    @Test fun exactlyOneHour() {
        assertEquals("tally_spoken_hours[1](1)", said(hour))
        assertEquals("tally_spoken_hours[1](1)", said(hour + 59_999))
    }

    @Test fun hoursAndMinutes() {
        assertEquals("tally_spoken_hours[1](1) + tally_spoken_minutes[1](1)", said(hour + minute))
        assertEquals("tally_spoken_hours[2](2) + tally_spoken_minutes[30](30)", said(2 * hour + 30 * minute))
        assertEquals("tally_spoken_hours[5](5)", said(5 * hour))
    }

    @Test fun ninetyNineHoursFiftyNine() {
        assertEquals("tally_spoken_hours[99](99) + tally_spoken_minutes[59](59)", said(99 * hour + 59 * minute))
    }

    @Test fun hundredHoursLeavesMinutesOut() {
        assertEquals("tally_spoken_hours[100](100)", said(100 * hour))
        assertEquals("tally_spoken_hours[100](100)", said(100 * hour + 59 * minute))
        assertEquals("tally_spoken_hours[1234](1234)", said(1234 * hour + 5 * minute))
    }

    @Test fun hugeLengthDoesNotCrash() {
        val h = Long.MAX_VALUE / hour
        val said = said(Long.MAX_VALUE)
        assertEquals("tally_spoken_hours[${h % 1_000_000_000 + 1_000_000_000}]($h)", said)
    }

    @Test fun argumentIsFilledInTheStringsLocale() {
        val de = WordsForCountsStrings(Locale.GERMANY)
        assertEquals("tally_spoken_hours[1234](1234)", spokenHours(de, 1234 * hour))
    }

    // ── compactCount ──

    private fun compact(n: Long) = compactCount(res, n)

    @Test fun compactTable() {
        assertEquals("1k", compact(1_000))
        assertEquals("1k", compact(1_049))
        assertEquals("-2.3k", compact(-2_340))
        assertEquals("10k", compact(9_960))
        assertEquals("12k", compact(12_345))
        assertEquals("999k", compact(999_499))
        assertEquals("1M", compact(999_500))
        assertEquals("7.3M", compact(7_250_000))
        assertEquals("2500B", compact(2_500_000_000_000))
    }

    @Test fun compactSmall() {
        assertEquals("0", compact(0))
        assertEquals("-12", compact(-12))
        assertEquals("950", compact(950))
        assertEquals("999", compact(999))
        assertEquals("-999", compact(-999))
        assertEquals("-1k", compact(-1_000))
    }

    @Test fun compactEdges() {
        assertEquals("1.1k", compact(1_050))
        assertEquals("9.9k", compact(9_949))
        assertEquals("10k", compact(9_950))
        assertEquals("1M", compact(999_999))
        assertEquals("-1M", compact(-999_999))
        assertEquals("-1.5M", compact(-1_500_000))
        assertEquals("-3M", compact(-3_000_000))
        assertEquals("-12M", compact(-12_345_678))
        assertEquals("999M", compact(999_499_999))
        assertEquals("1B", compact(999_500_000))
        assertEquals("1.2B", compact(1_234_567_890))
        assertEquals("10k", compact(10_499))
        assertEquals("11k", compact(10_500))
    }

    @Test fun compactNegativeHalfRoundsAwayFromZero() {
        assertEquals("-1.1k", compact(-1_050))
        assertEquals("-11k", compact(-10_500))
    }

    @Test fun compactExtremes() {
        assertEquals("9223372037B", compact(Long.MAX_VALUE))
        assertEquals("-9223372037B", compact(Long.MIN_VALUE))
    }

    @Test fun compactUsesPointWhateverTheLanguage() {
        assertEquals("-2.3k", compactCount(WordsForCountsStrings(Locale.GERMANY), -2_340))
        assertEquals("7.3M", compactCount(WordsForCountsStrings(Locale.FRANCE), 7_250_000))
    }

    // ── groupedCount ──

    @Test fun grouped() {
        assertEquals("0", groupedCount(0))
        assertEquals("7", groupedCount(7))
        assertEquals("999", groupedCount(999))
        assertEquals("1,000", groupedCount(1_000))
        assertEquals("12,345", groupedCount(12_345))
        assertEquals("1,234,567", groupedCount(1_234_567))
        assertEquals("-1", groupedCount(-1))
        assertEquals("-999", groupedCount(-999))
        assertEquals("-123,456", groupedCount(-123_456))
        assertEquals("9,223,372,036,854,775,807", groupedCount(Long.MAX_VALUE))
        assertEquals("-9,223,372,036,854,775,808", groupedCount(Long.MIN_VALUE))
    }
}
