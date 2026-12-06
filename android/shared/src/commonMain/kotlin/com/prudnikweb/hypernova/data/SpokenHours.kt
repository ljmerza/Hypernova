package com.prudnikweb.hypernova.data

import java.math.BigDecimal
import java.math.RoundingMode

private const val MINUTE_MS = 60_000L

/**
 * A plural quantity for [n]: [n] itself when it fits an Int, else a large Int with the same last nine
 * digits, so languages whose plurals look at the last digits still choose the right form.
 */
private fun pluralQuantity(n: Long): Int =
    if (n <= Int.MAX_VALUE) n.toInt() else (n % 1_000_000_000L + 1_000_000_000L).toInt()

private fun saidHours(res: Strings, h: Long): String =
    res.getQuantityString(Plural.tally_spoken_hours, pluralQuantity(h), h)

private fun saidMinutes(res: Strings, m: Long): String =
    res.getQuantityString(Plural.tally_spoken_minutes, pluralQuantity(m), m)

/** [ms] as a screen reader should say it: minutes, hours, or hours and minutes. */
fun spokenHours(res: Strings, ms: Long): String {
    val minutes = (if (ms < 0) 0L else ms) / MINUTE_MS
    if (minutes < 60) return saidMinutes(res, minutes)
    val h = minutes / 60
    val m = minutes % 60
    return if (m == 0L || h >= 100) saidHours(res, h)
    else res.getString(Str.tally_spoken_hm, saidHours(res, h), saidMinutes(res, m))
}

private val COMPACT_UNITS = listOf(
    1_000.0 to Str.tally_k,
    1_000_000.0 to Str.tally_mn,
    1_000_000_000.0 to Str.tally_bn,
)

/**
 * [value] written with one decimal when its size is under 10 and none otherwise, rounded half up
 * (away from zero) from `Double.toString`'s digits, without a decimal `.0`.
 */
private fun writtenCompact(value: Double): BigDecimal {
    val scale = if (Math.abs(value) < 10.0) 1 else 0
    val rounded = BigDecimal(value.toString()).setScale(scale, RoundingMode.HALF_UP)
    return if (scale == 1 && rounded.remainder(BigDecimal.ONE).signum() == 0) rounded.setScale(0) else rounded
}

/** [n] written short: `950`, `12k`, `7.3M`, in the person's language's words for the units. */
fun compactCount(res: Strings, n: Long): String {
    if (n in -999L..999L) return n.toString()
    val thousand = BigDecimal(1000)
    for ((i, unit) in COMPACT_UNITS.withIndex()) {
        val written = writtenCompact(n.toDouble() / unit.first)
        if (written.abs() < thousand || i == COMPACT_UNITS.lastIndex) {
            return res.getString(unit.second, written.toPlainString())
        }
    }
    error("unreachable")
}

/** [n] in full, digits grouped in threes with `,`: `-1,234,567`. */
fun groupedCount(n: Long): String {
    val s = n.toString()
    val negative = s.startsWith("-")
    val digits = if (negative) s.substring(1) else s
    val out = StringBuilder(s.length + digits.length / 3)
    if (negative) out.append('-')
    for ((i, c) in digits.withIndex()) {
        if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
        out.append(c)
    }
    return out.toString()
}
