// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.home

import android.content.res.Resources
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.LlmWeeks
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.data.Bucket
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.ui.platform.ClockStyle
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.usage.UsageClock
import com.prudnikweb.hypernova.ui.usage.UsageLook
import com.prudnikweb.hypernova.ui.usage.UsageSection
import com.prudnikweb.hypernova.ui.usage.UsageWindowRow
import com.prudnikweb.hypernova.ui.usage.WindowKind
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * Which agents Home's usage pop-up shows (docs/DESIGN.md, "Codex (a second agent)"; data/AgentLead.kt).
 * Pure, unit-tested.
 *
 * - Claude Code alone (Codex not installed, or not in use): Claude's.
 * - Both in use: both.
 * - Codex alone (Claude Code isn't installed): Codex's; no Claude section (it would only wait for
 *   numbers that never come).
 */
internal data class AllowanceCards(val claude: Boolean, val codex: Boolean) {
    companion object {
        fun of(claude: ClaudeFacts?, codex: CodexFacts?): AllowanceCards {
            val claudeHere = EngineLead.hasClaude(claude)
            // Codex's while it's in use; where Claude Code isn't installed, whenever Codex is
            // (it leads, and its first session turns it on).
            val codexCard = EngineLead.codexOn(codex) || (!claudeHere && codex != null)
            // Claude's wherever it's installed, and on a computer with neither agent (as before Codex).
            return AllowanceCards(claude = claudeHere || !codexCard, codex = codexCard)
        }
    }
}

/** Whose a usage section is. */
internal enum class UsageAgent { Claude, Codex }

/**
 * One section in Home's usage pop-up: [agent]'s on [hub]. [server] and [name]: the computer it's on,
 * with "All servers" (null with one computer: no name is shown). [live]: that computer's link is
 * current ([Servers.fresh]); otherwise its section's place says offline.
 */
internal class UsageSlot<H>(
    val server: String?,
    val name: String?,
    val hub: H,
    val agent: UsageAgent,
    val live: Boolean = true,
) {
    /** The section's key: "usage" and "codex-usage" with one computer; with several, the computer's id after it. */
    val key: String get() {
        val base = if (agent == UsageAgent.Claude) "usage" else "codex-usage"
        return if (server == null) base else "$base:$server"
    }
    /** Its computer isn't linked: the numbers are the last it sent. */
    val offline: Boolean get() = server != null && !live
}

/**
 * Which sections Home's usage pop-up holds, in which order (docs/DECISIONS.md, "All
 * servers on Home"). Pure, generic in the hub ([H]: a Hub in the app, anything in tests).
 */
internal object AllUsage {
    /** One computer's: Claude's before Codex's, as [AllowanceCards.of] has them (Codex's only with its state). */
    fun <H> of(
        hub: H, claude: ClaudeFacts?, codex: CodexFacts?,
        server: String? = null, name: String? = null, live: Boolean = true,
    ): List<UsageSlot<H>> {
        val cards = AllowanceCards.of(claude, codex)
        return listOfNotNull(
            if (cards.claude) UsageSlot(server, name, hub, UsageAgent.Claude, live) else null,
            if (cards.codex && codex != null) UsageSlot(server, name, hub, UsageAgent.Codex, live) else null,
        )
    }

    /**
     * "All servers": each computer's sections in the order paired (the switcher's, and the order
     * [AllHome.cards] takes them in), each by its own [AllowanceCards.of]. Two computers on the same
     * account each keep their section (one per instance, the owner's words); an offline one's stay.
     */
    fun <H> all(parts: List<ServerPart<H>>, claude: (H) -> ClaudeFacts?, codex: (H) -> CodexFacts?): List<UsageSlot<H>> =
        parts.flatMap { p -> of(p.hub, claude(p.hub), codex(p.hub), p.id, p.name, Servers.fresh(p.state)) }
}

/**
 * The panel's section for [u], from the same data the cards showed; null when its agent's state has
 * gone (Codex turned off this moment). [now]: "as of" and the windows; [clock]: said reset times.
 */
internal fun usageSection(u: UsageSlot<Station>, now: Long, res: Resources, clock: UsageClock): UsageSection? {
    val place = u.name?.let { if (u.offline) res.getString(R.string.servers_tag_offline, it) else it }
    return when (u.agent) {
        UsageAgent.Claude -> claudeSection(u.hub, u.key, place, now, res)
        UsageAgent.Codex -> u.hub.codex?.let { codexSection(it, u.key, place, u.offline, now, res, clock) }
    }
}

private fun claudeSection(hub: Station, id: String, place: String?, now: Long, res: Resources): UsageSection {
    val u = hub.allowance
    val title = res.getString(R.string.usage_agent_claude)
    // Signed out or stopped: the last numbers would look live, so none, and why.
    if (u.old) return UsageSection(id, title, place, plan = null, note = res.getString(staleNote(hub.identity)), rows = emptyList())
    val seven = res.getString(R.string.seven_days)
    val rows = buildList {
        // The 5-hour window only while Claude Code reports one (owner, 2026-10-31: Max has none).
        // A reset is only a reset once the numbers are real: until then fiveHourResetAt and sevenDayResetAt are stand-ins.
        if (u.fiveHourReported) add(
            UsageWindowRow(WindowKind.Short, res.getString(R.string.five_hours), UsageWindow.fiveHour(u, now).used, u.shortRefillTime.takeIf { it > 0 && u.heard }, u.capped),
        )
        add(UsageWindowRow(WindowKind.Week, seven, UsageWindow.sevenDay(u, now).used, u.weeklyRefillTime.takeIf { it > 0 && u.weekReported }, u.weekCapped))
        // Each model's own week (Fable's and the like).
        for (w in u.perLlm) {
            add(UsageWindowRow(WindowKind.ModelWeek, res.getString(R.string.usage_model_week, w.caption, seven), UsageWindow.of(w.percentUsed, w.refillTime ?: 0L, now, w.whole).used, w.refillTime, w.whole))
        }
    }
    val note = if (!u.heard) res.getString(R.string.usage_unknown_note) else null
    return UsageSection(id, title, place, BackendWords.planName(hub.identity.tier), note, rows)
}

private fun codexSection(c: CodexFacts, id: String, place: String?, offline: Boolean, now: Long, res: Resources, clock: UsageClock): UsageSection {
    val u = c.allowance
    val title = res.getString(R.string.usage_agent_codex)
    val plan = BackendWords.planName(c.identity?.tier)
    val line = when {
        c.identity?.loggedIn == false -> res.getString(R.string.cx_usage_signed_out)
        // Where Codex leads, its section shows before it's turned on: its first session does that.
        !c.isOn && c.present -> res.getString(R.string.cx_usage_off)
        u == null || (u.shortWindow == null && u.weeklyWindow == null) -> c.issue ?: res.getString(R.string.cx_usage_none)
        else -> null
    }
    if (line != null || u == null) return UsageSection(id, title, place, plan, note = line, rows = emptyList())
    fun row(kind: WindowKind, name: Int, w: Bucket): UsageWindowRow {
        val limited = w.percentUsed >= 100.0
        return UsageWindowRow(kind, res.getString(name), UsageWindow.of((w.percentUsed / 100.0).toFloat(), w.refillTime, now, limited = limited).used, w.refillTime.takeIf { it > 0 }, limited)
    }
    val rows = listOfNotNull(u.shortWindow?.let { row(WindowKind.Short, R.string.five_hours, it) }, u.weeklyWindow?.let { row(WindowKind.Week, R.string.seven_days, it) })
    val note = when {
        // Limited, with no one window used up to show it.
        u.capped && rows.none { it.limited } -> res.getString(R.string.cx_usage_limited)
        offline && u.seenTime != null -> res.getString(R.string.usage_numbers_from, clock.resetWords(u.seenTime, now))
        else -> null
    }
    return UsageSection(id, title, place, plan, note, rows)
}

private fun staleNote(a: Identity): Int = when (a.condition) {
    Identity.SIGNED_OUT -> R.string.usage_stale_signed_out
    Identity.PLAN_ABSENT -> R.string.usage_stale_no_plan
    Identity.PAUSED_NOW -> R.string.usage_stale_on_hold
    else -> R.string.usage_stale
}

/** A reset as the cards said it, honouring the phone's 12 or 24 hours: a time today, else weekday and time. */
internal fun usageClock(style: ClockStyle, zone: ZoneId = ZoneId.systemDefault()): UsageClock {
    val tz = TimeZone.getTimeZone(zone)
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    return UsageClock { at, now ->
        if (day(at) == day(now)) LlmWeeks.dayAndTimeSpoken(at, style.is24Hour, style.locale, tz).second
        else LlmWeeks.dayAndTime(at, style.is24Hour, style.locale, tz)
    }
}

/** The panel in Atlas's colours and type. */
internal fun atlasUsageLook() = UsageLook(
    ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, bar = HN.accent, barTrack = HN.line,
    warn = HN.amber, danger = HN.danger, rule = HN.line, band = HN.ink.copy(alpha = 0.09f),
    title = Type.body, body = Type.small, small = Type.small, figure = Type.monoSmall,
)
