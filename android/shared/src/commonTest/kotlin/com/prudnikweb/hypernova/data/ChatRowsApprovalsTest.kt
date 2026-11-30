package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.SESSION
import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.assistant
import com.prudnikweb.hypernova.data.ChatRowsFixtures.keys
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

class ChatRowsApprovalsTest {

    private fun card(
        decision: String? = null,
        by: String? = null,
        kind: String? = null,
        eventResolution: String? = null,
        answer: Settlement? = null,
    ): Post.Permit {
        val ap = kind?.let { mapOf("ap-1" to waiting("ap-1", kind = it)) } ?: emptyMap()
        val res = if (decision != null || by != null) mapOf("ap-1" to Decided(decision ?: "", by)) else emptyMap()
        val ans = answer?.let { mapOf("ap-1" to it) } ?: emptyMap()
        return rows(listOf(approvalEvent("e-1", "ap-1", "Bash: ls", eventResolution)), ap, res, ans).single() as Post.Permit
    }

    // resolution table

    @Test fun answeredWinsOverEverything() {
        assertEquals(Settlement.GrantedForChat, card(decision = "refuse", by = "timed_out", kind = "proposal", eventResolution = "closed", answer = Settlement.GrantedForChat).settled)
    }

    @Test fun nothingKnownIsWaiting() {
        assertNull(card().settled)
        assertNull(card(kind = "call").settled)
    }

    @Test fun closedAndElsewhere() {
        assertEquals(Settlement.Shut, card(decision = "closed", by = "tty").settled)
        assertEquals(Settlement.Shut, card(eventResolution = "closed").settled)
        assertEquals(Settlement.RepliedElsewhere, card(decision = "elsewhere", by = "timed_out").settled)
    }

    @Test fun answeredOnMac() {
        assertEquals(Settlement.RepliedOnComputer, card(decision = "terminal").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear").settled)
        assertEquals(Settlement.RepliedOnComputer, card(eventResolution = "unknown").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "grant", by = "tty").settled)
    }

