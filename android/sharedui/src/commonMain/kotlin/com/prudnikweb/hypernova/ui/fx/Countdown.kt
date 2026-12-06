package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings

/** Seconds in a minute, an hour and a day, and the edge of the minutes-and-seconds band. */
private const val MINUTE_S = 60L
private const val HOUR_S = 3_600L
private const val DAY_S = 86_400L
private const val SECONDS_BAND_S = 600L

/** Milliseconds in a second. */
private const val SECOND_MS = 1_000L

/** How long after a countdown's change the screen looks at the clock, so the new text is already true. */
private const val SETTLE_MS = 5L

/**
 * The rules every countdown on screen shares, so two countdowns to the same moment always read the same: how many
 * whole seconds are left, and when the reading next changes. Times are milliseconds since the epoch.
 */
object TimeLeft {
    /**
     * The whole seconds from [now] until [at], rounded up (any part of a second still to go counts as a whole one),
     * and never below 0: 1 for the whole last second, 0 at [at] and after it.
     */
    fun remaining(at: Long, now: Long): Long {
        val left = msBetween(now, at)
        if (left <= 0L) return 0L
        return left / SECOND_MS + if (left % SECOND_MS != 0L) 1L else 0L
    }

    /**
     * The milliseconds from [now] until the countdown to [at] first reads differently (always above 0), or null once
     * it has reached 0 and reads 0:00 for good.
     */
    fun nextTick(at: Long, now: Long): Long? {
        val s = remaining(at, now)
        if (s == 0L) return null
        val lowest = lowestSameReading(s)
        // The reading changes when exactly (lowest − 1) whole seconds remain, i.e. when at − t = (lowest − 1)·1000.
        return msBetween(now, at) - (lowest - 1L) * SECOND_MS
    }

    /**
     * For a screen showing countdowns to the moments [at]: the milliseconds from [now] until the first of them reads
     * differently, ignoring nulls and finished ones; never more than [most] (also the answer when nothing is left to
     * count) and never less than 1.
     */
    fun nextTick(now: Long, at: List<Long?>, most: Long = 60_000L): Long {
        var soonest = most
        for (moment in at) {
            if (moment == null) continue
            val tick = nextTick(moment, now) ?: continue
            if (tick < soonest) soonest = tick
        }
        return soonest.coerceAtLeast(1L)
    }
}

/** `to − from`, held at the ends of `Long` instead of wrapping round. */
private fun msBetween(from: Long, to: Long): Long {
    val d = to - from
    // Overflow happened when the operands have different signs and the result's sign differs from `to`'s.
    return if (((to xor from) and (to xor d)) < 0L) (if (to > from) Long.MAX_VALUE else Long.MIN_VALUE) else d
}

/** The lowest number of whole seconds left that reads the same as [s] seconds left (`s` above 0). */
private fun lowestSameReading(s: Long): Long = when {
    s < SECONDS_BAND_S -> s
    s < DAY_S -> s - s % MINUTE_S
    else -> s - s % HOUR_S
}

/**
 * The clock for a screen showing countdowns to the moments [at] (nulls allowed), as Compose state: what the screen
 * should treat as now. It reads the wall clock when first composed and again just after any of the countdowns would
 * next read differently (and at least once a minute), recomposing whoever reads it.
 */
@Composable
fun rememberTimeLeftNow(vararg at: Long?): Long =
    rememberCountdownNowWith({ System.currentTimeMillis() }, at.toList())

/**
 * The same as [rememberTimeLeftNow], with a [clock] of the caller's. It reads [clock] when first composed, then again
 * each time [TimeLeft.nextTick] (from the last reading) plus a few milliseconds has passed. A new list of moments
 * (compared as lists) starts it over at once; a new [clock] alone does not, but is the one read next.
 */
@Composable
internal fun rememberCountdownNowWith(clock: () -> Long, at: List<Long?>): Long {
    val latestClock by rememberUpdatedState(clock)
    val reading = remember(at) { mutableLongStateOf(clock()) }
    LaunchedEffect(reading, at) {
        while (true) {
            delay(TimeLeft.nextTick(reading.longValue, at) + SETTLE_MS)
            reading.longValue = latestClock()
        }
    }
    return reading.longValue
}

/**
 * [ms] in words, rounded up to whole seconds the way a countdown with [ms] to go reads: minutes and seconds under ten
 * minutes, whole minutes under an hour, hours and minutes under a day, days and hours after that.
 */
fun durationWords(res: Strings, ms: Long): String {
    val s = TimeLeft.remaining(ms, 0L)
    return when {
        s < SECONDS_BAND_S -> res.getString(Str.span_s, s / MINUTE_S, s % MINUTE_S)
        s < HOUR_S -> res.getString(Str.span_m, s / MINUTE_S)
        s < DAY_S -> res.getString(Str.span_hm, s / HOUR_S, s % HOUR_S / MINUTE_S)
        else -> res.getString(Str.span_dh, s / DAY_S, s % DAY_S / HOUR_S)
    }
}
