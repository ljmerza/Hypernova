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
    status: String = "running",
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
    id = o.getString("id"), sessionId = o.getString("sessionId"), label = o.getString("label"),
    type = o.getString("type"), status = o.getString("status"), startedAt = o.getLong("startedAt"),
    lastActivityAt = o.getLong("lastActivityAt"), toolUseId = o.nStr("toolUseId"),
    parentAgentId = o.nStr("parentAgentId"), workflowId = o.nStr("workflowId"), phase = o.nStr("phase"),
    model = o.nStr("model"), background = o.getBoolean("background"), activity = o.nStr("activity"),
    endedAt = o.nLong("endedAt"), tokens = o.nLong("tokens"), toolUses = o.nInt("toolUses"), result = o.nStr("result"),
)

private fun readWorkflow(o: JSONObject): WWorkflow {
    val ps = o.getJSONArray("phases")
    return WWorkflow(
        id = o.getString("id"), sessionId = o.getString("sessionId"), name = o.getString("name"),
        status = o.getString("status"),
        phases = (0 until ps.length()).map { ps.getJSONObject(it).let { p -> WPhase(title = p.getString("title"), detail = p.nStr("detail")) } },
        startedAt = o.getLong("startedAt"), toolUseId = o.nStr("toolUseId"), summary = o.nStr("summary"),
        agentCount = o.getInt("agentCount"), done = o.getInt("done"), failed = o.getInt("failed"),
        endedAt = o.nLong("endedAt"), tokens = o.nLong("tokens"), toolUses = o.nInt("toolUses"),
    )
}

class BoardLeadWorkflowTest {
    private fun fixture(name: String) = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name")!!.readText())

    private fun phaseState(vararg statuses: String): PhaseState {
        val agents = statuses.mapIndexed { i, s -> agent("x$i", s, "A", startedAt = i.toLong()) }
        return board(*agents.toTypedArray()).workflowView(workflow(), emptySet()).phases[0].state
    }

    @Test fun phaseStates() {
        assertEquals(PhaseState.Waiting, phaseState())
        assertEquals(PhaseState.Live, phaseState("running"))
        assertEquals(PhaseState.Live, phaseState("error", "running"))
        assertEquals(PhaseState.Live, phaseState("done", "running", "error"))
        assertEquals(PhaseState.Failed, phaseState("done", "error"))
        assertEquals(PhaseState.Failed, phaseState("error"))
        assertEquals(PhaseState.Done, phaseState("done", "done"))
        assertEquals(PhaseState.Done, phaseState("stopped"))
        assertEquals(PhaseState.Done, phaseState("done", "stopped"))
    }

    @Test fun phaseTitlesMatchExactly() {
        val b = board(agent("lower", "done", "a"), agent("space", "done", "A "), agent("exact", "done", "A"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(listOf("exact"), v.phases[0].agents.map { it.id })
        assertEquals(listOf("lower", "space"), v.loose.map { it.id })
    }

    @Test fun phasesInScriptOrderWithAgentsOldestFirst() {
        val b = board(
            agent("b2", "done", "B", startedAt = 30),
            agent("a2", "running", "A", startedAt = 20),
            agent("b1", "error", "B", startedAt = 10),
            agent("a1", "done", "A", startedAt = 15),
            agent("other", "done", "A", workflowId = "elsewhere"),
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
        val b = board(agent("1", "done", "A"), agent("2", "done", "A"), agent("3", "stopped", "A"), agent("4", "error", "A"), agent("5", "done", "B"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(2, v.phases[0].done)
        assertEquals(1, v.phases[1].done)
    }

    @Test fun looseHoldsNullAndUnknownPhasesOldestFirst() {
        val b = board(agent("unknown", "done", "Z", startedAt = 2), agent("none", "running", null, startedAt = 1), agent("in", "done", "B"))
        val v = b.workflowView(workflow(), emptySet())
        assertEquals(listOf("none", "unknown"), v.loose.map { it.id })
        assertEquals(listOf("in"), v.phases[1].agents.map { it.id })
    }

    @Test fun headerFieldsFromTheWorkflow() {
        val v = AgentBoard.Empty.workflowView(workflow(status = "done"), emptySet())
        assertEquals("w", v.id)
        assertEquals("flow", v.name)
        assertEquals("sum", v.summary)
        assertEquals(AgentState.Done, v.state)
        assertEquals(5L, v.startedAt)
        assertEquals(9L, v.endedAt)
        assertEquals(77L, v.tokens)
        assertEquals(AgentState.Failed, AgentBoard.Empty.workflowView(workflow(status = "error"), emptySet()).state)
        assertEquals(AgentState.Stopped, AgentBoard.Empty.workflowView(workflow(status = "cancelled"), emptySet()).state)
    }

    @Test fun serverCountsLarger() {
        val b = board(agent("1", "done", "A"), agent("2", "running", "A"))
        val v = b.workflowView(workflow(agentCount = 9, done = 4, failed = 2), emptySet())
        assertEquals(9, v.agentCount)
        assertEquals(6, v.finished)
        assertEquals(1, v.running)
    }

    @Test fun boardCountsLarger() {
        val b = board(agent("1", "done", "A"), agent("2", "error", "B"), agent("3", "stopped", null), agent("4", "running", "A"))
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
        val b = board(agent("1", "done", "A", startedAt = 2), agent("2", "running", null, startedAt = 1))
        val v = b.workflowView(workflow(phases = emptyList()), emptySet())
        assertTrue(v.phases.isEmpty())
        assertEquals(listOf("2", "1"), v.loose.map { it.id })
    }

    @Test fun askingAndDepthOnEveryCard() {
        val b = board(agent("p", "running", "A"), agent("q", "done", "A", startedAt = 1), agent("l", "done", null, startedAt = 2))
        val v = b.workflowView(workflow(), setOf("q", "l"))
        val cards = v.phases.flatMap { it.agents } + v.loose
        assertEquals(mapOf("p" to false, "q" to true, "l" to true), cards.associate { it.id to it.asking })
        assertTrue(cards.all { it.depth == 0 })
    }

    @Test fun fixtureBoardAndWorkflowCard() {
        val root = fixture("rest-agents.json")
        val agents = root.getJSONArray("agents").let { a -> (0 until a.length()).map { readAgent(a.getJSONObject(it)) } }
        val wfs = root.getJSONArray("workflows").let { a -> (0 until a.length()).map { readWorkflow(a.getJSONObject(it)) } }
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
        val a = readAgent(fixture("ws-agent.json").getJSONObject("agent"))
        val w = readWorkflow(fixture("ws-workflow.json").getJSONObject("workflow"))
        val b = AgentBoard.Empty.with(a).with(w)
        assertEquals(a, b.byCall["toolu_agent"])
        assertEquals(w, b.workflowByCall["toolu_wf"])
        assertEquals(AgentState.Running, b.agents[a.id]!!.view().state)
    }

    @Test fun fixtureShellsOnlyBoardIsEmpty() {
        val arr = fixture("rest-agents-shells.json").getJSONArray("shells")
        var b = AgentBoard.Empty
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            b = b.with(
                WShell(
                    id = o.getString("id"), sessionId = o.getString("sessionId"), status = o.getString("status"),
                    startedAt = o.getLong("startedAt"), monitor = false, command = o.nStr("command"),
                    description = o.nStr("description"), endedAt = o.nLong("endedAt"), exitCode = o.nInt("exitCode"),
                ),
            )
        }
        assertEquals(3, b.shells.size)
        assertTrue(b.isEmpty())
        assertEquals(3, b.shells["bbuild002"]!!.exitCode)
    }
}
