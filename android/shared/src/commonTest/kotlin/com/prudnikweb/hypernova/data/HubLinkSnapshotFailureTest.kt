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
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, events.connected.get())
        // The host's Api reads an answer that isn't a JSON object as the server's failure.
        assertEquals(Issue.HostFault, l.link.issue)
        assertEquals(LaneKind.Far, l.link.fellBackTo)
        val line = log().single { it.content == "failed: Server, HTTP 200, bad_json" }
        assertEquals(DialResult.BadHttp, line.outcome)
        assertEquals(1, s.count("/api/overview"))
    }

    @Test
    fun aBlankSnapshot_isTheServersFailure_andKeepsNothing() {
        val s = server()
        s.snapshot = { LinkFakeServer.json("") }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertTrue(events.snapshots.isEmpty())
        assertEquals(0, s.count("/api/live"))
        assertEquals(0, events.connected.get())
        assertEquals(Issue.HostFault, l.link.issue)
        assertEquals(LaneKind.Far, l.link.fellBackTo)
        val line = log().single { it.content == "failed: Server, HTTP 200, empty_body" }
        assertEquals(DialResult.BadHttp, line.outcome)
    }

    @Test
    fun aSnapshotTheHubThrowsOn_failsTheAttempt_andTheNextOneConnects() {
        val s = server()
        events.snapshotThrows = true
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.condition == ReachState.Cut }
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
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertEquals(Issue.HostFault, l.link.issue)
        val line = log().single { it.content == "failed: Server, HTTP 500, boom" }
        assertEquals(DialResult.BadHttp, line.outcome)
        assertEquals(0, s.count("/api/live"))
    }

    @Test
    fun noRouteAnswering_failsWithoutAskingTheServer_andKeepsTheRoundsReport() {
        val s = server()
        s.health = { s.refuse(503) }
        onScreen = false
        val l = link(pairing(s.base))
        l.start()
        pump("the failure") { l.link.condition == ReachState.Cut }
        assertEquals(0, s.count("/api/overview"))
        assertEquals(Issue.NoRoute, l.link.issue)
        val tried = l.link.attempts
        assertTrue(tried != null && tried.pick == null)
        assertEquals(null, l.link.fellBackTo)
        assertTrue("no failure line of its own", logTexts().none { it.startsWith("failed: ") })
    }
}
