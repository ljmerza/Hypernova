package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/*
 * The fold on a session's row (owner, 2026-12-17: "some kind of icon somewhere that shows there are agents, and you click on
 * it and it toggles showing them"): a mark on each row that has agents of its own, with a count for its isolated sessions
 * (data/Family.kt) and one for Claude Code's and Codex's own agents, and under a row that's open, those. Only what is in
 * progress (owner, 2026-12-20): an agent that finished and an isolated session that ended are neither listed nor counted,
 * and a row with none left has no mark. The session's own screen still lists finished agents. Which rows are open is kept
 * on the device. What's drawn is ui/home/AgentsMark.kt and each app's list; the rules are here, once, and unit-tested.
 *
 * Where a mouse opens each row by hand (the desktop), that is all. On the phone (owner, 2026-12-20: "instead of a button just
 * have a setting for the phone to show agents in the list view or not") the mark is only a number and [AgentsInList] decides for
 * every row at once: on, each one's in-progress isolated sessions and agents are listed under it; off, none are.
 *
 * What the list knows of a session's agents without opening it: [Chat.busyWorkerCount], how many run. Its agents
 * themselves are on [Station.workers], which is filled when the session is opened and kept up to date after, and in
 * [AgentsFetched] for a row that is opened without the session ever having been: one `GET /api/chats/{chat}/workers`,
 * a route that already exists, so no new field and nothing for an older server to lack.
 */

/** Which rows are open, kept per server (like [HomeFolds] for Home's groups): everything is shut until a row is opened. */
object AgentFolds {
    /** The most open rows kept per server: past this the one opened longest ago is forgotten. */
    const val MOST = 300

    private fun key(scope: String) = "agents_open:$scope"

    /** The session ids open in [scope], oldest opened first. */
    fun open(kv: KeyValue, scope: String): Set<String> =
        kv.get(key(scope))?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toCollection(LinkedHashSet()).orEmpty()

    /** [session] opened or shut in [scope]; the others as they were. Nothing kept when none is open. */
    fun toggle(kv: KeyValue, scope: String, session: String): Set<String> {
        val was = open(kv, scope)
        val now = if (session in was) was - session else (was + session).let { all -> if (all.size > MOST) all.drop(all.size - MOST).toCollection(LinkedHashSet()) else all }
        kv.put(key(scope), now.joinToString(",").ifEmpty { null })
        return now
    }
}

/**
 * "Show agents in the session list" (owner, 2026-12-20), kept on this device: on until turned off on a phone, off until turned on on a computer: [on] is state, so a list
 * that read it draws again when it changes. Settings writes it ([set]); [AgentFoldState] reads it for the phone's list.
 */
class AgentsInList(private val prefs: Prefs, private val byDefault: Boolean = true) {
    /** Every row's in-progress isolated sessions and agents are listed under it. */
    var on: Boolean by mutableStateOf(prefs.getBoolean(KEY, byDefault))
        private set

    fun set(on: Boolean) {
        this.on = on
        prefs.edit().putBoolean(KEY, on).apply()
    }

    /** What's kept, read again: for a test that changed it behind this one's back. */
    fun reload() {
        on = prefs.getBoolean(KEY, byDefault)
    }

    companion object {
        private const val KEY = "show"
        private var kept: AgentsInList? = null

        /** The one for the life of the app, on [storage] the first time it's asked for: every [Storage] of the app is the same files. */
        @Synchronized
        fun of(storage: Storage, byDefault: Boolean = true): AgentsInList = kept ?: AgentsInList(storage.prefs("hypernova.agents_list"), byDefault).also { kept = it }

        /** Forgets the one made, so the next [of] reads again: for a test that starts the app afresh. */
        @Synchronized
        fun forgetKept() {
            kept = null
        }
    }
}

/** Every session but [but]: what [AgentFoldState.open] says while the list's setting shows agents for all. */
private class EverySessionBut(private val but: Set<String>) : AbstractSet<String>() {
    override val size: Int get() = Int.MAX_VALUE
    override fun contains(element: String): Boolean = element !in but
    override fun iterator(): Iterator<String> = emptyList<String>().iterator()
}

/**
 * [AgentFolds] for one server, as state a list draws from: [open] changes when a row is opened or shut, and the change is kept
 * at once. One per server for the life of the app ([of]), on the device's own storage (`hypernova.agents`, [Servers.scoped]).
 * [follow]: null, the rows open by hand (the desktop); else the setting "Show agents in the session list" ([AgentsInList]):
 * true, [open] holds every session, and false, none, whatever was opened by hand before. The phone's list asks only [open].
 * [flip]: one session the other way from the setting (the owner, 2026-12-20: the card's menu shows or hides its agents,
 * "overriding the global setting on a per-session basis"), kept apart from what was opened by hand. With no setting
 * (the desktop) it opens or shuts the row by hand.
 */
