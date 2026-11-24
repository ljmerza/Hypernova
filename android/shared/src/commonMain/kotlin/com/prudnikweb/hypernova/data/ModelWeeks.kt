// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

/** One model's own week as the server reports it: the plan's [label] for it, [pct] used (0 to 100), and when it resets. */
@Immutable
data class WModelWeek(val label: String, val pct: Double, val resetsAt: Long?)

/** One model's own week as drawn: [pct] used (0 to 1) and when it resets. */
@Immutable
data class ModelWeek(val label: String, val pct: Float, val resetsAt: Long?) {
    /** The week is used up. */
    val full: Boolean get() = pct >= 0.999f
}

/** Reading the server's per-model weekly limits and deciding what each meter shows. */
object ModelWeeks {
    private const val WEEK = 7L * 24 * 60 * 60 * 1000
    private const val FAR = 20L * 60 * 60 * 1000
    private const val MODEL = "model"

    /** The server's per-model list (the usage object's `perLlm`; protocol 2), in order; a missing list is empty, and broken entries are skipped. */
    fun wire(a: JSONArray?): List<WModelWeek> = a.mapObjects { o ->
        val label = o.str("caption")?.takeIf { it.isNotBlank() } ?: return@mapObjects null
        val pct = o.dbl("percentUsed") ?: return@mapObjects null
        WModelWeek(label, pct, o.long("refillTime")?.takeIf { it > 0L })
    }

    /** The weeks as drawn at [now]: rolled over when their reset has passed, and full when Claude Code has stopped that model. */
    fun of(wire: List<WModelWeek>, account: Account, now: Long): List<ModelWeek> {
        val held = account.resting(now)?.takeIf { it.window == MODEL && !it.usingCredits }
        val heldWord = held?.label?.let(::firstWord)?.takeIf { it.isNotEmpty() }
        return wire.map { w ->
            val given = w.resetsAt
            val passed = given != null && given <= now
            val reset = if (given != null && passed) given + ((now - given) / WEEK + 1) * WEEK else given
            val used = if (passed || w.pct.isNaN()) 0f else (w.pct / 100.0).coerceIn(0.0, 1.0).toFloat()
            if (heldWord != null && firstWord(w.label) == heldWord) {
                ModelWeek(w.label, 1f, held.resetsAt ?: reset)
            } else {
                ModelWeek(w.label, used, reset)
            }
        }
    }

    private fun firstWord(label: String): String = label.trim().substringBefore(' ').lowercase(Locale.ROOT)

    /** The end of a meter: a day and time, a countdown, or a sign the week is used up. */
    sealed interface Trail {
        /** Far away: say the day and time [at]. */
        data class On(val at: Long) : Trail
        /** Close: count down [ms]. */
        data class In(val ms: Long) : Trail
        /** Used up, lifting in [ms] (0 when not known). */
        data class Limit(val ms: Long) : Trail
        /** Nothing to show. */
        data object None : Trail
    }

    fun trail(w: ModelWeek, now: Long): Trail {
        val r = w.resetsAt ?: return if (w.full) Trail.Limit(0L) else Trail.None
        val left = r - now
        return when {
            w.full -> Trail.Limit(maxOf(0L, left))
            left > FAR -> Trail.On(r)
            else -> Trail.In(maxOf(0L, left))
        }
    }

    /** The short weekday and the time: `Thu 09:05` on a 24-hour clock, `Thu 9:05 AM` on a 12-hour one. */
    fun weekdayTime(at: Long, is24: Boolean, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): String =
        format(at, "EEE " + clock(is24), locale, zone)

    /** The same moment for a screen reader: the full weekday name and the time, apart. */
    fun weekdayTimeSaid(at: Long, is24: Boolean, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): Pair<String, String> =
        format(at, "EEEE", locale, zone) to format(at, clock(is24), locale, zone)

    private fun clock(is24: Boolean): String = if (is24) "HH:mm" else "h:mm a"

    private fun format(at: Long, pattern: String, locale: Locale, zone: TimeZone): String =
        DateTimeFormatter.ofPattern(pattern, locale).withZone(zone.toZoneId()).format(Instant.ofEpochMilli(at))
}
