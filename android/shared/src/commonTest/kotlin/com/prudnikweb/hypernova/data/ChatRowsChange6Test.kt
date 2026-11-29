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

    private fun single(e: PostRecord): Post = rows(listOf(e)).single()

    private fun card(decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Post.Permit {
        val res = if (decision != null || by != null) mapOf("ap-6" to Decided(decision ?: "", by)) else emptyMap()
        return rows(listOf(approvalEvent("e-6", "ap-6", "Bash: tar -xf seeds.tar", event)), mapOf("ap-6" to waiting("ap-6", kind = kind)), res)
            .single() as Post.Permit
    }

    @Test fun eventResolutionTtyIsAnsweredOnTheComputer() {
        assertEquals(Settlement.RepliedOnComputer, card(event = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(event = "tty", kind = "proposal").settled)
        assertEquals(Settlement.RepliedOnComputer, card(event = "tty", kind = "inquiry").settled)
        // with no waiting approval either
        val bare = rows(listOf(approvalEvent("e-6b", "ap-gone", "Edit: beds.md", "tty"))).single() as Post.Permit
        assertEquals(Settlement.RepliedOnComputer, bare.settled)
    }

    @Test fun eventResolutionTerminalIsAnUnknownWordNow() {
        assertEquals(Settlement.Refused, card(event = "terminal").settled)
        assertEquals(Settlement.KeptDrafting, card(event = "terminal", kind = "proposal").settled)
    }

    @Test fun otherResolutionWordsAreUnchanged() {
        assertEquals(Settlement.RepliedOnComputer, card(event = "unknown").settled)
        assertEquals(Settlement.Lapsed, card(event = "timed_out").settled)
        assertEquals(Settlement.Granted, card(event = "grant").settled)
        // the settled permit's words, as Change 5 left them
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "terminal").settled)
        assertEquals(Settlement.RepliedOnComputer, card(by = "tty").settled)
        assertEquals(Settlement.Lapsed, card(by = "timed_out").settled)
        // the settled permit's word still wins over the event's
        assertEquals(Settlement.Granted, card(decision = "grant", event = "tty").settled)
    }

    @Test fun noticeToneBrokeIsTheErrorTone() {
        assertEquals(Post.Alert("c6-1", "pump failed", Mood.Broke), single(notice("c6-1", "pump failed", "broke")))
        assertEquals(Mood.Plain, (single(notice("c6-2", "pump failed", "error")) as Post.Alert).mood)
        assertEquals(Mood.Alert, (single(notice("c6-3", "pump is slow", "alert")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (single(notice("c6-4", "pump is fine", "plain")) as Post.Alert).mood)
    }

    @Test fun commandOutputKeepsTheBrokeTone() {
        val u = user("u-6", command = ShortcutCall("compact", "", "stock"))
        val r = rows(listOf(u, notice("n-6a", "could not compact", "broke", command = "u-6"), assistant("a-6", "ok"),
            notice("n-6b", "old word", "error", command = "u-6")))
        assertEquals(
            listOf(ShortcutPrintout("n-6a", "could not compact", Mood.Broke), ShortcutPrintout("n-6b", "old word", Mood.Plain)),
            (r[0] as Post.Mine).printout,
        )
    }
}
