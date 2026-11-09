package com.prudnikweb.hypernova.ui.usage

import kotlin.math.roundToInt

internal const val MINUTE_MS = 60_000L
internal const val HOUR_MS = 60 * MINUTE_MS
internal const val DAY_MS = 24 * HOUR_MS
internal const val WEEK_DAYS = 7
internal const val WEEK_MS = WEEK_DAYS * DAY_MS

internal fun WindowKind.isWeek(): Boolean = this == WindowKind.Week || this == WindowKind.ModelWeek

/** Pace of a 7-day window; null for short windows or an unknown reset. */
fun forecast(row: UsageWindowRow, nowMs: Long): Pace? {
    val reset = row.resetsAtMs ?: return null
    if (!row.kind.isWeek()) return null
    val start = reset - WEEK_MS
    val elapsed = (nowMs - start).coerceIn(0L, WEEK_MS)
    val day = (elapsed / DAY_MS + 1).toInt().coerceIn(1, WEEK_DAYS)
    val over = (row.used.toDouble() * 100.0 - elapsed.toDouble() / WEEK_MS * 100.0).roundToInt()
    val runsOut = if (row.used > 0f && elapsed >= 12 * HOUR_MS) {
        val at = start + (elapsed.toDouble() / row.used.toDouble()).toLong()
        if (at < reset) at else null
    } else null
    return Pace(day, WEEK_DAYS, over, runsOut)
}

/** Whole percent as shown, never negative. */
internal fun percentOf(used: Float): Int = (used.toDouble() * 100.0).roundToInt().coerceAtLeast(0)

internal enum class BarTone { Normal, Warn, Danger }

internal fun barTone(row: UsageWindowRow): BarTone {
    val p = percentOf(row.used)
    return when {
        row.limited || p >= 100 -> BarTone.Danger
        p >= 80 -> BarTone.Warn
        else -> BarTone.Normal
    }
}

internal fun durationWords(deltaMs: Long): String? {
    if (deltaMs <= 0) return null
    val d = deltaMs / DAY_MS
    val h = (deltaMs % DAY_MS) / HOUR_MS
    val m = (deltaMs % HOUR_MS) / MINUTE_MS
    return when {
        d > 0 -> "in ${d}d ${h}h"
        h > 0 -> "in ${h}h ${m}m"
        m > 0 -> "in ${m}m"
        else -> "in under a minute"
    }
}

internal fun durationSpoken(deltaMs: Long): String? {
    if (deltaMs <= 0) return null
    val d = deltaMs / DAY_MS
    val h = (deltaMs % DAY_MS) / HOUR_MS
    val m = (deltaMs % HOUR_MS) / MINUTE_MS
    fun u(n: Long, w: String) = "$n $w" + if (n == 1L) "" else "s"
    return when {
        d > 0 -> "in ${u(d, "day")} ${u(h, "hour")}"
        h > 0 -> "in ${u(h, "hour")} ${u(m, "minute")}"
        m > 0 -> "in ${u(m, "minute")}"
        else -> "in under a minute"
    }
}

/**
 * The day word taken from the start of the caller's reset words ("Sat 9:00 AM" -> "Sat").
 * Null when the words start with something that isn't a word (e.g. a bare time "8:40 PM").
 */
internal fun dayWordFrom(words: String): String? {
    val first = words.trim().split(' ', ' ', ' ').firstOrNull()?.trimEnd(',', '.') ?: return null
    if (first.isEmpty() || !first.all { it.isLetter() }) return null
    return when (first.lowercase()) {
        "today", "tomorrow", "tonight" -> first.lowercase()
        else -> first
    }
}

internal fun runsOutWords(atMs: Long, nowMs: Long, clock: UsageClock): String {
    val day = dayWordFrom(clock.resetWords(atMs, nowMs))
    return if (day != null) "Runs out $day at this pace" else "Runs out early at this pace"
}

internal enum class PaceTone { Over, Under, On }

internal fun paceTone(over: Int): PaceTone = when {
    over > 1 -> PaceTone.Over
    over < -1 -> PaceTone.Under
    else -> PaceTone.On
}

internal fun paceWords(over: Int): String = when (paceTone(over)) {
    PaceTone.Over -> "$over% over pace"
    PaceTone.Under -> "${-over}% under pace"
    PaceTone.On -> "On pace"
}

internal fun paceSpoken(over: Int): String = when (paceTone(over)) {
    PaceTone.Over -> "$over percent over pace"
    PaceTone.Under -> "${-over} percent under pace"
    PaceTone.On -> "on pace"
}

/** Full-words description of one row for accessibility. */
internal fun rowDescription(row: UsageWindowRow, nowMs: Long, clock: UsageClock): String {
    val parts = mutableListOf(row.name, "${percentOf(row.used)} percent used")
    val pace = forecast(row, nowMs)
    if (pace != null) parts += "day ${pace.dayOfWindow} of ${pace.daysInWindow}"
    if (row.limited) {
        parts += "at its limit"
    } else if (pace != null) {
        parts += paceSpoken(pace.overPercent)
        pace.runsOutAtMs?.let { parts += runsOutWords(it, nowMs, clock).replaceFirstChar { c -> c.lowercaseChar() } }
    }
    return parts.joinToString(", ") + "."
}
