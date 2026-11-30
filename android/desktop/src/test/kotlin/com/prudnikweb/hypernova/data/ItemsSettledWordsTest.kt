package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.notice
import com.prudnikweb.hypernova.data.ItemsFixtures.one
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Change 3: a failed tool's status `broke`, and the settled permit's `unclear`, `tty` and `timed_out`. */
class ItemsSettledWordsTest {

    // ---------------------------------------------------------------- tool status

    private fun grep(status: String, output: String? = "line one\nline two") =
        one(tool("g4", "Grep", summary = "Grep: needle", status = status, output = output)) as Post.Call

    private fun bash(status: String, exitCode: Int? = null) =
        one(tool("b4", "Bash", input = mapOf("command" to "make test"), status = status, exitCode = exitCode, output = "boom")) as Post.Shell

    private val diff = PatchRecord("/src/a.txt", 1, 1, listOf(ChunkRecord(1, 1, 1, 1, listOf("-old", "+new"))))

    @Test fun brokeIsAFailedRow() {
        val row = grep("broke")
        assertTrue(row.broke)
        assertFalse(row.inFlight)
        assertEquals("line one\nline two", row.trouble)
    }

    @Test fun brokeErrorTextKeepsThreeLines() {
        assertEquals("a\nb\nc", grep("broke", "…\n a\n\nb\nc\nd ").trouble)
        assertNull(grep("broke", null).trouble)
    }

    @Test fun brokeBashExitCode() {
        assertEquals(1, bash("broke").exitStatus)
        assertEquals(42, bash("broke", 42).exitStatus)
        assertFalse(bash("broke").inFlight)
    }

    @Test fun brokeEditHasNoDiffRow() {
        val row = one(tool("e4", "Edit", diff = diff, status = "broke", output = "no match", path = "/src/a.txt"))
        assertTrue(row is Post.Call)
        assertTrue(row.broke)
        assertEquals("no match", row.trouble)
        assertTrue(one(tool("e4", "Edit", diff = diff, status = "finished", path = "/src/a.txt")) is Post.Patch)
    }

    @Test fun oldErrorIsAnUnknownStatus() {
        val row = grep("error")
        assertFalse(row.broke)
        assertNull(row.trouble)
        assertEquals(grep("mystery"), row)
    }

    @Test fun oldErrorBashIsAnUnknownStatus() {
        assertEquals(0, bash("error").exitStatus)
        assertEquals(7, bash("error", 7).exitStatus)
        assertEquals(bash("mystery"), bash("error"))
    }

    @Test fun oldErrorEditShowsItsDiff() {
        val row = one(tool("e4", "Edit", diff = diff, status = "error", output = "no match", path = "/src/a.txt"))
        assertTrue(row is Post.Patch)
        assertEquals(one(tool("e4", "Edit", diff = diff, status = "mystery", output = "no match", path = "/src/a.txt")), row)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Mood.Broke, (one(notice("n4", tone = "broke")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n4", tone = "error")) as Post.Alert).mood)
    }

    // ---------------------------------------------------------------- settled permits

    private fun settled(kind: String = "call", eventWord: String? = null, server: Decided? = null): Post.Permit {
        val a = approval("q3", kind = kind, toolName = "WebFetch", summary = "WebFetch: x.dev", input = mapOf("url" to "x.dev"))
        val rows = build(
            listOf(approvalEvent("ev3", "q3", summary = "WebFetch: x.dev", resolution = eventWord)),
            approvals = mapOf("q3" to a),
            resolved = if (server != null) mapOf("q3" to server) else emptyMap(),
        )
        return rows.single() as Post.Permit
    }

    @Test fun unclearIsAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, settled(server = Decided("unclear", null)).settled)
        assertEquals(Settlement.RepliedOnComputer, settled("proposal", "grant", Decided("unclear", "handset")).settled)
    }

    @Test fun ttyIsAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, settled(server = Decided("grant", "tty")).settled)
        assertEquals(Settlement.RepliedOnComputer, settled(server = Decided("refuse", "tty")).settled)
        assertEquals(Settlement.RepliedOnComputer, settled(server = Decided("timed_out", "tty")).settled)
        assertEquals("tty", settled(server = Decided("grant", "tty")).actor)
    }

    @Test fun timedOutByIsTimedOut() {
        assertEquals(Settlement.Lapsed, settled(server = Decided("refuse", "timed_out")).settled)
        assertEquals(Settlement.Lapsed, settled("inquiry", server = Decided("grant", "timed_out")).settled)
    }

    @Test fun closedAndElsewhereStillComeFirst() {
        assertEquals(Settlement.Shut, settled(server = Decided("closed", "tty")).settled)
        assertEquals(Settlement.RepliedElsewhere, settled(server = Decided("elsewhere", "timed_out")).settled)
    }

    @Test fun oldUnknownDecisionIsAnUnknownWord() {
        assertEquals(Settlement.Refused, settled(server = Decided("unknown", null)).settled)
        assertEquals(Settlement.KeptDrafting, settled("proposal", server = Decided("unknown", null)).settled)
        assertEquals(settled(server = Decided("mystery", null)), settled(server = Decided("unknown", null)))
    }

    @Test fun oldTerminalByIsAnUnknownWord() {
        assertEquals(Settlement.Granted, settled(server = Decided("grant", "terminal")).settled)
        assertEquals(Settlement.Lapsed, settled(server = Decided("timed_out", "terminal")).settled)
        assertEquals(Settlement.Refused, settled(server = Decided("refuse", "terminal")).settled)
    }

    @Test fun oldTimeoutByIsAnUnknownWord() {
        assertEquals(Settlement.Refused, settled(server = Decided("refuse", "timeout")).settled)
        assertEquals(Settlement.Granted, settled(server = Decided("grant", "timeout")).settled)
        assertEquals(Settlement.Replied, settled("inquiry", server = Decided("grant", "timeout")).settled)
    }

    @Test fun eventResolutionWordsStay() {
        assertEquals(Settlement.RepliedOnComputer, settled(eventWord = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, settled(eventWord = "unknown").settled)
        assertEquals(Settlement.Lapsed, settled(eventWord = "timed_out").settled)
    }

    @Test fun settledWordsInTheEventAreUnknown() {
        assertEquals(Settlement.Refused, settled(eventWord = "unclear").settled)
        assertEquals(Settlement.Refused, settled(eventWord = "terminal").settled)
        assertEquals(Settlement.KeptDrafting, settled("proposal", "unclear").settled)
    }

    @Test fun settledDecisionOverridesTheEventsOldWord() {
        assertEquals(Settlement.Granted, settled(eventWord = "unknown", server = Decided("grant", null)).settled)
        assertEquals(Settlement.Refused, settled(eventWord = "tty", server = Decided("unknown", "terminal")).settled)
    }
}
