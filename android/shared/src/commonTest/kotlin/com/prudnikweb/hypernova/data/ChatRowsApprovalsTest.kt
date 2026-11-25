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
        answer: Resolution? = null,
    ): Item.Approval {
        val ap = kind?.let { mapOf("ap-1" to waiting("ap-1", kind = it)) } ?: emptyMap()
        val res = if (decision != null || by != null) mapOf("ap-1" to Resolved(decision ?: "", by)) else emptyMap()
        val ans = answer?.let { mapOf("ap-1" to it) } ?: emptyMap()
        return rows(listOf(approvalEvent("e-1", "ap-1", "Bash: ls", eventResolution)), ap, res, ans).single() as Item.Approval
    }

    // resolution table

    @Test fun answeredWinsOverEverything() {
        assertEquals(Resolution.AllowedSession, card(decision = "refuse", by = "timeout", kind = "proposal", eventResolution = "closed", answer = Resolution.AllowedSession).resolved)
    }

    @Test fun nothingKnownIsWaiting() {
        assertNull(card().resolved)
        assertNull(card(kind = "call").resolved)
    }

    @Test fun closedAndElsewhere() {
        assertEquals(Resolution.Closed, card(decision = "closed", by = "terminal").resolved)
        assertEquals(Resolution.Closed, card(eventResolution = "closed").resolved)
        assertEquals(Resolution.AnsweredElsewhere, card(decision = "elsewhere", by = "timeout").resolved)
    }

    @Test fun answeredOnMac() {
        assertEquals(Resolution.AnsweredOnMac, card(decision = "terminal").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unknown").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(eventResolution = "unknown").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "grant", by = "terminal").resolved)
    }

    @Test fun timedOut() {
        assertEquals(Resolution.TimedOut, card(decision = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(decision = "refuse", by = "timeout").resolved)
        assertEquals(Resolution.TimedOut, card(eventResolution = "timed_out").resolved)
    }

    @Test fun byWithoutDecision() {
        // a server word whose decision is empty but whose `by` says terminal
        assertEquals(Resolution.AnsweredOnMac, card(by = "terminal").resolved)
        assertEquals(Resolution.TimedOut, card(by = "timeout").resolved)
        assertEquals(Resolution.Denied, card(by = "someone").resolved)
    }

    @Test fun allowAndAlways() {
        assertEquals(Resolution.Answered, card(decision = "grant", kind = "inquiry").resolved)
        assertEquals(Resolution.Answered, card(decision = "remember", kind = "inquiry").resolved)
        assertEquals(Resolution.PlanApproved, card(decision = "grant", kind = "proposal").resolved)
        assertEquals(Resolution.PlanApproved, card(decision = "remember", kind = "proposal").resolved)
        assertEquals(Resolution.Allowed, card(decision = "grant", kind = "call").resolved)
        assertEquals(Resolution.AllowedAlways, card(decision = "remember", kind = "call").resolved)
        assertEquals(Resolution.Allowed, card(eventResolution = "grant").resolved)
        assertEquals(Resolution.AllowedAlways, card(eventResolution = "remember").resolved)
    }

    @Test fun otherDecisions() {
        assertEquals(Resolution.KeptPlanning, card(decision = "refuse", kind = "proposal").resolved)
        assertEquals(Resolution.Denied, card(decision = "refuse", kind = "inquiry").resolved)
        assertEquals(Resolution.Denied, card(decision = "refuse").resolved)
        assertEquals(Resolution.Denied, card(eventResolution = "nope").resolved)
    }

    @Test fun serverWordBeatsEventResolution() {
        assertEquals(Resolution.Denied, card(decision = "refuse", eventResolution = "grant").resolved)
    }

    // other fields

    @Test fun fullWaitingApprovalFields() {
        val q = listOf(Question("Which?", "Pick", false, listOf(Question.Option("A", null))))
        val why = Why("rule", "matched", "Bash(rm:*)", "config_file")
        val ap = WApproval(
            id = "ap-2", sessionId = SESSION, createdAt = 1, expiresAt = 9_999, kind = "inquiry", toolName = "AskUserQuestion",
            summary = "AskUserQuestion: Which?", input = emptyMap(), reason = "needs input", canAlways = true, canSession = true,
            questions = q, plan = "the plan", agentId = "ag-9", agentLabel = "scout", autoDeny = true,
            alwaysRules = listOf("r1"), alwaysScope = "project", why = why,
        )
        val row = rows(listOf(approvalEvent("e-2", "ap-2", "ignored: x")), mapOf("ap-2" to ap), mapOf("ap-2" to Resolved("grant", "handset"))).single() as Item.Approval
        assertEquals(
            Item.Approval(
                key = "e-2", tool = "AskUserQuestion", detail = "Which?", reason = "needs input", resolved = Resolution.Answered,
                approvalId = "ap-2", kind = ApprovalKind.Question, canAlways = true, canSession = true, questions = q,
                plan = "the plan", expiresAt = 9_999, by = "handset", partial = false, agent = "scout", change = null,
                autoDeny = true, alwaysRules = listOf("r1"), alwaysScope = "project", why = why,
            ),
            row,
        )
    }

    @Test fun partialFromEventOnly() {
        val row = rows(listOf(approvalEvent("e-3", "ap-3", "Write: notes.md", "refuse"))).single() as Item.Approval
        assertEquals(
            Item.Approval(
                key = "e-3", tool = "Write", detail = "notes.md", reason = "", resolved = Resolution.Denied, approvalId = "ap-3",
                kind = ApprovalKind.Tool, canAlways = false, canSession = false, questions = emptyList(), plan = null,
                expiresAt = null, by = null, partial = true, agent = null, change = null, autoDeny = false,
                alwaysRules = emptyList(), alwaysScope = null, why = null,
            ),
            row,
        )
    }

    @Test fun toolFallbacks() {
        fun tool(summary: String?) = (rows(listOf(approvalEvent("e-4", "ap-4", summary, "grant"))).single() as Item.Approval)
        assertEquals("Tool", tool(null).tool)
        assertEquals("", tool(null).detail)
        assertEquals("Tool", tool("no colon here").tool)
        assertEquals("no colon here", tool("no colon here").detail)
        assertEquals("Tool", tool(" : odd").tool)
        assertEquals(" : odd", tool(" : odd").detail)
        assertEquals("Fetch", tool("Fetch:x").tool)
        assertEquals("Fetch:x", tool("Fetch:x").detail)
    }

    @Test fun blankWaitingToolNameIsUsedAsIs() {
        val blank = waiting("ap-30", toolName = "", summary = "Fetch: x", input = emptyMap())
        val row = rows(listOf(approvalEvent("e-30", "ap-30")), mapOf("ap-30" to blank)).single() as Item.Approval
        assertEquals("", row.tool)
        val spaces = waiting("ap-31", toolName = "  ", summary = "Fetch: y", input = emptyMap())
        val r2 = rows(listOf(approvalEvent("e-31", "ap-31")), mapOf("ap-31" to spaces)).single() as Item.Approval
        assertEquals("  ", r2.tool)
    }

    @Test fun waitingSummaryAndDetail() {
        // blank waiting summary falls back to the event's; command input wins for detail
        val ap = waiting("ap-5", toolName = "Bash", summary = " ", input = mapOf("command" to "rm -rf build"))
        val row = rows(listOf(approvalEvent("e-5", "ap-5", "Bash: other")), mapOf("ap-5" to ap)).single() as Item.Approval
        assertEquals("Bash", row.tool)
        assertEquals("rm -rf build", row.detail)
        val noCommand = waiting("ap-6", toolName = "Read", summary = "Read: /etc/x", input = emptyMap())
        val r2 = rows(listOf(approvalEvent("e-6", "ap-6")), mapOf("ap-6" to noCommand)).single() as Item.Approval
        assertEquals("/etc/x", r2.detail)
        val notPrefixed = waiting("ap-7", toolName = "Read", summary = "look at /etc/y", input = emptyMap())
        assertEquals("look at /etc/y", (rows(listOf(approvalEvent("e-7", "ap-7")), mapOf("ap-7" to notPrefixed)).single() as Item.Approval).detail)
    }

    @Test fun kindsAndAgentLabel() {
        fun row(ap: WApproval) = rows(listOf(approvalEvent("e-8", ap.id)), mapOf(ap.id to ap)).single() as Item.Approval
        assertEquals(ApprovalKind.Plan, row(waiting("ap-8", kind = "proposal")).kind)
        assertEquals(ApprovalKind.Question, row(waiting("ap-8", kind = "inquiry")).kind)
        assertEquals(ApprovalKind.Tool, row(waiting("ap-8", kind = "mystery")).kind)
        assertNull(row(waiting("ap-8")).agent)
        assertEquals("", row(waiting("ap-8", agentId = "ag-1")).agent)
        assertEquals("helper", row(waiting("ap-8", agentId = "ag-1", agentLabel = "helper")).agent)
        assertFalse(row(waiting("ap-8")).partial)
        assertEquals("why not", row(waiting("ap-8", reason = "why not")).reason)
    }

    @Test fun changeFromWaitingApproval() {
        val ap = waiting("ap-9", toolName = "Edit", summary = "Edit: a.kt", input = mapOf("old_string" to "x", "new_string" to "y"))
        val row = rows(listOf(approvalEvent("e-9", "ap-9")), mapOf("ap-9" to ap)).single() as Item.Approval
        assertEquals(listOf(DiffLine('-', "x"), DiffLine('+', "y")), row.change)
        val multi = waiting("ap-10", toolName = "MultiEdit", input = emptyMap(), edits = listOf("a" to "b"))
        assertEquals(listOf(DiffLine('-', "a"), DiffLine('+', "b")), (rows(listOf(approvalEvent("e-10", "ap-10")), mapOf("ap-10" to multi)).single() as Item.Approval).change)
    }

    // closed unseen

    @Test fun closedUnseen() {
        val e = approvalEvent("e-11", "ap-11", "Bash: ls", ts = 10_000)
        fun res(now: Long, settled: Boolean) = (rows(listOf(e), now = now, settled = settled).single() as Item.Approval).resolved
        assertNull(res(14_000, true))
        assertEquals(Resolution.Closed, res(14_001, true))
        assertNull(res(99_000, false))
    }

    @Test fun closedUnseenNotWhenSomethingKnown() {
        val e = approvalEvent("e-12", "ap-12", "Bash: ls", ts = 0)
        val ap = waiting("ap-12")
        assertNull((rows(listOf(e), mapOf("ap-12" to ap), now = 50_000, settled = true).single() as Item.Approval).resolved)
    }

    // order

    @Test fun waitingApprovalsSinkAndKeepOrder() {
        val events = listOf(
            assistant("a-1", "one"), approvalEvent("e-20", "ap-20"), approvalEvent("e-21", "ap-21"),
            assistant("a-2", "two"), approvalEvent("e-22", "ap-22", resolution = "grant"),
        )
        val ap = mapOf("ap-20" to waiting("ap-20", input = mapOf("command" to "x")), "ap-21" to waiting("ap-21", input = mapOf("command" to "y")))
        assertEquals(listOf("a-1", "a-2", "e-22", "e-20", "e-21"), keys(rows(events, ap)))
        val answered = rows(events, ap, answered = mapOf("ap-20" to Resolution.Allowed))
        assertEquals(listOf("a-1", "e-20", "a-2", "e-22", "e-21"), keys(answered))
        val resolvedRows = rows(events, ap, resolved = mapOf("ap-21" to Resolved("refuse", null)))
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
        val last = r[2] as Item.Approval
        assertEquals("ap-31", last.approvalId)
        assertEquals("make seeds", last.detail)
        assertNull(last.resolved)
        assertFalse(last.partial)
    }

    @Test fun otherSessionApprovalStillUsedForItsEvent() {
        val ap = mapOf("ap-34" to waiting("ap-34", session = "other", kind = "proposal"))
        val row = rows(listOf(approvalEvent("e-34", "ap-34")), ap).single() as Item.Approval
        assertEquals(ApprovalKind.Plan, row.kind)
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
        assertEquals(listOf("b-8", "approval-ap-46"), keys(rows(events, mapOf("ap-46" to waiting("ap-46")), resolved = mapOf("ap-46" to Resolved("grant", null)))))
        assertEquals(listOf("b-8", "approval-ap-47"), keys(rows(events, mapOf("ap-47" to waiting("ap-47")), answered = mapOf("ap-47" to Resolution.Denied))))
        assertEquals(listOf("b-8"), keys(rows(events, mapOf("ap-48" to waiting("ap-48", session = "other")))))
    }
}
