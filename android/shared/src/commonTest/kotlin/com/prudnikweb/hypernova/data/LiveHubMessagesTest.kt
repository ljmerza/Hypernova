package com.prudnikweb.hypernova.data

import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.util.Base64

/** Spec "Tests", 3: each kind of message from the socket reaches its part. */
class LiveHubMessagesTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    private fun connected(deviceId: String? = null): LiveHub = rig.make(pairing = rig.pairing(deviceId)).also(rig::connect)

    private fun keys(hub: LiveHub, id: String) = hub.transcript(id).map { it.key }

    private fun lan(address: String, port: Int, deviceCert: Boolean): JSONObject = JSONObject()
        .put("port", port).put("addresses", JSONArray().put(address)).put("fingerprint", "ab".repeat(32)).put("deviceCert", deviceCert)

    private fun certAnswer(): String {
        val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("ca").build()
        // Signed for the device's own key: the host's certificate store refuses one for another key.
        val (pub, priv) = rig.platform.keys.ensure()
        val mine = HeldCertificate.Builder().commonName("device").keyPair(KeyPair(pub, priv)).signedBy(ca).build()
        val b64 = Base64.getEncoder()
        return JSONObject().put("cert", b64.encodeToString(mine.certificate.encoded)).put("ca", b64.encodeToString(ca.certificate.encoded)).toString()
    }

    @Test
    fun anEventLandsInTheTranscriptAndAWithdrawnOneGoes() {
        val hub = connected()
        rig.push(LiveJson.event("s1", "e1", "I will trim the input.")) { keys(hub, "s1").contains("e1") }
        val row = hub.transcript("s1").single { it.key == "e1" } as Item.Assistant
        assertEquals("I will trim the input.", row.text)
        assertEquals(LiveJson.NOW, hub.chatTimes("s1").at("e1"))

        rig.push(LiveJson.event("s1", "e2", "Done.")) { keys(hub, "s1").contains("e2") }
        rig.push("""{"t":"event.removed","sessionId":"s1","id":"e1"}""") { !keys(hub, "s1").contains("e1") }
        assertEquals(listOf("e2"), keys(hub, "s1"))
        assertTrue("another session's chat is untouched", hub.transcript("s2").isEmpty())
    }

    @Test
    fun agentsWorkflowsAndShellsLandOnTheSessionsBoard() {
        val hub = connected()
        val agent = JSONObject().put("id", "ag1").put("sessionId", "s1").put("label", "Review the parser").put("type", "Explore")
            .put("status", "running").put("startedAt", LiveJson.NOW)
        rig.push(JSONObject().put("t", "agent").put("agent", agent).toString()) { "ag1" in hub.agents("s1").agents }
        assertEquals("Review the parser", hub.agents("s1").agents.getValue("ag1").label)

        val workflow = JSONObject().put("id", "w1").put("sessionId", "s1").put("name", "Ship it").put("status", "running")
        rig.push(JSONObject().put("t", "workflow").put("workflow", workflow).toString()) { "w1" in hub.agents("s1").workflows }

        val shell = JSONObject().put("id", "sh1").put("sessionId", "s1").put("kind", "monitor").put("status", "running").put("command", "tail -f log")
        rig.push(JSONObject().put("t", "shell").put("shell", shell).toString()) { "sh1" in hub.agents("s1").shells }
        assertTrue(hub.agents("s1").shells.getValue("sh1").monitor)

        rig.push(JSONObject().put("t", "agent").put("agent", JSONObject(agent.toString()).put("superseded", true)).toString()) {
            "ag1" !in hub.agents("s1").agents
        }
        assertTrue(hub.agents("s2").isEmpty())
    }

    @Test
    fun aSessionsChangeReachesTheList() {
        val hub = connected()
        val changed = LiveJson.session("s1", "Renamed\nsecond line", state = "working", at = LiveJson.NOW) { put("activity", "Bash: npm test") }
        rig.push(JSONObject().put("t", "session").put("session", changed).toString()) { hub.session("s1")?.name == "Renamed" }
        val s = hub.sessions.first()
        assertEquals("s1", s.id)
        assertEquals(SessionState.Working, s.state)
        assertEquals(readableLine("Bash: npm test"), s.activity)

        val fresh = LiveJson.session("s3", "Brand new", at = LiveJson.NOW + 1)
        rig.push(JSONObject().put("t", "session").put("session", fresh).toString()) { hub.session("s3") != null }
        assertTrue(hub.consumeReveal(hub.session("s3")!!))
        assertFalse(hub.consumeReveal(hub.session("s3")!!))
    }

    @Test
    fun anApprovalReachesTheStateAndItsSession() {
        val hub = connected()
        rig.push(JSONObject().put("t", "approval").put("approval", LiveJson.approval("a9", "s2", "rm -rf build")).toString()) {
            hub.pendingApprovals.any { it.id == "a9" }
        }
        assertEquals("a9", hub.approval("s2")?.id)
        assertEquals(listOf("a9"), hub.waitingAsks("s2").map { it.id })
        assertEquals(SessionState.NeedsYou, hub.session("s2")?.state)
        assertEquals(readableLine("rm -rf build"), hub.session("s2")?.activity)
    }

    @Test
    fun theUsageAndTheProvidersReachTheState() {
        val hub = connected()
        val usage = LiveJson.usage(80, 55)
        rig.push(JSONObject().put("t", "usage").put("usage", usage).toString()) { hub.usage.sevenDay > 0.54f }
        val wire = Wire.usage(usage)!!
        val reported = UsageWindow.fiveHourReported(wire.fiveHour, wire.sevenDay)
        assertEquals(if (reported) 0.80f else 0.55f, hub.usage.fiveHour, 0.001f)
        assertEquals(0.55f, hub.usage.sevenDay, 0.001f)

        val providers = JSONArray()
            .put(JSONObject().put("id", "anthropic").put("name", "Anthropic").put("kind", "anthropic").put("builtIn", true))
            .put(JSONObject().put("id", "p2").put("name", "Bedrock").put("kind", "custom"))
        rig.push(JSONObject().put("t", "providers").put("providers", providers).toString()) { hub.providers.size == 2 }
        assertEquals(listOf("anthropic", "p2"), hub.providers.map { it.id })
    }

    @Test
    fun everyOtherStateMessageReachesTheState() {
        val hub = connected()
        rig.push("""{"t":"projects","projects":[{"path":"/srv/one","name":"one","lastActivityAt":5},{"path":"/srv/two","name":"two","lastActivityAt":9}]}""") {
            hub.projects.size == 2
        }
        assertEquals(listOf("two", "one"), hub.projects.map { it.name })
        rig.push("""{"t":"account","account":{"state":"limited","limit":{"window":"seven_day","resetsAt":1900000000000},"since":7}}""") {
            hub.account.state == "limited"
        }
        val codex = JSONObject("""{"available":true,"enabled":true,"connected":true}""")
        rig.push(JSONObject().put("t", "codex").put("codex", codex).toString()) { hub.codex == CodexWire.state(codex) }
        val claude = JSONObject("""{"available":true,"version":"2.2.0"}""")
        rig.push(JSONObject().put("t", "claude").put("claude", claude).toString()) { hub.claude == ClaudeState.parse(claude) }
        rig.push("""{"t":"battery","battery":{"percent":80,"charging":true,"onAC":true}}""") { hub.mac.battery?.percent == 80 }
        rig.push("""{"t":"files","files":{"browseOutsideProjects":true}}""") { hub.mac.browseOutsideProjects == true }
        val debug = JSONObject("""{"on":true,"until":1900000000000}""")
        rig.push(JSONObject().put("t", "debug").put("debug", debug).toString()) { hub.mac.debug == ServerDebug.parse(debug) }
        rig.push("""{"t":"agent_settings","agent":"claude"}""") { hub.agentSettingsVersion == 1 }
        rig.push("""{"t":"app","app":{"versionCode":200,"versionName":"2.0.0"}}""") { hub.appUpdate?.versionCode == 200 }
        assertEquals("srv-1", hub.appUpdate?.server)
        rig.push("""{"t":"deferred","items":[{"id":"d1","sessionId":"s1","text":"later"},{"id":"d2","sessionId":"s2","text":"tomorrow"}]}""") {
            hub.deferredJson("s1").contains("d1")
        }
        assertFalse(hub.deferredJson("s1").contains("d2"))
        assertTrue(hub.scheduledJson().contains("d1") && hub.scheduledJson().contains("d2"))
        assertEquals("[]", hub.deferredJson("s9"))
        val note = JSONObject("""{"id":"n1","name":"Backups","text":"all done","to":"phone"}""")
        rig.push(JSONObject().put("t", "note").put("note", note).toString()) {
            rig.platform.notesByServer["srv-1"]?.posted?.isNotEmpty() == true
        }
        // What the host's ServerNotes posts for this note off screen, on a notifier of the test's own.
        val expected = LiveNotes()
        ServerNotes(expected, { false }) {}.arrived(ServerNote.of(note)!!)
        assertEquals(expected.posted.toList(), rig.platform.notesByServer["srv-1"]!!.posted.toList())
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aLanMessageChangesTheAddressesOnlyAndAsksNoCertificate() {
        rig.server.snapshot = LiveJson.snapshot(lan = lan("127.0.0.8", 47998, deviceCert = true))
        rig.server.reply("POST", "/v1/device/cert", 200, certAnswer())
        val hub = connected(deviceId = "dev-1")
        val probes = rig.server.count("GET", "/v1/health")

        rig.push(JSONObject().put("t", "lan").put("lan", lan("127.0.0.9", 47999, deviceCert = false)).toString()) {
            ConnLog.entries().any { it.text == "the Mac is at 127.0.0.9 on port 47999" }
        }
        rig.pump("the router to look again") { rig.server.count("GET", "/v1/health") > probes }
        rig.idle(300)
        assertEquals("the message says nothing about the certificate", 0, rig.server.count("POST", "/v1/device/cert"))
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aSnapshotHandsItsListenerToTheLinkWhichAsksForTheCertificate() {
        rig.server.reply("POST", "/v1/device/cert", 200, certAnswer())
        val hub = connected(deviceId = "dev-1")
        assertEquals(0, rig.server.count("POST", "/v1/device/cert"))

        val resync = JSONObject().put("t", "snapshot").put("snapshot", LiveJson.snapshot(lan = lan("127.0.0.7", 47997, deviceCert = false)))
        rig.push(resync.toString()) { rig.server.count("POST", "/v1/device/cert") == 1 }
        assertTrue(ConnLog.entries().any { it.text == "the Mac is at 127.0.0.7 on port 47997" })
        assertNotNull(rig.server.seen("POST", "/v1/device/cert").single().json.optString("csr").takeIf { it.isNotEmpty() })
        rig.pump("the certificate kept") { DeviceCertStore(rig.platform.storage, rig.platform.keys, "srv-1").identity() != null }
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aRestSnapshotHandsItsListenerToTheLinkToo() {
        rig.server.reply("POST", "/v1/device/cert", 200, certAnswer())
        rig.server.snapshot = LiveJson.snapshot(lan = lan("127.0.0.6", 47996, deviceCert = false))
        connected(deviceId = "dev-1")
        rig.pump("the certificate request") { rig.server.count("POST", "/v1/device/cert") == 1 }
        assertTrue(ConnLog.entries().any { it.text == "the Mac is at 127.0.0.6 on port 47996" })
    }

    @Test
    fun aSnapshotOnTheSocketReloadsTheOpenSessionsHistoryButOneByRestDoesNot() {
        rig.server.reply("GET", "/v1/sessions/s1/events") {
            rig.server.json(200, """{"events":[{"id":"h1","kind":"user","ts":1799999990000,"text":"trim the input"}]}""")
        }
        rig.server.reply("GET", "/v1/sessions/s1/agents", 200, """{"agents":[],"workflows":[],"shells":[]}""")
        val hub = connected()
        hub.opened("s1")
        rig.pump("the history") { keys(hub, "s1") == listOf("h1") }
        assertEquals(1, rig.server.count("GET", "/v1/sessions/s1/events"))

        val resync = JSONObject().put("t", "snapshot").put(
            "snapshot",
            LiveJson.snapshot(sessions = listOf(LiveJson.session("s1", "Fix the parser, again"), LiveJson.session("s2", "Write the docs"))),
        )
        rig.push(resync.toString()) { rig.server.count("GET", "/v1/sessions/s1/events") == 2 }
        assertEquals("Fix the parser, again", hub.session("s1")?.name)
        rig.pump("the reload to settle") { !hub.loadingTranscript("s1") }

        // A reconnect: the snapshot comes by REST, and the open session's history stays as it is.
        rig.now += 31_000
        hub.foreground(true)
        rig.pump("the reconnect") { rig.server.opened.get() == 2 && hub.link.state == LinkState.Connected }
        rig.idle(300)
        assertEquals(2, rig.server.count("GET", "/v1/snapshot"))
        assertEquals(2, rig.server.count("GET", "/v1/sessions/s1/events"))
    }

    @Test
    fun aPingIsAnsweredAfterEverythingBeforeIt() {
        val hub = connected()
        for (i in 1..20) rig.server.push(LiveJson.event("s1", "e$i", "line $i", LiveJson.NOW + i))
        rig.server.push("""{"t":"ping"}""")
        var seenAtPong: List<String>? = null
        rig.pump("the pong") {
            if (rig.server.fromClient.contains("""{"t":"pong"}""")) {
                seenAtPong = keys(hub, "s1")
                true
            } else {
                false
            }
        }
        assertEquals((1..20).map { "e$it" }, seenAtPong)
        assertEquals(listOf("""{"t":"pong"}"""), rig.server.fromClient.toList())
    }

    @Test
    fun aMessageThisAppDoesntKnowIsDropped() {
        val hub = connected()
        rig.server.push("""{"t":"from-the-future","x":1}""")
        rig.server.push("not json at all")
        rig.push(LiveJson.event("s1", "after", "still here")) { keys(hub, "s1") == listOf("after") }
        assertEquals(LinkState.Connected, hub.link.state)
    }
}
