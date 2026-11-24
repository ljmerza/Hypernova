package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private fun agent(
    id: String,
    startedAt: Long = 0,
    status: String = "in_flight",
    toolUseId: String? = null,
    parent: String? = null,
    workflowId: String? = null,
    phase: String? = null,
    label: String = "label-$id",
) = WAgent(
    id = id, sessionId = "s", label = label, type = "general", status = status, startedAt = startedAt,
    lastActivityAt = startedAt, toolUseId = toolUseId, parentAgentId = parent, workflowId = workflowId,
    phase = phase, model = null, background = false, activity = null, endedAt = null, tokens = null,
    toolUses = null, result = null,
)

private fun workflow(id: String, toolUseId: String? = null, name: String = "wf-$id") = WWorkflow(
    id = id, sessionId = "s", name = name, status = "in_flight", phases = emptyList(), startedAt = 0,
    toolUseId = toolUseId, summary = null, agentCount = 0, done = 0, failed = 0, endedAt = null, tokens = null,
    toolUses = null,
)

private fun shell(id: String, status: String = "in_flight") = WShell(
    id = id, sessionId = "s", status = status, startedAt = 0, monitor = false, command = "ls",
    description = null, endedAt = null, exitCode = null,
)

private fun board(vararg agents: WAgent, workflows: List<WWorkflow> = emptyList(), shells: List<WShell> = emptyList()) =
    AgentBoard(
        agents = linkedMapOf(*agents.map { it.id to it }.toTypedArray()),
        workflows = linkedMapOf(*workflows.map { it.id to it }.toTypedArray()),
        shells = linkedMapOf(*shells.map { it.id to it }.toTypedArray()),
    )

class BoardLeadBoardTest {
    private fun ids(list: List<WAgent>?) = list?.map { it.id }

    @Test fun byCallKeysAgentsWithCallIdAndSkipsOthers() {
        val b = board(agent("a", toolUseId = "t1"), agent("b"), agent("c", toolUseId = "t3"))
        assertEquals(setOf("t1", "t3"), b.byCall.keys)
        assertEquals("a", b.byCall["t1"]!!.id)
        assertEquals("c", b.byCall["t3"]!!.id)
    }

    @Test fun byCallKeepsTheLaterOfTwoSharingACallId() {
        val b = board(agent("a", toolUseId = "t"), agent("b", toolUseId = "t"))
        assertEquals(1, b.byCall.size)
        assertEquals("b", b.byCall["t"]!!.id)
    }

    @Test fun workflowByCallKeysWorkflowsAndKeepsTheLater() {
        val b = board(workflows = listOf(workflow("w1", "t"), workflow("w2"), workflow("w3", "t"), workflow("w4", "u")))
        assertEquals(setOf("t", "u"), b.workflowByCall.keys)
        assertEquals("w3", b.workflowByCall["t"]!!.id)
        assertEquals("w4", b.workflowByCall["u"]!!.id)
    }

    @Test fun childrenGroupedOldestFirstAndRootsLeftOut() {
        val b = board(
            agent("root", startedAt = 1),
            agent("c3", startedAt = 30, parent = "root"),
            agent("c1", startedAt = 10, parent = "root"),
            agent("c2", startedAt = 20, parent = "root"),
            agent("g1", startedAt = 5, parent = "c1"),
        )
        assertEquals(setOf("root", "c1"), b.children.keys)
        assertEquals(listOf("c1", "c2", "c3"), ids(b.children["root"]))
        assertEquals(listOf("g1"), ids(b.children["c1"]))
        assertTrue(b.children.values.flatten().none { it.id == "root" })
    }

    @Test fun startTiesKeepMapOrder() {
        val b = board(
            agent("z", startedAt = 5, parent = "p", workflowId = "w"),
            agent("a", startedAt = 5, parent = "p", workflowId = "w"),
            agent("m", startedAt = 1, parent = "p", workflowId = "w"),
        )
        assertEquals(listOf("m", "z", "a"), ids(b.children["p"]))
        assertEquals(listOf("m", "z", "a"), ids(b.inWorkflow["w"]))
    }

