package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.NOW
import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.assistant
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.keys
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import com.prudnikweb.hypernova.data.ItemsFixtures.user
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemsApprovalTest {
    private fun itemsRow(
        resolution: String? = null,
        a: WApproval? = null,
        r: Resolved? = null,
        mine: Resolution? = null,
        summary: String? = "Bash: ls",
        ts: Long = NOW,
        settled: Boolean = false,
    ): Item.Approval {
        val rows = build(
            listOf(approvalEvent("e1", "p1", summary = summary, resolution = resolution, ts = ts)),
            approvals = if (a != null) mapOf("p1" to a) else emptyMap(),
            resolved = if (r != null) mapOf("p1" to r) else emptyMap(),
            answered = if (mine != null) mapOf("p1" to mine) else emptyMap(),
            settled = settled,
        )
        return rows.single() as Item.Approval
    }

    private val itemsTool = approval("p1")
    private val itemsQuestion = approval("p1", kind = "inquiry", toolName = "AskUserQuestion", summary = "Ask", input = emptyMap())
    private val itemsPlan = approval("p1", kind = "proposal", toolName = "ExitPlanMode", summary = "Plan", input = emptyMap())

    @Test fun mineFirst() {
        assertEquals(Resolution.AllowedSession, itemsRow("refuse", itemsTool, Resolved("closed", "terminal"), Resolution.AllowedSession).resolved)
    }

    @Test fun noDecisionIsWaiting() {
        assertNull(itemsRow(a = itemsTool).resolved)
    }

    @Test fun decisionFromServerBeforeEvent() {
        assertEquals(Resolution.Denied, itemsRow("grant", itemsTool, Resolved("refuse", null)).resolved)
        assertEquals(Resolution.Allowed, itemsRow("grant", itemsTool).resolved)
    }

    @Test fun closedBeforeBy() {
        assertEquals(Resolution.Closed, itemsRow(a = itemsTool, r = Resolved("closed", "terminal")).resolved)
        assertEquals(Resolution.Closed, itemsRow("closed").resolved)
        assertEquals(Resolution.AnsweredElsewhere, itemsRow(a = itemsTool, r = Resolved("elsewhere", "timeout")).resolved)
    }

    @Test fun terminalAndUnknown() {
        assertEquals(Resolution.AnsweredOnMac, itemsRow("terminal").resolved)
        assertEquals(Resolution.AnsweredOnMac, itemsRow("unknown").resolved)
        assertEquals(Resolution.AnsweredOnMac, itemsRow(r = Resolved("grant", "terminal")).resolved)
        assertEquals(Resolution.AnsweredOnMac, itemsRow(r = Resolved("timed_out", "terminal")).resolved)
    }

    @Test fun timeout() {
        assertEquals(Resolution.TimedOut, itemsRow("timed_out").resolved)
        assertEquals(Resolution.TimedOut, itemsRow(r = Resolved("refuse", "timeout")).resolved)
    }

    @Test fun allowByKind() {
        assertEquals(Resolution.Allowed, itemsRow("grant", itemsTool).resolved)
        assertEquals(Resolution.AllowedAlways, itemsRow("remember", itemsTool).resolved)
        assertEquals(Resolution.Allowed, itemsRow("grant").resolved)
        assertEquals(Resolution.Answered, itemsRow("grant", itemsQuestion).resolved)
        assertEquals(Resolution.Answered, itemsRow("remember", itemsQuestion).resolved)
        assertEquals(Resolution.PlanApproved, itemsRow("grant", itemsPlan).resolved)
        assertEquals(Resolution.PlanApproved, itemsRow("remember", itemsPlan).resolved)
    }

    @Test fun otherDecisions() {
        assertEquals(Resolution.Denied, itemsRow("refuse", itemsTool).resolved)
        assertEquals(Resolution.Denied, itemsRow("whatever", itemsQuestion).resolved)
        assertEquals(Resolution.KeptPlanning, itemsRow("refuse", itemsPlan).resolved)
    }

    @Test fun kinds() {
        assertEquals(ApprovalKind.Tool, itemsRow(a = itemsTool).kind)
        assertEquals(ApprovalKind.Question, itemsRow(a = itemsQuestion).kind)
        assertEquals(ApprovalKind.Plan, itemsRow(a = itemsPlan).kind)
        assertEquals(ApprovalKind.Tool, itemsRow(a = approval("p1", kind = "odd")).kind)
        assertEquals(ApprovalKind.Tool, itemsRow().kind)
    }

    @Test fun partialRowFromEventOnly() {
        val row = itemsRow(summary = "Bash: rm -rf build")
        assertEquals(
            Item.Approval(
                key = "e1", tool = "Bash", detail = "rm -rf build", reason = "", resolved = null, approvalId = "p1",
                kind = ApprovalKind.Tool, canAlways = false, partial = true, agent = null, change = null,
            ),
            row,
        )
        assertEquals("Tool", itemsRow(summary = "no colon").tool)
        assertEquals("no colon", itemsRow(summary = "no colon").detail)
        assertEquals("Tool", itemsRow(summary = " : x").tool)
        assertEquals(" : x", itemsRow(summary = " : x").detail)
        assertEquals("Tool", itemsRow(summary = null).tool)
        assertEquals("", itemsRow(summary = null).detail)
        assertEquals("Read", itemsRow(summary = "Read:x").tool)
        assertEquals("Read:x", itemsRow(summary = "Read:x").detail)
    }

    @Test fun fullRowFromApproval() {
        val a = WApproval(
            id = "p1", sessionId = ItemsFixtures.SESSION, createdAt = 1, expiresAt = 99, kind = "call", toolName = "Edit",
            summary = "Edit: a.kt", input = mapOf("old_string" to "x", "new_string" to "y"), reason = "why not",
            canAlways = true, canSession = true, questions = emptyList(), plan = "p", agentId = null, agentLabel = null,
            autoDeny = true, alwaysRules = listOf("Edit(*)"), alwaysScope = "project",
        )
        val row = itemsRow(summary = "ignored: z", a = a, r = Resolved("grant", "handset"))
        assertEquals(
            Item.Approval(
                key = "e1", tool = "Edit", detail = "a.kt", reason = "why not", resolved = Resolution.Allowed, approvalId = "p1",
                kind = ApprovalKind.Tool, canAlways = true, canSession = true, plan = "p", expiresAt = 99, by = "handset",
                partial = false, agent = null, change = listOf(DiffLine('-', "x"), DiffLine('+', "y")), autoDeny = true,
                alwaysRules = listOf("Edit(*)"), alwaysScope = "project",
            ),
            row,
        )
    }

    @Test fun toolAndDetailWithApproval() {
        assertEquals("ls -la", itemsRow(a = approval("p1", summary = "Bash: other", input = mapOf("command" to "ls -la"))).detail)
        assertEquals("other", itemsRow(a = approval("p1", summary = "Bash: other", input = emptyMap())).detail)
        assertEquals("Run it", itemsRow(a = approval("p1", summary = "Run it", input = emptyMap())).detail)
        // a blank summary on the approval falls back to the event's
        assertEquals("from event", itemsRow(summary = "Bash: from event", a = approval("p1", summary = " ", input = emptyMap())).detail)
        assertEquals("Grep", itemsRow(summary = "Bash: x", a = approval("p1", toolName = "Grep", summary = "", input = emptyMap())).tool)
    }

    @Test fun agentField() {
        assertEquals("helper", itemsRow(a = approval("p1", agentId = "ag", agentLabel = "helper")).agent)
        assertEquals("", itemsRow(a = approval("p1", agentId = "ag")).agent)
        assertNull(itemsRow(a = approval("p1")).agent)
    }

    @Test fun changePassedThrough() {
        val a = approval("p1", toolName = "MultiEdit", input = emptyMap(), edits = listOf("a" to "b", "c" to "d"))
        assertEquals(Items.change("MultiEdit", emptyMap(), listOf("a" to "b", "c" to "d")), itemsRow(a = a).change)
        assertNull(itemsRow(a = approval("p1")).change)
    }

    @Test fun closedWhenSettledAndOld() {
        assertEquals(Resolution.Closed, itemsRow(ts = NOW - 4_001, settled = true).resolved)
        assertNull(itemsRow(ts = NOW - 4_000, settled = true).resolved)
        assertNull(itemsRow(ts = NOW - 100_000, settled = false).resolved)
        // something is known about it: not closed
        assertNull(itemsRow(ts = NOW - 100_000, settled = true, a = itemsTool).resolved)
    }

    @Test fun waitingMovesToEndThenBack() {
        val events = listOf(user("u1"), approvalEvent("e1", "p1"), assistant("a1"))
        val waiting = build(events, approvals = mapOf("p1" to approval("p1")))
        assertEquals(listOf("u1", "a1", "e1"), keys(waiting))
        val answered = build(events, approvals = mapOf("p1" to approval("p1")), answered = mapOf("p1" to Resolution.Denied))
        assertEquals(listOf("u1", "e1", "a1"), keys(answered))
        val resolvedRows = build(events, resolved = mapOf("p1" to Resolved("grant", null)))
        assertEquals(listOf("u1", "e1", "a1"), keys(resolvedRows))
    }

    @Test fun severalWaitingKeepOrder() {
        val events = listOf(approvalEvent("e2", "p2"), user("u1"), approvalEvent("e1", "p1"), assistant("a1"))
        val rows = build(events, approvals = mapOf("p1" to approval("p1"), "p2" to approval("p2")))
        assertEquals(listOf("u1", "a1", "e2", "e1"), keys(rows))
    }

    @Test fun noEventApprovalsComeLast() {
        val events = listOf(approvalEvent("e1", "p1"), user("u1"))
        val approvals = linkedMapOf(
            "p3" to approval("p3", summary = "Read: /x", toolName = "Read", input = emptyMap()),
            "p1" to approval("p1"),
            "p9" to approval("p9", sessionId = "other"),
            "p4" to approval("p4"),
        )
        val rows = build(events, approvals = approvals, answered = mapOf("p4" to Resolution.Allowed))
        assertEquals(listOf("u1", "e1", "approval-p3", "approval-p4"), keys(rows))
        val p3 = rows[2] as Item.Approval
        assertEquals("p3", p3.approvalId)
        assertEquals("Read", p3.tool)
        assertEquals("/x", p3.detail)
        assertNull(p3.resolved)
        assertEquals(Resolution.Allowed, (rows[3] as Item.Approval).resolved)
    }
}

