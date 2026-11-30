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

    private fun answered(kind: String = "call", eventWord: String?, server: Decided? = null): Post.Permit {
        val a = approval("p4", kind = kind, toolName = "Bash", summary = "Bash: rm -rf build", input = mapOf("command" to "rm -rf build"))
        val rows = build(
            listOf(approvalEvent("ev4", "p4", summary = "Bash: rm -rf build", resolution = eventWord)),
            approvals = mapOf("p4" to a),
            resolved = if (server != null) mapOf("p4" to server) else emptyMap(),
        )
        return rows.single() as Post.Permit
    }

    private fun bare(eventWord: String?) =
        build(listOf(approvalEvent("ev5", "gone", summary = "Read: notes.md", resolution = eventWord))).single() as Post.Permit

    @Test fun ttyEventIsAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, answered(eventWord = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, answered("inquiry", "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, answered("proposal", "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, bare("tty").settled)
    }

    @Test fun oldTerminalEventIsAnUnknownWord() {
        assertEquals(Settlement.Refused, answered(eventWord = "terminal").settled)
        assertEquals(Settlement.KeptDrafting, answered("proposal", "terminal").settled)
        assertEquals(Settlement.Refused, bare("terminal").settled)
        assertEquals(answered(eventWord = "mystery"), answered(eventWord = "terminal"))
    }

    @Test fun eventUnknownStillAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, answered(eventWord = "unknown").settled)
    }

    @Test fun settledPermitOverridesTheEventsTty() {
        assertEquals(Settlement.Granted, answered(eventWord = "tty", server = Decided("grant", null)).settled)
        assertEquals(Settlement.Lapsed, answered(eventWord = "tty", server = Decided("timed_out", "handset")).settled)
    }

    @Test fun settledTerminalDecisionUnchanged() {
        assertEquals(Settlement.RepliedOnComputer, answered(eventWord = null, server = Decided("terminal", null)).settled)
    }

    // ---------------------------------------------------------------- the error tone

    @Test fun brokeNoticeIsTheErrorTone() {
        assertEquals(Post.Alert("n5", "disk full", Mood.Broke), one(notice("n5", "disk full", "broke")))
        assertEquals(Post.Alert("n6", "x", Mood.Broke, null, "credit_out"), one(notice("n6", "x", "broke", blocker = "credit_out")))
    }

    @Test fun oldErrorToneIsThePlainTone() {
        assertEquals(Post.Alert("n7", "disk full", Mood.Plain), one(notice("n7", "disk full", "error")))
        assertEquals(one(notice("n7", "disk full", "mystery")), one(notice("n7", "disk full", "error")))
    }

    @Test fun otherTonesUnchanged() {
        assertEquals(Mood.Alert, (one(notice("n8", tone = "alert")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n8", tone = "plain")) as Post.Alert).mood)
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
            listOf(ShortcutPrintout("n9", "failed to compact", Mood.Broke), ShortcutPrintout("n10", "old word", Mood.Plain)),
            (rows[0] as Post.Mine).printout,
        )
    }
}
