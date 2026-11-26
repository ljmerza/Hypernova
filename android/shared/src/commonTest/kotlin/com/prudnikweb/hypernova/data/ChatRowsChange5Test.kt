package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

// Change 5: `Event.status` error -> broke; `approval.resolved` decision unknown -> unclear, by terminal -> tty,
// by timeout -> timed_out. An approval event's own resolution words are unchanged.
class ChatRowsChange5Test {

    private fun single(e: WEvent): Item = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Item.Approval {
        val res = if (decision != null || by != null) mapOf("ap-5" to Resolved(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-5", "ap-5", "Bash: rm -r compost", event)), mapOf("ap-5" to waiting("ap-5", kind = kind)), res)
            .single() as Item.Approval
    }

    @Test fun toolStatusBrokeIsAFailedRow() {
        val read = single(tool("c5-1", "WebFetch", status = "broke", output = "\n\n  host unreachable: moth.example\n  ")) as Item.Tool
        assertTrue(read.failed)
        assertFalse(read.running)
        assertEquals("host unreachable: moth.example", read.error)
    }

    @Test fun bashStatusBrokeFails() {
        val t = single(tool("c5-2", "Bash", status = "broke", input = mapOf("command" to "gzip -d ferns.gz"))) as Item.Terminal
        assertEquals(1, t.exitCode)
        assertFalse(t.running)
        assertFalse(t.stopped)
        assertEquals(2, (single(tool("c5-3", "Bash", status = "broke", exitCode = 2)) as Item.Terminal).exitCode)
    }

    @Test fun failedEditWithBrokeHasNoDiffRow() {
        val d = WDiff("/srv/pond/frogs.md", 1, 1, listOf(WHunk(3, 1, 3, 1, listOf("-croak", "+ribbit"))))
        val r = single(tool("c5-4", "MultiEdit", status = "broke", diff = d, output = "file changed on disk"))
        assertTrue(r is Item.Tool)
        assertTrue((r as Item.Tool).failed)
        assertEquals("file changed on disk", r.error)
    }

    @Test fun toolStatusErrorIsAnUnknownStatusNow() {
        val read = single(tool("c5-5", "WebFetch", status = "error", output = "fine really")) as Item.Tool
        assertFalse(read.failed)
        assertFalse(read.running)
        assertNull(read.error)
        assertEquals(0, (single(tool("c5-6", "Bash", status = "error")) as Item.Terminal).exitCode)
        val d = WDiff("/srv/pond/frogs.md", 1, 0, listOf(WHunk(1, 0, 1, 1, listOf("+ribbit"))))
        assertTrue(single(tool("c5-7", "Write", status = "error", diff = d)) is Item.Diff)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Tone.Error, (single(notice("c5-8", "kiln overheated", "broke")) as Item.Notice).tone)
        assertEquals(Tone.Info, (single(notice("c5-9", "kiln overheated", "error")) as Item.Notice).tone)
    }

    @Test fun settledUnclearOrTtyIsAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unclear").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unclear", kind = "proposal").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(by = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "grant", by = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "refuse", by = "tty", kind = "inquiry").resolved)
        assertEquals("tty", card(decision = "grant", by = "tty").by)
    }

    @Test fun settledUnknownAndTerminalByAreUnknownWordsNow() {
        assertEquals(Resolution.Denied, card(decision = "unknown").resolved)
        assertEquals(Resolution.KeptPlanning, card(decision = "unknown", kind = "proposal").resolved)
        assertEquals(Resolution.Denied, card(by = "terminal").resolved)
        assertEquals(Resolution.Allowed, card(decision = "grant", by = "terminal").resolved)
        assertEquals(Resolution.Answered, card(decision = "grant", by = "terminal", kind = "inquiry").resolved)
    }

    @Test fun settledByTimedOutTimedOut() {
        assertEquals(Resolution.TimedOut, card(by = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(decision = "refuse", by = "timed_out").resolved)
        assertEquals(Resolution.TimedOut, card(decision = "grant", by = "timed_out", kind = "proposal").resolved)
        assertEquals(Resolution.Denied, card(by = "timeout").resolved)
        assertEquals(Resolution.AllowedAlways, card(decision = "remember", by = "timeout").resolved)
    }

    @Test fun eventResolutionWordsAreTheirOwn() {
        assertEquals(Resolution.AnsweredOnMac, card(event = "tty").resolved)
        assertEquals(Resolution.TimedOut, card(event = "timed_out").resolved)
        assertEquals(Resolution.Denied, card(event = "terminal").resolved)
        assertEquals(Resolution.Denied, card(event = "timeout").resolved)
        // the settled permit's word still wins over the event's
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unclear", event = "grant").resolved)
        assertEquals(Resolution.Denied, card(decision = "unknown", event = "tty").resolved)
    }
}
