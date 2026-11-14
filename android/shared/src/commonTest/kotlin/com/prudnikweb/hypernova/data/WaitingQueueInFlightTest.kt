package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A prompt being sent right now. */
class WaitingQueueInFlightTest : WaitingQueueBaseTest() {

    private fun three(): OfflineQueue = queue().apply {
        put("s1", "a", id = "a"); put("s1", "b", id = "b"); put("s1", "c", id = "c")
    }

    @Test fun hiddenFromOfButInAllAndGet() {
        val q = three()
        assertTrue(q.sending("b"))
        assertEquals(listOf("a", "c"), ids(q.of("s1")))
        assertEquals(listOf("a", "b", "c"), ids(q.all))
        assertEquals("b", q.get("b")!!.text)
    }

    @Test fun countedByCount() {
        val q = three()
        q.sending("a")
        assertEquals(3, q.count("s1"))
    }

    @Test fun notInOrphans() {
        val q = three()
        q.markEnded("a"); q.markEnded("b")
        q.sending("a")
        assertEquals(listOf("b"), ids(q.orphans()))
        q.failed("a")
        assertEquals(listOf("a", "b"), ids(q.orphans()))
    }

    @Test fun cannotBeEditedPutIntoEditingOrRemoved() {
        val q = three()
        q.sending("a")
        val writes = store.writes
        assertFalse(q.edit("a", "new"))
        assertFalse(q.startEditing("a"))
        assertFalse(q.remove("a"))
        assertEquals(writes, store.writes)
        assertEquals(q.get("a"), Waiting("a", "s1", "a", emptyList(), q.get("a")!!.at))
    }

    @Test fun failedPutsItBackWhereItWas() {
        val q = three()
        q.sending("b")
        q.failed("b")
        assertEquals(listOf("a", "b", "c"), ids(q.of("s1")))
        assertEquals(listOf("a", "b", "c"), ids(q.all))
        assertTrue(q.startEditing("b"))
    }

    @Test fun sentRemovesAndWrites() {
        val q = three()
        q.sending("a")
        val writes = store.writes
        q.sent("a")
        assertEquals(listOf("b", "c"), ids(q.all))
        assertEquals(null, q.get("a"))
        assertEquals(writes + 1, store.writes)
        assertEquals(listOf("b", "c"), ids(OfflineQueue.parse(store.text)))
        // No longer in flight: sending it again is refused because it's gone.
        assertFalse(q.sending("a"))
    }

    @Test fun secondSendingIsFalse() {
        val q = three()
        assertTrue(q.sending("a"))
        val v = q.version
        assertFalse(q.sending("a"))
        assertEquals(v, q.version)
    }

    @Test fun nothingInFlightInANewQueue() {
        val q = three()
        q.sending("a"); q.sending("b")
        val q2 = queue()
        assertEquals(listOf("a", "b", "c"), ids(q2.of("s1")))
        assertEquals(listOf("a"), ids(q2.due()))
        assertTrue(q2.sending("a"))
        assertTrue(q2.remove("b"))
    }
}
