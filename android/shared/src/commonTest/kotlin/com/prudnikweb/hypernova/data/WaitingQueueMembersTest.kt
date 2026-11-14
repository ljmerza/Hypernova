package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Each member of the table, with its "false, and nothing changes" cases. */
class WaitingQueueMembersTest : WaitingQueueBaseTest() {

    /** Asserts [block] neither wrote the store nor moved version nor changed the list. */
    private fun OfflineQueue.unchanged(block: () -> Unit) {
        val writes = store.writes
        val v = version
        val before = all
        block()
        assertEquals("store written", writes, store.writes)
        assertEquals("version moved", v, version)
        assertEquals(before, all)
    }

    @Test fun startsEmptyOverEmptyStore() {
        val q = queue()
        assertEquals(emptyList<Waiting>(), q.all)
        assertEquals(0, store.writes)
    }

    @Test fun addPutsAtEndTrimsStampsAndWrites() {
        val q = queue()
        clock.now = 500
        val a = q.add("s1", "  hello \n", listOf(file()), cwd = "/w", mode = "plan", id = "a")
        assertEquals(Waiting("a", "s1", "hello", listOf(file()), 500, "/w", "plan", ended = false, editing = false), a)
        clock.now = 600
        val b = q.add("s2", "second", emptyList())
        assertEquals(listOf(a, b), q.all)
        assertEquals(600, b.at)
        assertNull(b.cwd); assertNull(b.mode); assertFalse(b.ended); assertFalse(b.editing)
        assertEquals(2, store.writes)
        assertEquals(q.all, OfflineQueue.parse(store.text))
    }

    @Test fun addWithoutIdGivesRandomUuids() {
        val q = queue()
        val a = q.add("s1", "x", emptyList())
        val b = q.add("s1", "y", emptyList())
        assertEquals(a.id, UUID.fromString(a.id).toString())
        assertNotEquals(a.id, b.id)
    }

    @Test fun addWithExistingIdIsTheSameSend() {
        val q = queue()
        val a = q.put("s1", "x", id = "a")
        q.unchanged { assertSame(a, q.add("s2", "other", emptyList(), id = "a")) }
    }

