package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HubLinkUnpairedTest : LinkHarness() {

    /** Every trigger there is, then: not one more request reaches the server. */
    private fun nothingMoreReaches(l: HubLink<String>, s: LinkFakeServer, expected: Int) {
        pump("every request started before the 401") { s.total == expected }
        settle(100)
        assertEquals(expected, s.total)
        l.retry()
        l.foreground()
        net.change()
        screen.on()
        alarm.lastFire?.invoke()
        l.listener(null)
        advance(30 * 60_000)
        slept += 60 * 60_000
        screen.on()
        l.retry()
        settle(500)
        assertEquals("requests: ${s.paths}", expected, s.total)
        assertEquals(Reach(ReachState.Unenrolled, Issue.Unenrolled), l.link)
        assertEquals(1, net.stopped.get())
        assertEquals(1, screen.stopped.get())
        assertFalse(l.away)
    }

    @Test
    fun a401OnTheSnapshot_unpairs_andNothingIsAskedAgain() {
        val s = server()
        s.snapshot = { s.refuse(401) }
        val l = link(pairing(s.base))
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        val line = log().single { it.content == "failed: Unauthorized, HTTP 401" }
        assertEquals(DialResult.BadHttp, line.outcome)
        nothingMoreReaches(l, s, 3)
    }

    @Test
    fun a401OnTheSocketsUpgrade_unpairs_andNothingIsAskedAgain() {
        val s = server()
        s.socket = { s.refuse(401) }
        val l = link(pairing(s.base))
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        val line = log().single { it.content.orEmpty().startsWith("the socket failed: HTTP 401") }
        assertEquals(DialKind.Live, line.category)
        assertEquals(DialResult.BadHttp, line.outcome)
        assertEquals(0, events.connected.get())
        nothingMoreReaches(l, s, 4)
    }

    @Test
    fun unpair_stopsEverything_andNothingIsAskedAgain() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        l.unpair()
        assertEquals(Reach(ReachState.Unenrolled, Issue.Unenrolled), l.link)
        pump("the socket closed on the server") { s.socketsClosed.get() == 1 }
        nothingMoreReaches(l, s, 4)
        // A message the server still sends goes nowhere.
        runCatching { s.ws().send("{\"v\":\"late\"}") }
        settle(200)
        assertEquals(emptyList<String>(), events.messages.toList())
    }

    @Test
    fun anotherSocketRefusal_isAFailure_notUnpaired() {
        val s = server()
        s.socket = { s.refuse(500) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("offline") { l.link.condition == ReachState.Cut }
        val line = log().single { it.content.orEmpty().startsWith("the socket failed: HTTP 500") }
        assertEquals(DialResult.BadHttp, line.outcome)
        assertEquals(Issue.NoRoute, l.link.issue)
    }
}
