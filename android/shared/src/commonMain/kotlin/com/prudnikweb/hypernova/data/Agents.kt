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
class WorkerBoard(
    val workers: Map<String, WorkerRecord>,
    val pipelines: Map<String, PipelineRecord>,
    val shells: Map<String, WShell> = emptyMap(),
) {
    /** Agents with a `callRef`, keyed by it; on a shared id the later one in [workers] wins. */
    val perCall: Map<String, WorkerRecord> by lazy {
        val m = LinkedHashMap<String, WorkerRecord>()
        for (a in workers.values) a.callRef?.let { m[it] = a }
        m
    }

    /** Workflows with a `callRef`, keyed by it; on a shared id the later one in [pipelines] wins. */
    val pipelinePerCall: Map<String, PipelineRecord> by lazy {
        val m = LinkedHashMap<String, PipelineRecord>()
        for (w in pipelines.values) w.callRef?.let { m[it] = w }
        m
    }

    /** For each parent agent id: the agents it started, oldest first (ties keep map order). */
    val underlings: Map<String, List<WorkerRecord>> by lazy { groupOldestFirst { it.parentWorkerRef } }

    /** For each workflow id: its agents, oldest first (ties keep map order). */
    val inPipeline: Map<String, List<WorkerRecord>> by lazy { groupOldestFirst { it.pipelineRef } }

    /** True when there are no agents and no workflows; shells don't count. */
    fun bare(): Boolean = workers.isEmpty() && pipelines.isEmpty()

    fun plus(a: WorkerRecord): WorkerBoard = WorkerBoard(workers = workers + (a.ref to a), pipelines = pipelines, shells = shells)

    /** Without that agent; this same board when there is no such agent. */
    fun minus(agentId: String): WorkerBoard =
        if (!workers.containsKey(agentId)) this else WorkerBoard(workers = workers - agentId, pipelines = pipelines, shells = shells)

    fun plus(w: PipelineRecord): WorkerBoard = WorkerBoard(workers = workers, pipelines = pipelines + (w.ref to w), shells = shells)

    fun plus(s: WShell): WorkerBoard = WorkerBoard(workers = workers, pipelines = pipelines, shells = shells + (s.id to s))

    private inline fun groupOldestFirst(key: (WorkerRecord) -> String?): Map<String, List<WorkerRecord>> {
        val m = LinkedHashMap<String, MutableList<WorkerRecord>>()
        for (a in workers.values) {
            val k = key(a) ?: continue
            m.getOrPut(k) { ArrayList() }.add(a)
        }
        // sortedBy is stable: equal launchTime keep the workers map's order.
        return m.mapValues { (_, list) -> list.sortedBy { it.launchTime } }
    }

    companion object {
        val Nothing: WorkerBoard = WorkerBoard(workers = emptyMap(), pipelines = emptyMap(), shells = emptyMap())
    }
}

/** The server's status word (protocol 2: `in_flight`, `finished`, `broke`, `halted`) as a card state; exact, case-sensitive. */
fun workerState(status: String): WorkerState = when (status) {
    "in_flight" -> WorkerState.InFlight
    "finished" -> WorkerState.Finished
    "broke" -> WorkerState.Broke
    else -> WorkerState.Halted
}

/** This agent's card. */
fun WorkerRecord.shown(asking: Boolean = false, depth: Int = 0): WorkerView = WorkerView(
    ref = ref,
    caption = caption,
    variety = variety,
    condition = workerState(progress),
    busyWith = busyWith,
    launchTime = launchTime,
    closeTime = closeTime,
    units = units,
    callCount = callCount,
    finalWords = finalWords,
    waitsOnYou = asking,
    level = depth,
    stage = stage,
)

private const val NESTED_MAX_DEPTH = 4
private const val NESTED_MAX_CARDS = 12

/**
 * Everything under [agentId], as one flat list in tree-reading order (each child, oldest first, followed at
 * once by everything under it). At most [NESTED_MAX_DEPTH] levels and [NESTED_MAX_CARDS] cards; the level
 * limit also ends any loop of parent ids.
 */
fun WorkerBoard.under(agentId: String, asking: Set<String>): List<WorkerView> {
    val out = ArrayList<WorkerView>()
    nestedInto(this, agentId, 1, asking, out)
    return out
}

private fun nestedInto(board: WorkerBoard, parentId: String, depth: Int, asking: Set<String>, out: MutableList<WorkerView>) {
    if (depth > NESTED_MAX_DEPTH) return
    val kids = board.underlings[parentId] ?: return
    for (k in kids) {
        if (out.size >= NESTED_MAX_CARDS) return
        out.add(k.shown(asking = k.ref in asking, depth = depth))
        nestedInto(board, k.ref, depth + 1, asking, out)
    }
}

/** A workflow's card, its agents placed in the script's phases. */
fun WorkerBoard.pipelineView(w: PipelineRecord, asking: Set<String>): PipelineView {
    val mine = inPipeline[w.ref] ?: emptyList()
    fun card(a: WorkerRecord) = a.shown(asking = a.ref in asking, depth = 0)
    val titles = w.stages.mapTo(HashSet()) { it.heading }
    val phases = w.stages.map { p ->
        val inPhase = mine.filter { it.stage == p.heading }
        val state = when {
            inPhase.any { it.progress == "in_flight" } -> StageState.Running
            inPhase.isEmpty() -> StageState.QueuedUp
            inPhase.any { it.progress == "broke" } -> StageState.Broke
            else -> StageState.Finished
        }
        StageView(
            heading = p.heading,
            subline = p.subline,
            workers = inPhase.map(::card),
            finished = inPhase.count { it.progress == "finished" },
            condition = state,
        )
    }
    val running = mine.count { it.progress == "in_flight" }
    return PipelineView(
        ref = w.ref,
        name = w.name,
        gist = w.gist,
        condition = workerState(w.progress),
        launchTime = w.launchTime,
        closeTime = w.closeTime,
        units = w.units,
        workerCount = maxOf(w.workerCount, mine.size),
        inFlight = running,
        stages = phases,
        finished = maxOf(w.finishedCount + w.brokeCount, mine.size - running),
        unstaged = mine.filter { it.stage == null || it.stage !in titles }.map(::card),
    )
}