    @Test fun allKeepsOrderAndIncludesInFlight() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s1", "c", id = "c")
        q.sending("b")
        assertEquals(listOf("a", "b", "c"), ids(q.all))
    }

    @Test fun ofIsThatSessionInOrderWithEndedWithoutInFlight() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s1", "c", id = "c"); q.put("s1", "d", id = "d")
        q.markEnded("c")
        q.sending("a")
        assertEquals(listOf("c", "d"), ids(q.of("s1")))
        assertEquals(listOf("b"), ids(q.of("s2")))
        assertEquals(emptyList<Waiting>(), q.of("nope"))
    }

    @Test fun countSkipsEndedButCountsInFlight() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s1", "c", id = "c"); q.put("s2", "d", id = "d")
        q.markEnded("b")
        q.sending("a")
        assertEquals(2, q.count("s1"))
        assertEquals(1, q.count("s2"))
        assertEquals(0, q.count("none"))
    }

    @Test fun orphansAreEndedNotInFlightInOrder() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s3", "c", id = "c"); q.put("s4", "d", id = "d")
        listOf("a", "c", "d").forEach { q.markEnded(it) }
        q.sending("c")
        assertEquals(listOf("a", "d"), ids(q.orphans()))
    }

    @Test fun getFindsInFlightOrNot() {
        val q = queue()
        val a = q.put("s1", "a", id = "a")
        assertEquals(a, q.get("a"))
        q.sending("a")
        assertEquals(a, q.get("a"))
        assertNull(q.get("zzz"))
    }

    @Test fun editChangesWordsOnlyAndStopsEditing() {
        val q = queue()
        q.put("s1", "a", listOf(file()), id = "a"); q.put("s1", "b", id = "b")
        q.startEditing("a")
        val before = q.get("a")!!
        val writes = store.writes; val v = q.version
        assertTrue(q.edit("a", "  new words  "))
        assertEquals(before.copy(text = "new words", editing = false), q.get("a"))
        assertEquals(listOf("a", "b"), ids(q.all))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        assertEquals(q.all, OfflineQueue.parse(store.text))
    }

    @Test fun editMayDropWordsWhenAFileStays() {
        val q = queue()
        q.put("s1", "a", listOf(file()), id = "a")
        assertTrue(q.edit("a", "   "))
        assertEquals("", q.get("a")!!.text)
        assertEquals(listOf(file()), q.get("a")!!.files)
    }

    @Test fun editWorksOnEnded() {
        val q = queue()
        q.put("s1", "a", id = "a")
        q.markEnded("a")
        assertTrue(q.edit("a", "b"))
        assertEquals("b", q.get("a")!!.text)
        assertTrue(q.get("a")!!.ended)
    }

    @Test fun editRefusals() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b")
        q.startEditing("a")
        q.unchanged { assertFalse(q.edit("missing", "x")) }
        q.unchanged { assertFalse(q.edit("a", " \t\n")) }
        assertTrue(q.get("a")!!.editing)
        q.sending("b")
        q.unchanged { assertFalse(q.edit("b", "x")) }
    }

    @Test fun startEditing() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b")
        assertTrue(q.startEditing("a"))
        assertTrue(q.get("a")!!.editing)
        assertEquals(1, store.writes - 2)
        q.unchanged { assertTrue(q.startEditing("a")) }
        q.unchanged { assertFalse(q.startEditing("missing")) }
        q.sending("b")
        q.unchanged { assertFalse(q.startEditing("b")) }
        assertFalse(q.get("b")!!.editing)
    }

    @Test fun stopEditing() {
        val q = queue()
        q.put("s1", "a", id = "a")
        q.startEditing("a")
        val writes = store.writes; val v = q.version
        q.stopEditing("a")
        assertFalse(q.get("a")!!.editing)
        assertEquals("a", q.get("a")!!.text)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        q.unchanged { q.stopEditing("a") }
        q.unchanged { q.stopEditing("missing") }
    }

    @Test fun remove() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s1", "c", id = "c")
        val writes = store.writes; val v = q.version
        assertTrue(q.remove("b"))
        assertEquals(listOf("a", "c"), ids(q.all))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        assertEquals(q.all, OfflineQueue.parse(store.text))
        q.unchanged { assertFalse(q.remove("b")) }
        q.sending("a")
        q.unchanged { assertFalse(q.remove("a")) }
    }

    @Test fun dropFiles() {
        val q = queue()
        q.put("s1", "words", listOf(file(), file("/up/b")), id = "a")
        val writes = store.writes; val v = q.version
        q.dropFiles("a")
        assertEquals(emptyList<Attachment>(), q.get("a")!!.files)
        assertEquals("words", q.get("a")!!.text)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        q.unchanged { q.dropFiles("a") }
        q.unchanged { q.dropFiles("missing") }
    }

    @Test fun markEnded() {
        val q = queue()
        q.put("s1", "a", id = "a")
        val writes = store.writes; val v = q.version
        q.markEnded("a")
        assertTrue(q.get("a")!!.ended)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        q.unchanged { q.markEnded("a") }
        q.unchanged { q.markEnded("missing") }
    }

    @Test fun movedRenamesInPlace() {
        val q = queue()
        q.put("old", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("old", "c", id = "c")
        val writes = store.writes; val v = q.version
        q.moved("old", "new")
        assertEquals(listOf("new", "s2", "new"), q.all.map { it.sessionId })
        assertEquals(listOf("a", "b", "c"), ids(q.all))
        assertEquals(listOf("a", "c"), ids(q.of("new")))
        assertEquals(emptyList<Waiting>(), q.of("old"))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.version > v)
        assertEquals(q.all, OfflineQueue.parse(store.text))
    }

    @Test fun movedWithNoMatchChangesNothing() {
        val q = queue()
        q.put("s1", "a", id = "a")
        q.unchanged { q.moved("nope", "s9") }
        q.unchanged { q.moved("s1", "s1") }
    }

    @Test fun dueChangesNothing() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b")
        q.unchanged { q.due() }
    }

    @Test fun sendingSentFailed() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b")
        val writes = store.writes
        assertTrue(q.sending("a"))
        assertEquals("in flight is not written", writes, store.writes)
        q.failed("a")
        assertEquals(writes, store.writes)
        assertEquals(listOf("a", "b"), ids(q.all))
        assertTrue(q.sending("a"))
        q.sent("a")
        assertEquals(listOf("b"), ids(q.all))
        assertEquals(writes + 1, store.writes)
    }

    @Test fun sendingRefusals() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b")
        q.unchanged { assertFalse(q.sending("missing")) }
        q.startEditing("a")
        q.unchanged { assertFalse(q.sending("a")) }
        assertTrue(q.sending("b"))
        q.unchanged { assertFalse(q.sending("b")) }
    }

    @Test fun failedOrSentOfNothingChangesNothing() {
        val q = queue()
        q.put("s1", "a", id = "a")
        q.unchanged { q.failed("a") }
        q.unchanged { q.failed("missing") }
        q.unchanged { q.sent("missing") }
    }
}
