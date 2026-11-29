package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pending.post(): the prompt as the chat draws it. */
class WaitingQueueItemTest : WaitingQueueBaseTest() {

    private val w = Pending("id9", "s1", "hello", listOf(file()), 1234, workFolder = "/c", permissionLevel = "plan")

    @Test fun waitingPrompt() {
        assertEquals(
            Post.Mine(
                rowId = "waiting:id9", content = "hello", delivery = Delivery.AwaitingComputer, documents = listOf(file()),
                deliveredAt = 1234, pendingId = "id9", editing = false,
            ),
            w.post(),
        )
        assertEquals(true, w.post().pending)
    }

    @Test fun endedPrompt() {
        val i = w.copy(over = true).post()
        assertEquals(Delivery.ChatGone, i.delivery)
        assertEquals("waiting:id9", i.rowId)
        assertEquals(true, i.pending)
    }

    @Test fun editedPrompt() {
        val i = w.copy(editing = true, content = "changed").post()
        assertEquals(true, i.editing)
        assertEquals("changed", i.content)
        assertEquals(Delivery.AwaitingComputer, i.delivery)
    }

    @Test fun keyAndDefaults() {
        val i = Pending("abc", "s", "t", emptyList(), 0).post()
        assertEquals("waiting:abc", i.rowId)
        assertEquals(null, i.invocation)
        assertEquals(emptyList<String>(), i.printout)
        assertEquals(null, i.heldId)
        assertEquals(null, i.queueId)
        assertEquals("abc", i.pendingId)
    }

    @Test fun fromTheQueue() {
        val q = queue()
        clock.now = 99
        q.put("s1", " hi ", emptyList(), id = "q1")
        assertEquals(
            Post.Mine(rowId = "waiting:q1", content = "hi", delivery = Delivery.AwaitingComputer, deliveredAt = 99, pendingId = "q1"),
            q.forChat("s1").single().post(),
        )
    }
}
