package com.prudnikweb.hypernova.data.activity

import com.prudnikweb.hypernova.data.activity.Samples.H
import com.prudnikweb.hypernova.data.activity.Samples.M
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class WordsTest {
    @Test fun sentenceDurations() {
        val cases = listOf(
            0L to "under a minute",
            59_999L to "under a minute",
            M to "1 minute",
            M + 29_000 to "1 minute",
            2 * M to "2 minutes",
            26 * M to "26 minutes",
            59 * M + 50_000 to "59 minutes",
            H to "1 hour",
            H + 14 * M to "1 hour",
            H + 15 * M to "1½ hours",
            H + 44 * M to "1½ hours",
            H + 45 * M to "2 hours",
            2 * H + 30 * M to "2½ hours",
            9 * H + 44 * M to "9½ hours",
            9 * H + 50 * M to "10 hours",
            10 * H to "10 hours",
            12 * H + 3 * M to "12 hours",
            12 * H + 31 * M to "13 hours",
            152 * H to "152 hours",
            1234 * H to "1,234 hours",
        )
        for ((ms, words) in cases) assertEquals(words, Words.duration(ms), "ms=$ms")
        assertEquals("an hour and a half", Words.durationSpoken(H + 30 * M))
        assertEquals("2 and a half hours", Words.durationSpoken(2 * H + 30 * M))
        assertEquals("1 minute", Words.durationSpoken(M))
    }

    @Test fun exactDurations() {
        val cases = listOf(
            0L to "0m",
            30_000L to "<1m",
            M to "1m",
            26 * M to "26m",
            59 * M + 59_000 to "59m",
            H to "1h",
            5 * H to "5h",
            5 * H + 26 * M to "5h 26m",
            12 * H + 3 * M to "12h 3m",
            99 * H + 59 * M to "99h 59m",
            100 * H to "100h",
            152 * H + 40 * M to "152h",
            2000 * H to "2,000h",
        )
        for ((ms, words) in cases) assertEquals(words, Words.exact(ms), "ms=$ms")
        assertEquals("12 hours 3 minutes", Words.exactSpoken(12 * H + 3 * M))
        assertEquals("1 hour 1 minute", Words.exactSpoken(H + M))
        assertEquals("5 hours", Words.exactSpoken(5 * H))
        assertEquals("26 minutes", Words.exactSpoken(26 * M))
        assertEquals("152 hours", Words.exactSpoken(152 * H + 5 * M))
        assertEquals("under a minute", Words.exactSpoken(1))
    }

    @Test fun tokens() {
        val cases = listOf(
            0L to "0 tokens",
            1L to "1 token",
            640L to "640 tokens",
            999L to "999 tokens",
            1_000L to "1k tokens",
            1_049L to "1k tokens",
            1_250L to "1.3k tokens",
            1_200L to "1.2k tokens",
            9_949L to "9.9k tokens",
            9_960L to "10k tokens",
            10_400L to "10k tokens",
            999_400L to "999k tokens",
            999_600L to "1M tokens",
            2_000_000L to "2M tokens",
            2_900_000L to "2.9M tokens",
            17_000_000L to "17M tokens",
            17_400_000L to "17M tokens",
            999_999_999L to "1B tokens",
            3_600_000_000L to "3.6B tokens",
            1_200_000_000_000L to "1,200B tokens",
        )
        for ((n, words) in cases) assertEquals(words, Words.tokens(n), "n=$n")
        assertEquals("2.9 million tokens", Words.tokensSpoken(2_900_000))
        assertEquals("640 tokens", Words.tokensSpoken(640))
        assertEquals("1.2 thousand tokens", Words.tokensSpoken(1_200))
    }

    @Test fun countsAndPlurals() {
        assertEquals("2,040", Words.count(2040))
        assertEquals("1,234,567", Words.count(1_234_567))
        assertEquals("1 session", Words.sessions(1))
        assertEquals("0 sessions", Words.sessions(0))
        assertEquals("2,040 sessions", Words.sessions(2040))
        assertEquals("once", Words.times(1))
        assertEquals("twice", Words.times(2))
        assertEquals("3 times", Words.times(3))
        assertEquals("2,040 times", Words.times(2040))
        assertEquals("1 run", Words.runs(1))
        assertEquals("1 helper agent started", Words.helpersStarted(1))
        assertEquals("Edited 2 files.", Words.edited(2))
        assertEquals("a", Words.list(listOf("a")))
        assertEquals("a and b", Words.list(listOf("a", "b")))
        assertEquals("a, b and c", Words.list(listOf("a", "b", "c")))
    }

    @Test fun serverLines() {
        assertEquals("juniper isn't responding, so it isn't counted.", Words.notResponding(listOf("juniper")))
        assertEquals("juniper and vega aren't responding, so they aren't counted.", Words.notResponding(listOf("juniper", "vega")))
        assertEquals("juniper needs an update to show this.", Words.needsUpdate(listOf("juniper")))
        assertEquals("juniper and vega need an update to show this.", Words.needsUpdate(listOf("juniper", "vega")))
    }

    @Test fun dates() {
        val today = LocalDate.of(2026, 10, 27)
        assertEquals("Tue 27 Oct", Words.shortDay(today))
        assertEquals("Tuesday 27 October", Words.shortDaySpoken(today))
        assertEquals("Saturday 10 October", Words.longDay(LocalDate.of(2026, 10, 10), today))
        assertEquals("Friday 10 October 2025", Words.longDay(LocalDate.of(2025, 10, 10), today))
        assertEquals("13 October", Words.dayMonth(LocalDate.of(2026, 10, 13), today))
        assertEquals("13 October 2025", Words.dayMonth(LocalDate.of(2025, 10, 13), today))
    }

    @Test fun titlesAndMenu() {
        assertEquals(listOf("Today", "This week", "Last 30 days", "This year", "All time"), Period.entries.map(Words::menuLabel))
        assertEquals(listOf("Your day", "Your week", "Your month", "Your year", "All time"), Period.entries.map(Words::title))
    }
}
