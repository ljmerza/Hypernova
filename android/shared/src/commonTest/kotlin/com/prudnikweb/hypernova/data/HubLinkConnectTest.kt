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
        assertEquals(LinkState.Connecting, l.link.state)
        assertEquals(0L, l.lastHeardAt)
        assertTrue(l.away)
        assertFalse(l.connected)

        connect(l, s)

        // The probe, then the version check, then the snapshot (the overview), then the socket, in that order.
        assertEquals(listOf("GET /api/health", "GET /api/health", "GET /api/overview", "GET /api/live"), s.paths.toList())
        assertEquals(Link(LinkState.Connected), l.link)
        assertTrue(l.connected)
        assertFalse(l.away)
        assertEquals(clock(), l.lastHeardAt)
        assertEquals(1, events.connected.get())
        assertEquals(1, events.snapshots.size)
        assertEquals("Studio", events.snapshots[0].mac.name)
        assertTrue("snapshot and connected on the main thread: ${events.offMain}", events.offMain.isEmpty())
        assertEquals(RouteKind.Remote, l.routeKind)
        assertEquals(s.base, l.routeBase)
    }

    @Test
    fun theConnectionLogSaysEachStepInOrder() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        val target = "127.0.0.1:${s.port}"
        val mine = log().filter { it.kind == ConnKind.Link || it.kind == ConnKind.Socket }
        assertEquals(3, mine.size)
        assertEquals(ConnResult.Info, mine[0].result)
        assertNull(mine[0].route)
        assertNull(mine[0].target)
        assertEquals("starting the link to Studio", mine[0].text)
        assertEquals(ConnKind.Link, mine[1].kind)
        assertEquals(RouteKind.Remote, mine[1].route)
        assertEquals(target, mine[1].target)
        assertEquals("start: asking for the snapshot", mine[1].text)
        assertEquals(ConnKind.Socket, mine[2].kind)
        assertEquals(ConnResult.Ok, mine[2].result)
        assertEquals(RouteKind.Remote, mine[2].route)
        assertEquals(target, mine[2].target)
        assertEquals("the live socket is open", mine[2].text)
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
