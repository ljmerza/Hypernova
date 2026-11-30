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
) = WorkerRecord(
    ref = id, chatRef = "s", caption = label, variety = "general", progress = status, launchTime = startedAt,
    recentTime = startedAt, callRef = toolUseId, parentWorkerRef = parent, pipelineRef = workflowId,
    stage = phase, llm = null, detached = false, busyWith = null, closeTime = null, units = null,
    callCount = null, finalWords = null,
)

private fun workflow(id: String, toolUseId: String? = null, name: String = "wf-$id") = PipelineRecord(
    ref = id, chatRef = "s", name = name, progress = "in_flight", stages = emptyList(), launchTime = 0,
    callRef = toolUseId, gist = null, workerCount = 0, finishedCount = 0, brokeCount = 0, closeTime = null, units = null,
    callCount = null,
)

private fun shell(id: String, status: String = "in_flight") = WShell(
    id = id, sessionId = "s", status = status, startedAt = 0, monitor = false, command = "ls",
    description = null, endedAt = null, exitCode = null,
)

private fun board(vararg agents: WorkerRecord, workflows: List<PipelineRecord> = emptyList(), shells: List<WShell> = emptyList()) =
    WorkerBoard(
        workers = linkedMapOf(*agents.map { it.ref to it }.toTypedArray()),
        pipelines = linkedMapOf(*workflows.map { it.ref to it }.toTypedArray()),
        shells = linkedMapOf(*shells.map { it.id to it }.toTypedArray()),
    )

class BoardLeadBoardTest {
    private fun ids(list: List<WorkerRecord>?) = list?.map { it.ref }

    @Test fun byCallKeysAgentsWithCallIdAndSkipsOthers() {
        val b = board(agent("a", toolUseId = "t1"), agent("b"), agent("c", toolUseId = "t3"))
        assertEquals(setOf("t1", "t3"), b.perCall.keys)
        assertEquals("a", b.perCall["t1"]!!.ref)
        assertEquals("c", b.perCall["t3"]!!.ref)
    }

    @Test fun byCallKeepsTheLaterOfTwoSharingACallId() {
        val b = board(agent("a", toolUseId = "t"), agent("b", toolUseId = "t"))
        assertEquals(1, b.perCall.size)
        assertEquals("b", b.perCall["t"]!!.ref)
    }

    @Test fun workflowByCallKeysWorkflowsAndKeepsTheLater() {
        val b = board(workflows = listOf(workflow("w1", "t"), workflow("w2"), workflow("w3", "t"), workflow("w4", "u")))
        assertEquals(setOf("t", "u"), b.pipelinePerCall.keys)
        assertEquals("w3", b.pipelinePerCall["t"]!!.ref)
        assertEquals("w4", b.pipelinePerCall["u"]!!.ref)
    }

    @Test fun childrenGroupedOldestFirstAndRootsLeftOut() {
        val b = board(
            agent("root", startedAt = 1),
            agent("c3", startedAt = 30, parent = "root"),
            agent("c1", startedAt = 10, parent = "root"),
            agent("c2", startedAt = 20, parent = "root"),
            agent("g1", startedAt = 5, parent = "c1"),
        )
        assertEquals(setOf("root", "c1"), b.underlings.keys)
        assertEquals(listOf("c1", "c2", "c3"), ids(b.underlings["root"]))
        assertEquals(listOf("g1"), ids(b.underlings["c1"]))
        assertTrue(b.underlings.values.flatten().none { it.ref == "root" })
    }

    @Test fun startTiesKeepMapOrder() {
        val b = board(
            agent("z", startedAt = 5, parent = "p", workflowId = "w"),
            agent("a", startedAt = 5, parent = "p", workflowId = "w"),
            agent("m", startedAt = 1, parent = "p", workflowId = "w"),
        )
        assertEquals(listOf("m", "z", "a"), ids(b.underlings["p"]))
        assertEquals(listOf("m", "z", "a"), ids(b.inPipeline["w"]))
    }

