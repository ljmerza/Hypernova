package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LaneKind.Far
import com.prudnikweb.hypernova.data.LaneKind.Near
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceJudgeTest {
    private val none = emptySet<LaneKind>()

    @Test
    fun waitForLocal() {
        val j = RoundReferee(waitForLocal = true)
        assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Far)))
        assertNull(j.decide(answered = setOf(Far), pending = setOf(Near)))
        assertEquals(Far, j.decide(answered = setOf(Far), pending = none))
        assertFalse(j.couldImprove(Near, setOf(Far)))
        assertTrue(j.couldImprove(Far, setOf(Near)))
        assertNull(j.decide(answered = none, pending = none))
        assertEquals(Near, j.decide(answered = setOf(Near, Far), pending = none))
    }

    @Test
    fun dontWaitForLocal() {
        val j = RoundReferee(waitForLocal = false)
        assertEquals(Far, j.decide(answered = setOf(Far), pending = setOf(Near)))
        assertTrue(j.couldImprove(Far, setOf(Near)))
        assertFalse(j.couldImprove(Far, none))
        assertFalse(j.couldImprove(Far, setOf(Far)))
        assertTrue(j.better(Far, Near))
        assertFalse(j.better(Near, Far))
        assertFalse(j.better(Near, Near))
        assertFalse(j.better(Far, Far))
        assertNull(j.decide(answered = none, pending = setOf(Near, Far)))
        assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Far)))
    }

    @Test
    fun remoteDemoted() {
        val j = RoundReferee(waitForLocal = true, demoted = setOf(Far))
        assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Far)))
        assertNull(j.decide(answered = setOf(Far), pending = setOf(Near)))
        assertEquals(Far, j.decide(answered = setOf(Far), pending = none))
        val k = RoundReferee(waitForLocal = false, demoted = setOf(Far))
        assertNull(k.decide(answered = setOf(Far), pending = setOf(Near))) // demoted chosen: wait
        assertTrue(k.better(Far, Near))
    }

    @Test
    fun localDemoted() {
        for (wait in listOf(true, false)) {
            val j = RoundReferee(waitForLocal = wait, demoted = setOf(Near))
            assertNull(j.decide(answered = setOf(Near), pending = setOf(Far)))
            assertEquals(Far, j.decide(answered = setOf(Near, Far), pending = none))
            assertEquals(Near, j.decide(answered = setOf(Near), pending = none))
            assertEquals(Far, j.decide(answered = setOf(Far), pending = setOf(Near)))
            assertFalse(j.better(Far, Near))
            assertFalse(j.couldImprove(Far, setOf(Near)))
        }
    }

    @Test
    fun bothDemotedKeepsLocalFirst() {
        val j = RoundReferee(waitForLocal = true, demoted = setOf(Near, Far))
        assertEquals(Near, j.decide(answered = setOf(Near), pending = setOf(Far)))
        assertNull(j.decide(answered = setOf(Far), pending = setOf(Near)))
        assertFalse(j.better(Far, Near))
    }
}
