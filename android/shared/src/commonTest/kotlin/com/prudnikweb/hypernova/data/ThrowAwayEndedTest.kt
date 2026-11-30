package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStore : OutboxStore {
    private var kept: String? = null
    override fun load(): String? = kept
    override fun store(json: String) { kept = json }
}

private class StepClock {
    var now = 5_000L
    fun tick(): Long { now += 250; return now }
}

// Covers throwing away an ended prompt: it goes everywhere, is kept, happens once, and waits while the prompt is being sent.
class ThrowAwayEndedTest {
    private val store = MemoryStore()
    private val clock = StepClock()
    private val queue = Outbox(store, clock::tick)

    private val sketch = Enclosure("/tmp/kestrel/sketch.png", "sketch.png", "image/png", 4_096)

    // "harbour" holds the prompt to throw away among others, ended and not; "lantern" is another session.
    private fun fill(): Pending {
        queue.put("harbour", "map the tide tables", emptyList(), id = "h-first")
        queue.put("lantern", "polish the brass notes", listOf(sketch), cwd = "/srv/lantern", id = "l-first")
        val doomed = queue.put("harbour", "count the gulls twice", emptyList(), mode = "plan", id = "h-doomed")
        queue.put("harbour", "draft the ferry rota", emptyList(), id = "h-ended-too")
        queue.put("harbour", "sweep the jetty", emptyList(), id = "h-last")
        queue.put("lantern", "trim the wicks", emptyList(), id = "l-ended")
        queue.markOver("h-doomed")
        queue.markOver("h-ended-too")
        queue.markOver("l-ended")
        return doomed
    }

    private fun gist(list: List<Pending>) = list.map { Triple(it.ref, it.content, it.over) }

    @Test
    fun endedPromptCanBeRemoved() {
        fill()
        assertTrue(queue.get("h-doomed")!!.over)
        assertTrue(queue.drop("h-doomed"))
    }

    @Test
    fun removedPromptIsGoneEverywhere() {
        val doomed = fill()
        queue.drop(doomed.ref)

        assertNull(queue.get(doomed.ref))
        assertTrue(queue.everything.none { it.ref == doomed.ref })
        assertTrue(queue.forChat(doomed.chatId).none { it.ref == doomed.ref })
        assertTrue(queue.strays().none { it.ref == doomed.ref })
    }

    @Test
    fun removingLeavesEveryOtherPromptAsItWas() {
        fill()
        val allBefore = queue.everything.filter { it.ref != "h-doomed" }
        val harbourBefore = queue.forChat("harbour").filter { it.ref != "h-doomed" }
        val lanternBefore = queue.forChat("lantern")
        val orphansBefore = queue.strays().filter { it.ref != "h-doomed" }
        val harbourCount = queue.sizeFor("harbour")
        val lanternCount = queue.sizeFor("lantern")

        queue.drop("h-doomed")

        assertEquals(allBefore, queue.everything)
        assertEquals(harbourBefore, queue.forChat("harbour"))
        assertEquals(lanternBefore, queue.forChat("lantern"))
        assertEquals(orphansBefore, queue.strays())
        assertEquals(harbourCount, queue.sizeFor("harbour"))
        assertEquals(lanternCount, queue.sizeFor("lantern"))
        assertEquals(
            listOf(
                Triple("h-first", "map the tide tables", false),
                Triple("l-first", "polish the brass notes", false),
                Triple("h-ended-too", "draft the ferry rota", true),
                Triple("h-last", "sweep the jetty", false),
                Triple("l-ended", "trim the wicks", true),
            ),
            gist(queue.everything),
        )
    }

    @Test
    fun removalIsKeptForTheNextQueue() {
        fill()
        queue.drop("h-doomed")
        val expected = queue.everything

        val reopened = Outbox(store, clock::tick)

        assertNull(reopened.get("h-doomed"))
        assertTrue(reopened.strays().none { it.ref == "h-doomed" })
        assertEquals(expected, reopened.everything)
        assertEquals(listOf("h-ended-too", "l-ended"), reopened.strays().map { it.ref })
        assertEquals(2, reopened.sizeFor("harbour"))
    }

    @Test
    fun removingTwiceFailsAndChangesNothing() {
        fill()
        assertTrue(queue.drop("h-doomed"))
        val after = queue.everything

        assertFalse(queue.drop("h-doomed"))
        assertEquals(after, queue.everything)
        assertEquals(after, Outbox(store, clock::tick).everything)
    }

    @Test
    fun endedPromptBeingSentCannotBeRemoved() {
        fill()
        val before = queue.everything
        assertTrue(queue.delivering("h-doomed"))

        assertFalse(queue.drop("h-doomed"))
        assertNotNull(queue.get("h-doomed"))
        assertEquals(before, queue.everything)
        assertNotNull(Outbox(store, clock::tick).get("h-doomed"))
    }

    @Test
    fun endedPromptCanBeRemovedAfterItsSendFails() {
        fill()
        assertTrue(queue.delivering("h-doomed"))
        assertFalse(queue.drop("h-doomed"))
        queue.broke("h-doomed")

        assertTrue(queue.strays().any { it.ref == "h-doomed" })
        assertTrue(queue.drop("h-doomed"))
        assertNull(queue.get("h-doomed"))
        assertNull(Outbox(store, clock::tick).get("h-doomed"))
    }
}
