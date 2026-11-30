package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.NOW
import com.prudnikweb.hypernova.data.ItemsFixtures.agent
import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.board
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.keys
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import com.prudnikweb.hypernova.data.ItemsFixtures.user
import com.prudnikweb.hypernova.data.ItemsFixtures.workflow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class ItemsAgentsTest {
    @Test fun agentAndTaskCardsByToolUseIdAndEventId() {
        val a1 = agent("a1", toolUseId = "call1")
        val a2 = agent("a2", toolUseId = "ev2")
        val child = agent("c1", parent = "a1", startedAt = 5)
        val b = board(listOf(a1, a2, child))
        val rows = build(listOf(tool("ev1", "Agent", toolUseId = "call1"), tool("ev2", "Task")), board = b)
        assertEquals(listOf("ev1", "ev2"), keys(rows))
        assertEquals(Post.WorkerCard("ev1", a1.shown(false), b.under("a1", emptySet())), rows[0])
        assertEquals(Post.WorkerCard("ev2", a2.shown(false), b.under("a2", emptySet())), rows[1])
    }

    @Test fun workflowCards() {
        val w1 = workflow("w1", toolUseId = "call1")
        val w2 = workflow("w2", toolUseId = "ev2", status = "finished")
        val b = board(listOf(agent("x", workflowId = "w1")), listOf(w1, w2))
        val rows = build(listOf(tool("ev1", "Workflow", toolUseId = "call1"), tool("ev2", "Workflow")), board = b)
        assertEquals(listOf("ev1", "ev2"), keys(rows))
        assertEquals(Post.PipelineCard("ev1", b.pipelineView(w1, emptySet())), rows[0])
        assertEquals(Post.PipelineCard("ev2", b.pipelineView(w2, emptySet())), rows[1])
    }

    @Test fun unknownCallStaysToolRow() {
        val b = board(listOf(agent("a1", toolUseId = "call1")), listOf(workflow("w1", toolUseId = "call2")))
        val rows = build(
            listOf(
                tool("e1", "Agent", toolUseId = "nope", summary = "Agent: do it"),
                tool("e2", "Workflow", toolUseId = "call1"),
                tool("e3", "Read", toolUseId = "call1"),
                tool("e4", "Agent", toolUseId = "call2"),
            ),
            board = b,
        )
        assertTrue(rows.subList(0, 4).all { it is Post.Call })
        assertEquals("do it", (rows[0] as Post.Call).aim)
        // a1 and w1 weren't placed: they show in group 2 (a1 has a call id, so no wait)
        assertEquals(listOf("e1", "e2", "e3", "e4", "agent:a1", "workflow:w1"), keys(rows))
    }

    @Test fun emptyBoardMakesNoCards() {
        val rows = build(listOf(tool("e1", "Agent", toolUseId = "call1")))
        assertTrue(rows.single() is Post.Call)
    }

    @Test fun askingAgents() {
        val a1 = agent("a1", toolUseId = "call1")
        val c1 = agent("c1", parent = "a1")
        val c2 = agent("c2", parent = "a1")
        val b = board(listOf(a1, c1, c2))
        val approvals = mapOf(
            "p1" to approval("p1", agentId = "a1"),
            "p2" to approval("p2", agentId = "c2"),
            "p3" to approval("p3", agentId = "c1"),
            "p4" to approval("p4", agentId = "c1", sessionId = "other"),
        )
        val rows = build(listOf(tool("ev1", "Agent", toolUseId = "call1")), approvals = approvals, answered = mapOf("p3" to Settlement.Refused), board = b)
        val asking = setOf("a1", "c2")
        assertEquals(Post.WorkerCard("ev1", a1.shown(true), b.under("a1", asking)), rows[0])
    }

    @Test fun groupTwoRules() {
        val b = board(
            listOf(
                agent("late", toolUseId = "x", startedAt = 300),
                agent("early", toolUseId = "y", startedAt = 100),
                agent("placed", toolUseId = "call1", startedAt = 50),
                agent("done", toolUseId = "z", status = "finished", startedAt = 1),
                agent("child", toolUseId = "q", parent = "early", startedAt = 2),
                agent("inwf", toolUseId = "r", workflowId = "w1", startedAt = 3),
                agent("fresh", toolUseId = null, startedAt = NOW - 9_999),
                agent("old", toolUseId = null, startedAt = NOW - 10_000),
            ),
            listOf(
                workflow("w2", startedAt = 20),
                workflow("w1", startedAt = 10),
                workflow("w3", status = "finished"),
                workflow("w4", toolUseId = "call2", startedAt = 0),
            ),
        )
        val rows = build(listOf(tool("e1", "Agent", toolUseId = "call1"), tool("e2", "Workflow", toolUseId = "call2")), board = b)
        assertEquals(listOf("e1", "e2", "agent:early", "agent:late", "agent:old", "workflow:w1", "workflow:w2"), keys(rows))
        val early = b.workers.getValue("early")
        assertEquals(Post.WorkerCard("agent:early", early.shown(false), b.under("early", emptySet())), rows[2])
        assertEquals(Post.PipelineCard("workflow:w1", b.pipelineView(b.pipelines.getValue("w1"), emptySet())), rows[5])
    }

    @Test fun groupTwoAsking() {
        val a = agent("a", toolUseId = "x")
        val b = board(listOf(a))
        val rows = build(emptyList(), approvals = mapOf("p" to approval("p", agentId = "a")), board = b)
        assertEquals(Post.WorkerCard("agent:a", a.shown(true), b.under("a", setOf("a"))), rows[0])
        assertEquals("approval-p", rows[1].rowId)
    }

    @Test fun noGroupTwoWhenOrphansOffOrBoardEmpty() {
        val b = board(listOf(agent("a", toolUseId = "x")), listOf(workflow("w")))
        assertEquals(listOf("u"), keys(build(listOf(user("u")), board = b, orphans = false)))
        assertEquals(listOf("u"), keys(build(listOf(user("u")), board = WorkerBoard.Nothing)))
    }

    @Test fun cardsNeverCached() {
        val cache = Posts.Memo()
        val a = agent("a", toolUseId = "c")
        val ev = tool("e", "Agent", toolUseId = "c")
        val first = build(listOf(ev), cache = cache, board = board(listOf(a)))
        val second = build(listOf(ev), cache = cache, board = board(listOf(a.copy(progress = "finished"))))
        assertEquals(first[0], Post.WorkerCard("e", a.shown(false), emptyList()))
        assertNotSame(first[0], second[0])
        assertEquals(Post.WorkerCard("e", a.copy(progress = "finished").shown(false), emptyList()), second[0])
        // once the board forgets it, it's a tool row again
        assertTrue(build(listOf(ev), cache = cache, board = WorkerBoard.Nothing)[0] is Post.Call)
    }
}

class ItemsGroupOrderTest {
    @Test fun allFourGroups() {
        val b = board(listOf(agent("orphan", toolUseId = "x")), listOf(workflow("wf", startedAt = 1)))
        val events = listOf(
            user("u1"),
            approvalEvent("e-wait", "p1"),
            tool("t1", "Read", summary = "Read: a"),
            approvalEvent("e-done", "p2"),
            approvalEvent("e-wait2", "p3"),
            tool("t2", "Grep", summary = "Grep: b"),
        )
        val approvals = linkedMapOf(
            "p1" to approval("p1"),
            "p2" to approval("p2"),
            "p3" to approval("p3"),
            "p5" to approval("p5"),
            "p4" to approval("p4"),
        )
        val rows = build(events, approvals = approvals, resolved = mapOf("p2" to Decided("refuse", null)), board = b)
        assertEquals(
            listOf("u1", "t1", "e-done", "t2", "agent:orphan", "workflow:wf", "e-wait", "e-wait2", "approval-p5", "approval-p4"),
            keys(rows),
        )
    }
}
