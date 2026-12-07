package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.diff
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.text
import com.prudnikweb.hypernova.data.ChatRowsFixtures.waiting
import org.junit.Assert.*
import org.junit.Test

// Change 9 rewrote swapLines, editLines, its whole-file helper and resolution; these pin cases the older tests left open.
class ChatRowsChange9Test {

    @Test fun swapKeepsAtMostTwoContextLinesAfter() {
        assertEquals(diff(" r,-s,+S, t, u"), Posts.swapLines(text("r s t u v"), text("r S t u v")))
    }

    @Test fun swapKeepsAtMostTwoContextLinesBefore() {
        assertEquals(diff(" h, i,-j,+J"), Posts.swapLines(text("f g h i j"), text("f g h i J")))
    }

    @Test fun swapTrailingLineFeedIsAnEmptyLastLine() {
        assertEquals(diff(" oak,-"), Posts.swapLines("oak\n", "oak"))
    }

    @Test fun writeOfOnlyLineFeedsIsOneEmptyLine() {
        assertEquals(diff("+"), Posts.editLines("Write", mapOf("content" to ""), emptyList()))
        assertEquals(diff("+"), Posts.editLines("NotebookEdit", mapOf("new_source" to "\n\n"), emptyList()))
    }

    @Test fun writeKeepsLeadingAndInnerBlankLines() {
        assertEquals(diff("+,+pine,+,+fir"), Posts.editLines("Write", mapOf("content" to "\npine\n\nfir\n"), emptyList()))
    }

    @Test fun multiEditSeparatesEveryConsecutivePairEvenAroundAnEmptyOne() {
        val lines = Posts.editLines("MultiEdit", emptyMap(), listOf("elm" to "ash", "" to "", "yew" to "box"))
        assertEquals(diff("-elm,+ash,~,~,-yew,+box"), lines)
    }

    private fun card(answer: Settlement? = null, decision: String? = null, by: String? = null, event: String? = null, kind: String = "call"): Post.Permit {
        val res = if (decision != null || by != null) mapOf("ap-9" to Decided(decision ?: "", by)) else emptyMap()
        val ans = if (answer != null) mapOf("ap-9" to answer) else emptyMap()
        return rows(listOf(approvalEvent("e-9", "ap-9", "Bash: ls seeds", event)), mapOf("ap-9" to waiting("ap-9", kind = kind)), res, ans)
            .single() as Post.Permit
    }

    @Test fun serverWordBeatsTheEventsOwnResolution() {
        assertEquals(Settlement.Granted, card(decision = "grant", event = "tty").settled)
        assertEquals(Settlement.Refused, card(decision = "deny", event = "timed_out").settled)
    }

    @Test fun answerBeatsClosedAndElsewhere() {
        assertEquals(Settlement.Remembered, card(answer = Settlement.Remembered, decision = "closed").settled)
        assertEquals(Settlement.Refused, card(answer = Settlement.Refused, decision = "elsewhere", by = "tty").settled)
    }

    @Test fun closedAndElsewhereComeBeforeByWords() {
        assertEquals(Settlement.Shut, card(decision = "closed", by = "tty").settled)
        assertEquals(Settlement.RepliedElsewhere, card(decision = "elsewhere", by = "timed_out").settled)
    }

    @Test fun onComputerComesBeforeTimedOut() {
        assertEquals(Settlement.RepliedOnComputer, card(decision = "timed_out", by = "tty").settled)
        assertEquals(Settlement.RepliedOnComputer, card(decision = "unclear", by = "timed_out").settled)
    }
}