class ItemsHiddenToolTest {
    private val itemsBash = approval("p1", toolName = "Bash", input = mapOf("command" to "make"))

    @Test fun onlyLastMatchHidden() {
        val events = listOf(
            tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"),
            tool("t2", "Bash", input = mapOf("command" to "make"), status = "in_flight"),
            tool("t3", "Bash", input = mapOf("command" to "make"), status = "finished"),
        )
        assertEquals(listOf("t1", "t3", "approval-p1"), keys(build(events, approvals = mapOf("p1" to itemsBash))))
    }

    @Test fun differentCommandNotHidden() {
        val events = listOf(
            tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"),
            tool("t2", "Bash", input = mapOf("command" to "ls"), status = "in_flight"),
        )
        assertEquals(listOf("t2", "approval-p1"), keys(build(events, approvals = mapOf("p1" to itemsBash))))
    }

    @Test fun missingCommandMatchesAnyway() {
        val events = listOf(tool("t1", "Bash", status = "in_flight"), tool("t2", "Read", status = "in_flight"))
        assertEquals(listOf("t2", "approval-p1"), keys(build(events, approvals = mapOf("p1" to itemsBash))))
    }

    @Test fun agentApprovalHidesNothing() {
        val events = listOf(tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"))
        val a = approval("p1", toolName = "Bash", input = mapOf("command" to "make"), agentId = "ag")
        assertEquals(listOf("t1", "approval-p1"), keys(build(events, approvals = mapOf("p1" to a))))
    }

    @Test fun resolvedOrAnsweredHidesNothing() {
        val events = listOf(tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"))
        val approvals = mapOf("p1" to itemsBash)
        assertEquals(listOf("t1", "approval-p1"), keys(build(events, approvals = approvals, resolved = mapOf("p1" to Resolved("grant", null)))))
        assertEquals(listOf("t1", "approval-p1"), keys(build(events, approvals = approvals, answered = mapOf("p1" to Resolution.Allowed))))
    }

    @Test fun otherSessionHidesNothing() {
        val events = listOf(tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"))
        val a = approval("p1", sessionId = "other", toolName = "Bash", input = mapOf("command" to "make"))
        assertEquals(listOf("t1"), keys(build(events, approvals = mapOf("p1" to a))))
    }

    @Test fun hiddenWithItsApprovalEvent() {
        val events = listOf(
            tool("t1", "Bash", input = mapOf("command" to "make"), status = "in_flight"),
            approvalEvent("e1", "p1"),
            assistant("a1"),
        )
        val rows = build(events, approvals = mapOf("p1" to itemsBash))
        assertEquals(listOf("a1", "e1"), keys(rows))
        assertTrue(rows.last() is Item.Approval)
    }
}
