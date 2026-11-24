package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun agent(id: String, status: String, phase: String?, startedAt: Long = 0, workflowId: String = "w") = WAgent(
    id = id, sessionId = "s", label = id, type = "workflow-subagent", status = status, startedAt = startedAt,
    lastActivityAt = startedAt, toolUseId = null, parentAgentId = null, workflowId = workflowId, phase = phase,
    model = null, background = true, activity = null, endedAt = null, tokens = null, toolUses = null, result = null,
)

private fun workflow(
    phases: List<WPhase> = listOf(WPhase(title = "A", detail = "first"), WPhase(title = "B", detail = null)),
    agentCount: Int = 0,
    done: Int = 0,
    failed: Int = 0,
    status: String = "in_flight",
) = WWorkflow(
    id = "w", sessionId = "s", name = "flow", status = status, phases = phases, startedAt = 5, toolUseId = "tw",
    summary = "sum", agentCount = agentCount, done = done, failed = failed, endedAt = 9, tokens = 77L, toolUses = 3,
)

private fun board(vararg agents: WAgent) =
    AgentBoard(agents = linkedMapOf(*agents.map { it.id to it }.toTypedArray()), workflows = emptyMap())

private fun JSONObject.nLong(k: String): Long? = if (isNull(k)) null else getLong(k)
private fun JSONObject.nInt(k: String): Int? = if (isNull(k)) null else getInt(k)
private fun JSONObject.nStr(k: String): String? = if (isNull(k)) null else getString(k)

private fun readAgent(o: JSONObject) = WAgent(
    id = o.getString("ref"), sessionId = o.getString("chatRef"), label = o.getString("caption"),
    type = o.getString("variety"), status = o.getString("progress"), startedAt = o.getLong("launchTime"),
    lastActivityAt = o.getLong("recentTime"), toolUseId = o.nStr("callRef"),
    parentAgentId = o.nStr("parentWorkerRef"), workflowId = o.nStr("pipelineRef"), phase = o.nStr("stage"),
    model = o.nStr("llm"), background = o.getBoolean("detached"), activity = o.nStr("busyWith"),
    endedAt = o.nLong("closeTime"), tokens = o.nLong("units"), toolUses = o.nInt("callCount"), result = o.nStr("finalWords"),
)

