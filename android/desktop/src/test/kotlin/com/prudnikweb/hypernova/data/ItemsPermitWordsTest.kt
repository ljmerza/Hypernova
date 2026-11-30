package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import kotlin.test.Test
import kotlin.test.assertEquals

/** Change 2: a waiting permit's kind (`inquiry`, `proposal`, `call`) and the `remember` decision. */
class ItemsPermitWordsTest {
    private fun row(kind: String, eventWord: String? = null, server: Decided? = null, waiting: Boolean = false): Post.Permit {
        val a = approval("k7", kind = kind, toolName = "Grep", summary = "Grep: TODO", input = mapOf("pattern" to "TODO"))
        val rows = build(
            if (waiting) emptyList() else listOf(approvalEvent("ev9", "k7", summary = "Grep: TODO", resolution = eventWord)),
            approvals = mapOf("k7" to a),
            resolved = if (server != null) mapOf("k7" to server) else emptyMap(),
        )
        return rows.single() as Post.Permit
    }

    // ---------------------------------------------------------------- kinds

    @Test fun newKinds() {
        assertEquals(PermitKind.Inquiry, row("inquiry").category)
        assertEquals(PermitKind.Proposal, row("proposal").category)
        assertEquals(PermitKind.Call, row("call").category)
        assertEquals(PermitKind.Inquiry, row("inquiry", waiting = true).category)
        assertEquals(PermitKind.Proposal, row("proposal", waiting = true).category)
    }

    @Test fun newKindsDecideHowAGrantShows() {
        assertEquals(Settlement.Replied, row("inquiry", "grant").settled)
        assertEquals(Settlement.WentAhead, row("proposal", "grant").settled)
        assertEquals(Settlement.KeptDrafting, row("proposal", "refuse").settled)
        assertEquals(Settlement.Granted, row("call", "grant").settled)
    }

    @Test fun oldQuestionKindIsAnUnknownKind() {
        assertEquals(PermitKind.Call, row("question").category)
        assertEquals(Settlement.Granted, row("question", "grant").settled)
        assertEquals(row("mystery", "grant"), row("question", "grant"))
        assertEquals(row("mystery", waiting = true), row("question", waiting = true))
    }

    @Test fun oldPlanKindIsAnUnknownKind() {
        assertEquals(PermitKind.Call, row("plan").category)
        assertEquals(Settlement.Granted, row("plan", "grant").settled)
        assertEquals(Settlement.Refused, row("plan", "refuse").settled)
        assertEquals(row("mystery", "refuse"), row("plan", "refuse"))
        assertEquals(row("mystery", waiting = true), row("plan", waiting = true))
    }

    @Test fun oldToolKindIsUnknownButStillATool() {
        assertEquals(row("mystery", "grant"), row("tool", "grant"))
        assertEquals(row("call", "grant"), row("tool", "grant"))
    }

    // ---------------------------------------------------------------- remember

    @Test fun rememberFromTheEvent() {
        assertEquals(Settlement.Remembered, row("call", "remember").settled)
        assertEquals(Settlement.Replied, row("inquiry", "remember").settled)
        assertEquals(Settlement.WentAhead, row("proposal", "remember").settled)
    }

    @Test fun rememberFromTheServer() {
        assertEquals(Settlement.Remembered, row("call", server = Decided("remember", "handset")).settled)
        assertEquals(Settlement.Remembered, row("call", "refuse", Decided("remember", null)).settled)
        assertEquals(Settlement.Replied, row("inquiry", server = Decided("remember", null)).settled)
        assertEquals(Settlement.WentAhead, row("proposal", server = Decided("remember", null)).settled)
    }

    @Test fun oldAlwaysIsAnUnknownDecision() {
        assertEquals(Settlement.Refused, row("call", "always").settled)
        assertEquals(Settlement.Refused, row("inquiry", "always").settled)
        assertEquals(Settlement.KeptDrafting, row("proposal", "always").settled)
        for (kind in listOf("call", "inquiry", "proposal")) {
            assertEquals(row(kind, "mystery"), row(kind, "always"), kind)
        }
    }

    @Test fun oldAlwaysFromTheServerIsAnUnknownDecision() {
        assertEquals(Settlement.Refused, row("call", "grant", Decided("always", null)).settled)
        assertEquals(row("call", server = Decided("mystery", null)), row("call", server = Decided("always", null)))
    }

    @Test fun oldWordsTogetherAreUnknownTogether() {
        assertEquals(Settlement.Refused, row("plan", "always").settled)
        assertEquals(Settlement.Refused, row("question", "always").settled)
    }
}
