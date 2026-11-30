package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.chat.Asks
import com.prudnikweb.hypernova.ui.chat.ChatRow
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Settlement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the asks still waiting, one stack at the end of the chat (ui/session/AskStack.kt). */
class AskStackTest {
    private fun ask(k: String, expiresAt: Long? = null, resolved: Settlement? = null, kind: PermitKind = PermitKind.Call) =
        Post.Permit(k, "Bash", "ls", "", settled = resolved, category = kind, lapseTime = expiresAt)

    @Test fun theWaitingAsksLeaveTheChatAndTheFirstToBeAutoDeniedIsFirst() {
        val items = listOf(Post.Mine("u", "go"), ask("late", 900L), Post.Reply("r", "ok"), ask("soon", 300L, kind = PermitKind.Inquiry), ask("arriving"))
        val (chat, asks) = Asks.split(items)
        assertEquals(listOf("u", "r"), chat.map { it.rowId })
        assertEquals(listOf("soon", "late", "arriving"), asks.map { it.rowId })
    }

    @Test fun onlyAnAskTheMacWillDenyCountsDown() {
        // Codex: the Mac says no at expiresAt.
        assertEquals(240_000L, Post.Permit("a", "Bash", "ls", "", lapseTime = 300_000L, autoDeny = true).autoDenyIn(60_000L))
        assertNull(Post.Permit("a", "Bash", "ls", "", lapseTime = 300_000L, autoDeny = true).autoDenyIn(300_000L))
        // The owner's Claude Code asks: never a no, so no countdown, whether they leave for the terminal or wait.
        assertNull(Post.Permit("b", "Bash", "ls", "", lapseTime = 300_000L).autoDenyIn(60_000L))
        assertNull(Post.Permit("c", "Bash", "ls", "", lapseTime = null).autoDenyIn(60_000L))
        // As the Mac says it.
        val sdk = com.prudnikweb.hypernova.data.Decode.permit(org.json.JSONObject("""{"ref":"ap1","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{},"lapseTime":null,"autoDeny":false}"""))
        assertEquals(null to false, sdk.lapseTime to sdk.autoDeny)
        val codex = com.prudnikweb.hypernova.data.Decode.permit(org.json.JSONObject("""{"ref":"ap2","chatRef":"s1","category":"call","function":"Bash","gist":"Bash: ls","toolArgs":{},"lapseTime":600000,"autoDeny":true}"""))
        assertEquals(600_000L to true, codex.lapseTime to codex.autoDeny)
    }

    @Test fun answeredOnesStayInTheChat() {
        val items = listOf(ask("denied", 100L, resolved = Settlement.Refused), Post.Reply("r", "ok"))
        val (chat, asks) = Asks.split(items)
        assertSame(items, chat)
        assertTrue(asks.isEmpty())
    }

    @Test fun theOneBroughtForwardIsInFrontUntilItsAnswered() {
        val asks = listOf(ask("a", 100L), ask("b", 200L), ask("c", 300L))
        assertEquals("a", Asks.front(asks, null).rowId)
        assertEquals("c", Asks.front(asks, "c").rowId)
        // Answered (gone from the stack): the first again.
        assertEquals("a", Asks.front(asks.dropLast(1), "c").rowId)
    }

    @Test fun everyAskIsFollowedToItsEndNeverShownFromItsStart() {
        // Its buttons are its end (owner, 2026-11-25: "the accept card is too big and doesn't scroll all the way down";
        // 2026-11-26: plans and questions too).
        assertNull(Asks.toShow(Post.Permit("a:ap1", "Bash", "ls", "", permitId = "ap1"), null))
        assertNull(Asks.toShow(Post.Permit("a:ap1", "Edit", "f.kt", "", permitId = "ap1"), "ap0"))
        val plan = Post.Permit("approval-ap2", "ExitPlanMode", "", "", permitId = "ap2", category = PermitKind.Proposal)
        assertNull(Asks.toShow(plan, null))
        assertNull(Asks.toShow(plan, "ap1"))
        val question = Post.Permit("a:ap3", "AskUserQuestion", "", "", permitId = "ap3", category = PermitKind.Inquiry)
        assertNull(Asks.toShow(question, null))
        assertNull(Asks.toShow(question, "ap2"))
        // Answered, or not an ask: nothing to show either.
        assertNull(Asks.toShow(plan.copy(settled = Settlement.Granted), null))
        assertNull(Asks.toShow(Post.Reply("r", "ok"), null))
    }

    @Test fun theStackIsTheLastRowAndHasEachOfItsAsks() {
        val row = ChatRow.Asks(listOf(ask("a"), ask("b")))
        assertEquals("asks", row.key)
        assertTrue(row.has("b"))
    }
}
