package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun agent(id: String, status: String, phase: String?, startedAt: Long = 0, workflowId: String = "w") = WorkerRecord(
    ref = id, chatRef = "s", caption = id, variety = "workflow-subagent", progress = status, launchTime = startedAt,
    recentTime = startedAt, callRef = null, parentWorkerRef = null, pipelineRef = workflowId, stage = phase,
    llm = null, detached = true, busyWith = null, closeTime = null, units = null, callCount = null, finalWords = null,
)

private fun workflow(
    phases: List<StageRecord> = listOf(StageRecord(heading = "A", subline = "first"), StageRecord(heading = "B", subline = null)),
    agentCount: Int = 0,
    done: Int = 0,
    failed: Int = 0,
    status: String = "in_flight",
) = PipelineRecord(
    ref = "w", chatRef = "s", name = "flow", progress = status, stages = phases, launchTime = 5, callRef = "tw",
    gist = "sum", workerCount = agentCount, finishedCount = done, brokeCount = failed, closeTime = 9, units = 77L, callCount = 3,
)

private fun board(vararg agents: WorkerRecord) =
    WorkerBoard(workers = linkedMapOf(*agents.map { it.ref to it }.toTypedArray()), pipelines = emptyMap())

private fun JSONObject.nLong(k: String): Long? = if (isNull(k)) null else getLong(k)
private fun JSONObject.nInt(k: String): Int? = if (isNull(k)) null else getInt(k)
private fun JSONObject.nStr(k: String): String? = if (isNull(k)) null else getString(k)

private fun readAgent(o: JSONObject) = WorkerRecord(
    ref = o.getString("ref"), chatRef = o.getString("chatRef"), caption = o.getString("caption"),
    variety = o.getString("variety"), progress = o.getString("progress"), launchTime = o.getLong("launchTime"),
    recentTime = o.getLong("recentTime"), callRef = o.nStr("callRef"),
    parentWorkerRef = o.nStr("parentWorkerRef"), pipelineRef = o.nStr("pipelineRef"), stage = o.nStr("stage"),
    llm = o.nStr("llm"), detached = o.getBoolean("detached"), busyWith = o.nStr("busyWith"),
    closeTime = o.nLong("closeTime"), units = o.nLong("units"), callCount = o.nInt("callCount"), finalWords = o.nStr("finalWords"),
)

private fun readWorkflow(o: JSONObject): PipelineRecord {
    val ps = o.getJSONArray("stages")
    return PipelineRecord(
        ref = o.getString("ref"), chatRef = o.getString("chatRef"), name = o.getString("handle"),
        progress = o.getString("progress"),
        stages = (0 until ps.length()).map { ps.getJSONObject(it).let { p -> StageRecord(heading = p.getString("heading"), subline = p.nStr("subline")) } },
        launchTime = o.getLong("launchTime"), callRef = o.nStr("callRef"), gist = o.nStr("gist"),
        workerCount = o.getInt("workerCount"), finishedCount = o.getInt("finishedCount"), brokeCount = o.getInt("brokeCount"),
        closeTime = o.nLong("closeTime"), units = o.nLong("units"), callCount = o.nInt("callCount"),
    )
}

