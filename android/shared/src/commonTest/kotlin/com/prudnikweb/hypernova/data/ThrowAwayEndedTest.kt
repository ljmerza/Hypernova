package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStore : QueueStore {
    private var kept: String? = null
    override fun read(): String? = kept
    override fun write(json: String) { kept = json }
}

private class StepClock {
    var now = 5_000L
    fun tick(): Long { now += 250; return now }
}

// Covers throwing away an ended prompt: it goes everywhere, is kept, happens once, and waits while the prompt is being sent.
class ThrowAwayEndedTest {
    private val store = MemoryStore()
    private val clock = StepClock()
    private val queue = OfflineQueue(store, clock::tick)

    private val sketch = Attachment("/tmp/kestrel/sketch.png", "sketch.png", "image/png", 4_096)

    // "harbour" holds the prompt to throw away among others, ended and not; "lantern" is another session.
    private fun fill(): Waiting {
        queue.add("harbour", "map the tide tables", emptyList(), id = "h-first")
        queue.add("lantern", "polish the brass notes", listOf(sketch), cwd = "/srv/lantern", id = "l-first")
        val doomed = queue.add("harbour", "count the gulls twice", emptyList(), mode = "plan", id = "h-doomed")
        queue.add("harbour", "draft the ferry rota", emptyList(), id = "h-ended-too")
        queue.add("harbour", "sweep the jetty", emptyList(), id = "h-last")
        queue.add("lantern", "trim the wicks", emptyList(), id = "l-ended")
        queue.markEnded("h-doomed")
        queue.markEnded("h-ended-too")
        queue.markEnded("l-ended")
        return doomed
    }

    private fun gist(list: List<Waiting>) = list.map { Triple(it.id, it.text, it.ended) }

    @Test
    fun endedPromptCanBeRemoved() {
        fill()
        assertTrue(queue.get("h-doomed")!!.ended)
        assertTrue(queue.remove("h-doomed"))
    }

    @Test
    fun removedPromptIsGoneEverywhere() {
        val doomed = fill()
        queue.remove(doomed.id)

        assertNull(queue.get(doomed.id))
        assertTrue(queue.all.none { it.id == doomed.id })
        assertTrue(queue.of(doomed.sessionId).none { it.id == doomed.id })
        assertTrue(queue.orphans().none { it.id == doomed.id })
    }

    @Test
    fun removingLeavesEveryOtherPromptAsItWas() {
        fill()
        val allBefore = queue.all.filter { it.id != "h-doomed" }
        val harbourBefore = queue.of("harbour").filter { it.id != "h-doomed" }
        val lanternBefore = queue.of("lantern")
        val orphansBefore = queue.orphans().filter { it.id != "h-doomed" }
        val harbourCount = queue.count("harbour")
        val lanternCount = queue.count("lantern")

        queue.remove("h-doomed")

        assertEquals(allBefore, queue.all)
        assertEquals(harbourBefore, queue.of("harbour"))
        assertEquals(lanternBefore, queue.of("lantern"))
        assertEquals(orphansBefore, queue.orphans())
        assertEquals(harbourCount, queue.count("harbour"))
        assertEquals(lanternCount, queue.count("lantern"))
        assertEquals(
            listOf(
                Triple("h-first", "map the tide tables", false),
                Triple("l-first", "polish the brass notes", false),
                Triple("h-ended-too", "draft the ferry rota", true),
                Triple("h-last", "sweep the jetty", false),
                Triple("l-ended", "trim the wicks", true),
            ),
            gist(queue.all),
        )
    }

    @Test
    fun removalIsKeptForTheNextQueue() {
        fill()
        queue.remove("h-doomed")
        val expected = queue.all

        val reopened = OfflineQueue(store, clock::tick)

        assertNull(reopened.get("h-doomed"))
        assertTrue(reopened.orphans().none { it.id == "h-doomed" })
        assertEquals(expected, reopened.all)
        assertEquals(listOf("h-ended-too", "l-ended"), reopened.orphans().map { it.id })
        assertEquals(2, reopened.count("harbour"))
    }

    @Test
    fun removingTwiceFailsAndChangesNothing() {
        fill()
        assertTrue(queue.remove("h-doomed"))
        val after = queue.all

        assertFalse(queue.remove("h-doomed"))
        assertEquals(after, queue.all)
        assertEquals(after, OfflineQueue(store, clock::tick).all)
    }

    @Test
    fun endedPromptBeingSentCannotBeRemoved() {
        fill()
        val before = queue.all
        assertTrue(queue.sending("h-doomed"))

        assertFalse(queue.remove("h-doomed"))
        assertNotNull(queue.get("h-doomed"))
        assertEquals(before, queue.all)
        assertNotNull(OfflineQueue(store, clock::tick).get("h-doomed"))
    }

    @Test
    fun endedPromptCanBeRemovedAfterItsSendFails() {
        fill()
        assertTrue(queue.sending("h-doomed"))
        assertFalse(queue.remove("h-doomed"))
        queue.failed("h-doomed")

        assertTrue(queue.orphans().any { it.id == "h-doomed" })
        assertTrue(queue.remove("h-doomed"))
        assertNull(queue.get("h-doomed"))
        assertNull(OfflineQueue(store, clock::tick).get("h-doomed"))
    }
}