    @Test fun timedOut() {
        assertEquals(Settlement.Lapsed, card(decision = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(decision = "refuse", by = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(eventResolution = "timed_out").settled)
    }

    @Test fun byWithoutDecision() {
        // a server word whose decision is empty but whose `by` says tty
        assertEquals(Settlement.RepliedOnComputer, card(by = "tty").settled)
        assertEquals(Settlement.Lapsed, card(by = "timed_out").settled)
        assertEquals(Settlement.Refused, card(by = "someone").settled)
    }

    @Test fun allowAndAlways() {
        assertEquals(Settlement.Replied, card(decision = "grant", kind = "inquiry").settled)
        assertEquals(Settlement.Replied, card(decision = "remember", kind = "inquiry").settled)
        assertEquals(Settlement.WentAhead, card(decision = "grant", kind = "proposal").settled)
        assertEquals(Settlement.WentAhead, card(decision = "remember", kind = "proposal").settled)
        assertEquals(Settlement.Granted, card(decision = "grant", kind = "call").settled)
        assertEquals(Settlement.Remembered, card(decision = "remember", kind = "call").settled)
        assertEquals(Settlement.Granted, card(eventResolution = "grant").settled)
        assertEquals(Settlement.Remembered, card(eventResolution = "remember").settled)
    }

    @Test fun otherDecisions() {
        assertEquals(Settlement.KeptDrafting, card(decision = "refuse", kind = "proposal").settled)
        assertEquals(Settlement.Refused, card(decision = "refuse", kind = "inquiry").settled)
        assertEquals(Settlement.Refused, card(decision = "refuse").settled)
        assertEquals(Settlement.Refused, card(eventResolution = "nope").settled)
    }

    @Test fun serverWordBeatsEventResolution() {
        assertEquals(Settlement.Refused, card(decision = "refuse", eventResolution = "grant").settled)
    }

    // other fields

    @Test fun fullWaitingApprovalFields() {
        val q = listOf(Inquiry("Which?", "Pick", false, listOf(Inquiry.Choice("A", null))))
        val why = Why("rule", "matched", "Bash(rm:*)", "config_file")
        val ap = PermitRecord(
            ref = "ap-2", chatRef = SESSION, madeTime = 1, lapseTime = 9_999, category = "inquiry", function = "AskUserQuestion",
            gist = "AskUserQuestion: Which?", toolArgs = emptyMap(), cause = "needs input", canRemember = true, canForChat = true,
            inquiries = q, proposal = "the plan", workerRef = "ag-9", workerCaption = "scout", autoDeny = true,
            alwaysRules = listOf("r1"), alwaysScope = "project", why = why,
        )
        val row = rows(listOf(approvalEvent("e-2", "ap-2", "ignored: x")), mapOf("ap-2" to ap), mapOf("ap-2" to Decided("grant", "handset"))).single() as Post.Permit
        assertEquals(
            Post.Permit(
                rowId = "e-2", function = "AskUserQuestion", subline = "Which?", cause = "needs input", settled = Settlement.Replied,
                permitId = "ap-2", category = PermitKind.Inquiry, canRemember = true, canForChat = true, inquiries = q,
                proposal = "the plan", lapseTime = 9_999, actor = "handset", incomplete = false, worker = "scout", editLines = null,
                autoDeny = true, alwaysRules = listOf("r1"), alwaysScope = "project", why = why,
            ),
            row,
        )
    }

    @Test fun partialFromEventOnly() {
        val row = rows(listOf(approvalEvent("e-3", "ap-3", "Write: notes.md", "refuse"))).single() as Post.Permit
        assertEquals(
            Post.Permit(
                rowId = "e-3", function = "Write", subline = "notes.md", cause = "", settled = Settlement.Refused, permitId = "ap-3",
                category = PermitKind.Call, canRemember = false, canForChat = false, inquiries = emptyList(), proposal = null,
                lapseTime = null, actor = null, incomplete = true, worker = null, editLines = null, autoDeny = false,
                alwaysRules = emptyList(), alwaysScope = null, why = null,
            ),
            row,
        )
    }

    @Test fun toolFallbacks() {
        fun tool(summary: String?) = (rows(listOf(approvalEvent("e-4", "ap-4", summary, "grant"))).single() as Post.Permit)
        assertEquals("Tool", tool(null).function)
        assertEquals("", tool(null).subline)
        assertEquals("Tool", tool("no colon here").function)
        assertEquals("no colon here", tool("no colon here").subline)
        assertEquals("Tool", tool(" : odd").function)
        assertEquals(" : odd", tool(" : odd").subline)
        assertEquals("Fetch", tool("Fetch:x").function)
        assertEquals("Fetch:x", tool("Fetch:x").subline)
    }

    @Test fun blankWaitingToolNameIsUsedAsIs() {
        val blank = waiting("ap-30", toolName = "", summary = "Fetch: x", input = emptyMap())
        val row = rows(listOf(approvalEvent("e-30", "ap-30")), mapOf("ap-30" to blank)).single() as Post.Permit
        assertEquals("", row.function)
        val spaces = waiting("ap-31", toolName = "  ", summary = "Fetch: y", input = emptyMap())
        val r2 = rows(listOf(approvalEvent("e-31", "ap-31")), mapOf("ap-31" to spaces)).single() as Post.Permit
        assertEquals("  ", r2.function)
    }

    @Test fun waitingSummaryAndDetail() {
        // blank waiting summary falls back to the event's; command input wins for detail
        val ap = waiting("ap-5", toolName = "Bash", summary = " ", input = mapOf("command" to "rm -rf build"))
        val row = rows(listOf(approvalEvent("e-5", "ap-5", "Bash: other")), mapOf("ap-5" to ap)).single() as Post.Permit
        assertEquals("Bash", row.function)
        assertEquals("rm -rf build", row.subline)
        val noCommand = waiting("ap-6", toolName = "Read", summary = "Read: /etc/x", input = emptyMap())
        val r2 = rows(listOf(approvalEvent("e-6", "ap-6")), mapOf("ap-6" to noCommand)).single() as Post.Permit
        assertEquals("/etc/x", r2.subline)
        val notPrefixed = waiting("ap-7", toolName = "Read", summary = "look at /etc/y", input = emptyMap())
        assertEquals("look at /etc/y", (rows(listOf(approvalEvent("e-7", "ap-7")), mapOf("ap-7" to notPrefixed)).single() as Post.Permit).subline)
    }

    @Test fun kindsAndAgentLabel() {
        fun row(ap: PermitRecord) = rows(listOf(approvalEvent("e-8", ap.ref)), mapOf(ap.ref to ap)).single() as Post.Permit
        assertEquals(PermitKind.Proposal, row(waiting("ap-8", kind = "proposal")).category)
        assertEquals(PermitKind.Inquiry, row(waiting("ap-8", kind = "inquiry")).category)
        assertEquals(PermitKind.Call, row(waiting("ap-8", kind = "mystery")).category)
        assertNull(row(waiting("ap-8")).worker)
        assertEquals("", row(waiting("ap-8", agentId = "ag-1")).worker)
        assertEquals("helper", row(waiting("ap-8", agentId = "ag-1", agentLabel = "helper")).worker)
        assertFalse(row(waiting("ap-8")).incomplete)
        assertEquals("why not", row(waiting("ap-8", reason = "why not")).cause)
    }

    @Test fun changeFromWaitingApproval() {
        val ap = waiting("ap-9", toolName = "Edit", summary = "Edit: a.kt", input = mapOf("old_string" to "x", "new_string" to "y"))
        val row = rows(listOf(approvalEvent("e-9", "ap-9")), mapOf("ap-9" to ap)).single() as Post.Permit
        assertEquals(listOf(PatchLine('-', "x"), PatchLine('+', "y")), row.editLines)
        val multi = waiting("ap-10", toolName = "MultiEdit", input = emptyMap(), edits = listOf("a" to "b"))
        assertEquals(listOf(PatchLine('-', "a"), PatchLine('+', "b")), (rows(listOf(approvalEvent("e-10", "ap-10")), mapOf("ap-10" to multi)).single() as Post.Permit).editLines)
    }

    // closed unseen

    @Test fun closedUnseen() {
        val e = approvalEvent("e-11", "ap-11", "Bash: ls", ts = 10_000)
        fun res(now: Long, settled: Boolean) = (rows(listOf(e), now = now, settled = settled).single() as Post.Permit).settled
        assertNull(res(14_000, true))
        assertEquals(Settlement.Shut, res(14_001, true))
        assertNull(res(99_000, false))
    }

    @Test fun closedUnseenNotWhenSomethingKnown() {
        val e = approvalEvent("e-12", "ap-12", "Bash: ls", ts = 0)
        val ap = waiting("ap-12")
        assertNull((rows(listOf(e), mapOf("ap-12" to ap), now = 50_000, settled = true).single() as Post.Permit).settled)
    }

    // order

    @Test fun waitingApprovalsSinkAndKeepOrder() {
        val events = listOf(
            assistant("a-1", "one"), approvalEvent("e-20", "ap-20"), approvalEvent("e-21", "ap-21"),
            assistant("a-2", "two"), approvalEvent("e-22", "ap-22", resolution = "grant"),
        )
        val ap = mapOf("ap-20" to waiting("ap-20", input = mapOf("command" to "x")), "ap-21" to waiting("ap-21", input = mapOf("command" to "y")))
        assertEquals(listOf("a-1", "a-2", "e-22", "e-20", "e-21"), keys(rows(events, ap)))
        val answered = rows(events, ap, answered = mapOf("ap-20" to Settlement.Granted))
        assertEquals(listOf("a-1", "e-20", "a-2", "e-22", "e-21"), keys(answered))
        val resolvedRows = rows(events, ap, resolved = mapOf("ap-21" to Decided("refuse", null)))
        assertEquals(listOf("a-1", "e-21", "a-2", "e-22", "e-20"), keys(resolvedRows))
    }

    @Test fun approvalsWithoutEventsGoLast() {
        val ap = linkedMapOf(
            "ap-31" to waiting("ap-31", summary = "Bash: one"),
            "ap-30" to waiting("ap-30", summary = "Bash: two"),
            "ap-32" to waiting("ap-32", session = "someone-else"),
            "ap-33" to waiting("ap-33"),
        )
        val r = rows(listOf(approvalEvent("e-33", "ap-33"), assistant("a-3", "hi")), ap)
        assertEquals(listOf("a-3", "e-33", "approval-ap-31", "approval-ap-30"), keys(r))
        val last = r[2] as Post.Permit
        assertEquals("ap-31", last.permitId)
        assertEquals("make seeds", last.subline)
        assertNull(last.settled)
        assertFalse(last.incomplete)
    }

    @Test fun otherSessionApprovalStillUsedForItsEvent() {
        val ap = mapOf("ap-34" to waiting("ap-34", session = "other", kind = "proposal"))
        val row = rows(listOf(approvalEvent("e-34", "ap-34")), ap).single() as Post.Permit
        assertEquals(PermitKind.Proposal, row.category)
    }

    // hiding

    @Test fun onlyLastMatchingRunningToolHidden() {
        val events = listOf(
            tool("b-1", "Bash", status = "in_flight", input = mapOf("command" to "make seeds")),
            tool("b-2", "Bash", status = "in_flight", input = mapOf("command" to "make seeds")),
            tool("b-3", "Bash", status = "in_flight", input = mapOf("command" to "other")),
            tool("b-4", "Bash", status = "finished", input = mapOf("command" to "make seeds")),
        )
        val r = rows(events, mapOf("ap-40" to waiting("ap-40")))
        assertEquals(listOf("b-1", "b-3", "b-4", "approval-ap-40"), keys(r))
    }

    @Test fun differentCommandNotHidden() {
        val events = listOf(tool("b-5", "Bash", status = "in_flight", input = mapOf("command" to "ls")))
        assertEquals(listOf("b-5", "approval-ap-41"), keys(rows(events, mapOf("ap-41" to waiting("ap-41")))))
    }

    @Test fun missingCommandMatches() {
        val noCmdTool = listOf(tool("b-6", "Bash", status = "in_flight"), tool("b-7", "Bash", status = "in_flight", input = mapOf("command" to "ls")))
        assertEquals(listOf("b-7", "approval-ap-42"), keys(rows(noCmdTool, mapOf("ap-42" to waiting("ap-42")))))
        val noCmdApproval = waiting("ap-43", toolName = "Read", input = emptyMap())
        val events = listOf(tool("r-1", "Read", status = "in_flight", input = mapOf("command" to "zzz")), tool("r-2", "Read", status = "in_flight", input = mapOf("command" to "q")))
        assertEquals(listOf("r-1", "approval-ap-43"), keys(rows(events, mapOf("ap-43" to noCmdApproval))))
    }

    @Test fun otherToolNameNotHidden() {
        val events = listOf(tool("r-3", "Read", status = "in_flight"))
        assertEquals(listOf("r-3", "approval-ap-44"), keys(rows(events, mapOf("ap-44" to waiting("ap-44")))))
    }

    @Test fun helperOrResolvedApprovalHidesNothing() {
        val events = listOf(tool("b-8", "Bash", status = "in_flight", input = mapOf("command" to "make seeds")))
        assertEquals(listOf("b-8", "approval-ap-45"), keys(rows(events, mapOf("ap-45" to waiting("ap-45", agentId = "ag-2")))))
        assertEquals(listOf("b-8", "approval-ap-46"), keys(rows(events, mapOf("ap-46" to waiting("ap-46")), resolved = mapOf("ap-46" to Decided("grant", null)))))
        assertEquals(listOf("b-8", "approval-ap-47"), keys(rows(events, mapOf("ap-47" to waiting("ap-47")), answered = mapOf("ap-47" to Settlement.Refused))))
        assertEquals(listOf("b-8"), keys(rows(events, mapOf("ap-48" to waiting("ap-48", session = "other")))))
    }
}