// The server's answers and live messages, inline in the protocol-2 names (the same content as the contract
// fixtures rest-agents.json, ws-agent.json, ws-workflow.json and rest-agents-shells.json).
private const val REST_AGENTS = """{"workers":[{"ref":"a2222222222222222","chatRef":"c0ffee00-0000-4000-8000-00000000c0de","callRef":null,"parentWorkerRef":null,"pipelineRef":"wf_0a1b2c3d-4e5","stage":"Survey","caption":"survey:parser","variety":"workflow-subagent","llm":null,"detached":true,"progress":"finished","busyWith":null,"launchTime":1800000000000,"closeTime":1800000000000,"recentTime":1800000000000,"units":null,"callCount":null,"finalWords":"The parser never trims"},{"ref":"a0123456789abcdef","chatRef":"c0ffee00-0000-4000-8000-00000000c0de","callRef":"toolu_agent","parentWorkerRef":null,"pipelineRef":null,"stage":null,"caption":"Review the parser","variety":"Explore","llm":"claude-sonnet-5-5","detached":true,"progress":"in_flight","busyWith":"Read: app-parser-fix/parser.ts","launchTime":1800000000000,"closeTime":null,"recentTime":1800000000000,"units":20100,"callCount":1,"finalWords":null}],"pipelines":[{"ref":"wf_0a1b2c3d-4e5","chatRef":"c0ffee00-0000-4000-8000-00000000c0de","callRef":"toolu_wf","backgroundRef":"w1a2b3c4d","handle":"parser-survey","gist":"Survey the parser, then fix it","progress":"in_flight","stages":[{"heading":"Survey","subline":"Read the code"},{"heading":"Implement","subline":null}],"workerCount":1,"finishedCount":1,"brokeCount":0,"launchTime":1800000000000,"closeTime":null,"units":null,"callCount":null}],"processes":[]}"""
private const val WS_AGENT = """{"topic":"worker.changed","worker":{"ref":"a0123456789abcdef","chatRef":"c0ffee00-0000-4000-8000-00000000c0de","callRef":"toolu_agent","parentWorkerRef":null,"pipelineRef":null,"stage":null,"caption":"Review the parser","variety":"Explore","llm":"claude-sonnet-5-5","detached":true,"progress":"in_flight","busyWith":null,"launchTime":1800000000000,"closeTime":null,"recentTime":1800000000000,"units":null,"callCount":null,"finalWords":null}}"""
private const val WS_WORKFLOW = """{"topic":"pipeline.changed","pipeline":{"ref":"wf_0a1b2c3d-4e5","chatRef":"c0ffee00-0000-4000-8000-00000000c0de","callRef":"toolu_wf","backgroundRef":"w1a2b3c4d","handle":"parser-survey","gist":"Survey the parser, then fix it","progress":"in_flight","stages":[{"heading":"Survey","subline":"Read the code"},{"heading":"Implement","subline":null}],"workerCount":1,"finishedCount":1,"brokeCount":0,"launchTime":1800000000000,"closeTime":null,"units":null,"callCount":null}}"""
private const val REST_AGENTS_SHELLS = """{"workers":[],"pipelines":[],"processes":[{"ref":"bgone0003","chatRef":"sess-shells","callRef":"toolu_shell3","category":"process","invocation":"sleep 600","about":"Sleep","progress":"unclear","launchTime":1800000000000,"closeTime":null,"exitStatus":null},{"ref":"bbuild002","chatRef":"sess-shells","callRef":"toolu_shell2","category":"process","invocation":"./gradlew assembleDebug","about":"Build the app","progress":"broke","launchTime":1800000000000,"closeTime":1800000000000,"exitStatus":3},{"ref":"bserver01","chatRef":"sess-shells","callRef":"toolu_shell1","category":"process","invocation":"API_TOKEN=••• npm run dev","about":"Dev server","progress":"in_flight","launchTime":1800000000000,"closeTime":null,"exitStatus":null}]}"""

class BoardLeadWorkflowTest {
    private fun fixture(json: String) = JSONObject(json)

    private fun phaseState(vararg statuses: String): StageState {
        val agents = statuses.mapIndexed { i, s -> agent("x$i", s, "A", startedAt = i.toLong()) }
        return board(*agents.toTypedArray()).pipelineView(workflow(), emptySet()).stages[0].condition
    }

    @Test fun phaseStates() {
        assertEquals(StageState.QueuedUp, phaseState())
        assertEquals(StageState.Running, phaseState("in_flight"))
        assertEquals(StageState.Running, phaseState("broke", "in_flight"))
        assertEquals(StageState.Running, phaseState("finished", "in_flight", "broke"))
        assertEquals(StageState.Broke, phaseState("finished", "broke"))
        assertEquals(StageState.Broke, phaseState("broke"))
        assertEquals(StageState.Finished, phaseState("finished", "finished"))
        assertEquals(StageState.Finished, phaseState("halted"))
        assertEquals(StageState.Finished, phaseState("finished", "halted"))
    }

    @Test fun phaseTitlesMatchExactly() {
        val b = board(agent("lower", "finished", "a"), agent("space", "finished", "A "), agent("exact", "finished", "A"))
        val v = b.pipelineView(workflow(), emptySet())
        assertEquals(listOf("exact"), v.stages[0].workers.map { it.ref })
        assertEquals(listOf("lower", "space"), v.unstaged.map { it.ref })
    }

