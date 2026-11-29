// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

// What the server says about Claude Code, which agent leads, and Codex's usage in the shape of Claude's.

/** Claude Code on the server. Parameters are positional in other code: keep this order. */
@Immutable
data class ClaudeFacts(
    val present: Boolean,
    val release: String?,
    val agents: Boolean? = null,
    val loginContinue: Boolean? = null,
    val startMode: String? = null,
    val update: AgentUpdateNotice? = null,
) {
    companion object {
        /** Reads the server's `claude` object (protocol 2 names: `present`, `release`, `asJobs`, `loginContinue`, `startMode`, `upgrade`); null for null. */
        fun read(o: JSONObject?): ClaudeFacts? {
            if (o == null) return null
            val v = o.text("release")
            return ClaudeFacts(
                present = o.optBoolean("present", true),
                release = if (v == null || v.isBlank()) null else v,
                agents = if (o.has("asJobs")) o.optBoolean("asJobs") else null,
                loginContinue = if (o.has("loginContinue")) o.optBoolean("loginContinue") else null,
                startMode = o.text("startMode"),
                update = AgentUpdateNotice.wire(o.child("upgrade")),
            )
        }
    }
}

/** The one rule every screen uses for which agent leads and which are in use; null means the server never said. */
object EngineLead {
    private const val FIVE_HOURS_MS = 5L * 60 * 60 * 1000
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    /** Which of Codex's two windows (by slot, never by value). */
    private enum class Slot { FiveHour, Week }

    fun hasClaude(claude: ClaudeFacts?): Boolean = claude?.present != false

    fun codexFirst(claude: ClaudeFacts?, codex: CodexFacts?): Boolean =
        !hasClaude(claude) && codex?.present == true

    fun codexOn(codex: CodexFacts?): Boolean = codex?.isOn == true

    fun twoEngines(claude: ClaudeFacts?, codex: CodexFacts?): Boolean = hasClaude(claude) && codexOn(codex)

    fun first(claude: ClaudeFacts?, codex: CodexFacts?): String =
        if (codexFirst(claude, codex)) EngineKind.CODEX else EngineKind.CLAUDE

    /** The five-hour window when there is one, else the week. */
    fun codexBucket(u: CodexAllowance?): Bucket? = slotWindow(u, leadSlot(u))

    fun codexBucketMs(u: CodexAllowance?): Long = if (u?.shortWindow != null) FIVE_HOURS_MS else WEEK_MS

    /** How much of the leading window is spent, 0..1. */
    fun codexSpent(u: CodexAllowance?): Float? {
        val lead = leadSlot(u) ?: return null
        if (u!!.capped && limitSlot(u) == lead) return 1f
        return share(slotWindow(u, lead))
    }

    fun codexCappedBucket(u: CodexAllowance?): Bucket? = slotWindow(u, limitSlot(u))

    /** Codex's usage as the home screen's meters expect Claude's. */
    fun codexSunAllowance(c: CodexFacts?, now: Long): Allowance {
        val u = c?.allowance
        val stale = c?.identity?.loggedIn == false
        val leadSlot = leadSlot(u)
        if (u == null || leadSlot == null) {
            return Allowance(
                shortWindow = 0f,
                weeklyWindow = 0f,
                shortRefillTime = now + FIVE_HOURS_MS,
                weeklyRefillTime = now + WEEK_MS,
                heard = false,
                old = stale,
            )
        }
        val lead = slotWindow(u, leadSlot)!!
        val five = u.shortWindow
        val week = u.weeklyWindow
        val stamp = u.seenTime ?: 1L
        val limit = limitSlot(u)
        val weekFull = limit == Slot.Week
        val fiveFull = limit == Slot.FiveHour && five != null
        return Allowance(
            shortWindow = if (fiveFull || (five == null && weekFull)) 1f else share(lead),
            weeklyWindow = if (weekFull) 1f else share(week ?: five),
            shortRefillTime = lead.refillTime,
            weeklyRefillTime = (week ?: lead).refillTime,
            cappedAt = if (fiveFull) stamp else null,
            weekCappedAt = if (weekFull) stamp else null,
            heard = true,
            old = stale,
            fiveHourReported = five != null,
            weekReported = week != null,
        )
    }

    private fun leadSlot(u: CodexAllowance?): Slot? = when {
        u == null -> null
        u.shortWindow != null -> Slot.FiveHour
        u.weeklyWindow != null -> Slot.Week
        else -> null
    }

    private fun limitSlot(u: CodexAllowance?): Slot? {
        if (u == null) return null
        val week = u.weeklyWindow
        val five = u.shortWindow
        return when {
            week != null && week.percentUsed >= 100.0 -> Slot.Week
            five != null && five.percentUsed >= 100.0 -> Slot.FiveHour
            u.capped -> leadSlot(u)
            else -> null
        }
    }

    private fun slotWindow(u: CodexAllowance?, s: Slot?): Bucket? = when (s) {
        null -> null
        Slot.FiveHour -> u?.shortWindow
        Slot.Week -> u?.weeklyWindow
    }

    /** percentUsed / 100 clamped to 0..1; a missing window (or a NaN percentUsed) is 0. */
    private fun share(w: Bucket?): Float {
        if (w == null || w.percentUsed.isNaN()) return 0f
        return (w.percentUsed / 100.0).coerceIn(0.0, 1.0).toFloat()
    }
}

val Station.hasClaude: Boolean get() = EngineLead.hasClaude(claude)
val Station.codexFirst: Boolean get() = EngineLead.codexFirst(claude, codex)
val Station.codexOn: Boolean get() = EngineLead.codexOn(codex)
val Station.bothEngines: Boolean get() = EngineLead.twoEngines(claude, codex)
val Station.leadingEngine: String get() = EngineLead.first(claude, codex)