private fun readWorkflow(o: JSONObject): WWorkflow {
    val ps = o.getJSONArray("stages")
    return WWorkflow(
        id = o.getString("ref"), sessionId = o.getString("chatRef"), name = o.getString("handle"),
        status = o.getString("progress"),
        phases = (0 until ps.length()).map { ps.getJSONObject(it).let { p -> WPhase(title = p.getString("heading"), detail = p.nStr("subline")) } },
        startedAt = o.getLong("launchTime"), toolUseId = o.nStr("callRef"), summary = o.nStr("gist"),
        agentCount = o.getInt("workerCount"), done = o.getInt("finishedCount"), failed = o.getInt("brokeCount"),
        endedAt = o.nLong("closeTime"), tokens = o.nLong("units"), toolUses = o.nInt("callCount"),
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

    private fun phaseState(vararg statuses: String): PhaseState {
        val agents = statuses.mapIndexed { i, s -> agent("x$i", s, "A", startedAt = i.toLong()) }
        return board(*agents.toTypedArray()).workflowView(workflow(), emptySet()).phases[0].state
    }

    @Test fun phaseStates() {
        assertEquals(PhaseState.Waiting, phaseState())
        assertEquals(PhaseState.Live, phaseState("in_flight"))
        assertEquals(PhaseState.Live, phaseState("broke", "in_flight"))
        assertEquals(PhaseState.Live, phaseState("finished", "in_flight", "broke"))
        assertEquals(PhaseState.Failed, phaseState("finished", "broke"))
        assertEquals(PhaseState.Failed, phaseState("broke"))
        assertEquals(PhaseState.Done, phaseState("finished", "finished"))
        assertEquals(PhaseState.Done, phaseState("halted"))
        assertEquals(PhaseState.Done, phaseState("finished", "halted"))
    }

    @Test fun phaseTitlesMatchExactly() {
        val b = board(agent("lower", "finished", "a"), agent("space", "finished", "A "), agent("exact", "finished", "A"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(listOf("exact"), v.phases[0].agents.map { it.id })
        assertEquals(listOf("lower", "space"), v.loose.map { it.id })
    }

    @Test fun phasesInScriptOrderWithAgentsOldestFirst() {
        val b = board(
            agent("b2", "finished", "B", startedAt = 30),
            agent("a2", "in_flight", "A", startedAt = 20),
            agent("b1", "broke", "B", startedAt = 10),
            agent("a1", "finished", "A", startedAt = 15),
            agent("other", "finished", "A", workflowId = "elsewhere"),
        )
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(listOf("A", "B"), v.phases.map { it.title })
        assertEquals(listOf("first", null), v.phases.map { it.detail })
        assertEquals(listOf("a1", "a2"), v.phases[0].agents.map { it.id })
        assertEquals(listOf("b1", "b2"), v.phases[1].agents.map { it.id })
        assertEquals(1, v.phases[0].done)
        assertEquals(1, v.phases[1].done)
        assertEquals(PhaseState.Live, v.phases[0].state)
        assertEquals(PhaseState.Failed, v.phases[1].state)
        assertEquals(1, v.running)
        assertEquals(4, v.agentCount)
        assertEquals(3, v.finished)
        assertTrue(v.loose.isEmpty())
    }

    @Test fun donePerPhaseCountsOnlyDone() {
        val b = board(agent("1", "finished", "A"), agent("2", "finished", "A"), agent("3", "halted", "A"), agent("4", "broke", "A"), agent("5", "finished", "B"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(2, v.phases[0].done)
        assertEquals(1, v.phases[1].done)
    }

    @Test fun looseHoldsNullAndUnknownPhasesOldestFirst() {
        val b = board(agent("unknown", "finished", "Z", startedAt = 2), agent("none", "in_flight", null, startedAt = 1), agent("in", "finished", "B"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(listOf("none", "unknown"), v.loose.map { it.id })
        assertEquals(listOf("in"), v.phases[1].agents.map { it.id })
    }

    @Test fun headerFieldsFromTheWorkflow() {
        val v = AgentBoard.Empty.workflowView(workflow(status = "finished"), emptySet())
        assertEquals("w", v.id)
        assertEquals("flow", v.name)
        assertEquals("sum", v.summary)
        assertEquals(AgentState.Done, v.state)
        assertEquals(5L, v.startedAt)
        assertEquals(9L, v.endedAt)
        assertEquals(77L, v.tokens)
        assertEquals(AgentState.Failed, AgentBoard.Empty.workflowView(workflow(status = "broke"), emptySet()).state)
        assertEquals(AgentState.Stopped, AgentBoard.Empty.workflowView(workflow(status = "cancelled"), emptySet()).state)
    }

    @Test fun serverCountsLarger() {
        val b = board(agent("1", "finished", "A"), agent("2", "in_flight", "A"))
        val v = b.workflowView(workflow(agentCount = 9, done = 4, failed = 2), emptySet())
        assertEquals(9, v.agentCount)
        assertEquals(6, v.finished)
        assertEquals(1, v.running)
    }

    @Test fun boardCountsLarger() {
        val b = board(agent("1", "finished", "A"), agent("2", "broke", "B"), agent("3", "halted", null), agent("4", "in_flight", "A"))
        val v = b.workflowView(workflow(agentCount = 1, done = 1, failed = 0), emptySet())
        assertEquals(4, v.agentCount)
        assertEquals(3, v.finished)
        assertEquals(1, v.running)
    }

    @Test fun workflowWithNoAgents() {
        val v = AgentBoard.Empty.workflowView(workflow(agentCount = 3, done = 1, failed = 1), emptySet())
        assertEquals(3, v.agentCount)
        assertEquals(0, v.running)
        assertEquals(2, v.finished)
        assertEquals(listOf(PhaseState.Waiting, PhaseState.Waiting), v.phases.map { it.state })
        assertTrue(v.phases.all { it.agents.isEmpty() && it.done == 0 })
        assertTrue(v.loose.isEmpty())
    }

    @Test fun workflowWithNoPhases() {
        val b = board(agent("1", "finished", "A", startedAt = 2), agent("2", "in_flight", null, startedAt = 1))
        val v = b.workflowView(workflow(phases = emptyList()), emptySet())
        assertTrue(v.phases.isEmpty())
        assertEquals(listOf("2", "1"), v.loose.map { it.id })
    }

    @Test fun askingAndDepthOnEveryCard() {
        val b = board(agent("p", "in_flight", "A"), agent("q", "finished", "A", startedAt = 1), agent("l", "finished", null, startedAt = 2))
        val v = b.workflowView(workflow(), setOf("q", "l"))
        val cards = v.phases.flatMap { it.agents } + v.loose
        assertEquals(mapOf("p" to false, "q" to true, "l" to true), cards.associate { it.id to it.asking })
        assertTrue(cards.all { it.depth == 0 })
    }

    @Test fun fixtureBoardAndWorkflowCard() {
        val root = fixture(REST_AGENTS)
        val agents = root.getJSONArray("workers").let { a -> (0 until a.length()).map { readAgent(a.getJSONObject(it)) } }
        val wfs = root.getJSONArray("pipelines").let { a -> (0 until a.length()).map { readWorkflow(a.getJSONObject(it)) } }
        val b = AgentBoard(
            agents = linkedMapOf(*agents.map { it.id to it }.toTypedArray()),
            workflows = linkedMapOf(*wfs.map { it.id to it }.toTypedArray()),
        )
        assertFalse(b.isEmpty())
        assertEquals(setOf("toolu_agent"), b.byCall.keys)
        assertEquals("a0123456789abcdef", b.byCall["toolu_agent"]!!.id)
        val w = b.workflowByCall["toolu_wf"]!!
        assertSame(b.workflows["wf_0a1b2c3d-4e5"], w)
        assertEquals(listOf("a2222222222222222"), b.inWorkflow["wf_0a1b2c3d-4e5"]!!.map { it.id })
        assertTrue(b.children.isEmpty())

        val v = b.workflowView(w, emptySet())
        assertEquals("parser-survey", v.name)
        assertEquals("Survey the parser, then fix it", v.summary)
        assertEquals(AgentState.Running, v.state)
        assertEquals(2, v.phases.size)
        val survey = v.phases[0]
        assertEquals("Survey", survey.title)
        assertEquals("Read the code", survey.detail)
        assertEquals(listOf("a2222222222222222"), survey.agents.map { it.id })
        assertEquals("The parser never trims", survey.agents[0].result)
        assertEquals(1, survey.done)
        assertEquals(PhaseState.Done, survey.state)
        val impl = v.phases[1]
        assertEquals("Implement", impl.title)
        assertNull(impl.detail)
        assertTrue(impl.agents.isEmpty())
        assertEquals(PhaseState.Waiting, impl.state)
        assertEquals(1, v.agentCount)
        assertEquals(0, v.running)
        assertEquals(1, v.finished)
        assertTrue(v.loose.isEmpty())
    }

    @Test fun fixtureLiveMessagesUpdateTheBoard() {
        val a = readAgent(fixture(WS_AGENT).getJSONObject("worker"))
        val w = readWorkflow(fixture(WS_WORKFLOW).getJSONObject("pipeline"))
        val b = AgentBoard.Empty.with(a).with(w)
        assertEquals(a, b.byCall["toolu_agent"])
        assertEquals(w, b.workflowByCall["toolu_wf"])
        assertEquals(AgentState.Running, b.agents[a.id]!!.view().state)
    }

    @Test fun fixtureShellsOnlyBoardIsEmpty() {
        val arr = fixture(REST_AGENTS_SHELLS).getJSONArray("processes")
        var b = AgentBoard.Empty
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            b = b.with(
                WShell(
                    id = o.getString("ref"), sessionId = o.getString("chatRef"), status = o.getString("progress"),
                    startedAt = o.getLong("launchTime"), monitor = false, command = o.nStr("invocation"),
                    description = o.nStr("about"), endedAt = o.nLong("closeTime"), exitCode = o.nInt("exitStatus"),
                ),
            )
        }
        assertEquals(3, b.shells.size)
        assertTrue(b.isEmpty())
        assertEquals(3, b.shells["bbuild002"]!!.exitCode)
    }
}
