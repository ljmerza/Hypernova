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

    private fun single(e: PostRecord): Post = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Post.Permit {
        val res = if (decision != null || by != null) mapOf("ap-5" to Decided(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-5", "ap-5", "Bash: rm -r compost", event)), mapOf("ap-5" to waiting("ap-5", kind = kind)), res)
            .single() as Post.Permit
    }

    @Test fun toolStatusBrokeIsAFailedRow() {
        val read = single(tool("c5-1", "WebFetch", status = "broke", output = "\n\n  host unreachable: moth.example\n  ")) as Post.Call
        assertTrue(read.broke)
        assertFalse(read.inFlight)
        assertEquals("host unreachable: moth.example", read.trouble)
    }

    @Test fun bashStatusBrokeFails() {
        val t = single(tool("c5-2", "Bash", status = "broke", input = mapOf("command" to "gzip -d ferns.gz"))) as Post.Shell
        assertEquals(1, t.exitStatus)
        assertFalse(t.inFlight)
        assertFalse(t.halted)
        assertEquals(2, (single(tool("c5-3", "Bash", status = "broke", exitCode = 2)) as Post.Shell).exitStatus)
    }

    @Test fun failedEditWithBrokeHasNoDiffRow() {
        val d = PatchRecord("/srv/pond/frogs.md", 1, 1, listOf(ChunkRecord(3, 1, 3, 1, listOf("-croak", "+ribbit"))))
        val r = single(tool("c5-4", "MultiEdit", status = "broke", diff = d, output = "file changed on disk"))
        assertTrue(r is Post.Call)
        assertTrue((r as Post.Call).broke)
        assertEquals("file changed on disk", r.trouble)
    }

    @Test fun toolStatusErrorIsAnUnknownStatusNow() {
        val read = single(tool("c5-5", "WebFetch", status = "error", output = "fine really")) as Post.Call
        assertFalse(read.broke)
        assertFalse(read.inFlight)
        assertNull(read.trouble)
        assertEquals(0, (single(tool("c5-6", "Bash", status = "error")) as Post.Shell).exitStatus)
        val d = PatchRecord("/srv/pond/frogs.md", 1, 0, listOf(ChunkRecord(1, 0, 1, 1, listOf("+ribbit"))))
        assertTrue(single(tool("c5-7", "Write", status = "error", diff = d)) is Post.Patch)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Mood.Broke, (single(notice("c5-8", "kiln overheated", "broke")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (single(notice("c5-9", "kiln overheated", "error")) as Post.Alert).mood)
    }

    @Test fun settledUnclearOrTtyIsAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear", kind = "proposal").settled)
        assertEquals(Settlement.RepliedOnComputer, card(by = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "grant", by = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "refuse", by = "tty", kind = "inquiry").settled)
        assertEquals("tty", card(decision = "grant", by = "tty").actor)
    }

    @Test fun settledUnknownAndTerminalByAreUnknownWordsNow() {
        assertEquals(Settlement.Refused, card(decision = "unknown").settled)
        assertEquals(Settlement.KeptDrafting, card(decision = "unknown", kind = "proposal").settled)
        assertEquals(Settlement.Refused, card(by = "terminal").settled)
        assertEquals(Settlement.Granted, card(decision = "grant", by = "terminal").settled)
        assertEquals(Settlement.Replied, card(decision = "grant", by = "terminal", kind = "inquiry").settled)
    }

    @Test fun settledByTimedOutTimedOut() {
        assertEquals(Settlement.Lapsed, card(by = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(decision = "refuse", by = "timed_out").settled)
        assertEquals(Settlement.Lapsed, card(decision = "grant", by = "timed_out", kind = "proposal").settled)
        assertEquals(Settlement.Refused, card(by = "timeout").settled)
        assertEquals(Settlement.Remembered, card(decision = "remember", by = "timeout").settled)
    }

    @Test fun eventResolutionWordsAreTheirOwn() {
        assertEquals(Settlement.RepliedOnComputer, card(event = "tty").settled)
        assertEquals(Settlement.Lapsed, card(event = "timed_out").settled)
        assertEquals(Settlement.Refused, card(event = "terminal").settled)
        assertEquals(Settlement.Refused, card(event = "timeout").settled)
        // the settled permit's word still wins over the event's
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear", event = "grant").settled)
        assertEquals(Settlement.Refused, card(decision = "unknown", event = "tty").settled)
    }
}
