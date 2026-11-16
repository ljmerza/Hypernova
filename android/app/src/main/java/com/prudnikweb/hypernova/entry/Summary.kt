package com.prudnikweb.hypernova.entry

import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.LiveHub
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Phrases
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Strings

/** Where the notification's words come from: the service's own resources, worded for the computer paired. */
interface Wording {
    /** The app's text, for `AccountWords.headline`. */
    val strings: Strings
    /** `getString(id)`. */
    fun text(id: Int): String
    /** `getString(id, *args)`. */
    fun format(id: Int, vararg args: Any): String
    /** `resources.getQuantityString(id, count, count)`. */
    fun plural(id: Int, count: Int): String
}

/** What the permanent connection notification says. */
data class Summary(val title: String, val text: String)

/** Of a hub's sessions that aren't ended: how many are busy, how many need you, and the busy ones' agents. */
data class SessionCounts(val working: Int, val needYou: Int, val agents: Int)

/** The permanent notification's words, from the hubs. */
object NotificationSummary {
    /** What the service says before it has followed anything: the app's name, connecting. */
    fun initial(w: Wording): Summary = Summary(w.text(R.string.app_name), w.text(R.string.notif_connecting))

    /** A hub whose computer forgot this phone doesn't count. */
    private fun counts(hub: LiveHub): Boolean = hub.link.state != LinkState.Unpaired

    /** The hub on screen when it counts; otherwise the first of [all] that counts; null when none does. */
    fun leader(live: LiveHub?, all: List<LiveHub>): LiveHub? =
        live?.takeIf(::counts) ?: all.firstOrNull(::counts)

    /** How many of [all] other than [leader] (by identity) count. */
    fun watched(leader: LiveHub, all: List<LiveHub>): Int = all.count { it !== leader && counts(it) }

    fun counts(sessions: List<Session>): SessionCounts {
        val open = sessions.filter { it.phase != Phase.Ended }
        val busy = open.filter { it.busy }
        return SessionCounts(
            working = busy.size,
            needYou = open.count { it.state == SessionState.NeedsYou },
            agents = busy.sumOf { it.agentsRunning },
        )
    }

    /** The summary, or null when there is nothing to hold (the service stops). */
    fun summarize(live: LiveHub?, all: List<LiveHub>, w: Wording, now: Long = System.currentTimeMillis()): Summary? {
        val hub = leader(live, all) ?: return null
        val name = hub.mac.name
        val watched = watched(hub, all)
        val title = if (watched > 0) w.format(R.string.notif_title_watched, name, watched) else name
        return when (hub.link.state) {
            LinkState.Connecting -> Summary(title, w.text(R.string.notif_connecting))
            LinkState.Reconnecting -> Summary(title, w.text(R.string.notif_reconnecting))
            LinkState.Offline -> Summary(
                title,
                w.text(if (hub.link.problem == Problem.NoNetwork) R.string.notif_no_network else R.string.notif_offline),
            )
            LinkState.Connected -> Summary(firstLine(hub, title, w, now), countsText(counts(hub.sessions), w))
            // Never leads (it doesn't count); kept for a complete `when`.
            LinkState.Unpaired -> null
        }
    }

    /** A first line saying the agent can't reply, instead of [title], when it can't. */
    private fun firstLine(hub: LiveHub, title: String, w: Wording, now: Long): String {
        val claude = hub.claude
        val codex = hub.codex
        if (AgentLead.claudeAvailable(claude)) {
            return AccountWords.headline(w.strings, hub.account, hub.usage, hub.mac.name, now, both = AgentLead.both(claude, codex))
                ?: title
        }
        if (codex != null && AgentLead.codexLeads(claude, codex) && codex.enabled) {
            if (codex.account?.signedIn == false) return w.format(R.string.notif_codex_signed_out, hub.mac.name)
            if (AgentLead.codexLimitedWindow(codex.usage) != null) return w.text(R.string.notif_codex_limited)
        }
        return title
    }

    /** "2 working with 3 agents and 1 needs you"; quiet when there's nothing to say. */
    fun countsText(c: SessionCounts, w: Wording): String {
        val parts = mutableListOf<String>()
        if (c.working > 0) {
            val working = w.plural(R.plurals.notif_working, c.working)
            parts += if (c.agents > 0) working + " " + w.plural(R.plurals.notif_with_agents, c.agents) else working
        }
        if (c.needYou > 0) parts += w.plural(R.plurals.notif_needs_you, c.needYou)
        return if (parts.isEmpty()) w.text(R.string.notif_quiet) else Phrases.list(parts, w.text(R.string.list_and))
    }
}
