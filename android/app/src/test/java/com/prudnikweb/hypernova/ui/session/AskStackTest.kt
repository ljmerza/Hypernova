package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.chat.ChatRow
import com.prudnikweb.hypernova.data.ApprovalKind
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.Resolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the asks still waiting, one stack at the end of the chat (ui/session/AskStack.kt). */
class AskStackTest {
    private fun ask(k: String, expiresAt: Long? = null, resolved: Resolution? = null, kind: ApprovalKind = ApprovalKind.Tool) =
        Item.Approval(k, "Bash", "ls", "", resolved = resolved, kind = kind, expiresAt = expiresAt)

    @Test fun theWaitingAsksLeaveTheChatAndTheFirstToBeAutoDeniedIsFirst() {
        val items = listOf(Item.User("u", "go"), ask("late", 900L), Item.Assistant("r", "ok"), ask("soon", 300L, kind = ApprovalKind.Question), ask("arriving"))
        val (chat, asks) = Asks.split(items)
        assertEquals(listOf("u", "r"), chat.map { it.key })
        assertEquals(listOf("soon", "late", "arriving"), asks.map { it.key })
    }

    @Test fun onlyAnAskTheMacWillDenyCountsDown() {
        // Codex: the Mac says no at expiresAt.
        assertEquals(240_000L, Item.Approval("a", "Bash", "ls", "", expiresAt = 300_000L, autoDeny = true).autoDenyIn(60_000L))
        assertNull(Item.Approval("a", "Bash", "ls", "", expiresAt = 300_000L, autoDeny = true).autoDenyIn(300_000L))
        // The owner's Claude Code asks: never a no, so no countdown, whether they leave for the terminal or wait.
        assertNull(Item.Approval("b", "Bash", "ls", "", expiresAt = 300_000L).autoDenyIn(60_000L))
        assertNull(Item.Approval("c", "Bash", "ls", "", expiresAt = null).autoDenyIn(60_000L))
        // As the Mac says it.
        val sdk = com.prudnikweb.hypernova.data.Wire.approval(org.json.JSONObject("""{"ref":"ap1","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{},"lapseTime":null,"autoDeny":false}"""))
        assertEquals(null to false, sdk.expiresAt to sdk.autoDeny)
        val codex = com.prudnikweb.hypernova.data.Wire.approval(org.json.JSONObject("""{"ref":"ap2","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{},"lapseTime":600000,"autoDeny":true}"""))
        assertEquals(600_000L to true, codex.expiresAt to codex.autoDeny)
    }

    @Test fun answeredOnesStayInTheChat() {
        val items = listOf(ask("denied", 100L, resolved = Resolution.Denied), Item.Assistant("r", "ok"))
        val (chat, asks) = Asks.split(items)
        assertSame(items, chat)
        assertTrue(asks.isEmpty())
    }

    @Test fun theOneBroughtForwardIsInFrontUntilItsAnswered() {
        val asks = listOf(ask("a", 100L), ask("b", 200L), ask("c", 300L))
        assertEquals("a", Asks.front(asks, null).key)
        assertEquals("c", Asks.front(asks, "c").key)
        // Answered (gone from the stack): the first again.
        assertEquals("a", Asks.front(asks.dropLast(1), "c").key)
    }

    @Test fun everyAskIsFollowedToItsEndNeverShownFromItsStart() {
        // Its buttons are its end (owner, 2026-11-25: "the accept card is too big and doesn't scroll all the way down";
        // 2026-11-26: plans and questions too).
        assertNull(Asks.toShow(Item.Approval("a:ap1", "Bash", "ls", "", approvalId = "ap1"), null))
        assertNull(Asks.toShow(Item.Approval("a:ap1", "Edit", "f.kt", "", approvalId = "ap1"), "ap0"))
        val plan = Item.Approval("approval-ap2", "ExitPlanMode", "", "", approvalId = "ap2", kind = ApprovalKind.Plan)
        assertNull(Asks.toShow(plan, null))
        assertNull(Asks.toShow(plan, "ap1"))
        val question = Item.Approval("a:ap3", "AskUserQuestion", "", "", approvalId = "ap3", kind = ApprovalKind.Question)
        assertNull(Asks.toShow(question, null))
        assertNull(Asks.toShow(question, "ap2"))
        // Answered, or not an ask: nothing to show either.
        assertNull(Asks.toShow(plan.copy(resolved = Resolution.Allowed), null))
        assertNull(Asks.toShow(Item.Assistant("r", "ok"), null))
    }

    @Test fun theStackIsTheLastRowAndHasEachOfItsAsks() {
        val row = ChatRow.Asks(listOf(ask("a"), ask("b")))
        assertEquals("asks", row.key)
        assertTrue(row.has("b"))
    }
}
