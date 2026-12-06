package com.prudnikweb.hypernova.ui.components

import com.prudnikweb.hypernova.R
import android.content.res.Resources

/** A sentence for a screen reader naming a session's model and its mode. */
fun llmModeSaid(res: Resources, model: String, mode: String): String =
    res.getString(R.string.facts_llm_spoken, model) + " " + res.getString(R.string.facts_level_spoken, mode)

/**
 * A sentence for a screen reader saying how long ago a session was last active, from its last activity [updatedAt]
 * and the time [now] (both epoch milliseconds). A time in the future counts as just now.
 */
fun chatSaid(res: Resources, updatedAt: Long, now: Long): String {
    val seconds = ((now - updatedAt) / millisPerSecond).coerceAtLeast(0L)
    val ago = when {
        seconds < justNowSeconds -> res.getString(R.string.facts_since_now)
        seconds < secondsPerHour -> counted(res, R.plurals.facts_since_minutes, (seconds / secondsPerMinute).coerceAtLeast(1L))
        seconds < secondsPerDay -> counted(res, R.plurals.facts_since_hours, seconds / secondsPerHour)
        else -> counted(res, R.plurals.facts_since_days, seconds / secondsPerDay)
    }
    return res.getString(R.string.facts_chat_spoken, ago)
}

/** A plural's words for [count], the number written in. */
private fun counted(res: Resources, id: Int, count: Long): String {
    val n = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return res.getQuantityString(id, n, n)
}

private const val millisPerSecond = 1_000L
private const val justNowSeconds = 45L
private const val secondsPerMinute = 60L
private const val secondsPerHour = 60L * secondsPerMinute
private const val secondsPerDay = 24L * secondsPerHour