class AgentFoldState(private val kv: KeyValue, private val scope: String, private val follow: () -> Boolean? = { null }) {
    private var byHand: Set<String> by mutableStateOf(AgentFolds.open(kv, scope))
    private var flipped: Set<String> by mutableStateOf(AgentFolds.open(kv, flipScope))
    private val flipScope get() = "$scope:flip"

    /** The sessions open now. */
    val open: Set<String>
        get() = when (follow()) {
            null -> byHand
            true -> EverySessionBut(flipped)
            false -> flipped
        }

    /** [session]'s agents shown the other way: against the setting where it decides, else by hand. */
    fun flip(session: String) {
        if (follow() == null) toggle(session) else flipped = AgentFolds.toggle(kv, flipScope, session)
    }

    /** [session] opened if it was shut and shut if it was open. */
    fun toggle(session: String) {
        byHand = AgentFolds.toggle(kv, scope, session)
    }

    /** [session] opened or shut, as asked; nothing changes when it already is. */
    fun set(session: String, on: Boolean) {
        if ((session in byHand) != on) toggle(session)
    }

    /** Every session back to the setting's way: no session flipped, here or in what's kept. */
    fun unflipAll() {
        for (s in flipped) AgentFolds.toggle(kv, flipScope, s)
        flipped = emptySet()
    }

    /** What's kept, read again: for a test that changed it behind this state's back. */
    fun reload() {
        byHand = AgentFolds.open(kv, scope)
        flipped = AgentFolds.open(kv, flipScope)
    }

    companion object {
        private val states = HashMap<String, AgentFoldState>()

        /** Where [server]'s open rows are kept. */
        fun keptIn(storage: Storage, server: String): KeyValue = PrefsKeyValue(storage.prefs(Servers.scoped("hypernova.agents", server)))

        /** Forgets every state made, so the next [of] reads what's kept again: for a test that starts the app afresh. */
        @Synchronized
        fun forgetKept() {
            states.clear()
        }

        @Synchronized
        fun of(storage: Storage, server: String): AgentFoldState = states.getOrPut(server) {
            AgentFoldState(keptIn(storage, server), server) {
                val follows = Kernel.platform.agentsFollowSetting
                val on = AgentsInList.of(storage, follows).on
                // Where rows open by hand, off leaves them to that; on lists them all, and a row can still be shut ([flip]).
                if (follows) on else true.takeIf { on }
            }
        }
    }
}

/**
 * What a session has of Claude Code's and Codex's agents that are in progress: [rows], the cards to list (running ones,
 * oldest first), and [count], how many agents the row's mark says. The count is the rows' once they're known, and until
 * then how many the list was told run, so a mark never waits on a fetch. [over]: the session itself has ended. [done]: it
 * isn't working or waiting on the person any more (its turn finished, it broke, or it ended), which is how its starter
 * leaves it out ([foldedRows]): the owner (2026-12-20), "if an agent has been finished then I don't want it to show up in
 * the drop-down, only ones that are working or not finished".
 */
@Immutable
class SessionAgents(val rows: List<WorkerView>, val count: Int, val over: Boolean = false, val done: Boolean = over) {
    companion object {
        val None = SessionAgents(emptyList(), 0)
    }
}

/**
 * [session]'s agents that run, from its [board] and, for a session never opened here, what was [fetched] for it (the
 * board's own entry wins where both have an agent). A finished, broken or stopped agent isn't one: the list is of what's
 * in progress, and the session's own screen lists the rest. An old server sends no `busyWorkerCount`, which reads as 0
 * ([Chat]); a session that ended has no running count.
 */
/** The stages of a session that has stopped going on: its turn finished, it broke, or it ended. */
private val DONE_STAGES = setOf(ChatStage.Resting, ChatStage.Broke, ChatStage.Over)

fun agentsOf(session: Chat, board: WorkerBoard, fetched: List<WorkerRecord> = emptyList()): SessionAgents {
    val all = if (fetched.isEmpty()) board.workers else fetched.associateBy { it.ref } + board.workers
    val rows = all.values.filter { it.inFlight }.sortedBy { it.launchTime }.map { it.shown() }
    val over = session.stage == ChatStage.Over
    val told = if (over) 0 else session.busyWorkerCount.coerceAtLeast(0)
    return SessionAgents(rows, maxOf(told, rows.size), over, done = session.stage in DONE_STAGES)
}

/** What a row's mark says: how many isolated sessions it started that are going on, and how many agents run. */
@Immutable
data class FoldCount(val isolated: Int = 0, val agents: Int = 0) {
    /** Both kinds together. */
    val total: Int get() = isolated + agents
}

