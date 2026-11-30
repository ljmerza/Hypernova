package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** A new queue over the same store sees the same list. */
class WaitingQueueRestartTest : WaitingQueueBaseTest() {

    @Test fun sameListAfterRestart() {
        val q = queue()
        q.putTicked("s1", "one", listOf(file(), file("/up/b.txt", "b.txt", null, 7)), id = "a")
        clock.now += 10
        q.put("s2", "two", emptyList(), cwd = "/home/me/proj", mode = "acceptEdits", id = "b")
        q.putTicked("s1", "three", id = "c")
        q.putTicked("s3", "four", id = "d")
        q.markOver("b")
        q.startEditing("c")
        q.dropDocuments("d")
        val q2 = queue()
        assertEquals(q.everything, q2.everything)
        assertEquals(listOf("a", "b", "c", "d"), ids(q2.everything))
        val b = q2.get("b")!!
        assertEquals("/home/me/proj", b.workFolder); assertEquals("acceptEdits", b.permissionLevel); assertEquals(true, b.over)
        assertEquals(true, q2.get("c")!!.editing)
        assertEquals(2, q2.get("a")!!.documents.size)
        // Editing survives (c stays editing); b is ended.
        assertEquals(listOf("a", "d"), ids(q2.ready()))
    }

    @Test fun readsTheStoreOnlyOnce() {
        val s = object : OutboxStore {
            var reads = 0
            var text: String? = null
            override fun load(): String? { reads++; return text }
            override fun store(json: String) { text = json }
        }
        val q = Outbox(s, clock)
        q.put("s1", "x", emptyList(), id = "a")
        q.everything; q.forChat("s1"); q.ready(); q.drop("a")
        assertEquals(1, s.reads)
    }

    @Test fun damagedStoreStartsEmptyAndRecovers() {
        val s = MemStore("{not json")
        val q = queue(s)
        assertEquals(emptyList<Pending>(), q.everything)
        q.put("s1", "x", emptyList(), id = "a")
        assertEquals(listOf("a"), ids(queue(s).everything))
    }
}
