package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A prompt being sent right now. */
class WaitingQueueInFlightTest : WaitingQueueBaseTest() {

    private fun three(): Outbox = queue().apply {
        putTicked("s1", "a", id = "a"); putTicked("s1", "b", id = "b"); putTicked("s1", "c", id = "c")
    }

    @Test fun hiddenFromOfButInAllAndGet() {
        val q = three()
        assertTrue(q.delivering("b"))
        assertEquals(listOf("a", "c"), ids(q.forChat("s1")))
        assertEquals(listOf("a", "b", "c"), ids(q.everything))
        assertEquals("b", q.get("b")!!.content)
    }

    @Test fun countedByCount() {
        val q = three()
        q.delivering("a")
        assertEquals(3, q.sizeFor("s1"))
    }

    @Test fun notInOrphans() {
        val q = three()
        q.markOver("a"); q.markOver("b")
        q.delivering("a")
        assertEquals(listOf("b"), ids(q.strays()))
        q.broke("a")
        assertEquals(listOf("a", "b"), ids(q.strays()))
    }

    @Test fun cannotBeEditedPutIntoEditingOrRemoved() {
        val q = three()
        q.delivering("a")
        val writes = store.writes
        assertFalse(q.reword("a", "new"))
        assertFalse(q.startEditing("a"))
        assertFalse(q.drop("a"))
        assertEquals(writes, store.writes)
        assertEquals(q.get("a"), Pending("a", "s1", "a", emptyList(), q.get("a")!!.moment))
    }

    @Test fun failedPutsItBackWhereItWas() {
        val q = three()
        q.delivering("b")
        q.broke("b")
        assertEquals(listOf("a", "b", "c"), ids(q.forChat("s1")))
        assertEquals(listOf("a", "b", "c"), ids(q.everything))
        assertTrue(q.startEditing("b"))
    }

    @Test fun sentRemovesAndWrites() {
        val q = three()
        q.delivering("a")
        val writes = store.writes
        q.delivered("a")
        assertEquals(listOf("b", "c"), ids(q.everything))
        assertEquals(null, q.get("a"))
        assertEquals(writes + 1, store.writes)
        assertEquals(listOf("b", "c"), ids(Outbox.unpack(store.text)))
        // No longer in flight: sending it again is refused because it's gone.
        assertFalse(q.delivering("a"))
    }

    @Test fun secondSendingIsFalse() {
        val q = three()
        assertTrue(q.delivering("a"))
        val v = q.layoutNo
        assertFalse(q.delivering("a"))
        assertEquals(v, q.layoutNo)
    }

    @Test fun nothingInFlightInANewQueue() {
        val q = three()
        q.delivering("a"); q.delivering("b")
        val q2 = queue()
        assertEquals(listOf("a", "b", "c"), ids(q2.forChat("s1")))
        assertEquals(listOf("a"), ids(q2.ready()))
        assertTrue(q2.delivering("a"))
        assertTrue(q2.drop("b"))
    }
}
