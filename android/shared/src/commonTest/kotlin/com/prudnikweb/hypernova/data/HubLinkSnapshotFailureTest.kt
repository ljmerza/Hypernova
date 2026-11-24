package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HubLinkSnapshotFailureTest : LinkHarness() {

    @Test
    fun aSnapshotThatDoesNotRead_failsTheAttempt_andKeepsNothing() {
        val s = server()
        s.snapshot = { LinkFakeServer.json("<html>not a snapshot</html>") }
        onScreen = false // one attempt only
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.state == LinkState.Offline }
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, events.connected.get())
        // The host's Api reads an answer that isn't a JSON object as the server's failure.
        assertEquals(Problem.Server, l.link.problem)
        assertEquals(RouteKind.Remote, l.link.failedOver)
        val line = log().single { it.text == "failed: Server, HTTP 200, bad_json" }
        assertEquals(ConnResult.Http, line.result)
        assertEquals(1, s.count("/api/overview"))
    }

    @Test
    fun aBlankSnapshot_isTheServersFailure_andKeepsNothing() {
        val s = server()
        s.snapshot = { LinkFakeServer.json("") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.state == LinkState.Offline }
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, events.connected.get())
        assertEquals(Problem.Server, l.link.problem)
        assertEquals(RouteKind.Remote, l.link.failedOver)
        val line = log().single { it.text == "failed: Server, HTTP 200, empty_body" }
        assertEquals(ConnResult.Http, line.result)
    }

    @Test
    fun aSnapshotTheHubThrowsOn_failsTheAttempt_andTheNextOneConnects() {
        val s = server()
        events.snapshotThrows = true
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.state == LinkState.Offline }
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertTrue(logTexts().contains("failed: Unreachable, IllegalStateException: the hub could not use this snapshot"))

        events.snapshotThrows = false
        onScreen = true
        l.retry()
        pump("connected") { l.connected }
        assertEquals(1, events.snapshots.size)
    }

    @Test
    fun aServerErrorOnTheSnapshot_isTheServersProblem() {
        val s = server()
        s.snapshot = { s.refuse(500, "boom") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.state == LinkState.Offline }
        assertEquals(Problem.Server, l.link.problem)
        val line = log().single { it.text == "failed: Server, HTTP 500, boom" }
        assertEquals(ConnResult.Http, line.result)
        assertEquals(0, s.count("/api/live"))
    }

    @Test
    fun noRouteAnswering_failsWithoutAskingTheServer_andKeepsTheRoundsReport() {
        val s = server()
        s.health = { s.refuse(503) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.state == LinkState.Offline }
        assertEquals(0, s.count("/api/overview"))
        assertEquals(Problem.Unreachable, l.link.problem)
        val tried = l.link.tried
        assertTrue(tried != null && tried.winner == null)
        assertEquals(null, l.link.failedOver)
        assertTrue("no failure line of its own", logTexts().none { it.startsWith("failed: ") })
    }
}
