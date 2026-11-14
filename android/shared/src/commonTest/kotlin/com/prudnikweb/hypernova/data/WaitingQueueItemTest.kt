package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Waiting.item(): the prompt as the chat draws it. */
class WaitingQueueItemTest : WaitingQueueBaseTest() {

    private val w = Waiting("id9", "s1", "hello", listOf(file()), 1234, cwd = "/c", mode = "plan")

    @Test fun waitingPrompt() {
        assertEquals(
            Item.User(
                key = "waiting:id9", text = "hello", status = SendStatus.WaitingMac, files = listOf(file()),
                sentAt = 1234, waitingId = "id9", editing = false,
            ),
            w.item(),
        )
        assertEquals(true, w.item().waiting)
    }

    @Test fun endedPrompt() {
        val i = w.copy(ended = true).item()
        assertEquals(SendStatus.SessionGone, i.status)
        assertEquals("waiting:id9", i.key)
        assertEquals(true, i.waiting)
    }

    @Test fun editedPrompt() {
        val i = w.copy(editing = true, text = "changed").item()
        assertEquals(true, i.editing)
        assertEquals("changed", i.text)
        assertEquals(SendStatus.WaitingMac, i.status)
    }

    @Test fun keyAndDefaults() {
        val i = Waiting("abc", "s", "t", emptyList(), 0).item()
        assertEquals("waiting:abc", i.key)
        assertEquals(null, i.command)
        assertEquals(emptyList<String>(), i.output)
        assertEquals(null, i.heldId)
        assertEquals(null, i.queueId)
        assertEquals("abc", i.waitingId)
    }

    @Test fun fromTheQueue() {
        val q = queue()
        clock.now = 99
        q.add("s1", " hi ", emptyList(), id = "q1")
        assertEquals(
            Item.User(key = "waiting:q1", text = "hi", status = SendStatus.WaitingMac, sentAt = 99, waitingId = "q1"),
            q.of("s1").single().item(),
        )
    }
}
