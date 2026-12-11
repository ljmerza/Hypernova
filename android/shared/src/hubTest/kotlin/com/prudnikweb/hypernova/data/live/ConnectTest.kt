package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.LocalNetLanes
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.usage
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Connecting (docs/PROTOCOL.md, "Live feed"): the snapshot fills the hub, then the socket opens and answers pings. */
@RunWith(RigRunner::class)
class ConnectTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    @Test fun theSnapshotFillsSessionsApprovalsAndUsageThenTheSocketOpens() {
        val in5h = rig.now + 3 * 3_600_000L
        val in7d = rig.now + 5 * 86_400_000L
        daemon.snapshot = snapshot(
            sessions = listOf(session("s1", state = "busy", lastActivityAt = 2_000), session("s2", state = "resting", lastActivityAt = 3_000)),
            approvals = listOf(approval("a1", "s1")),
            usage = usage(40.0, 10.0, in5h, in7d),
        )
        assertEquals(ReachState.Opening, rig.hub.reach.condition)
        assertFalse(rig.hub.synced)
        rig.connect()

        val hub = rig.hub
        assertTrue(hub.synced)
        // Newest activity first.
        assertEquals(listOf("s2", "s1"), hub.chats.map { it.ref })
        // s1 waits on a1: it needs the owner, whatever its state says.
        assertEquals(ChatState.YourTurn, hub.chat("s1")!!.condition)
        assertEquals(ChatState.Resting, hub.chat("s2")!!.condition)
        assertEquals(listOf("a1"), hub.pendingApprovals.map { it.ref })
        assertEquals("a1", hub.approval("s1")?.ref)
        assertEquals(0.4f, hub.allowance.shortWindow, 0.001f)
        assertEquals(0.1f, hub.allowance.weeklyWindow, 0.001f)
        assertEquals(in5h, hub.allowance.shortRefillTime)
        assertTrue(hub.allowance.heard)
        assertEquals("vega", hub.computer.name)
        assertEquals(Computer.LINUX, hub.computer.os)
        assertTrue(hub.computer.reachable)
        assertEquals(Computer.OVER_REMOTE, hub.computer.over)
    }

    @Test fun everyRequestCarriesTheToken() {
        rig.connect()
        val asked = daemon.requests.filter { it.bare == "/api/overview" || it.bare == "/api/live" }
        assertEquals(listOf("/api/overview", "/api/live"), asked.map { it.bare })
        assertTrue(asked.all { it.auth == "Bearer tok-vega" })
    }

    @Test fun theRouterProbesTheBaseUrlFirst() {
        rig.connect()
        val first = daemon.requests.indexOfFirst { it.bare == "/api/health" }
        val snap = daemon.requests.indexOfFirst { it.bare == "/api/overview" }
        assertTrue("health probe before the snapshot: ${daemon.requests.map { it.bare }}", first in 0 until snap)
    }

    /**
     * An attempt to connect waits on the router's round, and a change of network replaces that round
     * before it has run at all: the attempt goes on with the newer round. It once waited for good, and
     * the link stayed on "trying again".
     */
    @Test fun aRoundReplacedBeforeItBeganLetsTheAttemptWaitingOnItGoOn() {
        val router = LocalNetLanes(rig.platform.network, rig.platform.ticks, rig.scope, rig.pairing, rig.certs()) {}
        val attempt = rig.scope.async { router.ready("the attempt") }
        rig.scope.launch { router.retest("the network changed") }
        rig.until("the attempt goes on") { attempt.isCompleted }
        router.shut()
    }

    @Test fun aPingIsAnsweredWithAPong() {
        rig.connect()
        daemon.push(msg("beat.sent"))
        rig.until("the pong") { daemon.received.any { JSONObject(it).optString("topic") == "beat.returned" } }
    }

    @Test fun anApprovalInTheSnapshotIsAnnouncedOnceAsABannerOnScreen() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1", state = "your_turn")), approvals = listOf(approval("a1", "s1", summary = "Bash: rm -rf build")))
        rig.connect()
        rig.until("the banner") { rig.banners.any { it.ref == "a:a1" } }
        assertTrue(rig.notified.isEmpty())
        // A resync with the same approval says nothing again.
        daemon.push(msg("overview.full") { put("overview", daemon.snapshot) })
        rig.sync()
        assertEquals(1, rig.banners.count { it.ref == "a:a1" })
    }

    @Test fun offScreenAnApprovalInTheSnapshotIsANotification() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1", state = "your_turn")), approvals = listOf(approval("a1", "s1")))
        rig.visible = false
        rig.connect()
        assertEquals(listOf("a1"), rig.notified.map { it.first.ref })
        assertEquals("s1", rig.notified.single().second?.ref)
        assertTrue(rig.banners.none { it.ref == "a:a1" })
    }

    @Test fun aSnapshotWithoutAnApprovalLetsItsNotificationGo() {
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), approvals = listOf(approval("a1", "s1")))
        rig.connect()
        daemon.snapshot = snapshot(sessions = listOf(session("s1")))
        daemon.push(msg("overview.full") { put("overview", daemon.snapshot) })
        rig.until("a1 gone") { rig.hub.pendingApprovals.isEmpty() }
        assertEquals(listOf("a1"), rig.gone)
    }
}
