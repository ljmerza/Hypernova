package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes next. */
class WaitingQueueDueTest : WaitingQueueBaseTest() {

    @Test fun theSpecExample() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        assertEquals(listOf("a", "b"), ids(q.ready()))
        assertTrue(q.delivering("a"))
        assertEquals(listOf("b"), ids(q.ready()))
        q.delivered("a")
        assertEquals(listOf("b", "c"), ids(q.ready()))
    }

    @Test fun theSpecExampleWithEditing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        q.startEditing("a")
        assertEquals(listOf("b"), ids(q.ready()))
        q.stopEditing("a")
        assertEquals(listOf("a", "b"), ids(q.ready()))
    }

    @Test fun onePerSession() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        q.putTicked("s2", "d", id = "d"); q.putTicked("s2", "e", id = "e")
        assertEquals(listOf("a", "d"), ids(q.ready()))
    }

    @Test fun sessionWaitsBehindItsPromptInFlight() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s2", "c", id = "c")
        q.delivering("a")
        assertEquals(listOf("c"), ids(q.ready()))
        q.broke("a")
        assertEquals(listOf("a", "c"), ids(q.ready()))
    }

    @Test fun inFlightLaterPromptAlsoHoldsItsSession() {
        // An ended prompt can still be sent by the host (e.g. to a new session); while it is in flight its
        // session's other prompts wait.
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b")
        q.markOver("a")
        q.delivering("a")
        assertEquals(emptyList<Pending>(), q.ready())
    }

    @Test fun endedPromptDoesNotHoldUpALaterOne() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s1", "c", id = "c")
        q.markOver("a")
        assertEquals(listOf("b"), ids(q.ready()))
    }

    @Test fun editingHoldsItsSessionOnly() {
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s1", "b", id = "b"); q.putTicked("s2", "c", id = "c"); q.putTicked("s2", "d", id = "d")
        q.startEditing("a")
        assertEquals(listOf("c"), ids(q.ready()))
        // Editing a prompt that isn't first holds nothing: the first one goes.
        q.stopEditing("a"); q.startEditing("d")
        assertEquals(listOf("a", "c"), ids(q.ready()))
    }

    @Test fun orderedByAtAcrossSessionsTiesInListOrder() {
        val text = """[
            {"id":"x","session":"s1","text":"x","at":300,"files":[]},
            {"id":"y","session":"s2","text":"y","at":100,"files":[]},
            {"id":"z","session":"s3","text":"z","at":200,"files":[]},
            {"id":"w","session":"s4","text":"w","at":200,"files":[]}
        ]"""
        val q = queue(MemStore(text))
        assertEquals(listOf("y", "z", "w", "x"), ids(q.ready()))
        // Same clock for every add: ties keep list order.
        val q2 = queue(MemStore())
        q2.put("s2", "b", emptyList(), id = "b"); q2.put("s1", "a", emptyList(), id = "a")
        assertEquals(listOf("b", "a"), ids(q2.ready()))
    }

    @Test fun dueOrderedByAtEvenWhenListIsNot() {
        // A rewind can move a later prompt into a session whose first prompt was typed later still.
        val q = queue()
        q.putTicked("s1", "a", id = "a"); q.putTicked("s2", "b", id = "b"); q.putTicked("s3", "c", id = "c")
        q.drop("a")
        clock.now = 5
        q.put("s1", "early", emptyList(), id = "e")
        assertEquals(listOf("e", "b", "c"), ids(q.ready()))
    }

    @Test fun emptyQueue() {
        assertEquals(emptyList<Pending>(), queue().ready())
    }

    @Test fun allEndedGivesNothing() {
        val q = queue()
        q.putTicked("s1", "a", id = "a")
        q.markOver("a")
        assertEquals(emptyList<Pending>(), q.ready())
    }
}
