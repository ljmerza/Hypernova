package com.prudnikweb.hypernova.data

/**
 * When a server's stored claude.ai sign-in ends (`Account.loginExpiresAt`, docs/PROTOCOL.md, "Account";
 * docs/DECISIONS.md, "When the Claude sign-in ends"): Settings' line and Home's notice. Pure, so the
 * rules are tested on both targets; the words and the date's format are each screen's.
 */
object LoginExpiry {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    /** Home's notice starts this long before the end: Claude Code's own warning window (10 days). */
    const val NOTICE_MS = 10 * DAY

    /** The notice is amber in the last 2 days. */
    const val AMBER_MS = 2 * DAY

    /**
     * Claude Code's own warning says a sign-in "ends between <date - 3d> and <date>", and renewing doesn't
     * move them. The phone shows the earliest (owner, 2026-11-12: "1"), so it's never later than the real end.
     */
    const val EARLY_MS = 3 * DAY

    /** The earliest the sign-in may end: the reported end less [EARLY_MS]; null when unknown. */
    fun earliest(a: Identity): Long? = a.loginExpiresAt?.minus(EARLY_MS)

    /** Within this, the words count hours instead of giving a date. */
    const val HOURS_MS = 48 * HOUR

    /** How the end reads now: [Hours] left (1 or more), a [Date] further off, or [Past]. */
    sealed interface Ends {
        data class Hours(val hours: Int) : Ends
        data class Date(val at: Long) : Ends
        data class Past(val at: Long) : Ends
    }

    fun ends(at: Long, now: Long): Ends {
        val left = at - now
        return when {
            left <= 0 -> Ends.Past(at)
            left <= HOURS_MS -> Ends.Hours(((left + HOUR - 1) / HOUR).toInt().coerceAtLeast(1))
            else -> Ends.Date(at)
        }
    }

    /** Settings' line, from the earliest end: nothing when the end isn't known. */
    fun line(a: Identity, now: Long): Ends? = earliest(a)?.let { ends(it, now) }

    /** Home's notice: calm, or amber in the last 2 days. */
    enum class Tone { Calm, Amber }

    /**
     * Whether Home shows the notice, and in which tone: only within [NOTICE_MS] of the earliest end, while it
     * hasn't come. Signed out, no plan or on hold, the account's own card speaks instead (also past the end).
     */
    fun notice(a: Identity, now: Long): Tone? {
        val at = earliest(a) ?: return null
        if (a.condition == Identity.SIGNED_OUT || a.condition == Identity.PLAN_ABSENT || a.condition == Identity.PAUSED_NOW) return null
        val left = at - now
        if (left <= 0 || left > NOTICE_MS) return null
        return if (left <= AMBER_MS) Tone.Amber else Tone.Calm
    }

    /**
     * What the notice says, for its dismissal (data/Attention.kt): the end, the tone and [today] (the phone's
     * own day number), so a swipe keeps it away until the next day, a new date or the amber days.
     */
    fun attention(at: Long, tone: Tone, today: Long): String = "$at:$tone:$today"
}
