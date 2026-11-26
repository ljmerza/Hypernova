package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.assistant
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.user
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

// Change 6: `Event.resolution` terminal -> tty; `Event.tone` error -> broke. The settled permit's words stay as
// Change 5 left them.
class ChatRowsChange6Test {

    private fun single(e: WEvent): Item = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Item.Approval {
        val res = if (decision != null || by != null) mapOf("ap-6" to Resolved(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-6", "ap-6", "Bash: tar -xf seeds.tar", event)), mapOf("ap-6" to waiting("ap-6", kind = kind)), res)
            .single() as Item.Approval
    }

    @Test fun eventResolutionTtyIsAnsweredOnTheComputer() {
        assertEquals(Resolution.AnsweredOnMac, card(event = "tty").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(event = "tty", kind = "proposal").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(event = "tty", kind = "inquiry").resolved)
        // with no waiting approval either
        val bare = rows(listOf(approvalEvent("e-6b", "ap-gone", "Edit: beds.md", "tty"))).single() as Item.Approval
        assertEquals(Resolution.AnsweredOnMac, bare.resolved)
    }

    @Test fun eventResolutionTerminalIsAnUnknownWordNow() {
        assertEquals(Resolution.Denied, card(event = "terminal").resolved)
        assertEquals(Resolution.KeptPlanning, card(event = "terminal", kind = "proposal").resolved)
    }

    @Test fun otherResolutionWordsAreUnchanged() {
        assertEquals(Resolution.AnsweredOnMac, card(event = "unknown").resolved)
        assertEquals(Resolution.TimedOut, card(event = "timed_out").resolved)
        assertEquals(Resolution.Allowed, card(event = "grant").resolved)
        // the settled permit's words, as Change 5 left them
        assertEquals(Resolution.AnsweredOnMac, card(decision = "unclear").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(decision = "terminal").resolved)
        assertEquals(Resolution.AnsweredOnMac, card(by = "tty").resolved)
        assertEquals(Resolution.TimedOut, card(by = "timed_out").resolved)
        // the settled permit's word still wins over the event's
        assertEquals(Resolution.Allowed, card(decision = "grant", event = "tty").resolved)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Item.Notice("c6-1", "pump failed", Tone.Error), single(notice("c6-1", "pump failed", "broke")))
        assertEquals(Tone.Info, (single(notice("c6-2", "pump failed", "error")) as Item.Notice).tone)
        assertEquals(Tone.Warn, (single(notice("c6-3", "pump is slow", "alert")) as Item.Notice).tone)
        assertEquals(Tone.Info, (single(notice("c6-4", "pump is fine", "plain")) as Item.Notice).tone)
    }

    @Test fun commandOutputKeepsTheBrokeTone() {
        val u = user("u-6", command = CommandRun("compact", "", "stock"))
        val r = rows(listOf(u, notice("n-6a", "could not compact", "broke", command = "u-6"), assistant("a-6", "ok"),
            notice("n-6b", "old word", "error", command = "u-6")))
        assertEquals(
            listOf(CommandOutput("n-6a", "could not compact", Tone.Error), CommandOutput("n-6b", "old word", Tone.Info)),
            (r[0] as Item.User).output,
        )
    }
}