    @Test fun inWorkflowGroupedOldestFirst() {
        val b = board(
            agent("x", startedAt = 3, workflowId = "w1"),
            agent("y", startedAt = 1, workflowId = "w1"),
            agent("z", startedAt = 2, workflowId = "w2"),
            agent("free", startedAt = 0),
        )
        assertEquals(setOf("w1", "w2"), b.inPipeline.keys)
        assertEquals(listOf("y", "x"), ids(b.inPipeline["w1"]))
        assertEquals(listOf("z"), ids(b.inPipeline["w2"]))
    }

    @Test fun derivedMapsAreWorkedOutOnce() {
        val b = board(agent("a", toolUseId = "t", parent = "p", workflowId = "w"), workflows = listOf(workflow("w", "tw")))
        assertSame(b.perCall, b.perCall)
        assertSame(b.pipelinePerCall, b.pipelinePerCall)
        assertSame(b.underlings, b.underlings)
        assertSame(b.inPipeline, b.inPipeline)
    }

    @Test fun isEmptyIgnoresShells() {
        assertTrue(board(shells = listOf(shell("s1"))).bare())
        assertFalse(board(agent("a")).bare())
        assertFalse(board(workflows = listOf(workflow("w"))).bare())
    }

    @Test fun emptyHasNothing() {
        val e = WorkerBoard.Nothing
        assertTrue(e.bare())
        assertTrue(e.workers.isEmpty())
        assertTrue(e.pipelines.isEmpty())
        assertTrue(e.shells.isEmpty())
        assertTrue(e.perCall.isEmpty())
        assertTrue(e.pipelinePerCall.isEmpty())
        assertTrue(e.underlings.isEmpty())
        assertTrue(e.inPipeline.isEmpty())
    }

    @Test fun shellsDefaultToEmpty() {
        val b = WorkerBoard(workers = emptyMap(), pipelines = emptyMap())
        assertTrue(b.shells.isEmpty())
    }

    @Test fun withAgentAddsAndReplaces() {
        val w = workflow("w")
        val s = shell("s")
        val b0 = board(agent("a"), workflows = listOf(w), shells = listOf(s))
        val b1 = b0.plus(agent("b", toolUseId = "tb"))
        assertNotSame(b0, b1)
        assertEquals(setOf("a", "b"), b1.workers.keys)
        assertEquals(setOf("a"), b0.workers.keys)
        assertEquals("b", b1.perCall["tb"]!!.ref)
        assertEquals(b0.pipelines, b1.pipelines)
        assertEquals(b0.shells, b1.shells)
        val b2 = b1.plus(agent("a", status = "finished", label = "new"))
        assertEquals(2, b2.workers.size)
        assertEquals("new", b2.workers["a"]!!.caption)
        assertEquals("label-a", b1.workers["a"]!!.caption)
    }

    @Test fun withWorkflowAddsAndReplaces() {
        val b0 = board(agent("a"), shells = listOf(shell("s")))
        val b1 = b0.plus(workflow("w", name = "one"))
        assertEquals("one", b1.pipelines["w"]!!.name)
        val b2 = b1.plus(workflow("w", name = "two")).plus(workflow("v"))
        assertEquals(setOf("w", "v"), b2.pipelines.keys)
        assertEquals("two", b2.pipelines["w"]!!.name)
        assertEquals("one", b1.pipelines["w"]!!.name)
        assertEquals(b0.workers, b2.workers)
        assertEquals(b0.shells, b2.shells)
    }

    @Test fun withShellAddsAndReplaces() {
        val b0 = board(agent("a"), workflows = listOf(workflow("w")))
        val b1 = b0.plus(shell("s"))
        assertEquals("in_flight", b1.shells["s"]!!.status)
        val b2 = b1.plus(shell("s", status = "finished")).plus(shell("t"))
        assertEquals(setOf("s", "t"), b2.shells.keys)
        assertEquals("finished", b2.shells["s"]!!.status)
        assertEquals(b0.workers, b2.workers)
        assertEquals(b0.pipelines, b2.pipelines)
        assertTrue(b0.shells.isEmpty())
    }

    @Test fun withoutPresentIdMakesANewBoard() {
        val s = shell("s")
        val b0 = board(agent("a"), agent("b"), workflows = listOf(workflow("w")), shells = listOf(s))
        val b1 = b0.minus("a")
        assertNotSame(b0, b1)
        assertEquals(setOf("b"), b1.workers.keys)
        assertEquals(setOf("a", "b"), b0.workers.keys)
        assertEquals(b0.pipelines, b1.pipelines)
        assertEquals(b0.shells, b1.shells)
    }

