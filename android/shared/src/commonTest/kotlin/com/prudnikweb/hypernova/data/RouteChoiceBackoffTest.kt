package com.prudnikweb.hypernova.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceBackoffTest {
    private val s = 1_000L
    private val m = 60_000L
    private val none = emptyList<String>()
    private val net = Any()

    @Test
    fun byTheClock() {
        val b = RecheckBackoff(0)
        assertFalse(b.due(2 * m - 1, none, net))
        assertTrue(b.due(2 * m, none, net)) // next in 4
        assertFalse(b.due(4 * m, none, net))
        assertTrue(b.due(6 * m, none, net)) // next in 8
        assertFalse(b.due(8 * m, none, net))
        val gw = listOf("192.168.43.1")
        assertTrue(b.due(8 * m + 1, gw, net)) // a hotspot appeared: at once, next in 2
        assertFalse(b.due(9 * m, gw, net))
        assertTrue(b.due(10 * m + 1, gw, net))
        assertTrue(b.due(10 * m + 2, gw, Any())) // another network: at once
    }

    @Test
    fun hotspotStayingIsNotNewButReappearingIs() {
        val b = RecheckBackoff(0)
        val gw = listOf("192.168.43.1")
        assertTrue(b.due(1, gw, net)) // first call with a hotspot: it appeared
        assertFalse(b.due(2, gw, net))
        assertFalse(b.due(3, listOf("10.0.0.1"), net)) // still non-empty: nothing new
        assertFalse(b.due(4, none, net))
        assertTrue(b.due(5, gw, net))
    }

    @Test
    fun nearSequence() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(30 * s, none, net, near = true))
        assertFalse(b.due(59 * s, none, net, near = true))
        assertTrue(b.due(60 * s, none, net, near = true))
        assertFalse(b.due(119 * s, none, net, near = true))
        assertTrue(b.due(120 * s, none, net, near = true))
        assertFalse(b.due(239 * s, none, net, near = true))
        assertTrue(b.due(240 * s, none, net, near = true))
        assertTrue(b.due(360 * s, none, net, near = true))
        assertFalse(b.due(479 * s, none, net, near = true))
        assertTrue(b.due(480 * s, none, net, near = true))
    }

    @Test
    fun leavingAndReturningNearStartsOver() {
        val b = RecheckBackoff(0)
        assertTrue(b.due(30 * s, none, net, near = true))
        assertFalse(b.due(40 * s, none, net, near = false))
        assertTrue(b.due(50 * s, none, net, near = true))
    }

    @Test
    fun nullNetworkIsByTheClockAlone() {
        val b = RecheckBackoff(1_000)
        val dueAt = mutableListOf<Long>()
        var t = 1_000L
        while (t <= 1_000 + 2 * 60 * m) {
            if (b.due(t, none, null)) dueAt += t - 1_000
            t += RoutePolicy.TICK_MS
        }
        assertTrue(dueAt == listOf(2 * m, 6 * m, 14 * m, 30 * m, 60 * m, 90 * m, 120 * m))
    }

    @Test
    fun firstCallsNetworkIsNotAChange() {
        val b = RecheckBackoff(0)
        assertFalse(b.due(1, none, "wifi-1"))
        assertFalse(b.due(2, none, "wifi-1")) // equal by ==
        assertTrue(b.due(3, none, "wifi-2"))
        assertFalse(b.due(4, none, "wifi-2"))
        assertTrue(b.due(5, none, null))
    }
}
