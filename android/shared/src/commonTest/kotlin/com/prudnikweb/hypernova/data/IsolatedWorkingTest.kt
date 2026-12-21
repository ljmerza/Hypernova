package com.prudnikweb.hypernova.data

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue

/** The owner (2026-12-20): a session whose isolated sessions still work isn't completed. */
class IsolatedWorkingTest {
    private fun s(id: String, by: String? = null, stage: ChatStage = ChatStage.Resting) = Chat(
        tag = id, ref = id, name = id, workspace = "p", condition = ChatState.Resting, llm = "opus", permissionLevel = "default",
        busyWith = "", touchedTime = 0L, stage = stage,
        isolation = by?.let { Isolation(Isolation.INTERNET, emptyList(), startedBy = it) },
    )

    @Test fun aStarterWhoseIsolatedSessionWorksIsWorking() {
        val list = listOf(s("m"), s("k1", by = "m", stage = ChatStage.Busy), s("k2", by = "m", stage = ChatStage.Launching), s("z"))
        val out = list.withIsolatedWorking()
        assertEquals(2, out[0].isolatedWorking)
        assertTrue(out[0].occupied)
        assertFalse(out[3].occupied)
    }

    @Test fun oneThatRestedOrEndedDoesntCount() {
        val out = listOf(s("m"), s("k1", by = "m", stage = ChatStage.Resting), s("k2", by = "m", stage = ChatStage.Over), s("k3", by = "m", stage = ChatStage.Broke)).withIsolatedWorking()
        assertEquals(0, out[0].isolatedWorking)
        assertFalse(out[0].occupied)
    }

    @Test fun theSameListWhenNothingChanges() {
        val list = listOf(s("m"), s("k", by = "m"))
        assertSame(list, list.withIsolatedWorking())
        val once = listOf(s("m"), s("k", by = "m", stage = ChatStage.Busy)).withIsolatedWorking()
        assertSame(once, once.withIsolatedWorking())
    }

    @Test fun aStarterNotInTheListChangesNothing() {
        val list = listOf(s("k", by = "gone", stage = ChatStage.Busy))
        assertSame(list, list.withIsolatedWorking())
    }
}
