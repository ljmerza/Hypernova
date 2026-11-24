// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

// What the server says about Claude Code, which agent leads, and Codex's usage in the shape of Claude's.

/** Claude Code on the server. Parameters are positional in other code: keep this order. */
@Immutable
data class ClaudeState(
    val available: Boolean,
    val version: String?,
    val agents: Boolean? = null,
    val loginContinue: Boolean? = null,
    val startMode: String? = null,
    val update: AgentUpdateNotice? = null,
) {
    companion object {
        /** Reads the server's `claude` object (protocol 2 names: `present`, `release`, `asJobs`, `loginContinue`, `startMode`, `upgrade`); null for null. */
        fun parse(o: JSONObject?): ClaudeState? {
            if (o == null) return null
            val v = o.str("release")
            return ClaudeState(
                available = o.optBoolean("present", true),
                version = if (v == null || v.isBlank()) null else v,
                agents = if (o.has("asJobs")) o.optBoolean("asJobs") else null,
                loginContinue = if (o.has("loginContinue")) o.optBoolean("loginContinue") else null,
                startMode = o.str("startMode"),
                update = AgentUpdateNotice.wire(o.obj("upgrade")),
            )
        }
    }
}

/** The one rule every screen uses for which agent leads and which are in use; null means the server never said. */
object AgentLead {
    private const val FIVE_HOURS_MS = 5L * 60 * 60 * 1000
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    /** Which of Codex's two windows (by slot, never by value). */
    private enum class Slot { FiveHour, Week }

    fun claudeAvailable(claude: ClaudeState?): Boolean = claude?.available != false

    fun codexLeads(claude: ClaudeState?, codex: CodexState?): Boolean =
        !claudeAvailable(claude) && codex?.available == true

    fun codexInUse(codex: CodexState?): Boolean = codex?.enabled == true

    fun both(claude: ClaudeState?, codex: CodexState?): Boolean = claudeAvailable(claude) && codexInUse(codex)

    fun leading(claude: ClaudeState?, codex: CodexState?): String =
        if (codexLeads(claude, codex)) AgentKind.CODEX else AgentKind.CLAUDE

    /** The five-hour window when there is one, else the week. */
    fun codexWindow(u: CodexUsage?): Window? = slotWindow(u, leadSlot(u))

    fun codexWindowMs(u: CodexUsage?): Long = if (u?.fiveHour != null) FIVE_HOURS_MS else WEEK_MS

    /** How much of the leading window is spent, 0..1. */
    fun codexUsed(u: CodexUsage?): Float? {
        val lead = leadSlot(u) ?: return null
        if (u!!.limited && limitSlot(u) == lead) return 1f
        return share(slotWindow(u, lead))
    }

    fun codexLimitedWindow(u: CodexUsage?): Window? = slotWindow(u, limitSlot(u))

    /** Codex's usage as the home screen's meters expect Claude's. */
    fun codexSunUsage(c: CodexState?, now: Long): Usage {
        val u = c?.usage
        val stale = c?.account?.signedIn == false
        val leadSlot = leadSlot(u)
        if (u == null || leadSlot == null) {
            return Usage(
                fiveHour = 0f,
                sevenDay = 0f,
                fiveHourResetAt = now + FIVE_HOURS_MS,
                sevenDayResetAt = now + WEEK_MS,
                known = false,
                stale = stale,
            )
        }
        val lead = slotWindow(u, leadSlot)!!
        val five = u.fiveHour
        val week = u.sevenDay
        val stamp = u.observedAt ?: 1L
        val limit = limitSlot(u)
        val weekFull = limit == Slot.Week
        val fiveFull = limit == Slot.FiveHour && five != null
        return Usage(
            fiveHour = if (fiveFull || (five == null && weekFull)) 1f else share(lead),
            sevenDay = if (weekFull) 1f else share(week ?: five),
            fiveHourResetAt = lead.resetsAt,
            sevenDayResetAt = (week ?: lead).resetsAt,
            limitedAt = if (fiveFull) stamp else null,
            weekLimitedAt = if (weekFull) stamp else null,
            known = true,
            stale = stale,
            fiveHourReported = five != null,
            weekReported = week != null,
        )
    }

    private fun leadSlot(u: CodexUsage?): Slot? = when {
        u == null -> null
        u.fiveHour != null -> Slot.FiveHour
        u.sevenDay != null -> Slot.Week
        else -> null
    }

    private fun limitSlot(u: CodexUsage?): Slot? {
        if (u == null) return null
        val week = u.sevenDay
        val five = u.fiveHour
        return when {
            week != null && week.pct >= 100.0 -> Slot.Week
            five != null && five.pct >= 100.0 -> Slot.FiveHour
            u.limited -> leadSlot(u)
            else -> null
        }
    }

    private fun slotWindow(u: CodexUsage?, s: Slot?): Window? = when (s) {
        null -> null
        Slot.FiveHour -> u?.fiveHour
        Slot.Week -> u?.sevenDay
    }

    /** pct / 100 clamped to 0..1; a missing window (or a NaN pct) is 0. */
    private fun share(w: Window?): Float {
        if (w == null || w.pct.isNaN()) return 0f
        return (w.pct / 100.0).coerceIn(0.0, 1.0).toFloat()
    }
}

val Hub.claudeAvailable: Boolean get() = AgentLead.claudeAvailable(claude)
val Hub.codexLeads: Boolean get() = AgentLead.codexLeads(claude, codex)
val Hub.codexInUse: Boolean get() = AgentLead.codexInUse(codex)
val Hub.bothAgents: Boolean get() = AgentLead.both(claude, codex)
val Hub.leadingAgent: String get() = AgentLead.leading(claude, codex)