    @Test fun inWorkflowGroupedOldestFirst() {
        val b = board(
            agent("x", startedAt = 3, workflowId = "w1"),
            agent("y", startedAt = 1, workflowId = "w1"),
            agent("z", startedAt = 2, workflowId = "w2"),
            agent("free", startedAt = 0),
        )
        assertEquals(setOf("w1", "w2"), b.inWorkflow.keys)
        assertEquals(listOf("y", "x"), ids(b.inWorkflow["w1"]))
        assertEquals(listOf("z"), ids(b.inWorkflow["w2"]))
    }

    @Test fun derivedMapsAreWorkedOutOnce() {
        val b = board(agent("a", toolUseId = "t", parent = "p", workflowId = "w"), workflows = listOf(workflow("w", "tw")))
        assertSame(b.byCall, b.byCall)
        assertSame(b.workflowByCall, b.workflowByCall)
        assertSame(b.children, b.children)
        assertSame(b.inWorkflow, b.inWorkflow)
    }

    @Test fun isEmptyIgnoresShells() {
        assertTrue(board(shells = listOf(shell("s1"))).isEmpty())
        assertFalse(board(agent("a")).isEmpty())
        assertFalse(board(workflows = listOf(workflow("w"))).isEmpty())
    }

    @Test fun emptyHasNothing() {
        val e = AgentBoard.Empty
        assertTrue(e.isEmpty())
        assertTrue(e.agents.isEmpty())
        assertTrue(e.workflows.isEmpty())
        assertTrue(e.shells.isEmpty())
        assertTrue(e.byCall.isEmpty())
        assertTrue(e.workflowByCall.isEmpty())
        assertTrue(e.children.isEmpty())
        assertTrue(e.inWorkflow.isEmpty())
    }

    @Test fun shellsDefaultToEmpty() {
        val b = AgentBoard(agents = emptyMap(), workflows = emptyMap())
        assertTrue(b.shells.isEmpty())
    }

    @Test fun withAgentAddsAndReplaces() {
        val w = workflow("w")
        val s = shell("s")
        val b0 = board(agent("a"), workflows = listOf(w), shells = listOf(s))
        val b1 = b0.with(agent("b", toolUseId = "tb"))
        assertNotSame(b0, b1)
        assertEquals(setOf("a", "b"), b1.agents.keys)
        assertEquals(setOf("a"), b0.agents.keys)
        assertEquals("b", b1.byCall["tb"]!!.id)
        assertEquals(b0.workflows, b1.workflows)
        assertEquals(b0.shells, b1.shells)
        val b2 = b1.with(agent("a", status = "finished", label = "new"))
        assertEquals(2, b2.agents.size)
        assertEquals("new", b2.agents["a"]!!.label)
        assertEquals("label-a", b1.agents["a"]!!.label)
    }

    @Test fun withWorkflowAddsAndReplaces() {
        val b0 = board(agent("a"), shells = listOf(shell("s")))
        val b1 = b0.with(workflow("w", name = "one"))
        assertEquals("one", b1.workflows["w"]!!.name)
        val b2 = b1.with(workflow("w", name = "two")).with(workflow("v"))
        assertEquals(setOf("w", "v"), b2.workflows.keys)
        assertEquals("two", b2.workflows["w"]!!.name)
        assertEquals("one", b1.workflows["w"]!!.name)
        assertEquals(b0.agents, b2.agents)
        assertEquals(b0.shells, b2.shells)
    }

    @Test fun withShellAddsAndReplaces() {
        val b0 = board(agent("a"), workflows = listOf(workflow("w")))
        val b1 = b0.with(shell("s"))
        assertEquals("in_flight", b1.shells["s"]!!.status)
        val b2 = b1.with(shell("s", status = "finished")).with(shell("t"))
        assertEquals(setOf("s", "t"), b2.shells.keys)
        assertEquals("finished", b2.shells["s"]!!.status)
        assertEquals(b0.agents, b2.agents)
        assertEquals(b0.workflows, b2.workflows)
        assertTrue(b0.shells.isEmpty())
    }

