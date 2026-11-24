// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

// A session's helpers as one immutable board, and how they turn into the cards the chat draws.

/**
 * A session's helper agents, workflows and background commands ("shells"), each keyed by its id. Never
 * changes: every change makes a new board. Deliberately not a data class: two boards are equal only when
 * they are the same object, which is how the app notices a change.
 */
@Immutable
class AgentBoard(
    val agents: Map<String, WAgent>,
    val workflows: Map<String, WWorkflow>,
    val shells: Map<String, WShell> = emptyMap(),
) {
    /** Agents with a `toolUseId`, keyed by it; on a shared id the later one in [agents] wins. */
    val byCall: Map<String, WAgent> by lazy {
        val m = LinkedHashMap<String, WAgent>()
        for (a in agents.values) a.toolUseId?.let { m[it] = a }
        m
    }

    /** Workflows with a `toolUseId`, keyed by it; on a shared id the later one in [workflows] wins. */
    val workflowByCall: Map<String, WWorkflow> by lazy {
        val m = LinkedHashMap<String, WWorkflow>()
        for (w in workflows.values) w.toolUseId?.let { m[it] = w }
        m
    }

    /** For each parent agent id: the agents it started, oldest first (ties keep map order). */
    val children: Map<String, List<WAgent>> by lazy { groupOldestFirst { it.parentAgentId } }

    /** For each workflow id: its agents, oldest first (ties keep map order). */
    val inWorkflow: Map<String, List<WAgent>> by lazy { groupOldestFirst { it.workflowId } }

    /** True when there are no agents and no workflows; shells don't count. */
    fun isEmpty(): Boolean = agents.isEmpty() && workflows.isEmpty()

    fun with(a: WAgent): AgentBoard = AgentBoard(agents = agents + (a.id to a), workflows = workflows, shells = shells)

    /** Without that agent; this same board when there is no such agent. */
    fun without(agentId: String): AgentBoard =
        if (!agents.containsKey(agentId)) this else AgentBoard(agents = agents - agentId, workflows = workflows, shells = shells)

    fun with(w: WWorkflow): AgentBoard = AgentBoard(agents = agents, workflows = workflows + (w.id to w), shells = shells)

    fun with(s: WShell): AgentBoard = AgentBoard(agents = agents, workflows = workflows, shells = shells + (s.id to s))

    private inline fun groupOldestFirst(key: (WAgent) -> String?): Map<String, List<WAgent>> {
        val m = LinkedHashMap<String, MutableList<WAgent>>()
        for (a in agents.values) {
            val k = key(a) ?: continue
            m.getOrPut(k) { ArrayList() }.add(a)
        }
        // sortedBy is stable: equal startedAt keep the agents map's order.
        return m.mapValues { (_, list) -> list.sortedBy { it.startedAt } }
    }

    companion object {
        val Empty: AgentBoard = AgentBoard(agents = emptyMap(), workflows = emptyMap(), shells = emptyMap())
    }
}

/** The server's status word (protocol 2: `in_flight`, `finished`, `broke`, `halted`) as a card state; exact, case-sensitive. */
fun agentState(status: String): AgentState = when (status) {
    "in_flight" -> AgentState.Running
    "finished" -> AgentState.Done
    "broke" -> AgentState.Failed
    else -> AgentState.Stopped
}

/** This agent's card. */
fun WAgent.view(asking: Boolean = false, depth: Int = 0): AgentView = AgentView(
    id = id,
    label = label,
    type = type,
    state = agentState(status),
    activity = activity,
    startedAt = startedAt,
    endedAt = endedAt,
    tokens = tokens,
    toolUses = toolUses,
    result = result,
    asking = asking,
    depth = depth,
    phase = phase,
)

private const val NESTED_MAX_DEPTH = 4
private const val NESTED_MAX_CARDS = 12

/**
 * Everything under [agentId], as one flat list in tree-reading order (each child, oldest first, followed at
 * once by everything under it). At most [NESTED_MAX_DEPTH] levels and [NESTED_MAX_CARDS] cards; the level
 * limit also ends any loop of parent ids.
 */
fun AgentBoard.nested(agentId: String, asking: Set<String>): List<AgentView> {
    val out = ArrayList<AgentView>()
    nestedInto(this, agentId, 1, asking, out)
    return out
}

private fun nestedInto(board: AgentBoard, parentId: String, depth: Int, asking: Set<String>, out: MutableList<AgentView>) {
    if (depth > NESTED_MAX_DEPTH) return
    val kids = board.children[parentId] ?: return
    for (k in kids) {
        if (out.size >= NESTED_MAX_CARDS) return
        out.add(k.view(asking = k.id in asking, depth = depth))
        nestedInto(board, k.id, depth + 1, asking, out)
    }
}

/** A workflow's card, its agents placed in the script's phases. */
fun AgentBoard.workflowView(w: WWorkflow, asking: Set<String>): WorkflowView {
    val mine = inWorkflow[w.id] ?: emptyList()
    fun card(a: WAgent) = a.view(asking = a.id in asking, depth = 0)
    val titles = w.phases.mapTo(HashSet()) { it.title }
    val phases = w.phases.map { p ->
        val inPhase = mine.filter { it.phase == p.title }
        val state = when {
            inPhase.any { it.status == "in_flight" } -> PhaseState.Live
            inPhase.isEmpty() -> PhaseState.Waiting
            inPhase.any { it.status == "broke" } -> PhaseState.Failed
            else -> PhaseState.Done
        }
        PhaseView(
            title = p.title,
            detail = p.detail,
            agents = inPhase.map(::card),
            done = inPhase.count { it.status == "finished" },
            state = state,
        )
    }
    val running = mine.count { it.status == "in_flight" }
    return WorkflowView(
        id = w.id,
        name = w.name,
        summary = w.summary,
        state = agentState(w.status),
        startedAt = w.startedAt,
        endedAt = w.endedAt,
        tokens = w.tokens,
        agentCount = maxOf(w.agentCount, mine.size),
        running = running,
        phases = phases,
        finished = maxOf(w.done + w.failed, mine.size - running),
        loose = mine.filter { it.phase == null || it.phase !in titles }.map(::card),
    )
}
