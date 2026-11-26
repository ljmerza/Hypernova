package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubLinkConnectTest : LinkHarness() {

    @Test
    fun startsConnecting_thenProbesLoadsTheSnapshotAndOpensTheSocket() {
        val s = server()
        val l = link(pairing(s.base))
        assertEquals(ReachState.Opening, l.link.condition)
        assertEquals(0L, l.lastHeardAt)
        assertTrue(l.away)
        assertFalse(l.connected)

        connect(l, s)

        // The probe, then the version check, then the snapshot (the overview), then the socket, in that order.
        assertEquals(listOf("GET /api/health", "GET /api/health", "GET /api/overview", "GET /api/live"), s.paths.toList())
        assertEquals(Reach(ReachState.Open), l.link)
        assertTrue(l.connected)
        assertFalse(l.away)
        assertEquals(clock(), l.lastHeardAt)
        assertEquals(1, events.connected.get())
        assertEquals(1, events.snapshots.size)
        assertEquals("Studio", events.snapshots[0].computer.name)
        assertTrue("snapshot and connected on the main thread: ${events.offMain}", events.offMain.isEmpty())
        assertEquals(LaneKind.Far, l.routeKind)
        assertEquals(s.base, l.routeBase)
    }

    @Test
    fun theConnectionLogSaysEachStepInOrder() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val target = "127.0.0.1:${s.port}"
        val mine = log().filter { it.category == DialKind.Reach || it.category == DialKind.Live }
        assertEquals(3, mine.size)
        assertEquals(DialResult.Note, mine[0].outcome)
        assertNull(mine[0].lane)
        assertNull(mine[0].aim)
        assertEquals("starting the link to Studio", mine[0].content)
        assertEquals(DialKind.Reach, mine[1].category)
        assertEquals(LaneKind.Far, mine[1].lane)
        assertEquals(target, mine[1].aim)
        assertEquals("start: asking for the snapshot", mine[1].content)
        assertEquals(DialKind.Live, mine[2].category)
        assertEquals(DialResult.Fine, mine[2].outcome)
        assertEquals(LaneKind.Far, mine[2].lane)
        assertEquals(target, mine[2].aim)
        assertEquals("the live socket is open", mine[2].content)
        // The round's own lines come between the first two.
        val texts = logTexts()
        assertTrue(texts.indexOf("starting the link to Studio") < texts.indexOfFirst { it.startsWith("the base URL as it is") })
        assertTrue(texts.indexOfFirst { it.startsWith("the base URL as it is") } < texts.indexOf("start: asking for the snapshot"))
    }

    @Test
    fun theSocketCarriesTheToken() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val all = generateSequence { s.server.takeRequest(0, java.util.concurrent.TimeUnit.MILLISECONDS) }.toList()
        val snap = all.first { it.path == "/api/overview" }
        val ws = all.first { it.path == "/api/live" }
        assertEquals("Bearer secret-token", snap.getHeader("Authorization"))
        assertEquals("Bearer secret-token", ws.getHeader("Authorization"))
        assertEquals("websocket", ws.getHeader("Upgrade"))
    }

    @Test
    fun theWatchesBeginWithStart() {
        val s = server()
        val l = link(pairing(s.base))
        assertNull(net.linkCallback)
        assertNull(screen.callback)
        l.start()
        assertTrue(net.linkCallback != null)
        assertTrue(screen.callback != null)
        pump("connected") { l.connected }
    }
}
