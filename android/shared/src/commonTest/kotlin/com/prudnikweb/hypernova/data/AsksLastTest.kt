package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Fork: an approval, question or plan still waiting for an answer is the last thing in the
 * transcript (data/Items.kt), under whatever came after it; answered, it's back in its place.
 */
class AsksLastTest {
    private fun ask(id: String, kind: String = "tool", sessionId: String = "s") = PermitRecord(
        id, sessionId, madeTime = 1L, lapseTime = 600_001L, category = kind, function = "Bash", gist = "Bash: ls",
        toolArgs = mapOf("command" to "ls"), cause = null, canRemember = true, inquiries = emptyList(), proposal = null,
    )

    private fun build(events: List<PostRecord>, approvals: Map<String, PermitRecord>, resolved: Map<String, Decided> = emptyMap()) =
        Posts.assemble(events, approvals, resolved, emptyMap(), "s", "/p", now = 10_000L, settled = true).map { it.rowId }

    private val prompt = PostRecord.Mine("u", 1_000L, "go")
    private val later = PostRecord.Reply("r", 3_000L, "meanwhile", false)
    private val otherTool = PostRecord.Call("t", 4_000L, "tu", "Read", "Read: a.kt", mapOf("file_path" to "/p/a.kt"), "done", "x", null, 5L, null, "/p/a.kt")

    @Test fun aWaitingAskGoesUnderWhatCameAfterIt() {
        val events = listOf(prompt, PostRecord.Permit("e1", 2_000L, "ap1", "Bash: ls", null), later, otherTool)
        assertEquals(listOf("u", "r", "t", "e1"), build(events, mapOf("ap1" to ask("ap1"))))
    }

    @Test fun answeredItIsBackInItsPlace() {
        val events = listOf(prompt, PostRecord.Permit("e1", 2_000L, "ap1", "Bash: ls", null), later)
        assertEquals(listOf("u", "e1", "r"), build(events, emptyMap(), mapOf("ap1" to Decided("allow", "phone"))))
    }

    @Test fun severalWaitingKeepTheirOrderAndOnesStillArrivingComeAfter() {
        val events = listOf(
            prompt, PostRecord.Permit("e1", 2_000L, "ap1", "Bash: ls", null), later,
            PostRecord.Permit("e2", 5_000L, "ap2", "Bash: ls", null), otherTool,
        )
        val approvals = mapOf("ap1" to ask("ap1"), "ap2" to ask("ap2", kind = "question"), "ap3" to ask("ap3"))
        // ap3's event hasn't come yet: it's drawn from the approval alone, at the very end.
        assertEquals(listOf("u", "r", "t", "e1", "e2", "approval-ap3"), build(events, approvals))
    }
}