    @Test fun phasesInScriptOrderWithAgentsOldestFirst() {
        val b = board(
            agent("b2", "finished", "B", startedAt = 30),
            agent("a2", "in_flight", "A", startedAt = 20),
            agent("b1", "broke", "B", startedAt = 10),
            agent("a1", "finished", "A", startedAt = 15),
            agent("other", "finished", "A", workflowId = "elsewhere"),
        )
        val v = b.pipelineView(workflow(), emptySet())
        assertEquals(listOf("A", "B"), v.stages.map { it.heading })
        assertEquals(listOf("first", null), v.stages.map { it.subline })
        assertEquals(listOf("a1", "a2"), v.stages[0].workers.map { it.ref })
        assertEquals(listOf("b1", "b2"), v.stages[1].workers.map { it.ref })
        assertEquals(1, v.stages[0].finished)
        assertEquals(1, v.stages[1].finished)
        assertEquals(StageState.Running, v.stages[0].condition)
        assertEquals(StageState.Broke, v.stages[1].condition)
        assertEquals(1, v.inFlight)
        assertEquals(4, v.workerCount)
        assertEquals(3, v.finished)
        assertTrue(v.unstaged.isEmpty())
    }

    @Test fun donePerPhaseCountsOnlyDone() {
        val b = board(agent("1", "finished", "A"), agent("2", "finished", "A"), agent("3", "halted", "A"), agent("4", "broke", "A"), agent("5", "finished", "B"))
        val v = b.pipelineView(workflow(), emptySet())
        assertEquals(2, v.stages[0].finished)
        assertEquals(1, v.stages[1].finished)
    }

    @Test fun looseHoldsNullAndUnknownPhasesOldestFirst() {
        val b = board(agent("unknown", "finished", "Z", startedAt = 2), agent("none", "in_flight", null, startedAt = 1), agent("in", "finished", "B"))
        val v = b.pipelineView(workflow(), emptySet())
        assertEquals(listOf("none", "unknown"), v.unstaged.map { it.ref })
        assertEquals(listOf("in"), v.stages[1].workers.map { it.ref })
    }

    @Test fun headerFieldsFromTheWorkflow() {
        val v = WorkerBoard.Nothing.pipelineView(workflow(status = "finished"), emptySet())
        assertEquals("w", v.ref)
        assertEquals("flow", v.name)
        assertEquals("sum", v.gist)
        assertEquals(WorkerState.Finished, v.condition)
        assertEquals(5L, v.launchTime)
        assertEquals(9L, v.closeTime)
        assertEquals(77L, v.units)
        assertEquals(WorkerState.Broke, WorkerBoard.Nothing.pipelineView(workflow(status = "broke"), emptySet()).condition)
        assertEquals(WorkerState.Halted, WorkerBoard.Nothing.pipelineView(workflow(status = "cancelled"), emptySet()).condition)
    }

    @Test fun serverCountsLarger() {
        val b = board(agent("1", "finished", "A"), agent("2", "in_flight", "A"))
        val v = b.pipelineView(workflow(agentCount = 9, done = 4, failed = 2), emptySet())
        assertEquals(9, v.workerCount)
        assertEquals(6, v.finished)
        assertEquals(1, v.inFlight)
    }

    @Test fun boardCountsLarger() {
        val b = board(agent("1", "finished", "A"), agent("2", "broke", "B"), agent("3", "halted", null), agent("4", "in_flight", "A"))
        val v = b.pipelineView(workflow(agentCount = 1, done = 1, failed = 0), emptySet())
        assertEquals(4, v.workerCount)
        assertEquals(3, v.finished)
        assertEquals(1, v.inFlight)
    }

    @Test fun workflowWithNoAgents() {
        val v = WorkerBoard.Nothing.pipelineView(workflow(agentCount = 3, done = 1, failed = 1), emptySet())
        assertEquals(3, v.workerCount)
        assertEquals(0, v.inFlight)
        assertEquals(2, v.finished)
        assertEquals(listOf(StageState.QueuedUp, StageState.QueuedUp), v.stages.map { it.condition })
        assertTrue(v.stages.all { it.workers.isEmpty() && it.finished == 0 })
        assertTrue(v.unstaged.isEmpty())
    }

