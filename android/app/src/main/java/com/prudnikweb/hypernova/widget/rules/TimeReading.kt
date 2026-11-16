package com.prudnikweb.hypernova.widget.rules

import java.util.Calendar
import java.util.TimeZone

/**
 * How a time reads on the widget: always a clock time, never a countdown, since the widget isn't redrawn each
 * minute. Which form a time [read]s in, and when it would next read another way.
 */
object TimeReading {
    const val SIX_DAYS = 6 * 24 * 60 * 60 * 1000L

    enum class Form {
        /** The same local day: the time alone. */
        Clock,

        /** Less than six days before: the abbreviated weekday, a space, the time. */
        WeekdayClock,

        /** Older: the date, abbreviated month, no year. */
        Date,
    }

    /** [form], and the moment it next reads otherwise ([nextAt]; null: never again). */
    data class Reading(val form: Form, val nextAt: Long?)

    /** How [t] reads at [now] in [zone]. */
    fun read(t: Long, now: Long, zone: TimeZone): Reading {
        val a = Calendar.getInstance(zone).apply { timeInMillis = t }
        val b = Calendar.getInstance(zone).apply { timeInMillis = now }
        if (a.get(Calendar.ERA) == b.get(Calendar.ERA) && a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        ) {
            return Reading(Form.Clock, nextMidnight(now, zone))
        }
        if (now - t < SIX_DAYS) return Reading(Form.WeekdayClock, t + SIX_DAYS)
        return Reading(Form.Date, null)
    }

    /** The first local midnight after [now] in [zone]. */
    fun nextMidnight(now: Long, zone: TimeZone): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }
}
