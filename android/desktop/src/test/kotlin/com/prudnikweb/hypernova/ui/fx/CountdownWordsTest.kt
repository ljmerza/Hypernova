package com.prudnikweb.hypernova.ui.fx

import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CountdownWordsTest {
    private val res = object : Strings {
        override fun text(key: Str): String = when (key) {
            Str.dur_s -> "%1\$d:%2\$02d"
            Str.dur_m -> "%1\$dm"
            Str.dur_hm -> "%1\$dh %2\$dm"
            Str.dur_dh -> "%1\$dd %2\$dh"
            // The host's Str has hundreds of other keys; answer them with a marker so a wrong key shows up in a failure.
            else -> "<unexpected ${key.name}>"
        }
        override fun quantityText(key: Plural, quantity: Int): String = ""
        override val locale: Locale = Locale.ROOT
        override fun timePattern(withDay: Boolean): String = "HH:mm"
    }

    private fun f(ms: Long) = formatDuration(res, ms)

    @Test
    fun secondsBand() {
        assertEquals("3:07", f(187_000))
        assertEquals("0:05", f(5_000))
        assertEquals("1:00", f(60_000))
        assertEquals("9:59", f(599_000))
    }

    @Test
    fun roundsUp() {
        assertEquals("0:01", f(1))
        assertEquals("0:01", f(999))
        assertEquals("0:01", f(1_000))
        assertEquals("0:02", f(1_001))
        assertEquals("10m", f(599_001)) // 600 s after rounding up
        assertEquals("1h 0m", f(3_599_500))
        assertEquals("1d 0h", f(86_399_001))
    }

    @Test
    fun zeroAndNegative() {
        assertEquals("0:00", f(0))
        assertEquals("0:00", f(-1))
        assertEquals("0:00", f(-123_456_789))
    }

    @Test
    fun minutesBandAndItsEdges() {
        assertEquals("10m", f(600_000))
        assertEquals("10m", f(659_000))
        assertEquals("11m", f(660_000))
        assertEquals("45m", f(45 * 60_000L + 30_000))
        assertEquals("59m", f(3_599_000))
    }

    @Test
    fun hoursBandAndItsEdges() {
        assertEquals("1h 0m", f(3_600_000))
        assertEquals("6h 5m", f((6 * 3_600 + 5 * 60 + 59) * 1_000L))
        assertEquals("23h 59m", f(86_399_000))
    }

    @Test
    fun daysBandAndItsEdges() {
        assertEquals("1d 0h", f(86_400_000))
        assertEquals("3d 1h", f((3 * 86_400 + 3_600 + 3_599) * 1_000L))
        assertEquals("400d 23h", f((400 * 86_400L + 23 * 3_600 + 1) * 1_000L))
    }
}