    @Test fun withoutAbsentIdIsTheSameBoard() {
        val b0 = board(agent("a"))
        assertSame(b0, b0.minus("nope"))
        assertSame(WorkerBoard.Nothing, WorkerBoard.Nothing.minus("x"))
    }

    @Test fun boardsCompareByIdentity() {
        val a = board(agent("a"))
        val b = board(agent("a"))
        assertFalse(a == b)
    }

    @Test fun agentStateWords() {
        assertEquals(WorkerState.InFlight, workerState("in_flight"))
        assertEquals(WorkerState.Finished, workerState("finished"))
        assertEquals(WorkerState.Broke, workerState("broke"))
        assertEquals(WorkerState.Halted, workerState("halted"))
        assertEquals(WorkerState.Halted, workerState("paused-by-a-newer-server"))
        assertEquals(WorkerState.Halted, workerState("In_Flight"))
        assertEquals(WorkerState.Halted, workerState("FINISHED"))
        assertEquals(WorkerState.Halted, workerState("Broke"))
        assertEquals(WorkerState.Halted, workerState(""))
    }

    @Test fun oldStatusWordsNoLongerMatch() {
        // Protocol 1's words are no longer the server's: each is just an unknown word now.
        assertEquals(WorkerState.Halted, workerState("running"))
        assertEquals(WorkerState.Halted, workerState("done"))
        assertEquals(WorkerState.Halted, workerState("error"))
        val old = WorkerBoard(
            workers = linkedMapOf(
                "r" to agent("r", status = "running", workflowId = "w", phase = "A"),
                "d" to agent("d", status = "done", workflowId = "w", phase = "A"),
                "e" to agent("e", status = "error", workflowId = "w", phase = "B"),
            ),
            pipelines = emptyMap(),
        )
        val w = PipelineRecord(
            ref = "w", chatRef = "s", name = "n", progress = "running",
            stages = listOf(StageRecord(heading = "A", subline = null), StageRecord(heading = "B", subline = null)), launchTime = 0,
            callRef = null, gist = null, workerCount = 0, finishedCount = 0, brokeCount = 0, closeTime = null, units = null,
            callCount = null,
        )
        val v = old.pipelineView(w, emptySet())
        assertEquals(WorkerState.Halted, v.condition)
        assertEquals(0, v.inFlight)
        assertEquals(listOf(StageState.Finished, StageState.Finished), v.stages.map { it.condition })
        assertEquals(listOf(0, 0), v.stages.map { it.finished })
    }

    @Test fun viewCarriesEveryField() {
        val a = WorkerRecord(
            ref = "id1", chatRef = "s", caption = "Lbl", variety = "Explore", progress = "broke", launchTime = 11,
            recentTime = 12, callRef = "t", parentWorkerRef = "p", pipelineRef = "w", stage = "Survey",
            llm = "m", detached = true, busyWith = "Reading", closeTime = 13, units = 1400L, callCount = 7,
            finalWords = "res",
        )
        val v = a.shown(asking = true, depth = 3)
        assertEquals("id1", v.ref)
        assertEquals("Lbl", v.caption)
        assertEquals("Explore", v.variety)
        assertEquals(WorkerState.Broke, v.condition)
        assertEquals("Reading", v.busyWith)
        assertEquals(11L, v.launchTime)
        assertEquals(13L, v.closeTime)
        assertEquals(1400L, v.units)
        assertEquals(7, v.callCount)
        assertEquals("res", v.finalWords)
        assertEquals("Survey", v.stage)
        assertTrue(v.waitsOnYou)
        assertEquals(3, v.level)
    }

    @Test fun viewDefaults() {
        val v = agent("a", status = "finished").shown()
        assertFalse(v.waitsOnYou)
        assertEquals(0, v.level)
        assertEquals(WorkerState.Finished, v.condition)
        assertNull(v.stage)
        assertNull(v.busyWith)
        assertNull(v.closeTime)
        assertNull(v.units)
        assertNull(v.callCount)
        assertNull(v.finalWords)
    }
}
