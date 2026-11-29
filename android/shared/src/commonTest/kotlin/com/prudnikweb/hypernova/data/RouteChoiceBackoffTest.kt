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
        val b = RetestEasing(0)
        assertFalse(b.time(2 * m - 1, none, net))
        assertTrue(b.time(2 * m, none, net)) // next in 4
        assertFalse(b.time(4 * m, none, net))
        assertTrue(b.time(6 * m, none, net)) // next in 8
        assertFalse(b.time(8 * m, none, net))
        val gw = listOf("192.168.43.1")
        assertTrue(b.time(8 * m + 1, gw, net)) // a hotspot appeared: at once, next in 2
        assertFalse(b.time(9 * m, gw, net))
        assertTrue(b.time(10 * m + 1, gw, net))
        assertTrue(b.time(10 * m + 2, gw, Any())) // another network: at once
    }

    @Test
    fun hotspotStayingIsNotNewButReappearingIs() {
        val b = RetestEasing(0)
        val gw = listOf("192.168.43.1")
        assertTrue(b.time(1, gw, net)) // first call with a hotspot: it appeared
        assertFalse(b.time(2, gw, net))
        assertFalse(b.time(3, listOf("10.0.0.1"), net)) // still non-empty: nothing new
        assertFalse(b.time(4, none, net))
        assertTrue(b.time(5, gw, net))
    }

    @Test
    fun nearSequence() {
        val b = RetestEasing(0)
        assertTrue(b.time(30 * s, none, net, near = true))
        assertFalse(b.time(59 * s, none, net, near = true))
        assertTrue(b.time(60 * s, none, net, near = true))
        assertFalse(b.time(119 * s, none, net, near = true))
        assertTrue(b.time(120 * s, none, net, near = true))
        assertFalse(b.time(239 * s, none, net, near = true))
        assertTrue(b.time(240 * s, none, net, near = true))
        assertTrue(b.time(360 * s, none, net, near = true))
        assertFalse(b.time(479 * s, none, net, near = true))
        assertTrue(b.time(480 * s, none, net, near = true))
    }

    @Test
    fun leavingAndReturningNearStartsOver() {
        val b = RetestEasing(0)
        assertTrue(b.time(30 * s, none, net, near = true))
        assertFalse(b.time(40 * s, none, net, near = false))
        assertTrue(b.time(50 * s, none, net, near = true))
    }

    @Test
    fun nullNetworkIsByTheClockAlone() {
        val b = RetestEasing(1_000)
        val dueAt = mutableListOf<Long>()
        var t = 1_000L
        while (t <= 1_000 + 2 * 60 * m) {
            if (b.time(t, none, null)) dueAt += t - 1_000
            t += LaneRules.BEAT_MS
        }
        assertTrue(dueAt == listOf(2 * m, 6 * m, 14 * m, 30 * m, 60 * m, 90 * m, 120 * m))
    }

    @Test
    fun firstCallsNetworkIsNotAChange() {
        val b = RetestEasing(0)
        assertFalse(b.time(1, none, "wifi-1"))
        assertFalse(b.time(2, none, "wifi-1")) // equal by ==
        assertTrue(b.time(3, none, "wifi-2"))
        assertFalse(b.time(4, none, "wifi-2"))
        assertTrue(b.time(5, none, null))
    }
}
