package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubLinkWatchdogTest : LinkHarness() {
    private val dead = "nothing from the Mac for 70s: the socket is dead"

    @Test
    fun seventySilentSeconds_killTheSocket_andTheLinkTriesAgain() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        advance(70_000)
        settle(100)
        assertTrue(l.connected)
        assertFalse(logTexts().contains(dead))
        advance(10_000)
        pump("the watchdog") { logTexts().contains(dead) }
        val line = log().single { it.content == dead }
        assertEquals(DialKind.Live, line.category)
        assertEquals(DialResult.TooSlow, line.outcome)
        assertEquals(LaneKind.Far, line.lane)
        assertTrue(logTexts().contains("failed: Unreachable"))
        pump("a new socket") { s.sockets.size == 2 && l.connected }
        pump("the dead socket closed on the server") { s.socketsClosed.get() >= 1 }
    }

    @Test
    fun pingsKeepTheSocketAlive() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        repeat(8) { i ->
            advance(25_000)
            s.ws().send("{\"topic\":\"beat.sent\"}")
            pump("pong ${i + 1}") { s.received.size == i + 1 }
        }
        assertTrue(l.connected)
        assertEquals(1, s.sockets.size)
        assertFalse(logTexts().contains(dead))
    }
}
