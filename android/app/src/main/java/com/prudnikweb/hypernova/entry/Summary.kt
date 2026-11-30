package com.prudnikweb.hypernova.entry

import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Sayings
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Strings

/** Where the notification's words come from: the service's own resources, worded for the computer paired. */
interface Wording {
    /** The app's text, for `IdentityText.heading`. */
    val strings: Strings
    /** `getString(id)`. */
    fun text(id: Int): String
    /** `getString(id, *args)`. */
    fun format(id: Int, vararg args: Any): String
    /** `resources.getQuantityString(id, count, count)`. */
    fun plural(id: Int, count: Int): String
}

/** What the permanent connection notification says. */
data class Gist(val title: String, val text: String)

/** Of a hub's sessions that aren't ended: how many are busy, how many need you, and the busy ones' agents. */
data class SessionCounts(val working: Int, val needYou: Int, val agents: Int)

/** The permanent notification's words, from the hubs. */
object NotificationSummary {
    /** What the service says before it has followed anything: the app's name, connecting. */
    fun initial(w: Wording): Gist = Gist(w.text(R.string.app_name), w.text(R.string.notif_connecting))

    /** A hub whose computer forgot this phone doesn't count. */
    private fun counts(hub: NetStation): Boolean = hub.reach.condition != ReachState.Unenrolled

    /** The hub on screen when it counts; otherwise the first of [all] that counts; null when none does. */
    fun leader(live: NetStation?, all: List<NetStation>): NetStation? =
        live?.takeIf(::counts) ?: all.firstOrNull(::counts)

    /** How many of [all] other than [leader] (by identity) count. */
    fun watched(leader: NetStation, all: List<NetStation>): Int = all.count { it !== leader && counts(it) }

    fun counts(sessions: List<Chat>): SessionCounts {
        val open = sessions.filter { it.stage != ChatStage.Over }
        val busy = open.filter { it.occupied }
        return SessionCounts(
            working = busy.size,
            needYou = open.count { it.condition == ChatState.YourTurn },
            agents = busy.sumOf { it.busyWorkerCount },
        )
    }

    /** The summary, or null when there is nothing to hold (the service stops). */
    fun summarize(live: NetStation?, all: List<NetStation>, w: Wording, now: Long = System.currentTimeMillis()): Gist? {
        val hub = leader(live, all) ?: return null
        val name = hub.computer.name
        val watched = watched(hub, all)
        val title = if (watched > 0) w.format(R.string.notif_title_watched, name, watched) else name
        return when (hub.reach.condition) {
            ReachState.Opening -> Gist(title, w.text(R.string.notif_connecting))
            ReachState.Reopening -> Gist(title, w.text(R.string.notif_reconnecting))
            ReachState.Cut -> Gist(
                title,
                w.text(if (hub.reach.issue == Issue.Offline) R.string.notif_no_network else R.string.notif_offline),
            )
            ReachState.Open -> Gist(firstLine(hub, title, w, now), countsText(counts(hub.chats), w))
            // Never leads (it doesn't count); kept for a complete `when`.
            ReachState.Unenrolled -> null
        }
    }

    /** A first line saying the agent can't reply, instead of [title], when it can't. */
    private fun firstLine(hub: NetStation, title: String, w: Wording, now: Long): String {
        val claude = hub.claude
        val codex = hub.codex
        if (EngineLead.hasClaude(claude)) {
            return IdentityText.heading(w.strings, hub.identity, hub.allowance, hub.computer.name, now, both = EngineLead.twoEngines(claude, codex))
                ?: title
        }
        if (codex != null && EngineLead.codexFirst(claude, codex) && codex.isOn) {
            if (codex.identity?.loggedIn == false) return w.format(R.string.notif_codex_signed_out, hub.computer.name)
            if (EngineLead.codexCappedBucket(codex.allowance) != null) return w.text(R.string.notif_codex_limited)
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
        return if (parts.isEmpty()) w.text(R.string.notif_quiet) else Sayings.joined(parts, w.text(R.string.list_and))
    }
}
