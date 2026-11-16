// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings

/** Under this many seconds left, a countdown shows minutes and seconds and changes every second. */
private const val SECONDS_BAND = 600L

/** Under this many seconds left (and from [SECONDS_BAND] on), a countdown changes every whole minute. */
private const val DAY = 86_400L

private const val HOUR = 3_600L
private const val MINUTE = 60L

/** How long after a countdown's change the clock is read again, so the new text is already true when drawn. */
private const val SLACK_MS = 5L

/**
 * The rules every countdown on screen shares, so two countdowns to the same moment always read the same: how they
 * round, and when they next read differently. Times are milliseconds since the epoch.
 */
object Countdown {
    /**
     * Whole seconds left from [now] until [at], rounded up: any part of a second counts as a whole one, so it reads 1
     * until the very moment and 0 from [at] on. Never negative.
     */
    fun seconds(at: Long, now: Long): Long {
        if (at <= now) return 0
        val left = at - now
        return (left - 1) / 1_000 + 1
    }

    /**
     * Milliseconds from [now] until the countdown to [at] first reads differently (seconds below ten minutes, whole
     * minutes below a day, whole hours from a day on); `null` once it reads 0 for good.
     */
    fun nextChange(at: Long, now: Long): Long? {
        val s = seconds(at, now)
        if (s == 0L) return null
        // The lowest number of seconds that still reads the same as now.
        val lowest = when {
            s < SECONDS_BAND -> s
            s < DAY -> s - s % MINUTE
            else -> s - s % HOUR
        }
        // seconds(at, t) first reads lowest − 1 when at − t falls to (lowest − 1) seconds exactly.
        return at - (lowest - 1) * 1_000 - now
    }

    /**
     * For a screen showing several countdowns: milliseconds from [now] until the first of the countdowns to [at]
     * reads differently, ignoring nulls and countdowns already at 0; never more than [most] (so the screen looks
     * at least that often, even with nothing to count) and never less than 1.
     */
    fun nextChange(now: Long, at: List<Long?>, most: Long = 60_000L): Long {
        var soonest = most
        for (a in at) {
            if (a == null) continue
            val n = nextChange(a, now) ?: continue
            if (n < soonest) soonest = n
        }
        return soonest.coerceAtLeast(1L)
    }
}

/**
 * The wall clock (`System.currentTimeMillis()`) as Compose state, for a screen showing countdowns to the moments
 * [at] (nulls allowed). It is read when first composed and again just after each moment any of the countdowns
 * would read differently (and at least once a minute), starts over when the moments change, and stops when it
 * leaves the composition.
 */
@Composable
fun rememberCountdownNow(vararg at: Long?): Long = rememberCountdownNowWith(::wallClock, at.toList())

private fun wallClock(): Long = System.currentTimeMillis()

/** [rememberCountdownNow] reading [clock] instead of the wall clock. */
@Composable
internal fun rememberCountdownNowWith(clock: () -> Long, at: List<Long?>): Long {
    val currentClock by rememberUpdatedState(clock)
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(at) {
        now = currentClock()
        while (true) {
            delay(Countdown.nextChange(now, at) + SLACK_MS)
            now = currentClock()
        }
    }
    return now
}

/**
 * [ms] as a duration in words from [res], rounded up to whole seconds as every countdown is (a negative duration
 * reads as zero): minutes and seconds under ten minutes, whole minutes under an hour, hours and minutes under a
 * day, days and hours from then on.
 */
fun formatDuration(res: Strings, ms: Long): String {
    val s = Countdown.seconds(ms, 0L)
    return when {
        s < SECONDS_BAND -> res.getString(Str.dur_s, s / MINUTE, s % MINUTE)
        s < HOUR -> res.getString(Str.dur_m, s / MINUTE)
        s < DAY -> res.getString(Str.dur_hm, s / HOUR, s % HOUR / MINUTE)
        else -> res.getString(Str.dur_dh, s / DAY, s % DAY / HOUR)
    }
}
