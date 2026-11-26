package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HubLinkMessagesTest : LinkHarness() {

    @Test
    fun messagesAreHandedOverInOrder_andAPingIsAnsweredAfterEverythingBeforeIt() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val ws = s.ws()
        for (i in 1..50) ws.send("{\"v\":\"m$i\"}")
        ws.send("{\"topic\":\"beat.sent\"}")
        // Nothing has been handed over until the dispatcher runs: the pong can't have gone yet.
        pump("the pong") { s.received.contains("{\"topic\":\"beat.returned\"}") }
        // When the server has the pong, everything sent before the ping had been handed over, in order.
        assertEquals((1..50).map { "m$it" }, events.messages.toList())
        assertEquals(listOf("{\"topic\":\"beat.returned\"}"), s.received.toList())
        assertTrue("read ran on the socket's thread", events.readThreads.isNotEmpty() && events.readThreads.none { it === mainThread })
        assertTrue("message ran on the main thread: ${events.offMain}", events.offMain.isEmpty())
    }

    @Test
    fun aPingIsNotGivenToRead() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.ws().send("{\"topic\":\"beat.sent\"}")
        pump("the pong") { s.received.isNotEmpty() }
        assertTrue(events.readThreads.isEmpty())
        assertTrue(events.messages.isEmpty())
    }

    @Test
    fun nonJsonDroppedAndUnreadableMessagesStillCountAsHeard() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val opened = l.lastHeardAt

        advance(5_000)
        s.ws().send("this is not JSON")
        pump("the text to be heard") { l.lastHeardAt == opened + 5_000 }

        advance(5_000)
        s.ws().send("{\"v\":\"drop\"}")
        pump("the dropped message to be heard") { l.lastHeardAt == opened + 10_000 }

        advance(5_000)
        s.ws().send("{\"v\":\"throw\"}")
        pump("the unreadable message to be heard") { l.lastHeardAt == opened + 15_000 }

        advance(5_000)
        s.ws().send("{\"v\":\"kept\"}")
        pump("the message") { events.messages.isNotEmpty() }
        assertEquals(opened + 20_000, l.lastHeardAt)
        assertEquals(listOf("kept"), events.messages.toList())
        assertEquals(ReachState.Open, l.link.condition)
    }

    @Test
    fun aPingCountsAsHeard() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val opened = l.lastHeardAt
        advance(25_000)
        s.ws().send("{\"topic\":\"beat.sent\"}")
        pump("the pong") { s.received.isNotEmpty() }
        assertEquals(opened + 25_000, l.lastHeardAt)
    }
}
