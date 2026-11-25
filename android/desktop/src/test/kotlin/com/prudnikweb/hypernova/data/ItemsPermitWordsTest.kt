package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import kotlin.test.Test
import kotlin.test.assertEquals

/** Change 2: a waiting permit's kind (`inquiry`, `proposal`, `call`) and the `remember` decision. */
class ItemsPermitWordsTest {
    private fun row(kind: String, eventWord: String? = null, server: Resolved? = null, waiting: Boolean = false): Item.Approval {
        val a = approval("k7", kind = kind, toolName = "Grep", summary = "Grep: TODO", input = mapOf("pattern" to "TODO"))
        val rows = build(
            if (waiting) emptyList() else listOf(approvalEvent("ev9", "k7", summary = "Grep: TODO", resolution = eventWord)),
            approvals = mapOf("k7" to a),
            resolved = if (server != null) mapOf("k7" to server) else emptyMap(),
        )
        return rows.single() as Item.Approval
    }

    // ---------------------------------------------------------------- kinds

    @Test fun newKinds() {
        assertEquals(ApprovalKind.Question, row("inquiry").kind)
        assertEquals(ApprovalKind.Plan, row("proposal").kind)
        assertEquals(ApprovalKind.Tool, row("call").kind)
        assertEquals(ApprovalKind.Question, row("inquiry", waiting = true).kind)
        assertEquals(ApprovalKind.Plan, row("proposal", waiting = true).kind)
    }

    @Test fun newKindsDecideHowAGrantShows() {
        assertEquals(Resolution.Answered, row("inquiry", "grant").resolved)
        assertEquals(Resolution.PlanApproved, row("proposal", "grant").resolved)
        assertEquals(Resolution.KeptPlanning, row("proposal", "refuse").resolved)
        assertEquals(Resolution.Allowed, row("call", "grant").resolved)
    }

    @Test fun oldQuestionKindIsAnUnknownKind() {
        assertEquals(ApprovalKind.Tool, row("question").kind)
        assertEquals(Resolution.Allowed, row("question", "grant").resolved)
        assertEquals(row("mystery", "grant"), row("question", "grant"))
        assertEquals(row("mystery", waiting = true), row("question", waiting = true))
    }

    @Test fun oldPlanKindIsAnUnknownKind() {
        assertEquals(ApprovalKind.Tool, row("plan").kind)
        assertEquals(Resolution.Allowed, row("plan", "grant").resolved)
        assertEquals(Resolution.Denied, row("plan", "refuse").resolved)
        assertEquals(row("mystery", "refuse"), row("plan", "refuse"))
        assertEquals(row("mystery", waiting = true), row("plan", waiting = true))
    }

    @Test fun oldToolKindIsUnknownButStillATool() {
        assertEquals(row("mystery", "grant"), row("tool", "grant"))
        assertEquals(row("call", "grant"), row("tool", "grant"))
    }

    // ---------------------------------------------------------------- remember

    @Test fun rememberFromTheEvent() {
        assertEquals(Resolution.AllowedAlways, row("call", "remember").resolved)
        assertEquals(Resolution.Answered, row("inquiry", "remember").resolved)
        assertEquals(Resolution.PlanApproved, row("proposal", "remember").resolved)
    }

    @Test fun rememberFromTheServer() {
        assertEquals(Resolution.AllowedAlways, row("call", server = Resolved("remember", "handset")).resolved)
        assertEquals(Resolution.AllowedAlways, row("call", "refuse", Resolved("remember", null)).resolved)
        assertEquals(Resolution.Answered, row("inquiry", server = Resolved("remember", null)).resolved)
        assertEquals(Resolution.PlanApproved, row("proposal", server = Resolved("remember", null)).resolved)
    }

    @Test fun oldAlwaysIsAnUnknownDecision() {
        assertEquals(Resolution.Denied, row("call", "always").resolved)
        assertEquals(Resolution.Denied, row("inquiry", "always").resolved)
        assertEquals(Resolution.KeptPlanning, row("proposal", "always").resolved)
        for (kind in listOf("call", "inquiry", "proposal")) {
            assertEquals(row(kind, "mystery"), row(kind, "always"), kind)
        }
    }

    @Test fun oldAlwaysFromTheServerIsAnUnknownDecision() {
        assertEquals(Resolution.Denied, row("call", "grant", Resolved("always", null)).resolved)
        assertEquals(row("call", server = Resolved("mystery", null)), row("call", server = Resolved("always", null)))
    }

    @Test fun oldWordsTogetherAreUnknownTogether() {
        assertEquals(Resolution.Denied, row("plan", "always").resolved)
        assertEquals(Resolution.Denied, row("question", "always").resolved)
    }
}
