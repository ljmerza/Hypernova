package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.RouteKind.Local
import com.prudnikweb.hypernova.data.RouteKind.Remote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceJudgeTest {
    private val none = emptySet<RouteKind>()

    @Test
    fun waitForLocal() {
        val j = RoundJudge(waitForLocal = true)
        assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Remote)))
        assertNull(j.settle(answered = setOf(Remote), pending = setOf(Local)))
        assertEquals(Remote, j.settle(answered = setOf(Remote), pending = none))
        assertFalse(j.mayImprove(Local, setOf(Remote)))
        assertTrue(j.mayImprove(Remote, setOf(Local)))
        assertNull(j.settle(answered = none, pending = none))
        assertEquals(Local, j.settle(answered = setOf(Local, Remote), pending = none))
    }

    @Test
    fun dontWaitForLocal() {
        val j = RoundJudge(waitForLocal = false)
        assertEquals(Remote, j.settle(answered = setOf(Remote), pending = setOf(Local)))
        assertTrue(j.mayImprove(Remote, setOf(Local)))
        assertFalse(j.mayImprove(Remote, none))
        assertFalse(j.mayImprove(Remote, setOf(Remote)))
        assertTrue(j.upgrade(Remote, Local))
        assertFalse(j.upgrade(Local, Remote))
        assertFalse(j.upgrade(Local, Local))
        assertFalse(j.upgrade(Remote, Remote))
        assertNull(j.settle(answered = none, pending = setOf(Local, Remote)))
        assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Remote)))
    }

    @Test
    fun remoteDemoted() {
        val j = RoundJudge(waitForLocal = true, demoted = setOf(Remote))
        assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Remote)))
        assertNull(j.settle(answered = setOf(Remote), pending = setOf(Local)))
        assertEquals(Remote, j.settle(answered = setOf(Remote), pending = none))
        val k = RoundJudge(waitForLocal = false, demoted = setOf(Remote))
        assertNull(k.settle(answered = setOf(Remote), pending = setOf(Local))) // demoted chosen: wait
        assertTrue(k.upgrade(Remote, Local))
    }

    @Test
    fun localDemoted() {
        for (wait in listOf(true, false)) {
            val j = RoundJudge(waitForLocal = wait, demoted = setOf(Local))
            assertNull(j.settle(answered = setOf(Local), pending = setOf(Remote)))
            assertEquals(Remote, j.settle(answered = setOf(Local, Remote), pending = none))
            assertEquals(Local, j.settle(answered = setOf(Local), pending = none))
            assertEquals(Remote, j.settle(answered = setOf(Remote), pending = setOf(Local)))
            assertFalse(j.upgrade(Remote, Local))
            assertFalse(j.mayImprove(Remote, setOf(Local)))
        }
    }

    @Test
    fun bothDemotedKeepsLocalFirst() {
        val j = RoundJudge(waitForLocal = true, demoted = setOf(Local, Remote))
        assertEquals(Local, j.settle(answered = setOf(Local), pending = setOf(Remote)))
        assertNull(j.settle(answered = setOf(Remote), pending = setOf(Local)))
        assertFalse(j.upgrade(Remote, Local))
    }
}
