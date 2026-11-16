package com.prudnikweb.hypernova.data

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun twoDigits(n: Int): String = if (n < 10) "0$n" else n.toString()

/** [t] as a short clock time: `19:05` on a 24-hour clock, `7:05 PM` on a 12-hour one. */
fun clockTime(t: LocalTime, h24: Boolean, locale: Locale): String {
    if (h24) return "${t.hour}:${twoDigits(t.minute)}"
    val h12 = if (t.hour % 12 == 0) 12 else t.hour % 12
    val marker = DateTimeFormatter.ofPattern("a", locale).format(t)
    return "$h12:${twoDigits(t.minute)} $marker"
}

/**
 * The moment [t] as small screens say it: the clock part alone today, with the short weekday within six
 * days either way, and with the day and short month further away.
 */
fun dayClock(
    t: Long,
    now: Long,
    zone: ZoneId,
    locale: Locale,
    time: (LocalTime) -> String,
    dayAnd: (day: String, time: String) -> String,
): String {
    val at = Instant.ofEpochMilli(t).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val clock = time(at.toLocalTime())
    val days = ChronoUnit.DAYS.between(today, at.toLocalDate())
    return when {
        days == 0L -> clock
        days in -6L..6L -> dayAnd(at.dayOfWeek.getDisplayName(TextStyle.SHORT, locale), clock)
        else -> dayAnd("${at.dayOfMonth} ${at.month.getDisplayName(TextStyle.SHORT, locale)}", clock)
    }
}
