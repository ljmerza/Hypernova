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
        a: PermitRecord? = null,
        r: Decided? = null,
        mine: Settlement? = null,
        summary: String? = "Bash: ls",
        ts: Long = NOW,
        settled: Boolean = false,
    ): Post.Permit {
        val rows = build(
            listOf(approvalEvent("e1", "p1", summary = summary, resolution = resolution, ts = ts)),
            approvals = if (a != null) mapOf("p1" to a) else emptyMap(),
            resolved = if (r != null) mapOf("p1" to r) else emptyMap(),
            answered = if (mine != null) mapOf("p1" to mine) else emptyMap(),
            settled = settled,
        )
        return rows.single() as Post.Permit
    }

    private val itemsTool = approval("p1")
    private val itemsQuestion = approval("p1", kind = "inquiry", toolName = "AskUserQuestion", summary = "Ask", input = emptyMap())
    private val itemsPlan = approval("p1", kind = "proposal", toolName = "ExitPlanMode", summary = "Plan", input = emptyMap())

    @Test fun mineFirst() {
        assertEquals(Settlement.GrantedForChat, itemsRow("refuse", itemsTool, Decided("closed", "tty"), Settlement.GrantedForChat).settled)
    }

    @Test fun noDecisionIsWaiting() {
        assertNull(itemsRow(a = itemsTool).settled)
    }

    @Test fun decisionFromServerBeforeEvent() {
        assertEquals(Settlement.Refused, itemsRow("grant", itemsTool, Decided("refuse", null)).settled)
        assertEquals(Settlement.Granted, itemsRow("grant", itemsTool).settled)
    }

    @Test fun closedBeforeBy() {
        assertEquals(Settlement.Shut, itemsRow(a = itemsTool, r = Decided("closed", "tty")).settled)
        assertEquals(Settlement.Shut, itemsRow("closed").settled)
        assertEquals(Settlement.RepliedElsewhere, itemsRow(a = itemsTool, r = Decided("elsewhere", "timed_out")).settled)
    }

    @Test fun ttyAndUnknown() {
        assertEquals(Settlement.RepliedOnComputer, itemsRow("tty").settled)
        assertEquals(Settlement.RepliedOnComputer, itemsRow("unknown").settled)
        assertEquals(Settlement.RepliedOnComputer, itemsRow(r = Decided("grant", "tty")).settled)
        assertEquals(Settlement.RepliedOnComputer, itemsRow(r = Decided("timed_out", "tty")).settled)
    }

    @Test fun timeout() {
        assertEquals(Settlement.Lapsed, itemsRow("timed_out").settled)
        assertEquals(Settlement.Lapsed, itemsRow(r = Decided("refuse", "timed_out")).settled)
    }

    @Test fun allowByKind() {
        assertEquals(Settlement.Granted, itemsRow("grant", itemsTool).settled)
        assertEquals(Settlement.Remembered, itemsRow("remember", itemsTool).settled)
        assertEquals(Settlement.Granted, itemsRow("grant").settled)
        assertEquals(Settlement.Replied, itemsRow("grant", itemsQuestion).settled)
        assertEquals(Settlement.Replied, itemsRow("remember", itemsQuestion).settled)
        assertEquals(Settlement.WentAhead, itemsRow("grant", itemsPlan).settled)
        assertEquals(Settlement.WentAhead, itemsRow("remember", itemsPlan).settled)
    }

    @Test fun otherDecisions() {
        assertEquals(Settlement.Refused, itemsRow("refuse", itemsTool).settled)
        assertEquals(Settlement.Refused, itemsRow("whatever", itemsQuestion).settled)
        assertEquals(Settlement.KeptDrafting, itemsRow("refuse", itemsPlan).settled)
    }

    @Test fun kinds() {
        assertEquals(PermitKind.Call, itemsRow(a = itemsTool).category)
        assertEquals(PermitKind.Inquiry, itemsRow(a = itemsQuestion).category)
        assertEquals(PermitKind.Proposal, itemsRow(a = itemsPlan).category)
        assertEquals(PermitKind.Call, itemsRow(a = approval("p1", kind = "odd")).category)
        assertEquals(PermitKind.Call, itemsRow().category)
    }

    @Test fun partialRowFromEventOnly() {
        val row = itemsRow(summary = "Bash: rm -rf build")
        assertEquals(
            Post.Permit(
                rowId = "e1", function = "Bash", subline = "rm -rf build", cause = "", settled = null, permitId = "p1",
                category = PermitKind.Call, canRemember = false, incomplete = true, worker = null, editLines = null,
            ),
            row,
        )
        assertEquals("Tool", itemsRow(summary = "no colon").function)
        assertEquals("no colon", itemsRow(summary = "no colon").subline)
        assertEquals("Tool", itemsRow(summary = " : x").function)
        assertEquals(" : x", itemsRow(summary = " : x").subline)
        assertEquals("Tool", itemsRow(summary = null).function)
        assertEquals("", itemsRow(summary = null).subline)
        assertEquals("Read", itemsRow(summary = "Read:x").function)
        assertEquals("Read:x", itemsRow(summary = "Read:x").subline)
    }

    @Test fun fullRowFromApproval() {
        val a = PermitRecord(
            ref = "p1", chatRef = ItemsFixtures.SESSION, madeTime = 1, lapseTime = 99, category = "call", function = "Edit",
            gist = "Edit: a.kt", toolArgs = mapOf("old_string" to "x", "new_string" to "y"), cause = "why not",
            canRemember = true, canForChat = true, inquiries = emptyList(), proposal = "p", workerRef = null, workerCaption = null,
            autoDeny = true, alwaysRules = listOf("Edit(*)"), alwaysScope = "project",
        )
        val row = itemsRow(summary = "ignored: z", a = a, r = Decided("grant", "handset"))
        assertEquals(
            Post.Permit(
                rowId = "e1", function = "Edit", subline = "a.kt", cause = "why not", settled = Settlement.Granted, permitId = "p1",
                category = PermitKind.Call, canRemember = true, canForChat = true, proposal = "p", lapseTime = 99, actor = "handset",
                incomplete = false, worker = null, editLines = listOf(PatchLine('-', "x"), PatchLine('+', "y")), autoDeny = true,
                alwaysRules = listOf("Edit(*)"), alwaysScope = "project",
            ),
            row,
        )
    }

    @Test fun toolAndDetailWithApproval() {
        assertEquals("ls -la", itemsRow(a = approval("p1", summary = "Bash: other", input = mapOf("command" to "ls -la"))).subline)
        assertEquals("other", itemsRow(a = approval("p1", summary = "Bash: other", input = emptyMap())).subline)
        assertEquals("Run it", itemsRow(a = approval("p1", summary = "Run it", input = emptyMap())).subline)
        // a blank summary on the approval falls back to the event's
        assertEquals("from event", itemsRow(summary = "Bash: from event", a = approval("p1", summary = " ", input = emptyMap())).subline)
        assertEquals("Grep", itemsRow(summary = "Bash: x", a = approval("p1", toolName = "Grep", summary = "", input = emptyMap())).function)
    }

    @Test fun agentField() {
        assertEquals("helper", itemsRow(a = approval("p1", agentId = "ag", agentLabel = "helper")).worker)
        assertEquals("", itemsRow(a = approval("p1", agentId = "ag")).worker)
        assertNull(itemsRow(a = approval("p1")).worker)
    }

    @Test fun changePassedThrough() {
        val a = approval("p1", toolName = "MultiEdit", input = emptyMap(), edits = listOf("a" to "b", "c" to "d"))
        assertEquals(Posts.editLines("MultiEdit", emptyMap(), listOf("a" to "b", "c" to "d")), itemsRow(a = a).editLines)
        assertNull(itemsRow(a = approval("p1")).editLines)
    }

    @Test fun closedWhenSettledAndOld() {
        assertEquals(Settlement.Shut, itemsRow(ts = NOW - 4_001, settled = true).settled)
        assertNull(itemsRow(ts = NOW - 4_000, settled = true).settled)
        assertNull(itemsRow(ts = NOW - 100_000, settled = false).settled)
        // something is known about it: not closed
        assertNull(itemsRow(ts = NOW - 100_000, settled = true, a = itemsTool).settled)
    }

    @Test fun waitingMovesToEndThenBack() {
        val events = listOf(user("u1"), approvalEvent("e1", "p1"), assistant("a1"))
        val waiting = build(events, approvals = mapOf("p1" to approval("p1")))
        assertEquals(listOf("u1", "a1", "e1"), keys(waiting))
        val answered = build(events, approvals = mapOf("p1" to approval("p1")), answered = mapOf("p1" to Settlement.Refused))
        assertEquals(listOf("u1", "e1", "a1"), keys(answered))
        val resolvedRows = build(events, resolved = mapOf("p1" to Decided("grant", null)))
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
        val rows = build(events, approvals = approvals, answered = mapOf("p4" to Settlement.Granted))
        assertEquals(listOf("u1", "e1", "approval-p3", "approval-p4"), keys(rows))
        val p3 = rows[2] as Post.Permit
        assertEquals("p3", p3.permitId)
        assertEquals("Read", p3.function)
        assertEquals("/x", p3.subline)
        assertNull(p3.settled)
        assertEquals(Settlement.Granted, (rows[3] as Post.Permit).settled)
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
        assertEquals(listOf("t1", "approval-p1"), keys(build(events, approvals = approvals, resolved = mapOf("p1" to Decided("grant", null)))))
        assertEquals(listOf("t1", "approval-p1"), keys(build(events, approvals = approvals, answered = mapOf("p1" to Settlement.Granted))))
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
        assertTrue(rows.last() is Post.Permit)
    }
}
