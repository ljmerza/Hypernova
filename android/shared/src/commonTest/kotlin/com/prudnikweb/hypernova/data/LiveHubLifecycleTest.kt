package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec "Tests", 6: foreground(false), foreground(true), pause(), close() and retry(). */
class LiveHubLifecycleTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    private fun snapshots() = rig.server.count("GET", "/api/overview")

    @Test
    fun foregroundFalseDoesNothing() {
        val hub = rig.make()
        rig.connect(hub)
        hub.pause()
        rig.pump("the pause") { hub.reach.condition == ReachState.Cut }
        val before = rig.server.requests.size
        hub.inView(false)
        rig.idle(400)
        assertEquals(ReachState.Cut, hub.reach.condition)
        assertEquals(before, rig.server.requests.size)

        // Not even a silent socket's check.
        val other = LiveRig()
        try {
            val h2 = other.make()
            other.connect(h2)
            other.now += 60_000
            h2.inView(false)
            other.idle(300)
            assertEquals(1, other.server.count("GET", "/api/overview"))
            assertEquals(1, other.server.opened.get())
        } finally {
            other.close()
        }
    }

    @Test
    fun foregroundTrueBringsAPausedLinkBack() {
        val hub = rig.make()
        rig.connect(hub)
        hub.pause()
        rig.pump("the pause") { hub.reach.condition == ReachState.Cut }
        hub.inView(true)
        rig.pump("the socket again") { hub.reach.condition == ReachState.Open && rig.server.opened.get() == 2 }
        assertEquals(2, snapshots())
    }

    @Test
    fun foregroundTrueChecksASocketThatWentSilent() {
        val hub = rig.make()
        rig.connect(hub)
        rig.now += 10_000
        hub.inView(true)
        rig.idle(300)
        assertEquals("heard from recently: left alone", 1, snapshots())

        rig.now += 25_000
        hub.inView(true)
        rig.pump("a fresh socket") { rig.server.opened.get() == 2 && hub.reach.condition == ReachState.Open }
        assertEquals(2, snapshots())
    }

    @Test
    fun foregroundTrueCountsTheApprovalsOnScreenAsSeen() {
        // An agent's approval waits 10 s before it is announced; coming to the screen first counts it seen.
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1", agentId = "ag1")))
        val hub = rig.make()
        rig.connect(hub)
        rig.visible = true
        hub.inView(true)
        rig.visible = false
        rig.later(11_000)
        assertTrue(rig.approvals.isEmpty())
    }

    @Test
    fun withoutForegroundTheAgentsApprovalIsAnnounced() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1", agentId = "ag1")))
        val hub = rig.make()
        rig.connect(hub)
        rig.visible = true
        hub.inView(false) // does nothing: the approval is not counted seen
        rig.visible = false
        rig.later(11_000)
        assertEquals(listOf("a1"), rig.approvals.map { it.first.ref })
    }

    @Test
    fun foregroundTrueWorksOutTheUsageAgain() {
        val hub = rig.make()
        rig.connect(hub)
        val wire = Decode.allowance(rig.server.snapshot.getJSONObject("allowance"))!!
        assertTrue("the five-hour window is the first meter's", UsageWindow.fiveHourReported(wire.shortWindow, wire.weeklyWindow))
        assertEquals(0.25f, hub.allowance.shortWindow, 0.001f)
        rig.now += 3_700_000 // past the five-hour window's reset, with no timer run
        hub.inView(true)
        assertEquals("at once, before any reconnect could", 0f, hub.allowance.shortWindow, 0f)
    }

    @Test
    fun pauseTakesTheLinkOfflineAndClosesTheSocketUntilForeground() {
        val hub = rig.make()
        rig.connect(hub)
        hub.pause()
        assertEquals(ReachState.Cut, hub.reach.condition)
        assertTrue(!hub.computer.reachable)
        rig.pump("the socket to close") { rig.server.gone.get() == 1 }
        val before = rig.server.requests.size
        hub.tryAgain()
        rig.later(120_000)
        rig.idle(300)
        assertEquals("no retries while paused", before, rig.server.requests.size)
    }

    @Test
    fun closeStopsTheLinkAndTheStatesTimers() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1", agentId = "ag1")))
        val hub = rig.make()
        rig.connect(hub)
        hub.shut()
        rig.pump("the socket to close") { rig.server.gone.get() == 1 }
        val before = rig.server.requests.size
        hub.tryAgain()
        hub.inView(true)
        hub.start()
        rig.later(120_000)
        rig.idle(300)
        assertEquals(before, rig.server.requests.size)
        assertEquals(1, rig.server.opened.get())
        assertTrue("the state's timer for the agent's approval was cancelled", rig.approvals.isEmpty())
        assertTrue(rig.platform.net.stopped.get() >= 1)
        assertTrue(rig.platform.screenWatch.stopped.get() >= 1)
    }

    @Test
    fun retryTriesAgainAtOnceInsteadOfWaiting() {
        rig.server.snapshotStatus = 500
        val hub = rig.make()
        hub.start()
        rig.pump("a retry scheduled") { snapshots() >= 2 && hub.reach.nextTryTime != null }
        val alarm = rig.platform.alarms.single()
        assertTrue(alarm.sets.last() > 0)
        assertNotNull(alarm.pending)
        val tried = snapshots()

        rig.server.snapshotStatus = 200
        hub.tryAgain()
        rig.pump("the socket") { hub.reach.condition == ReachState.Open }
        assertEquals(tried + 1, snapshots())
        assertNull("the scheduled try was called off", alarm.pending)

        hub.tryAgain()
        rig.idle(300)
        assertEquals("connected: retry does nothing", tried + 1, snapshots())
    }

    @Test
    fun theScheduledTryGoesWhenItsAlarmRings() {
        rig.server.snapshotStatus = 500
        val hub = rig.make()
        hub.start()
        rig.pump("a retry scheduled") { snapshots() >= 2 && hub.reach.nextTryTime != null }
        rig.server.snapshotStatus = 200
        rig.platform.alarms.single().ring()
        rig.pump("the socket") { hub.reach.condition == ReachState.Open }
    }
}
