package com.prudnikweb.hypernova.ui.home

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.WorkingWord

/*
 * What a Working card says it's doing now, and for how long (docs/IDEAS.md, HM1 and HM7;
 * docs/DECISIONS.md, "Home cards: what it's doing, for how long, and swipes"). The choices are
 * plain Kotlin, for the unit tests; the composables only draw them.
 */

/** A Working card's second line: the to-do under way with its tally, else what Claude is doing now. */
internal sealed interface WorkingLine {
    /** "Running the tests" and `3/7`: [done] of [total], as the session's own status bar counts them. */
    data class Todo(val text: String, val done: Int, val total: Int) : WorkingLine {
        val tally: String get() = "$done/$total"
        val said: String get() = "$text $tally"
    }

    /** The session's activity line ("Bash: npm test"), or Claude Code's own word for the turn ("Pondering…") in place of "Thinking". */
    data class Doing(val text: String) : WorkingLine

    companion object {
        /**
         * The to-do under way when its list has one, else the activity, with the session's own working word in place of
         * "Thinking" or an empty line (WorkingWord).
         */
        fun of(s: Session): WorkingLine {
            val t = s.todo
            val active = t?.active?.trim()
            return if (t != null && t.total > 0 && !active.isNullOrEmpty()) Todo(active, t.done, t.total)
            else Doing(WorkingWord.line(s.activity, s.verb, generic = ""))
        }
    }
}

/**
 * How long a Working card's turn has run ("for 12 min", "for 1 h 5 min", "for 1 d 3 h"), from
 * [Session.turnStartedAt]. Nothing under a minute, nor when it's unknown or ahead of this phone's clock.
 */
internal sealed interface Elapsed {
    data class Minutes(val n: Int) : Elapsed
    data class Hours(val h: Int, val m: Int) : Elapsed
    data class Days(val d: Int, val h: Int) : Elapsed

    companion object {
        fun of(since: Long, now: Long): Elapsed? {
            if (since <= 0L || now < since) return null
            val min = (now - since) / 60_000
            return when {
                min < 1 -> null
                min < 60 -> Minutes(min.toInt())
                min < 24 * 60 -> Hours((min / 60).toInt(), (min % 60).toInt())
                else -> Days((min / (24 * 60)).toInt(), ((min % (24 * 60)) / 60).toInt())
            }
        }

        /** How long until the figure next changes: the next whole minute since [since]. */
        fun nextTick(since: Long, now: Long): Long = 60_000 - ((now - since).coerceAtLeast(0) % 60_000)
    }
}

/**
 * "for 12 min", "for 1 h 5 min", "for 1 d 3 h": how long a Working card's turn has run, as its state line says it
 * ("working for 12 min"; HomeScreen.kt's CardStateLine, which ticks it on the turn's own minute).
 */
@Composable
internal fun elapsedWords(e: Elapsed): String = when (e) {
    is Elapsed.Minutes -> stringResource(R.string.working_for_m, e.n)
    is Elapsed.Hours -> if (e.m == 0) stringResource(R.string.working_for_h, e.h) else stringResource(R.string.working_for_hm, e.h, e.m)
    is Elapsed.Days -> if (e.h == 0) stringResource(R.string.working_for_d, e.d) else stringResource(R.string.working_for_dh, e.d, e.h)
}

/** The same for TalkBack, in words: "1 hour 5 minutes". */
internal fun elapsedSaid(res: Resources, e: Elapsed): String = when (e) {
    is Elapsed.Minutes -> res.getQuantityString(R.plurals.working_minutes, e.n, e.n)
    is Elapsed.Hours -> listOfNotNull(res.getQuantityString(R.plurals.working_hours, e.h, e.h), e.m.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.working_minutes, it, it) }).joinToString(" ")
    is Elapsed.Days -> listOfNotNull(res.getQuantityString(R.plurals.working_days, e.d, e.d), e.h.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.working_hours, it, it) }).joinToString(" ")
}
