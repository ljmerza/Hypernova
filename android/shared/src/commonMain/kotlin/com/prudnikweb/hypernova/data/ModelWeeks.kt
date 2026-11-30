// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

/** One model's own week as the server reports it: the plan's [caption] for it, [percentUsed] used (0 to 100), and when it resets. */
@Immutable
data class LlmWeekRecord(val caption: String, val percentUsed: Double, val refillTime: Long?)

/** One model's own week as drawn: [percentUsed] used (0 to 1) and when it resets. */
@Immutable
data class LlmWeek(val caption: String, val percentUsed: Float, val refillTime: Long?) {
    /** The week is used up. */
    val whole: Boolean get() = percentUsed >= 0.999f
}

/** Reading the server's per-model weekly limits and deciding what each meter shows. */
object LlmWeeks {
    private const val WEEK = 7L * 24 * 60 * 60 * 1000
    private const val FAR = 20L * 60 * 60 * 1000
    private const val MODEL = "model"

    /** The server's per-model list (the usage object's `perLlm`; protocol 2), in order; a missing list is empty, and broken entries are skipped. */
    fun decode(a: JSONArray?): List<LlmWeekRecord> = a.eachChild { o ->
        val label = o.text("caption")?.takeIf { it.isNotBlank() } ?: return@eachChild null
        val pct = o.real("percentUsed") ?: return@eachChild null
        LlmWeekRecord(label, pct, o.bigNumber("refillTime")?.takeIf { it > 0L })
    }

    /** The weeks as drawn at [now]: rolled over when their reset has passed, and full when Claude Code has stopped that model. */
    fun build(wire: List<LlmWeekRecord>, account: Identity, now: Long): List<LlmWeek> {
        val held = account.capNow(now)?.takeIf { it.bucket == MODEL && !it.onCredits }
        val heldWord = held?.caption?.let(::firstWord)?.takeIf { it.isNotEmpty() }
        return wire.map { w ->
            val given = w.refillTime
            val passed = given != null && given <= now
            val reset = if (given != null && passed) given + ((now - given) / WEEK + 1) * WEEK else given
            val used = if (passed || w.percentUsed.isNaN()) 0f else (w.percentUsed / 100.0).coerceIn(0.0, 1.0).toFloat()
            if (heldWord != null && firstWord(w.caption) == heldWord) {
                LlmWeek(w.caption, 1f, held.refillTime ?: reset)
            } else {
                LlmWeek(w.caption, used, reset)
            }
        }
    }

    private fun firstWord(label: String): String = label.trim().substringBefore(' ').lowercase(Locale.ROOT)

    /** The end of a meter: a day and time, a countdown, or a sign the week is used up. */
    sealed interface Tail {
        /** Far away: say the day and time [moment]. */
        data class At(val moment: Long) : Tail
        /** Close: count down [timeSpent]. */
        data class After(val timeSpent: Long) : Tail
        /** Used up, lifting in [timeSpent] (0 when not known). */
        data class Capped(val timeSpent: Long) : Tail
        /** Nothing to show. */
        data object Blank : Tail
    }

    fun tail(w: LlmWeek, now: Long): Tail {
        val r = w.refillTime ?: return if (w.whole) Tail.Capped(0L) else Tail.Blank
        val left = r - now
        return when {
            w.whole -> Tail.Capped(maxOf(0L, left))
            left > FAR -> Tail.At(r)
            else -> Tail.After(maxOf(0L, left))
        }
    }

    /** The short weekday and the time: `Thu 09:05` on a 24-hour clock, `Thu 9:05 AM` on a 12-hour one. */
    fun dayAndTime(at: Long, is24: Boolean, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): String =
        format(at, "EEE " + clock(is24), locale, zone)

    /** The same moment for a screen reader: the full weekday name and the time, apart. */
    fun dayAndTimeSpoken(at: Long, is24: Boolean, locale: Locale = Locale.getDefault(), zone: TimeZone = TimeZone.getDefault()): Pair<String, String> =
        format(at, "EEEE", locale, zone) to format(at, clock(is24), locale, zone)

    private fun clock(is24: Boolean): String = if (is24) "HH:mm" else "h:mm a"

    private fun format(at: Long, pattern: String, locale: Locale, zone: TimeZone): String =
        DateTimeFormatter.ofPattern(pattern, locale).withZone(zone.toZoneId()).format(Instant.ofEpochMilli(at))
}
