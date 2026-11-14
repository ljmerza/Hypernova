package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** A new queue over the same store sees the same list. */
class WaitingQueueRestartTest : WaitingQueueBaseTest() {

    @Test fun sameListAfterRestart() {
        val q = queue()
        q.put("s1", "one", listOf(file(), file("/up/b.txt", "b.txt", null, 7)), id = "a")
        clock.now += 10
        q.add("s2", "two", emptyList(), cwd = "/home/me/proj", mode = "acceptEdits", id = "b")
        q.put("s1", "three", id = "c")
        q.put("s3", "four", id = "d")
        q.markEnded("b")
        q.startEditing("c")
        q.dropFiles("d")
        val q2 = queue()
        assertEquals(q.all, q2.all)
        assertEquals(listOf("a", "b", "c", "d"), ids(q2.all))
        val b = q2.get("b")!!
        assertEquals("/home/me/proj", b.cwd); assertEquals("acceptEdits", b.mode); assertEquals(true, b.ended)
        assertEquals(true, q2.get("c")!!.editing)
        assertEquals(2, q2.get("a")!!.files.size)
        // Editing survives (c stays editing); b is ended.
        assertEquals(listOf("a", "d"), ids(q2.due()))
    }

    @Test fun readsTheStoreOnlyOnce() {
        val s = object : QueueStore {
            var reads = 0
            var text: String? = null
            override fun read(): String? { reads++; return text }
            override fun write(json: String) { text = json }
        }
        val q = OfflineQueue(s, clock)
        q.add("s1", "x", emptyList(), id = "a")
        q.all; q.of("s1"); q.due(); q.remove("a")
        assertEquals(1, s.reads)
    }

    @Test fun damagedStoreStartsEmptyAndRecovers() {
        val s = MemStore("{not json")
        val q = queue(s)
        assertEquals(emptyList<Waiting>(), q.all)
        q.add("s1", "x", emptyList(), id = "a")
        assertEquals(listOf("a"), ids(queue(s).all))
    }
}
