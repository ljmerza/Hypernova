package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fork: held prompts (data/Held.kt; docs/PROTOCOL.md, "Held prompts"): the Mac's `session.held`
 * read, drawn as the owner's own "Held" bubbles in order, never twice once the Mac has typed one
 * in, and the ones that left the Mac's hold told from the ones this phone took back.
 */
class HeldTest {
    private fun held(id: String, text: String, clientId: String? = "c-$id") = UpcomingRecord(id, text, emptyList(), 1_000L, clientId)

    @Test fun readsTheMacsHeldPromptsAndNoneFromAnOlderMac() {
        val s = Decode.chat(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p","condition":"your_turn","parked":[{"ref":"h1","content":"then this","moment":5,"sendRef":"c1"},{"ref":"h2","content":"and this","moment":6,"sendRef":null}]}"""))
        assertEquals(listOf("h1" to "c1", "h2" to null), s.held.map { it.ref to it.sendRef })
        assertTrue(Decode.chat(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p","condition":"resting"}""")).held.isEmpty())
    }

    @Test fun heldPromptsAreTheOwnersBubblesInOrderWithTheirIds() {
        val items = Held.items(listOf(held("h1", "first"), held("h2", "second")), emptyList(), emptyList())
        assertEquals(listOf("first", "second"), items.map { it.content })
        assertEquals(listOf("h1", "h2"), items.map { it.heldId })
        assertTrue(items.all { it.delivery == Delivery.Held && it.held && it.notSent && !it.pending && !it.linedUp })
    }

    @Test fun oneTheMacHasTypedInIsntDrawnTwice() {
        val events = listOf(PostRecord.Mine("u1", 2_000L, "first", sendRef = "c-h1"))
        val queue = listOf(UpcomingRecord("q1", "second", emptyList(), 2_500L, "c-h2"))
        val items = Held.items(listOf(held("h1", "first"), held("h2", "second"), held("h3", "third")), events, queue)
        assertEquals(listOf("h3"), items.map { it.heldId })
    }

    @Test fun theOnesThatLeftExceptTheOnesThisPhoneTookBack() {
        val before = listOf(held("h1", "a"), held("h2", "b"), held("h3", "c"))
        assertEquals(listOf("h1"), Held.left(before, listOf(held("h3", "c")), removed = setOf("h2")).map { it.ref })
        assertTrue(Held.left(emptyList(), before, emptySet()).isEmpty())
        assertTrue(Held.left(before, before, emptySet()).isEmpty())
    }

    @Test fun heldPromptsGoJustAboveTheAsksWaitingAtTheEnd() {
        // As the session screen splits the chat: the asks are taken out and drawn last, so the
        // held prompts appended after the transcript sit right above them.
        val ask = Post.Permit("ap", "Bash", "ls", "", settled = null)
        val items = listOf(Post.Mine("u", "go"), ask, Post.Reply("r", "ok")) + Held.items(listOf(held("h1", "after")), emptyList(), emptyList())
        val (chat, asks) = com.prudnikweb.hypernova.ui.chat.Asks.split(items)
        assertEquals(listOf("u", "r", "held:h1"), chat.map { it.rowId })
        assertEquals(listOf("ap"), asks.map { it.rowId })
    }
}
