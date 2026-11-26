package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.assistant
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.notice
import com.prudnikweb.hypernova.data.ItemsFixtures.one
import com.prudnikweb.hypernova.data.ItemsFixtures.user
import kotlin.test.Test
import kotlin.test.assertEquals

/** Change 4: the approval event's resolution `tty` (was `terminal`) and the error tone `broke` (was `error`). */
class ItemsWireLastTest {

    // ---------------------------------------------------------------- the event's resolution

    private fun answered(kind: String = "call", eventWord: String?, server: Resolved? = null): Item.Approval {
        val a = approval("p4", kind = kind, toolName = "Bash", summary = "Bash: rm -rf build", input = mapOf("command" to "rm -rf build"))
        val rows = build(
            listOf(approvalEvent("ev4", "p4", summary = "Bash: rm -rf build", resolution = eventWord)),
            approvals = mapOf("p4" to a),
            resolved = if (server != null) mapOf("p4" to server) else emptyMap(),
        )
        return rows.single() as Item.Approval
    }

    private fun bare(eventWord: String?) =
        build(listOf(approvalEvent("ev5", "gone", summary = "Read: notes.md", resolution = eventWord))).single() as Item.Approval

    @Test fun ttyEventIsAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, answered(eventWord = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, answered("inquiry", "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, answered("proposal", "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, bare("tty").resolved)
    }

    @Test fun oldTerminalEventIsAnUnknownWord() {
        assertEquals(Resolution.Denied, answered(eventWord = "terminal").resolved)
        assertEquals(Resolution.KeptPlanning, answered("proposal", "terminal").resolved)
        assertEquals(Resolution.Denied, bare("terminal").resolved)
        assertEquals(answered(eventWord = "mystery"), answered(eventWord = "terminal"))
    }

    @Test fun eventUnknownStillAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, answered(eventWord = "unknown").resolved)
    }

    @Test fun settledPermitOverridesTheEventsTty() {
        assertEquals(Resolution.Allowed, answered(eventWord = "tty", server = Resolved("grant", null)).resolved)
        assertEquals(Resolution.TimedOut, answered(eventWord = "tty", server = Resolved("timed_out", "handset")).resolved)
    }

    @Test fun settledTerminalDecisionUnchanged() {
        assertEquals(Resolution.AnsweredOnMac, answered(eventWord = null, server = Resolved("terminal", null)).resolved)
    }

    // ---------------------------------------------------------------- the error tone

    @Test fun brokeNoticeIsTheErrorTone() {
        assertEquals(Item.Notice("n5", "disk full", Tone.Error), one(notice("n5", "disk full", "broke")))
        assertEquals(Item.Notice("n6", "x", Tone.Error, null, "credit_out"), one(notice("n6", "x", "broke", blocker = "credit_out")))
    }

    @Test fun oldErrorToneIsThePlainTone() {
        assertEquals(Item.Notice("n7", "disk full", Tone.Info), one(notice("n7", "disk full", "error")))
        assertEquals(one(notice("n7", "disk full", "mystery")), one(notice("n7", "disk full", "error")))
    }

    @Test fun otherTonesUnchanged() {
        assertEquals(Tone.Warn, (one(notice("n8", tone = "alert")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n8", tone = "plain")) as Item.Notice).tone)
    }

    @Test fun commandOutputKeepsTheBrokeTone() {
        val rows = build(
            listOf(
                user("u4", text = "/compact"),
                notice("n9", "failed to compact", "broke", command = "u4"),
                notice("n10", "old word", "error", command = "u4"),
                assistant("a4"),
            ),
        )
        assertEquals(listOf("u4", "a4"), ItemsFixtures.keys(rows))
        assertEquals(
            listOf(CommandOutput("n9", "failed to compact", Tone.Error), CommandOutput("n10", "old word", Tone.Info)),
            (rows[0] as Item.User).output,
        )
    }
}
