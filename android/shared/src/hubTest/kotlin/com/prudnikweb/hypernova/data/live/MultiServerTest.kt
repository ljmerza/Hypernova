package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two paired computers (data/Servers.kt, data/Kernel.kt): a hub each, the active one on screen and the
 * other watched in the background. An answer goes to the computer the approval waits on, as
 * [com.prudnikweb.hypernova.data.Kernel.hubForApproval] picks it with [Servers.approvalTarget].
 */
@RunWith(RigRunner::class)
class MultiServerTest {
    private val dispatcher = StandardTestDispatcher()
    private val vega = FakeDaemon("vega")
    private val atlas = FakeDaemon("atlas")
    private val active by lazy { HubRig(vega, serverId = Servers.LEGACY_ID, dispatcher = dispatcher) }
    // Watched in the background: not the computer on screen.
    private val watched by lazy { HubRig(atlas, serverId = "atlas", dispatcher = dispatcher).also { it.visible = false } }

    @After fun tearDown() {
        active.close()
        watched.close()
    }

    private fun connectBoth() {
        vega.snapshot = snapshot("vega", sessions = listOf(session("z-1", state = "busy")))
        atlas.snapshot = snapshot("atlas", sessions = listOf(session("g-1", state = "busy"), session("g-2")))
        active.connect()
        watched.connect()
    }

    /** What Core.hubForApproval does, over these two hubs. */
    private fun hubFor(server: String?, approvalId: String) =
        Servers.approvalTarget(server, approvalId, Servers.LEGACY_ID, mapOf(Servers.LEGACY_ID to active.hub.pendingApprovals.map { it.ref }, "atlas" to watched.hub.pendingApprovals.map { it.ref }))
            ?.let { if (it == Servers.LEGACY_ID) active.hub else watched.hub }

    @Test fun eachHubHasItsOwnServersSessionsAndToken() {
        connectBoth()
        assertEquals(listOf("z-1"), active.hub.chats.map { it.ref })
        assertEquals(setOf("g-1", "g-2"), watched.hub.chats.map { it.ref }.toSet())
        assertEquals("vega", active.hub.computer.name)
        assertEquals("atlas", watched.hub.computer.name)
        assertTrue(vega.requests.filter { it.bare != "/api/health" }.all { it.auth == "Bearer tok-vega" })
        assertTrue(atlas.requests.filter { it.bare != "/api/health" }.all { it.auth == "Bearer tok-atlas" })
    }

    @Test fun theWatchedHubsApprovalIsANotificationNotABanner() {
        connectBoth()
        watched.push(msg("permit.opened") { put("permit", approval("g-a1", "g-1")) }) { watched.notified.isNotEmpty() }
        assertEquals("g-a1", watched.notified.single().first.ref)
        assertTrue(watched.banners.isEmpty())
        assertTrue(active.hub.pendingApprovals.isEmpty())
    }

    @Test fun anAnswerFromTheWidgetGoesToTheServerTheApprovalWaitsOn() {
        connectBoth()
        watched.push(msg("permit.opened") { put("permit", approval("g-a1", "g-1")) }) { watched.hub.pendingApprovals.isNotEmpty() }
        active.push(msg("permit.opened") { put("permit", approval("z-a1", "z-1")) }) { active.hub.pendingApprovals.isNotEmpty() }
        atlas.ok("POST", "/api/permits/g-a1")
        vega.ok("POST", "/api/permits/z-a1")

        // The widget names no computer: the one whose list has the approval.
        val h = hubFor(null, "g-a1")
        assertTrue(h === watched.hub)
        assertTrue(watched.call { h!!.answerApproval("g-a1", Ruling.Grant) })
        assertEquals(1, atlas.count("POST", "/api/permits/g-a1"))
        assertEquals(0, vega.requests.count { it.bare.startsWith("/api/permits/") })

        assertTrue(hubFor(null, "z-a1") === active.hub)
        // One nobody has: the active computer.
        assertTrue(hubFor(null, "nobody's") === active.hub)
    }

    @Test fun aNotificationNamesItsServerAndGoesThereEvenWithTheApprovalGone() {
        connectBoth()
        // The named computer, whatever the lists say; never another in its place.
        assertTrue(hubFor("atlas", "z-a1") === watched.hub)
        assertEquals(null, Servers.approvalTarget("forgotten", "x", Servers.LEGACY_ID, mapOf(Servers.LEGACY_ID to emptyList(), "atlas" to emptyList())))
    }

    @Test fun theChipCountsTheOtherServersNeedsYouWhileTheyAreFresh() {
        connectBoth()
        watched.push(msg("permit.opened") { put("permit", approval("g-a1", "g-1")) }) { watched.hub.pendingApprovals.isNotEmpty() }
        fun statuses() = listOf(
            ServerStatus(Servers.LEGACY_ID, active.hub.computer.name, active.hub.reach.condition, Servers.needsYou(active.hub.chats), active = true),
            ServerStatus("atlas", watched.hub.computer.name, watched.hub.reach.condition, Servers.needsYou(watched.hub.chats), active = false),
        )
        assertEquals(1, Servers.needsYou(watched.hub.chats))
        assertEquals(1, Servers.elsewhere(statuses()))
        assertEquals(ReachState.Open, Servers.worst(statuses().map { it.state }))

        // The watched server goes away for good: its count no longer counts.
        atlas.down = true
        atlas.closeSocket()
        watched.until("atlas offline") { watched.hub.reach.condition == ReachState.Reopening && watched.hub.reach.nextTryTime != null }
        watched.advance(30_100)
        watched.until("atlas Offline") { watched.hub.reach.condition == ReachState.Cut }
        assertEquals(0, Servers.elsewhere(statuses()))
        assertEquals(ReachState.Cut, Servers.worst(statuses().map { it.state }))
        assertEquals(ReachState.Open, active.hub.reach.condition)
    }

    @Test fun oneServerGoingAwayLeavesTheOtherLinked() {
        connectBoth()
        vega.down = true
        vega.closeSocket()
        active.until("vega reconnecting") { active.hub.reach.condition != ReachState.Open }
        assertEquals(ReachState.Open, watched.hub.reach.condition)
        // Still answering: its socket carries on.
        watched.sync()
        assertEquals(1, atlas.opened.get())
    }
}
