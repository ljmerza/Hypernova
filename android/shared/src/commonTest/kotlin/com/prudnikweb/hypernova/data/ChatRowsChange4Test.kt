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

    private fun single(e: WEvent): Item = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Item.Approval {
        val res = if (decision != null || by != null) mapOf("ap-9" to Resolved(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-9", "ap-9", "Bash: du -sh attic", event)), mapOf("ap-9" to waiting("ap-9", kind = kind)), res)
            .single() as Item.Approval
    }

    @Test fun toolStatusBrokeIsAFailedRow() {
        val read = single(tool("c4-1", "Grep", status = "broke", output = "\n  no such folder: lanterns\n")) as Item.Tool
        assertTrue(read.failed)
        assertFalse(read.running)
        assertEquals("no such folder: lanterns", read.error)
    }

    @Test fun bashStatusBrokeFailsWithExitCodeOne() {
        val t = single(tool("c4-2", "Bash", status = "broke", input = mapOf("command" to "tar xf kites.tgz"))) as Item.Terminal
        assertEquals(1, t.exitCode)
        assertFalse(t.running)
        assertFalse(t.stopped)
        assertEquals(9, (single(tool("c4-3", "Bash", status = "broke", exitCode = 9)) as Item.Terminal).exitCode)
    }

    @Test fun failedEditWithDiffIsAToolRow() {
        val d = WDiff("/tmp/owl.txt", 1, 1, listOf(WHunk(1, 1, 1, 1, listOf("-hoot", "+screech"))))
        val r = single(tool("c4-4", "Edit", status = "broke", diff = d, output = "old_string not found"))
        assertTrue(r is Item.Tool)
        assertTrue((r as Item.Tool).failed)
        assertEquals("old_string not found", r.error)
    }

    @Test fun toolStatusErrorIsAnUnknownStatus() {
        val read = single(tool("c4-5", "Grep", status = "error", output = "nope")) as Item.Tool
        assertFalse(read.failed)
        assertFalse(read.running)
        assertNull(read.error)
        assertEquals(0, (single(tool("c4-6", "Bash", status = "error")) as Item.Terminal).exitCode)
        val d = WDiff("/tmp/owl.txt", 1, 0, listOf(WHunk(1, 0, 1, 1, listOf("+hoot"))))
        assertTrue(single(tool("c4-7", "Edit", status = "error", diff = d)) is Item.Diff)
    }

    @Test fun noticeToneBroke() {
        assertEquals(Tone.Error, (single(notice("c4-8", "disk is full", "broke")) as Item.Notice).tone)
        assertEquals(Tone.Info, (single(notice("c4-9", "disk is full", "error")) as Item.Notice).tone)
        assertEquals(Tone.Warn, (single(notice("c4-10", "disk is nearly full", "alert")) as Item.Notice).tone)
    }

    @Test fun answeredInTheTerminal() {
        assertEquals(Resolution.AnsweredOnMac, card(event = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "terminal").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unclear").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(by = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "grant", by = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "refuse", by = "tty", kind = "proposal").resolved)
    }

    @Test fun eventTerminalAndOldSettledWordsAreUnknownWords() {
        assertNotEquals(Resolution.AnsweredOnMac, card(event = "terminal").resolved)
        assertEquals(Resolution.Denied, card(event = "terminal").resolved)
        assertEquals(Resolution.Denied, card(event = "unclear").resolved)
        assertEquals(Resolution.Denied, card(decision = "tty").resolved)
        assertEquals(Resolution.Denied, card(decision = "unknown").resolved)
        assertEquals(Resolution.Denied, card(by = "terminal").resolved)
        assertEquals(Resolution.Allowed, card(decision = "grant", by = "terminal").resolved)
        assertEquals(Resolution.KeptPlanning, card(decision = "unknown", kind = "proposal").resolved)
    }

    @Test fun timedOut() {
        assertEquals(Resolution.TimedOut, card(event = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(by = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(decision = "refuse", by = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(decision = "grant", by = "timed_out", kind = "inquiry").resolved)
        // the old event word and the old `by` word (Change 5) are unknown now
        assertEquals(Resolution.Denied, card(event = "timeout").resolved)
        assertEquals(Resolution.Denied, card(by = "timeout").resolved)
    }
}