    @Test fun withoutPresentIdMakesANewBoard() {
        val s = shell("s")
        val b0 = board(agent("a"), agent("b"), workflows = listOf(workflow("w")), shells = listOf(s))
        val b1 = b0.without("a")
        assertNotSame(b0, b1)
        assertEquals(setOf("b"), b1.agents.keys)
        assertEquals(setOf("a", "b"), b0.agents.keys)
        assertEquals(b0.workflows, b1.workflows)
        assertEquals(b0.shells, b1.shells)
    }

    @Test fun withoutAbsentIdIsTheSameBoard() {
        val b0 = board(agent("a"))
        assertSame(b0, b0.without("nope"))
        assertSame(AgentBoard.Empty, AgentBoard.Empty.without("x"))
    }

    @Test fun boardsCompareByIdentity() {
        val a = board(agent("a"))
        val b = board(agent("a"))
        assertFalse(a == b)
    }

    @Test fun agentStateWords() {
        assertEquals(AgentState.Running, agentState("in_flight"))
        assertEquals(AgentState.Done, agentState("finished"))
        assertEquals(AgentState.Failed, agentState("broke"))
        assertEquals(AgentState.Stopped, agentState("halted"))
        assertEquals(AgentState.Stopped, agentState("paused-by-a-newer-server"))
        assertEquals(AgentState.Stopped, agentState("In_Flight"))
        assertEquals(AgentState.Stopped, agentState("FINISHED"))
        assertEquals(AgentState.Stopped, agentState("Broke"))
        assertEquals(AgentState.Stopped, agentState(""))
    }

    @Test fun oldStatusWordsNoLongerMatch() {
        // Protocol 1's words are no longer the server's: each is just an unknown word now.
        assertEquals(AgentState.Stopped, agentState("running"))
        assertEquals(AgentState.Stopped, agentState("done"))
        assertEquals(AgentState.Stopped, agentState("error"))
        val old = AgentBoard(
            agents = linkedMapOf(
                "r" to agent("r", status = "running", workflowId = "w", phase = "A"),
                "d" to agent("d", status = "done", workflowId = "w", phase = "A"),
                "e" to agent("e", status = "error", workflowId = "w", phase = "B"),
            ),
            workflows = emptyMap(),
        )
        val w = WWorkflow(
            id = "w", sessionId = "s", name = "n", status = "running",
            phases = listOf(WPhase(title = "A", detail = null), WPhase(title = "B", detail = null)), startedAt = 0,
            toolUseId = null, summary = null, agentCount = 0, done = 0, failed = 0, endedAt = null, tokens = null,
            toolUses = null,
        )
        val v = old.workflowView(w, emptySet())
        assertEquals(AgentState.Stopped, v.state)
        assertEquals(0, v.running)
        assertEquals(listOf(PhaseState.Done, PhaseState.Done), v.phases.map { it.state })
        assertEquals(listOf(0, 0), v.phases.map { it.done })
    }

    @Test fun viewCarriesEveryField() {
        val a = WAgent(
            id = "id1", sessionId = "s", label = "Lbl", type = "Explore", status = "broke", startedAt = 11,
            lastActivityAt = 12, toolUseId = "t", parentAgentId = "p", workflowId = "w", phase = "Survey",
            model = "m", background = true, activity = "Reading", endedAt = 13, tokens = 1400L, toolUses = 7,
            result = "res",
        )
        val v = a.view(asking = true, depth = 3)
        assertEquals("id1", v.id)
        assertEquals("Lbl", v.label)
        assertEquals("Explore", v.type)
        assertEquals(AgentState.Failed, v.state)
        assertEquals("Reading", v.activity)
        assertEquals(11L, v.startedAt)
        assertEquals(13L, v.endedAt)
        assertEquals(1400L, v.tokens)
        assertEquals(7, v.toolUses)
        assertEquals("res", v.result)
        assertEquals("Survey", v.phase)
        assertTrue(v.asking)
        assertEquals(3, v.depth)
    }

    @Test fun viewDefaults() {
        val v = agent("a", status = "finished").view()
        assertFalse(v.asking)
        assertEquals(0, v.depth)
        assertEquals(AgentState.Done, v.state)
        assertNull(v.phase)
        assertNull(v.activity)
        assertNull(v.endedAt)
        assertNull(v.tokens)
        assertNull(v.toolUses)
        assertNull(v.result)
    }
}
