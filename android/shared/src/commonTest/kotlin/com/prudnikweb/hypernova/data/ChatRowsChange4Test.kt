package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

// Change 4: words the server still sends in their old form, because no mapping row renames them in that field.
class ChatRowsChange4Test {

    private fun single(e: PostRecord): Post = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Post.Permit {
        val res = if (decision != null || by != null) mapOf("ap-9" to Decided(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-9", "ap-9", "Bash: du -sh attic", event)), mapOf("ap-9" to waiting("ap-9", kind = kind)), res)
            .single() as Post.Permit
    }

    @Test fun toolStatusBrokeIsAFailedRow() {
        val read = single(tool("c4-1", "Grep", status = "broke", output = "\n  no such folder: lanterns\n")) as Post.Call
        assertTrue(read.broke)
        assertFalse(read.inFlight)
        assertEquals("no such folder: lanterns", read.trouble)
    }

    @Test fun bashStatusBrokeFailsWithExitCodeOne() {
        val t = single(tool("c4-2", "Bash", status = "broke", input = mapOf("command" to "tar xf kites.tgz"))) as Post.Shell
        assertEquals(1, t.exitStatus)
        assertFalse(t.inFlight)
        assertFalse(t.halted)
        assertEquals(9, (single(tool("c4-3", "Bash", status = "broke", exitCode = 9)) as Post.Shell).exitStatus)
    }

    @Test fun failedEditWithDiffIsAToolRow() {
        val d = PatchRecord("/tmp/owl.txt", 1, 1, listOf(ChunkRecord(1, 1, 1, 1, listOf("-hoot", "+screech"))))
        val r = single(tool("c4-4", "Edit", status = "broke", diff = d, output = "old_string not found"))
        assertTrue(r is Post.Call)
        assertTrue((r as Post.Call).broke)
        assertEquals("old_string not found", r.trouble)
    }

    @Test fun toolStatusErrorIsAnUnknownStatus() {
        val read = single(tool("c4-5", "Grep", status = "error", output = "nope")) as Post.Call
        assertFalse(read.broke)
        assertFalse(read.inFlight)
        assertNull(read.trouble)
        assertEquals(0, (single(tool("c4-6", "Bash", status = "error")) as Post.Shell).exitStatus)
        val d = PatchRecord("/tmp/owl.txt", 1, 0, listOf(ChunkRecord(1, 0, 1, 1, listOf("+hoot"))))
        assertTrue(single(tool("c4-7", "Edit", status = "error", diff = d)) is Post.Patch)
    }

    @Test fun noticeToneBroke() {
        assertEquals(Mood.Broke, (single(notice("c4-8", "disk is full", "broke")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (single(notice("c4-9", "disk is full", "error")) as Post.Alert).mood)
        assertEquals(Mood.Alert, (single(notice("c4-10", "disk is nearly full", "alert")) as Post.Alert).mood)
    }

    @Test fun answeredInTheTerminal() {
        assertEquals(Settlement.RepliedOnComputer, card(event = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "terminal").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear").settled)
        assertEquals(Settlement.RepliedOnComputer, card(by = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "grant", by = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "refuse", by = "tty", kind = "proposal").settled)
    }

    @Test fun eventTerminalAndOldSettledWordsAreUnknownWords() {
        assertNotEquals(Settlement.RepliedOnComputer, card(event = "terminal").settled)
        assertEquals(Settlement.Refused, card(event = "terminal").settled)
        assertEquals(Settlement.Refused, card(event = "unclear").settled)
        assertEquals(Settlement.Refused, card(decision = "tty").settled)
        assertEquals(Settlement.Refused, card(decision = "unknown").settled)
        assertEquals(Settlement.Refused, card(by = "terminal").settled)
        assertEquals(Settlement.Granted, card(decision = "grant", by = "terminal").settled)
        assertEquals(Settlement.KeptDrafting, card(decision = "unknown", kind = "proposal").settled)
    }

    @Test fun timedOut() {
        assertEquals(Settlement.Lapsed, card(event = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(by = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(decision = "refuse", by = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(decision = "grant", by = "timed_out", kind = "inquiry").settled)
        // the old event word and the old `by` word (Change 5) are unknown now
        assertEquals(Settlement.Refused, card(event = "timeout").settled)
        assertEquals(Settlement.Refused, card(by = "timeout").settled)
    }
}
