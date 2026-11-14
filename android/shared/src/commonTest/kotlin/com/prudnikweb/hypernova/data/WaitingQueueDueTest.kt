package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes next. */
class WaitingQueueDueTest : WaitingQueueBaseTest() {

    @Test fun theSpecExample() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s1", "c", id = "c")
        assertEquals(listOf("a", "b"), ids(q.due()))
        assertTrue(q.sending("a"))
        assertEquals(listOf("b"), ids(q.due()))
        q.sent("a")
        assertEquals(listOf("b", "c"), ids(q.due()))
    }

    @Test fun theSpecExampleWithEditing() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s1", "c", id = "c")
        q.startEditing("a")
        assertEquals(listOf("b"), ids(q.due()))
        q.stopEditing("a")
        assertEquals(listOf("a", "b"), ids(q.due()))
    }

    @Test fun onePerSession() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s1", "c", id = "c")
        q.put("s2", "d", id = "d"); q.put("s2", "e", id = "e")
        assertEquals(listOf("a", "d"), ids(q.due()))
    }

    @Test fun sessionWaitsBehindItsPromptInFlight() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s2", "c", id = "c")
        q.sending("a")
        assertEquals(listOf("c"), ids(q.due()))
        q.failed("a")
        assertEquals(listOf("a", "c"), ids(q.due()))
    }

    @Test fun inFlightLaterPromptAlsoHoldsItsSession() {
        // An ended prompt can still be sent by the host (e.g. to a new session); while it is in flight its
        // session's other prompts wait.
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b")
        q.markEnded("a")
        q.sending("a")
        assertEquals(emptyList<Waiting>(), q.due())
    }

    @Test fun endedPromptDoesNotHoldUpALaterOne() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s1", "c", id = "c")
        q.markEnded("a")
        assertEquals(listOf("b"), ids(q.due()))
    }

    @Test fun editingHoldsItsSessionOnly() {
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s1", "b", id = "b"); q.put("s2", "c", id = "c"); q.put("s2", "d", id = "d")
        q.startEditing("a")
        assertEquals(listOf("c"), ids(q.due()))
        // Editing a prompt that isn't first holds nothing: the first one goes.
        q.stopEditing("a"); q.startEditing("d")
        assertEquals(listOf("a", "c"), ids(q.due()))
    }

    @Test fun orderedByAtAcrossSessionsTiesInListOrder() {
        val text = """[
            {"id":"x","session":"s1","text":"x","at":300,"files":[]},
            {"id":"y","session":"s2","text":"y","at":100,"files":[]},
            {"id":"z","session":"s3","text":"z","at":200,"files":[]},
            {"id":"w","session":"s4","text":"w","at":200,"files":[]}
        ]"""
        val q = queue(MemStore(text))
        assertEquals(listOf("y", "z", "w", "x"), ids(q.due()))
        // Same clock for every add: ties keep list order.
        val q2 = queue(MemStore())
        q2.add("s2", "b", emptyList(), id = "b"); q2.add("s1", "a", emptyList(), id = "a")
        assertEquals(listOf("b", "a"), ids(q2.due()))
    }

    @Test fun dueOrderedByAtEvenWhenListIsNot() {
        // A rewind can move a later prompt into a session whose first prompt was typed later still.
        val q = queue()
        q.put("s1", "a", id = "a"); q.put("s2", "b", id = "b"); q.put("s3", "c", id = "c")
        q.remove("a")
        clock.now = 5
        q.add("s1", "early", emptyList(), id = "e")
        assertEquals(listOf("e", "b", "c"), ids(q.due()))
    }

    @Test fun emptyQueue() {
        assertEquals(emptyList<Waiting>(), queue().due())
    }

    @Test fun allEndedGivesNothing() {
        val q = queue()
        q.put("s1", "a", id = "a")
        q.markEnded("a")
        assertEquals(emptyList<Waiting>(), q.due())
    }
}