    @Test fun workflowWithNoPhases() {
        val b = board(agent("1", "finished", "A", startedAt = 2), agent("2", "in_flight", null, startedAt = 1))
        val v = b.pipelineView(workflow(phases = emptyList()), emptySet())
        assertTrue(v.stages.isEmpty())
        assertEquals(listOf("2", "1"), v.unstaged.map { it.ref })
    }

    @Test fun askingAndDepthOnEveryCard() {
        val b = board(agent("p", "in_flight", "A"), agent("q", "finished", "A", startedAt = 1), agent("l", "finished", null, startedAt = 2))
        val v = b.pipelineView(workflow(), setOf("q", "l"))
        val cards = v.stages.flatMap { it.workers } + v.unstaged
        assertEquals(mapOf("p" to false, "q" to true, "l" to true), cards.associate { it.ref to it.waitsOnYou })
        assertTrue(cards.all { it.level == 0 })
    }

    @Test fun fixtureBoardAndWorkflowCard() {
        val root = fixture(REST_AGENTS)
        val agents = root.getJSONArray("workers").let { a -> (0 until a.length()).map { readAgent(a.getJSONObject(it)) } }
        val wfs = root.getJSONArray("pipelines").let { a -> (0 until a.length()).map { readWorkflow(a.getJSONObject(it)) } }
        val b = WorkerBoard(
            workers = linkedMapOf(*agents.map { it.ref to it }.toTypedArray()),
            pipelines = linkedMapOf(*wfs.map { it.ref to it }.toTypedArray()),
        )
        assertFalse(b.bare())
        assertEquals(setOf("toolu_agent"), b.perCall.keys)
        assertEquals("a0123456789abcdef", b.perCall["toolu_agent"]!!.ref)
        val w = b.pipelinePerCall["toolu_wf"]!!
        assertSame(b.pipelines["wf_0a1b2c3d-4e5"], w)
        assertEquals(listOf("a2222222222222222"), b.inPipeline["wf_0a1b2c3d-4e5"]!!.map { it.ref })
        assertTrue(b.underlings.isEmpty())

        val v = b.pipelineView(w, emptySet())
        assertEquals("parser-survey", v.name)
        assertEquals("Survey the parser, then fix it", v.gist)
        assertEquals(WorkerState.InFlight, v.condition)
        assertEquals(2, v.stages.size)
        val survey = v.stages[0]
        assertEquals("Survey", survey.heading)
        assertEquals("Read the code", survey.subline)
        assertEquals(listOf("a2222222222222222"), survey.workers.map { it.ref })
        assertEquals("The parser never trims", survey.workers[0].finalWords)
        assertEquals(1, survey.finished)
        assertEquals(StageState.Finished, survey.condition)
        val impl = v.stages[1]
        assertEquals("Implement", impl.heading)
        assertNull(impl.subline)
        assertTrue(impl.workers.isEmpty())
        assertEquals(StageState.QueuedUp, impl.condition)
        assertEquals(1, v.workerCount)
        assertEquals(0, v.inFlight)
        assertEquals(1, v.finished)
        assertTrue(v.unstaged.isEmpty())
    }

    @Test fun fixtureLiveMessagesUpdateTheBoard() {
        val a = readAgent(fixture(WS_AGENT).getJSONObject("worker"))
        val w = readWorkflow(fixture(WS_WORKFLOW).getJSONObject("pipeline"))
        val b = WorkerBoard.Nothing.plus(a).plus(w)
        assertEquals(a, b.perCall["toolu_agent"])
        assertEquals(w, b.pipelinePerCall["toolu_wf"])
        assertEquals(WorkerState.InFlight, b.workers[a.ref]!!.shown().condition)
    }

    @Test fun fixtureShellsOnlyBoardIsEmpty() {
        val arr = fixture(REST_AGENTS_SHELLS).getJSONArray("processes")
        var b = WorkerBoard.Nothing
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            b = b.plus(
                WShell(
                    id = o.getString("ref"), sessionId = o.getString("chatRef"), status = o.getString("progress"),
                    startedAt = o.getLong("launchTime"), monitor = false, command = o.nStr("invocation"),
                    description = o.nStr("about"), endedAt = o.nLong("closeTime"), exitCode = o.nInt("exitStatus"),
                ),
            )
        }
        assertEquals(3, b.shells.size)
        assertTrue(b.bare())
        assertEquals(3, b.shells["bbuild002"]!!.exitCode)
    }
}
