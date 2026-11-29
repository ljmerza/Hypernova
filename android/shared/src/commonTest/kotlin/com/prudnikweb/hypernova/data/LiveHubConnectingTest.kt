package com.prudnikweb.hypernova.data

import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** Spec "Tests", 2: connecting fills the hub from the snapshot, then opens the socket. */
class LiveHubConnectingTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    @Test
    fun beforeTheFirstSnapshotTheHubIsEmptyAndOfflineUnderThePairingsName() {
        val hub = rig.make()
        assertFalse(hub.synced)
        assertTrue(hub.chats.isEmpty())
        assertTrue(hub.pendingApprovals.isEmpty())
        assertFalse(hub.allowance.heard)
        assertEquals(ReachState.Opening, hub.reach.condition)
        assertEquals(0L, hub.lastHeardAt)
        val mac = hub.computer
        assertFalse(mac.reachable)
        assertEquals("Studio", mac.name)
        assertEquals(Computer.OVER_REMOTE, mac.over)
        assertEquals(rig.server.baseUrl, mac.link)
        rig.idle(200)
        assertTrue("nothing is asked before start()", rig.server.requests.isEmpty())
    }

    @Test
    fun theSnapshotFillsSessionsUsageMacSyncedAndApprovalsThenTheSocketOpens() {
        rig.server.snapshot = LiveJson.snapshot(
            sessions = listOf(
                LiveJson.session("s1", "Fix the parser", state = "your_turn") { put("openPermitRefs", org.json.JSONArray().put("a1")) },
                LiveJson.session("s2", "Write the docs", at = LiveJson.NOW - 120_000),
            ),
            approvals = listOf(LiveJson.approval("a1", "s1", "npm test")),
        )
        rig.visible = true // on screen: the approval is a banner, not onApproval
        val hub = rig.make()
        rig.connect(hub)

        assertEquals(listOf("s1", "s2"), hub.chats.map { it.ref })
        assertEquals("Fix the parser", hub.chats[0].name)
        assertEquals(ChatState.YourTurn, hub.chats[0].condition)
        // Which window the first meter shows is the host's UsageWindow's to say.
        val wire = Decode.allowance(rig.server.snapshot.getJSONObject("allowance"))!!
        val reported = UsageWindow.fiveHourReported(wire.shortWindow, wire.weeklyWindow)
        assertEquals(if (reported) 0.25f else 0.40f, hub.allowance.shortWindow, 0.001f)
        assertEquals(0.40f, hub.allowance.weeklyWindow, 0.001f)
        assertTrue(hub.allowance.heard)
        assertTrue(hub.synced)
        assertEquals(listOf("a1"), hub.pendingApprovals.map { it.ref })
        assertEquals("a1", hub.approval("s1")?.ref)
        assertEquals(listOf("app"), hub.workspaces.map { it.name })
        assertEquals("/home/me/Projects", hub.workspacesRoot)
        assertEquals(listOf("anthropic"), hub.backends.map { it.ref })
        assertEquals(ClaudeFacts.read(rig.server.snapshot.getJSONObject("claude")), hub.claude)
        assertEquals(CodexDecode.facts(rig.server.snapshot.getJSONObject("codex")), hub.codex)

        val mac = hub.computer
        assertTrue(mac.reachable)
        assertEquals(Computer.OVER_REMOTE, mac.over)
        assertEquals(rig.server.baseUrl, mac.link)
        assertEquals("studio", mac.name)
        assertEquals("1.2.3", mac.release)
        assertEquals(Computer.LINUX, mac.os)

        // The version check, then the overview, then the live feed; all with the pairing's token.
        val routes = rig.server.requests.map { it.route }
        assertTrue(routes.indexOf("/api/health") >= 0)
        assertTrue(routes.lastIndexOf("/api/health") < routes.indexOf("/api/overview"))
        assertTrue(routes.indexOf("/api/overview") < routes.indexOf("/api/live"))
        assertEquals("Bearer ${LiveRig.TOKEN}", rig.server.seen("GET", "/api/overview").single().auth)
        assertEquals("Bearer ${LiveRig.TOKEN}", rig.server.seen("GET", "/api/live").single().auth)
        assertEquals(1, rig.server.opened.get())
        // Protocol 2: every request the app made, the socket's upgrade included, said so.
        assertEquals(rig.server.requests.map { "2" }, rig.server.requests.map { it.protocol })
    }

    @Test
    fun lastHeardAtIsTheLinksAndFollowsTheSocket() {
        val hub = rig.make()
        rig.connect(hub)
        assertEquals("heard when the socket opened", LiveJson.NOW, hub.lastHeardAt)

        rig.now += 5_000
        rig.push("""{"topic":"preferences.changed"}""") { hub.agentSettingsVersion == 1 }
        assertEquals(LiveJson.NOW + 5_000, hub.lastHeardAt)

        rig.now += 7_000
        rig.push(LiveJson.BEAT) { rig.server.fromClient.contains(LiveJson.BEAT_BACK) }
        assertEquals(LiveJson.NOW + 12_000, hub.lastHeardAt)

        rig.now += 3_000
        rig.push("""{"topic":"something.new"}""") { hub.lastHeardAt == LiveJson.NOW + 15_000 }
    }

    @Test
    fun aServerOnANewerProtocolOffersItsNewerAppAsTheHubsAppUpdate() {
        // Change 4: the version check says protocol 3 and offers build 200, above this app's 100.
        rig.server.health = LiveJson.health(wireVersion = 3, offer = LiveJson.offer(200, "2.0.0"))
        val hub = rig.make()
        assertNull("nothing offered before the check", hub.appUpgrade)
        hub.start()
        rig.pump("the check to fail") { hub.reach.issue == Issue.AppOutdated }
        val expected = WireCheck.Fit(3, "studio", 200, "2.0.0").offer(rig.server.baseUrl)
        assertEquals(AppOffer("2.0.0", 200, rig.server.baseUrl + "/download/android"), expected)
        assertEquals(expected, hub.reach.offer)
        assertEquals("the hub's app update is the link's offer", expected, hub.appUpgrade)
        assertFalse(hub.synced)
        assertEquals("the overview it can't read isn't asked for", 0, rig.server.count("GET", "/api/overview"))
        assertEquals(0, rig.server.opened.get())
    }

    @Test
    fun anOfferNoNewerThanThisAppIsNoAppUpdate() {
        // Protocol 3 again, but the build offered is this app's own (100): the state's app update stands (none).
        rig.server.health = LiveJson.health(wireVersion = 3, offer = LiveJson.offer(100, "1.0.0"))
        val hub = rig.make()
        hub.start()
        rig.pump("the check to fail") { hub.reach.issue == Issue.AppOutdated }
        assertEquals(100, hub.reach.offer?.build)
        assertNull(hub.appUpgrade)
    }

    @Test
    fun onProtocolTwoTheAppUpdateIsTheOverviewsOffer() {
        // The check offers a newer build too, but the link is up: the app update is the state's, from the overview.
        rig.server.health = LiveJson.health(offer = LiveJson.offer(300, "3.0.0"))
        rig.server.snapshot = LiveJson.snapshot(app = LiveJson.offer(200, "2.0.0"))
        val hub = rig.make()
        rig.connect(hub)
        assertNull(hub.reach.issue)
        assertEquals(200, hub.appUpgrade?.build)
        assertEquals("srv-1", hub.appUpgrade?.server)
    }

    @Test
    fun aSnapshotThatFailsLeavesTheHubUnsyncedAndTheLinkWaiting() {
        rig.server.snapshotStatus = 500
        val hub = rig.make()
        hub.start()
        rig.pump("two failures") { rig.server.count("GET", "/api/overview") >= 2 && hub.reach.nextTryTime != null }
        assertFalse(hub.synced)
        assertFalse(hub.computer.reachable)
        assertEquals(0, rig.server.opened.get())
        assertTrue(hub.reach.condition == ReachState.Cut || hub.reach.condition == ReachState.Reopening)
    }

    @Test
    fun overTheLocalListenerMacSaysLocalAndItsAddress() {
        // The listener: https on 127.0.0.1 with its own certificate, pinned by the snapshot's fingerprint.
        val cert = HeldCertificate.Builder().commonName("listener").addSubjectAlternativeName("127.0.0.1").build()
        val listener = LiveServer(tls = cert)
        try {
            val pin = MessageDigest.getInstance("SHA-256").digest(cert.certificate.encoded).joinToString("") { "%02x".format(it) }
            val lan = JSONObject().put("listenOn", listener.port).put("ips", org.json.JSONArray().put("127.0.0.1"))
                .put("certHash", pin).put("hasDeviceCertificate", true)
            rig.server.snapshot = LiveJson.snapshot(lan = lan)
            listener.snapshot = rig.server.snapshot
            rig.platform.net.netKind = Carrier.Wireless
            rig.platform.net.nets = listOf("127.0.0.1" to 8) // the same subnet: Local is worth waiting for

            val hub = rig.make()
            hub.start()
            rig.pump("the socket over Local", timeoutMs = 30_000) {
                hub.reach.condition == ReachState.Open && listener.opened.get() == 1
            }
            val mac = hub.computer
            assertTrue(mac.reachable)
            assertEquals(Computer.OVER_LOCAL, mac.over)
            assertEquals("https://127.0.0.1:${listener.port}", mac.link)
            assertTrue(listener.count("GET", "/api/health") >= 1)
            assertEquals("the snapshot came again over Local", 1, listener.count("GET", "/api/overview"))
            assertNull(hub.reach.issue)
        } finally {
            listener.close()
        }
    }
}
