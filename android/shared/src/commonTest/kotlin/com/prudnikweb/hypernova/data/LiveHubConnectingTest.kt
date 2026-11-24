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
        assertTrue(hub.sessions.isEmpty())
        assertTrue(hub.pendingApprovals.isEmpty())
        assertFalse(hub.usage.known)
        assertEquals(LinkState.Connecting, hub.link.state)
        assertEquals(0L, hub.lastHeardAt)
        val mac = hub.mac
        assertFalse(mac.online)
        assertEquals("Studio", mac.name)
        assertEquals(Mac.VIA_REMOTE, mac.via)
        assertEquals(rig.server.baseUrl, mac.url)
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

        assertEquals(listOf("s1", "s2"), hub.sessions.map { it.id })
        assertEquals("Fix the parser", hub.sessions[0].name)
        assertEquals(SessionState.NeedsYou, hub.sessions[0].state)
        // Which window the first meter shows is the host's UsageWindow's to say.
        val wire = Wire.usage(rig.server.snapshot.getJSONObject("allowance"))!!
        val reported = UsageWindow.fiveHourReported(wire.fiveHour, wire.sevenDay)
        assertEquals(if (reported) 0.25f else 0.40f, hub.usage.fiveHour, 0.001f)
        assertEquals(0.40f, hub.usage.sevenDay, 0.001f)
        assertTrue(hub.usage.known)
        assertTrue(hub.synced)
        assertEquals(listOf("a1"), hub.pendingApprovals.map { it.id })
        assertEquals("a1", hub.approval("s1")?.id)
        assertEquals(listOf("app"), hub.projects.map { it.name })
        assertEquals("/home/me/Projects", hub.projectsRoot)
        assertEquals(listOf("anthropic"), hub.providers.map { it.id })
        assertEquals(ClaudeState.parse(rig.server.snapshot.getJSONObject("claude")), hub.claude)
        assertEquals(CodexWire.state(rig.server.snapshot.getJSONObject("codex")), hub.codex)

        val mac = hub.mac
        assertTrue(mac.online)
        assertEquals(Mac.VIA_REMOTE, mac.via)
        assertEquals(rig.server.baseUrl, mac.url)
        assertEquals("studio", mac.name)
        assertEquals("1.2.3", mac.daemonVersion)
        assertEquals(Mac.LINUX, mac.platform)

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
        assertNull("nothing offered before the check", hub.appUpdate)
        hub.start()
        rig.pump("the check to fail") { hub.link.problem == Problem.AppOutdated }
        val expected = WireCheck.Fit(3, "studio", 200, "2.0.0").offer(rig.server.baseUrl)
        assertEquals(AppUpdate("2.0.0", 200, rig.server.baseUrl + "/download/android"), expected)
        assertEquals(expected, hub.link.offer)
        assertEquals("the hub's app update is the link's offer", expected, hub.appUpdate)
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
        rig.pump("the check to fail") { hub.link.problem == Problem.AppOutdated }
        assertEquals(100, hub.link.offer?.versionCode)
        assertNull(hub.appUpdate)
    }

    @Test
    fun onProtocolTwoTheAppUpdateIsTheOverviewsOffer() {
        // The check offers a newer build too, but the link is up: the app update is the state's, from the overview.
        rig.server.health = LiveJson.health(offer = LiveJson.offer(300, "3.0.0"))
        rig.server.snapshot = LiveJson.snapshot(app = LiveJson.offer(200, "2.0.0"))
        val hub = rig.make()
        rig.connect(hub)
        assertNull(hub.link.problem)
        assertEquals(200, hub.appUpdate?.versionCode)
        assertEquals("srv-1", hub.appUpdate?.server)
    }

    @Test
    fun aSnapshotThatFailsLeavesTheHubUnsyncedAndTheLinkWaiting() {
        rig.server.snapshotStatus = 500
        val hub = rig.make()
        hub.start()
        rig.pump("two failures") { rig.server.count("GET", "/api/overview") >= 2 && hub.link.retryAt != null }
        assertFalse(hub.synced)
        assertFalse(hub.mac.online)
        assertEquals(0, rig.server.opened.get())
        assertTrue(hub.link.state == LinkState.Offline || hub.link.state == LinkState.Reconnecting)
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
            rig.platform.net.netKind = NetKind.Wifi
            rig.platform.net.nets = listOf("127.0.0.1" to 8) // the same subnet: Local is worth waiting for

            val hub = rig.make()
            hub.start()
            rig.pump("the socket over Local", timeoutMs = 30_000) {
                hub.link.state == LinkState.Connected && listener.opened.get() == 1
            }
            val mac = hub.mac
            assertTrue(mac.online)
            assertEquals(Mac.VIA_LOCAL, mac.via)
            assertEquals("https://127.0.0.1:${listener.port}", mac.url)
            assertTrue(listener.count("GET", "/api/health") >= 1)
            assertEquals("the snapshot came again over Local", 1, listener.count("GET", "/api/overview"))
            assertNull(hub.link.problem)
        } finally {
            listener.close()
        }
    }
}
