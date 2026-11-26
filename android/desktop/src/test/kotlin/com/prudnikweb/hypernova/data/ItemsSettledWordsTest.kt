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
        one(tool("g4", "Grep", summary = "Grep: needle", status = status, output = output)) as Item.Tool

    private fun bash(status: String, exitCode: Int? = null) =
        one(tool("b4", "Bash", input = mapOf("command" to "make test"), status = status, exitCode = exitCode, output = "boom")) as Item.Terminal

    private val diff = WDiff("/src/a.txt", 1, 1, listOf(WHunk(1, 1, 1, 1, listOf("-old", "+new"))))

    @Test fun brokeIsAFailedRow() {
        val row = grep("broke")
        assertTrue(row.failed)
        assertFalse(row.running)
        assertEquals("line one\nline two", row.error)
    }

    @Test fun brokeErrorTextKeepsThreeLines() {
        assertEquals("a\nb\nc", grep("broke", "…\n a\n\nb\nc\nd ").error)
        assertNull(grep("broke", null).error)
    }

    @Test fun brokeBashExitCode() {
        assertEquals(1, bash("broke").exitCode)
        assertEquals(42, bash("broke", 42).exitCode)
        assertFalse(bash("broke").running)
    }

    @Test fun brokeEditHasNoDiffRow() {
        val row = one(tool("e4", "Edit", diff = diff, status = "broke", output = "no match", path = "/src/a.txt"))
        assertTrue(row is Item.Tool)
        assertTrue(row.failed)
        assertEquals("no match", row.error)
        assertTrue(one(tool("e4", "Edit", diff = diff, status = "finished", path = "/src/a.txt")) is Item.Diff)
    }

    @Test fun oldErrorIsAnUnknownStatus() {
        val row = grep("error")
        assertFalse(row.failed)
        assertNull(row.error)
        assertEquals(grep("mystery"), row)
    }

    @Test fun oldErrorBashIsAnUnknownStatus() {
        assertEquals(0, bash("error").exitCode)
        assertEquals(7, bash("error", 7).exitCode)
        assertEquals(bash("mystery"), bash("error"))
    }

    @Test fun oldErrorEditShowsItsDiff() {
        val row = one(tool("e4", "Edit", diff = diff, status = "error", output = "no match", path = "/src/a.txt"))
        assertTrue(row is Item.Diff)
        assertEquals(one(tool("e4", "Edit", diff = diff, status = "mystery", output = "no match", path = "/src/a.txt")), row)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Tone.Error, (one(notice("n4", tone = "broke")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n4", tone = "error")) as Item.Notice).tone)
    }

    // ---------------------------------------------------------------- settled permits

    private fun settled(kind: String = "call", eventWord: String? = null, server: Resolved? = null): Item.Approval {
        val a = approval("q3", kind = kind, toolName = "WebFetch", summary = "WebFetch: x.dev", input = mapOf("url" to "x.dev"))
        val rows = build(
            listOf(approvalEvent("ev3", "q3", summary = "WebFetch: x.dev", resolution = eventWord)),
            approvals = mapOf("q3" to a),
            resolved = if (server != null) mapOf("q3" to server) else emptyMap(),
        )
        return rows.single() as Item.Approval
    }

    @Test fun unclearIsAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, settled(server = Resolved("unclear", null)).resolved)
        assertEquals(Resolution.AnsweredOnMac, settled("proposal", "grant", Resolved("unclear", "handset")).resolved)
    }

    @Test fun ttyIsAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, settled(server = Resolved("grant", "tty")).resolved)
        assertEquals(Resolution.AnsweredOnMac, settled(server = Resolved("refuse", "tty")).resolved)
        assertEquals(Resolution.AnsweredOnMac, settled(server = Resolved("timed_out", "tty")).resolved)
        assertEquals("tty", settled(server = Resolved("grant", "tty")).by)
    }

    @Test fun timedOutByIsTimedOut() {
        assertEquals(Resolution.TimedOut, settled(server = Resolved("refuse", "timed_out")).resolved)
        assertEquals(Resolution.TimedOut, settled("inquiry", server = Resolved("grant", "timed_out")).resolved)
    }

    @Test fun closedAndElsewhereStillComeFirst() {
        assertEquals(Resolution.Closed, settled(server = Resolved("closed", "tty")).resolved)
        assertEquals(Resolution.AnsweredElsewhere, settled(server = Resolved("elsewhere", "timed_out")).resolved)
    }

    @Test fun oldUnknownDecisionIsAnUnknownWord() {
        assertEquals(Resolution.Denied, settled(server = Resolved("unknown", null)).resolved)
        assertEquals(Resolution.KeptPlanning, settled("proposal", server = Resolved("unknown", null)).resolved)
        assertEquals(settled(server = Resolved("mystery", null)), settled(server = Resolved("unknown", null)))
    }

    @Test fun oldTerminalByIsAnUnknownWord() {
        assertEquals(Resolution.Allowed, settled(server = Resolved("grant", "terminal")).resolved)
        assertEquals(Resolution.TimedOut, settled(server = Resolved("timed_out", "terminal")).resolved)
        assertEquals(Resolution.Denied, settled(server = Resolved("refuse", "terminal")).resolved)
    }

    @Test fun oldTimeoutByIsAnUnknownWord() {
        assertEquals(Resolution.Denied, settled(server = Resolved("refuse", "timeout")).resolved)
        assertEquals(Resolution.Allowed, settled(server = Resolved("grant", "timeout")).resolved)
        assertEquals(Resolution.Answered, settled("inquiry", server = Resolved("grant", "timeout")).resolved)
    }

    @Test fun eventResolutionWordsStay() {
        assertEquals(Resolution.AnsweredOnMac, settled(eventWord = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, settled(eventWord = "unknown").resolved)
        assertEquals(Resolution.TimedOut, settled(eventWord = "timed_out").resolved)
    }

    @Test fun settledWordsInTheEventAreUnknown() {
        assertEquals(Resolution.Denied, settled(eventWord = "unclear").resolved)
        assertEquals(Resolution.Denied, settled(eventWord = "terminal").resolved)
        assertEquals(Resolution.KeptPlanning, settled("proposal", "unclear").resolved)
    }

    @Test fun settledDecisionOverridesTheEventsOldWord() {
        assertEquals(Resolution.Allowed, settled(eventWord = "unknown", server = Resolved("grant", null)).resolved)
        assertEquals(Resolution.Denied, settled(eventWord = "tty", server = Resolved("unknown", "terminal")).resolved)
    }
}
