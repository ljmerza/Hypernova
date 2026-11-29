package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.agent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.keys
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import com.prudnikweb.hypernova.data.ChatRowsFixtures.workflow
import org.junit.Assert.*
import org.junit.Test

class ChatRowsHelpersTest {

    private fun board(agents: List<WorkerRecord> = emptyList(), workflows: List<PipelineRecord> = emptyList()) =
        WorkerBoard(agents.associateBy { it.ref }, workflows.associateBy { it.ref })

    @Test fun agentCardForAgentAndTask() {
        val lead = agent("ag-1", "call-1")
        val child = agent("ag-2", null, parent = "ag-1")
        val other = agent("ag-3", "call-3", status = "finished")
        val b = board(listOf(lead, child, other))
        val ap = mapOf("ap-1" to waiting("ap-1", agentId = "ag-2"))
        val r = rows(listOf(tool("t-1", "Agent", toolUseId = "call-1"), tool("t-3", "Task", toolUseId = "call-3")), ap, board = b)
        val asking = setOf("ag-2")
        assertEquals(Post.WorkerCard("t-1", lead.shown(false), b.under("ag-1", asking)), r[0])
        assertTrue((r[0] as Post.WorkerCard).under.single().waitsOnYou)
        assertEquals(Post.WorkerCard("t-3", other.shown(false), b.under("ag-3", asking)), r[1])
        assertEquals(listOf("t-1", "t-3", "approval-ap-1"), keys(r))
    }

    @Test fun askingAgentView() {
        val lead = agent("ag-4", "call-4")
        val b = board(listOf(lead))
        val r = rows(listOf(tool("t-4", "Task", toolUseId = "call-4")), mapOf("ap-4" to waiting("ap-4", agentId = "ag-4")), board = b)
        assertEquals(lead.shown(true), (r[0] as Post.WorkerCard).worker)
    }

    @Test fun workflowCard() {
        val wf = workflow("wf-1", "call-w")
        val member = agent("ag-5", null, workflow = "wf-1")
        val b = board(listOf(member), listOf(wf))
        val r = rows(listOf(tool("t-5", "Workflow", toolUseId = "call-w")), board = b)
        assertEquals(listOf(Post.PipelineCard("t-5", b.pipelineView(wf, emptySet()))), r)
    }

    @Test fun callIdFallsBackToEventId() {
        val lead = agent("ag-6", "t-6")
        val wf = workflow("wf-2", "t-7")
        val b = board(listOf(lead), listOf(wf))
        val r = rows(listOf(tool("t-6", "Agent"), tool("t-7", "Workflow")), board = b)
        assertTrue(r[0] is Post.WorkerCard)
        assertTrue(r[1] is Post.PipelineCard)
        assertEquals(2, r.size)
    }

    @Test fun unknownCallIdOrWrongNameGivesOrdinaryRow() {
        val b = board(listOf(agent("ag-7", "call-7", status = "finished")), listOf(workflow("wf-3", "call-8", status = "finished")))
        val r = rows(
            listOf(
                tool("t-8", "Agent", toolUseId = "nope", summary = "Agent: explore"),
                tool("t-9", "Read", toolUseId = "call-7"),
                tool("t-10", "Agent", toolUseId = "call-8"),
                tool("t-11", "Workflow", toolUseId = "call-7"),
            ),
            board = b,
        )
        assertTrue(r.all { it is Post.Call })
        assertEquals("explore", (r[0] as Post.Call).aim)
    }

    @Test fun emptyBoardGivesOrdinaryRow() {
        assertTrue(rows(listOf(tool("t-12", "Agent", toolUseId = "call-1"))).single() is Post.Call)
    }

    @Test fun orphansAndTheirFilters() {
        val now = 100_000L
        val agents = listOf(
            agent("ag-late", "c-late", startedAt = 50_000),
            agent("ag-early", "c-early", startedAt = 20_000),
            agent("ag-child", "c-child", startedAt = 1, parent = "ag-early"),
            agent("ag-wf", "c-wf", startedAt = 1, workflow = "wf-x"),
            agent("ag-done", "c-done", startedAt = 1, status = "finished"),
            agent("ag-placed", "c-placed", startedAt = 1),
            agent("ag-new-nocall", null, startedAt = 95_000),
            agent("ag-edge-nocall", null, startedAt = 90_000),
            agent("ag-new-call", "c-new", startedAt = 99_999),
        )
        val workflows = listOf(
            workflow("wf-b", null, startedAt = 30_000),
            workflow("wf-a", "c-wa", startedAt = 10_000),
            workflow("wf-done", null, status = "finished"),
            workflow("wf-placed", "c-wp", startedAt = 1),
        )
        val b = board(agents, workflows)
        val events = listOf(tool("t-20", "Agent", toolUseId = "c-placed"), tool("t-21", "Workflow", toolUseId = "c-wp"))
        val ap = mapOf("ap-20" to waiting("ap-20", agentId = "ag-early"))
        val r = rows(events + approvalEvent("e-20", "ap-20"), ap, board = b, now = now)
        assertEquals(
            listOf(
                "t-20", "t-21",
                "agent:ag-early", "agent:ag-late", "agent:ag-edge-nocall", "agent:ag-new-call",
                "workflow:wf-a", "workflow:wf-b",
                "e-20",
            ),
            keys(r),
        )
        val early = r[2] as Post.WorkerCard
        assertEquals(agents[1].shown(true), early.worker)
        assertEquals(b.under("ag-early", setOf("ag-early")), early.under)
        assertEquals(b.pipelineView(workflows[1], setOf("ag-early")), (r[6] as Post.PipelineCard).pipeline)

        assertEquals(listOf("t-20", "t-21", "e-20"), keys(rows(events + approvalEvent("e-20", "ap-20"), ap, board = b, now = now, orphans = false)))
    }
}