/** A list's row with its fold: what the mark says ([count]) and, when it's [open], what goes under the row. */
/**
 * How one agent row hangs on the line that joins a session's isolated sessions and agents to it (owner, 2026-12-20; ui/home/FamilyParts.kt):
 * [level] 0 for a starter's own agent, whose line is the isolated sessions' own, and 1 for an isolated session's, one step
 * further in with a line of its own. [goesOn]: another agent follows it, so its line goes on. [through]: the starter's line
 * passes behind a level 1 row, because another isolated session or the starter's own agents come after.
 */
@Immutable
data class AgentJoin(val level: Int = 0, val goesOn: Boolean = false, val through: Boolean = false)

@Immutable
data class FoldedRow<T>(
    val row: FamilyRow<T>,
    /** How many isolated sessions it started that are going on and sit under it when it's open. */
    val kids: Int = 0,
    /** Its agents, to draw under it when it's open. */
    val agents: List<WorkerView> = emptyList(),
    val agentCount: Int = 0,
    val open: Boolean = false,
    /** Its agents hang off a line ([agentJoin]): the list draws one ([foldedRows]'s `joined`). */
    val joined: Boolean = false,
) {
    /** What the mark says: its isolated sessions and its agents, each by itself. */
    val count: FoldCount get() = FoldCount(kids, agentCount)

    /** The row has a mark. */
    val folds: Boolean get() = count.total > 0

    /** How [a], one of its [agents], hangs on the line; null when the list draws none. */
    fun agentJoin(a: WorkerView): AgentJoin? =
        if (!joined) null else AgentJoin(level = if (row.under) 1 else 0, goesOn = agents.lastOrNull()?.ref != a.ref, through = row.under && row.goesOn)
}

/**
 * [rows] as [familyRows] gives them, each with its fold. A row that's shut hands over no isolated sessions: its mark has
 * the count, and they come back as rows when it's opened ([open] tells by the session's [key]). Only the isolated sessions
 * working or waiting on the person count and come back: one whose turn finished, that broke or that ended ([SessionAgents.done]) is left out, and the line that joins the rest to their
 * starter ends at the last of them, or, where the list draws a line to agents too ([joined]), goes on to the starter's own
 * agents when it has any open under it (owner, 2026-12-20: "the line too for regular sub agents"). [agentsOf] gives a row's agents. A session that needs the person stands alone in its own group already ([familyRows]), so it isn't counted
 * under its starter. [searching]: the search shows what it found, rows as they are and no marks, so a session found is
 * never hidden under a shut row.
 */
fun <G, T> foldedRows(
    rows: List<Pair<G, List<FamilyRow<T>>>>,
    key: (T) -> String,
    agentsOf: (T) -> SessionAgents,
    open: (String) -> Boolean,
    searching: Boolean = false,
    joined: Boolean = false,
): List<Pair<G, List<FoldedRow<T>>>> = rows.map { (group, list) ->
    group to buildList {
        var i = 0
        while (i < list.size) {
            var end = i + 1
            while (end < list.size && list[end].under) end++
            val head = list[i]
            val under = list.subList(i + 1, end)
            i = end
            if (searching) {
                val kids = under
                add(FoldedRow(head))
                kids.forEach { add(FoldedRow(it)) }
                continue
            }
            val live = under.filterNot { agentsOf(it.item).done }
            fun one(r: FamilyRow<T>, kidCount: Int): FoldedRow<T> {
                val agents = agentsOf(r.item)
                val here = open(key(r.item))
                return FoldedRow(r, kids = kidCount, agents = if (here) agents.rows else emptyList(), agentCount = agents.count, open = here, joined = joined)
            }
            // The line to the last isolated session ends there, unless the starter's own agents are listed after it and it goes on to them.
            val followed = joined && agentsOf(head.item).let { it.rows.isNotEmpty() && open(key(head.item)) }
            val kids = live.mapIndexed { n, r -> if (n == live.lastIndex) r.copy(goesOn = followed) else r }
            val first = one(head, kids.size)
            add(first)
            if (first.open) kids.forEach { add(one(it, 0)) }
        }
    }
}

/**
 * The agents fetched for sessions whose rows were opened here: the same answer a session's own screen asks for
 * (`GET /api/chats/{chat}/workers`), kept as state so a row draws when it comes. Nothing here is the hub's own board.
 */
class AgentsFetched {
    private val fetched = mutableStateMapOf<String, List<WorkerRecord>>()

    /** What was fetched for [sessionId]; none before the first answer. */
    fun of(sessionId: String): List<WorkerRecord> = fetched[sessionId].orEmpty()

    /** Asks [hub] for [sessionId]'s agents. A refusal or a missing answer keeps what was there. */
    suspend fun load(hub: Station, sessionId: String) {
        hub.agentExt("GET", "/api/chats/${Caller.escape(sessionId)}/workers").onSuccess { answer ->
            fetched[sessionId] = answer.optJSONArray("workers").eachChild { Decode.worker(it) }
        }
    }
}
