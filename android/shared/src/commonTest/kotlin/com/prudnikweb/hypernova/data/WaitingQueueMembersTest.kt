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
    private fun Outbox.unchanged(block: () -> Unit) {
        val writes = store.writes
        val v = layoutNo
        val before = everything
        block()
        assertEquals("store written", writes, store.writes)
        assertEquals("version moved", v, layoutNo)
        assertEquals(before, everything)
    }

    @Test fun startsEmptyOverEmptyStore() {
        val q = queue()
        assertEquals(emptyList<Pending>(), q.everything)
        assertEquals(0, store.writes)
    }

    @Test fun addPutsAtEndTrimsStampsAndWrites() {
        val q = queue()
        clock.now = 500
        val a = q.put("s1", "  hello \n", listOf(file()), cwd = "/w", mode = "plan", id = "a")
        assertEquals(Pending("a", "s1", "hello", listOf(file()), 500, "/w", "plan", over = false, editing = false), a)
        clock.now = 600
        val b = q.put("s2", "second", emptyList())
        assertEquals(listOf(a, b), q.everything)
        assertEquals(600, b.moment)
        assertNull(b.workFolder); assertNull(b.permissionLevel); assertFalse(b.over); assertFalse(b.editing)
        assertEquals(2, store.writes)
        assertEquals(q.everything, Outbox.unpack(store.text))
    }

    @Test fun addWithoutIdGivesRandomUuids() {
        val q = queue()
        val a = q.put("s1", "x", emptyList())
        val b = q.put("s1", "y", emptyList())
        assertEquals(a.ref, UUID.fromString(a.ref).toString())
        assertNotEquals(a.ref, b.ref)
    }

    @Test fun addWithExistingIdIsTheSameSend() {
        val q = queue()
        val a = q.putTicked("s1", "x", id = "a")
        q.unchanged { assertSame(a, q.put("s2", "other", emptyList(), id = "a")) }
    }

    @Test fun allKeepsOrderAndIncludesInFlight() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        q.delivering("b")
        assertEquals(listOf("a", "b", "c"), ids(q.everything))
    }

    @Test fun ofIsThatSessionInOrderWithEndedWithoutInFlight() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s1", "c", id = "c"); q.putTicked("s1", "d", id = "d")
        q.markOver("c")
        q.delivering("a")
        assertEquals(listOf("c", "d"), ids(q.forChat("s1")))
        assertEquals(listOf("b"), ids(q.forChat("s2")))
        assertEquals(emptyList<Pending>(), q.forChat("nope"))
    }

    @Test fun countSkipsEndedButCountsInFlight() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s1", "c", id = "c"); q.putTicked("s2", "d", id = "d")
        q.markOver("b")
        q.delivering("a")
        assertEquals(2, q.sizeFor("s1"))
        assertEquals(1, q.sizeFor("s2"))
        assertEquals(0, q.sizeFor("none"))
    }

    @Test fun orphansAreEndedNotInFlightInOrder() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s3", "c", id = "c"); q.putTicked("s4", "d", id = "d")
        listOf("a", "c", "d").forEach { q.markOver(it) }
        q.delivering("c")
        assertEquals(listOf("a", "d"), ids(q.strays()))
    }

    @Test fun getFindsInFlightOrNot() {
        val q = queue()
        val a = q.putTicked("s1", "a", id = "a")
        assertEquals(a, q.get("a"))
        q.delivering("a")
        assertEquals(a, q.get("a"))
        assertNull(q.get("zzz"))
    }

    @Test fun editChangesWordsOnlyAndStopsEditing() {
        val q = queue()
        q.putTicked("s1", "a", listOf(file()), id = "a"); q.putTicked("s1", "b", id = "b")
        q.startEditing("a")
        val before = q.get("a")!!
        val writes = store.writes; val v = q.layoutNo
        assertTrue(q.reword("a", "  new words  "))
        assertEquals(before.copy(content = "new words", editing = false), q.get("a"))
        assertEquals(listOf("a", "b"), ids(q.everything))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        assertEquals(q.everything, Outbox.unpack(store.text))
    }

    @Test fun editMayDropWordsWhenAFileStays() {
        val q = queue()
        q.putTicked("s1", "a", listOf(file()), id = "a")
        assertTrue(q.reword("a", "   "))
        assertEquals("", q.get("a")!!.content)
        assertEquals(listOf(file()), q.get("a")!!.documents)
    }

    @Test fun editWorksOnEnded() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        q.markOver("a")
        assertTrue(q.reword("a", "b"))
        assertEquals("b", q.get("a")!!.content)
        assertTrue(q.get("a")!!.over)
    }

    @Test fun editRefusals() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b")
        q.startEditing("a")
        q.unchanged { assertFalse(q.reword("missing", "x")) }
        q.unchanged { assertFalse(q.reword("a", " \t\n")) }
        assertTrue(q.get("a")!!.editing)
        q.delivering("b")
        q.unchanged { assertFalse(q.reword("b", "x")) }
    }

    @Test fun startEditing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b")
        assertTrue(q.startEditing("a"))
        assertTrue(q.get("a")!!.editing)
        assertEquals(1, store.writes - 2)
        q.unchanged { assertTrue(q.startEditing("a")) }
        q.unchanged { assertFalse(q.startEditing("missing")) }
        q.delivering("b")
        q.unchanged { assertFalse(q.startEditing("b")) }
        assertFalse(q.get("b")!!.editing)
    }

    @Test fun stopEditing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        q.startEditing("a")
        val writes = store.writes; val v = q.layoutNo
        q.stopEditing("a")
        assertFalse(q.get("a")!!.editing)
        assertEquals("a", q.get("a")!!.content)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        q.unchanged { q.stopEditing("a") }
        q.unchanged { q.stopEditing("missing") }
    }

    @Test fun remove() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        val writes = store.writes; val v = q.layoutNo
        assertTrue(q.drop("b"))
        assertEquals(listOf("a", "c"), ids(q.everything))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        assertEquals(q.everything, Outbox.unpack(store.text))
        q.unchanged { assertFalse(q.drop("b")) }
        q.delivering("a")
        q.unchanged { assertFalse(q.drop("a")) }
    }

    @Test fun dropFiles() {
        val q = queue()
        q.putTicked("s1", "words", listOf(file(), file("/up/b")), id = "a")
        val writes = store.writes; val v = q.layoutNo
        q.dropDocuments("a")
        assertEquals(emptyList<Enclosure>(), q.get("a")!!.documents)
        assertEquals("words", q.get("a")!!.content)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        q.unchanged { q.dropDocuments("a") }
        q.unchanged { q.dropDocuments("missing") }
    }

    @Test fun markEnded() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        val writes = store.writes; val v = q.layoutNo
        q.markOver("a")
        assertTrue(q.get("a")!!.over)
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        q.unchanged { q.markOver("a") }
        q.unchanged { q.markOver("missing") }
    }

    @Test fun movedRenamesInPlace() {
        val q = queue()
        q.putTicked("old", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("old", "c", id = "c")
        val writes = store.writes; val v = q.layoutNo
        q.moved("old", "new")
        assertEquals(listOf("new", "s2", "new"), q.everything.map { it.chatId })
        assertEquals(listOf("a", "b", "c"), ids(q.everything))
        assertEquals(listOf("a", "c"), ids(q.forChat("new")))
        assertEquals(emptyList<Pending>(), q.forChat("old"))
        assertEquals(writes + 1, store.writes)
        assertTrue(q.layoutNo > v)
        assertEquals(q.everything, Outbox.unpack(store.text))
    }

    @Test fun movedWithNoMatchChangesNothing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        q.unchanged { q.moved("nope", "s9") }
        q.unchanged { q.moved("s1", "s1") }
    }

    @Test fun dueChangesNothing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b")
        q.unchanged { q.ready() }
    }

    @Test fun sendingSentFailed() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b")
        val writes = store.writes
        assertTrue(q.delivering("a"))
        assertEquals("in flight is not written", writes, store.writes)
        q.broke("a")
        assertEquals(writes, store.writes)
        assertEquals(listOf("a", "b"), ids(q.everything))
        assertTrue(q.delivering("a"))
        q.delivered("a")
        assertEquals(listOf("b"), ids(q.everything))
        assertEquals(writes + 1, store.writes)
    }

    @Test fun sendingRefusals() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b")
        q.unchanged { assertFalse(q.delivering("missing")) }
        q.startEditing("a")
        q.unchanged { assertFalse(q.delivering("a")) }
        assertTrue(q.delivering("b"))
        q.unchanged { assertFalse(q.delivering("b")) }
    }

    @Test fun failedOrSentOfNothingChangesNothing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        q.unchanged { q.broke("a") }
        q.unchanged { q.broke("missing") }
        q.unchanged { q.delivered("missing") }
    }
}
