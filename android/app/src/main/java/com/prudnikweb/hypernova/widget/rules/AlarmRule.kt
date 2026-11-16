package com.prudnikweb.hypernova.widget.rules

import java.util.TimeZone

/** What this process knows of the widget's alarm. */
sealed interface AlarmMark {
    /** A new process: whatever an earlier one set is unknown. */
    data object Unknown : AlarmMark

    /** Cancelled (or never set). */
    data object Off : AlarmMark

    /** Set for [at]; [check] when it is a live picture's half-hourly check. */
    data class At(val at: Long, val check: Boolean = false) : AlarmMark
}

/** What to do with the alarm after a picture. */
sealed interface AlarmStep {
    data object Keep : AlarmStep
    data object Cancel : AlarmStep
    data class Set(val mark: AlarmMark.At) : AlarmStep {
        /** An inexact window opening just after the moment... */
        val windowStart: Long get() = mark.at + AlarmRule.AFTER_MS

        /** ...lasting up to ten minutes. */
        val windowLength: Long get() = AlarmRule.WINDOW_MS
    }
}

/**
 * The one alarm: set for the next moment a picture that isn't live becomes wrong without any new word (an
 * approval expires, "Last updated" reads another way), or, for a live picture, a half-hourly check that the process
 * behind it still exists.
 */
object AlarmRule {
    const val CHECK_MS = 30 * 60 * 1000L
    const val CHECK_KEEP_MS = 15 * 60 * 1000L
    const val WINDOW_MS = 10 * 60 * 1000L
    const val AFTER_MS = 1000L

    /** Where the alarm should be after a picture with these facts. */
    fun target(
        previous: AlarmMark,
        paired: Boolean,
        placed: Boolean,
        live: Boolean,
        updatedAt: Long,
        expiries: List<Long>,
        now: Long,
        zone: TimeZone,
    ): AlarmMark {
        if (!paired || !placed) return AlarmMark.Off
        if (live) {
            if (previous is AlarmMark.At && previous.check && previous.at - now in CHECK_KEEP_MS..CHECK_MS) return previous
            return AlarmMark.At(now + CHECK_MS, check = true)
        }
        var next = Long.MAX_VALUE
        for (e in expiries) if (e > now && e < next) next = e
        if (updatedAt > 0) {
            val n = TimeReading.read(updatedAt, now, zone).nextAt
            if (n != null && n > now && n < next) next = n
        }
        return if (next == Long.MAX_VALUE) AlarmMark.Off else AlarmMark.At(next)
    }

    /** From [previous] to [target]: set or cancel only when it changes (an unknown alarm always changes). */
    fun step(previous: AlarmMark, target: AlarmMark): AlarmStep = when {
        previous == target -> AlarmStep.Keep
        target is AlarmMark.At -> AlarmStep.Set(target)
        else -> AlarmStep.Cancel
    }

    fun plan(
        previous: AlarmMark,
        paired: Boolean,
        placed: Boolean,
        live: Boolean,
        updatedAt: Long,
        expiries: List<Long>,
        now: Long,
        zone: TimeZone,
    ): AlarmStep = step(previous, target(previous, paired, placed, live, updatedAt, expiries, now, zone))

    /** What [step] leaves the alarm at, from [previous]. */
    fun after(previous: AlarmMark, step: AlarmStep): AlarmMark = when (step) {
        AlarmStep.Keep -> previous
        AlarmStep.Cancel -> AlarmMark.Off
        is AlarmStep.Set -> step.mark
    }

    /** The alarm's time has come. */
    fun passed(mark: AlarmMark, now: Long): Boolean = mark is AlarmMark.At && mark.at <= now

    /** On the screen coming on with nothing waiting: the picture shown isn't live and its alarm's time has passed. */
    fun staleOnWake(shownLive: Boolean?, mark: AlarmMark, now: Long): Boolean = shownLive == false && passed(mark, now)

    /** When the alarm goes off: only set the next check, when the last picture was live and the current model is. */
    fun tickOnlyChecks(lastLive: Boolean?, currentLive: Boolean): Boolean = lastLive == true && currentLive
}
