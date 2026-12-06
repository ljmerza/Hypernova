package com.prudnikweb.hypernova.ui.fx

import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TimeLeftWordsTest {
    /** The English formats from HostWords.kt; any other key gives a marker that would show up in a result. */
    private val res = object : Strings {
        override fun text(key: Str): String = when (key) {
            Str.span_s -> "%1\$d:%2\$02d"
            Str.span_m -> "%1\$dm"
            Str.span_hm -> "%1\$dh %2\$dm"
            Str.span_dh -> "%1\$dd %2\$dh"
            else -> "<WRONG KEY ${key.name}>"
        }

        override fun quantityText(key: Plural, quantity: Int): String = "<PLURAL>"
        override val locale: Locale = Locale.US
        override fun timePattern(withDay: Boolean): String = "HH:mm"
    }

    private fun w(ms: Long) = durationWords(res, ms)

    @Test
    fun zeroAndNegative() {
        assertEquals("0:00", w(0))
        assertEquals("0:00", w(-1))
        assertEquals("0:00", w(-3_600_000))
        assertEquals("0:00", w(Long.MIN_VALUE))
    }

    @Test
    fun roundsUpToWholeSeconds() {
        assertEquals("0:01", w(1))
        assertEquals("0:01", w(1_000))
        assertEquals("0:02", w(1_001))
        assertEquals("1:00", w(59_001))
        assertEquals("1:01", w(60_001))
    }

    @Test
    fun secondsBand() {
        assertEquals("3:07", w(187_000))
        assertEquals("0:59", w(59_000))
        assertEquals("9:59", w(599_000))
    }

    @Test
    fun tenMinuteEdge() {
        assertEquals("9:59", w(599_000))
        assertEquals("10m", w(599_001))
        assertEquals("10m", w(600_000))
        assertEquals("10m", w(659_000))
        assertEquals("11m", w(659_001))
    }

    @Test
    fun minutesBand() {
        assertEquals("45m", w(45 * 60_000L + 59_000))
        assertEquals("11m", w(700_500))
        assertEquals("59m", w(3_599_000))
    }

    @Test
    fun hourEdge() {
        assertEquals("59m", w(3_599_000))
        assertEquals("1h 0m", w(3_599_001))
        assertEquals("1h 0m", w(3_600_000))
        assertEquals("1h 1m", w(3_659_001))
    }

    @Test
    fun hoursBand() {
        assertEquals("6h 5m", w((6 * 3_600L + 5 * 60 + 30) * 1_000))
        assertEquals("23h 59m", w(86_399_000))
    }

    @Test
    fun dayEdge() {
        assertEquals("23h 59m", w(86_399_000))
        assertEquals("1d 0h", w(86_399_001))
        assertEquals("1d 0h", w(86_400_000))
        assertEquals("1d 1h", w(89_999_001))
    }

    @Test
    fun daysBand() {
        assertEquals("3d 1h", w((3 * 86_400L + 3_600 + 1_200) * 1_000))
        assertEquals("400d 23h", w((400 * 86_400L + 86_399) * 1_000))
    }

    @Test
    fun passesNumbersAsLongs() {
        val seen = mutableListOf<Any?>()
        val spy = object : Strings by res {
            override fun getString(key: Str, vararg args: Any?): String {
                seen += key
                seen.addAll(args)
                return "x"
            }
        }
        durationWords(spy, (2 * 86_400L + 7 * 3_600) * 1_000)
        assertEquals(listOf<Any?>(Str.span_dh, 2L, 7L), seen)
        seen.clear()
        durationWords(spy, 187_000)
        assertEquals(listOf<Any?>(Str.span_s, 3L, 7L), seen)
        seen.clear()
        durationWords(spy, 2_700_000)
        assertEquals(listOf<Any?>(Str.span_m, 45L), seen)
        seen.clear()
        durationWords(spy, 21_900_000)
        assertEquals(listOf<Any?>(Str.span_hm, 6L, 5L), seen)
    }
}
