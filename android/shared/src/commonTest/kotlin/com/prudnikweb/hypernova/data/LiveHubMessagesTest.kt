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
        .put("listenOn", port).put("ips", JSONArray().put(address)).put("certHash", "ab".repeat(32)).put("hasDeviceCertificate", deviceCert)

    private fun certAnswer(): String {
        val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("ca").build()
        // Signed for the device's own key: the host's certificate store refuses one for another key.
        val (pub, priv) = rig.platform.keys.ensure()
        val mine = HeldCertificate.Builder().commonName("device").keyPair(KeyPair(pub, priv)).signedBy(ca).build()
        val b64 = Base64.getEncoder()
        return JSONObject().put("certificate", b64.encodeToString(mine.certificate.encoded)).put("authority", b64.encodeToString(ca.certificate.encoded)).toString()
    }

    @Test
    fun anEventLandsInTheTranscriptAndAWithdrawnOneGoes() {
        val hub = connected()
        rig.push(LiveJson.event("s1", "e1", "I will trim the input.")) { keys(hub, "s1").contains("e1") }
        val row = hub.transcript("s1").single { it.key == "e1" } as Item.Assistant
        assertEquals("I will trim the input.", row.text)
        assertEquals(LiveJson.NOW, hub.chatTimes("s1").at("e1"))

        rig.push(LiveJson.event("s1", "e2", "Done.")) { keys(hub, "s1").contains("e2") }
        rig.push("""{"topic":"post.gone","chatRef":"s1","ref":"e1"}""") { !keys(hub, "s1").contains("e1") }
        assertEquals(listOf("e2"), keys(hub, "s1"))
        assertTrue("another session's chat is untouched", hub.transcript("s2").isEmpty())
    }

    @Test
    fun agentsWorkflowsAndShellsLandOnTheSessionsBoard() {
        val hub = connected()
        val agent = JSONObject().put("ref", "ag1").put("chatRef", "s1").put("caption", "Review the parser").put("variety", "Explore")
            .put("progress", "in_flight").put("launchTime", LiveJson.NOW)
        rig.push(JSONObject().put("topic", "worker.changed").put("worker", agent).toString()) { "ag1" in hub.agents("s1").agents }
        assertEquals("Review the parser", hub.agents("s1").agents.getValue("ag1").label)

        val workflow = JSONObject().put("ref", "w1").put("chatRef", "s1").put("handle", "Ship it").put("progress", "in_flight")
        rig.push(JSONObject().put("topic", "pipeline.changed").put("pipeline", workflow).toString()) { "w1" in hub.agents("s1").workflows }

        val shell = JSONObject().put("ref", "sh1").put("chatRef", "s1").put("category", "monitor").put("progress", "in_flight").put("invocation", "tail -f log")
        rig.push(JSONObject().put("topic", "process.changed").put("process", shell).toString()) { "sh1" in hub.agents("s1").shells }
        assertTrue(hub.agents("s1").shells.getValue("sh1").monitor)

        rig.push(JSONObject().put("topic", "worker.changed").put("worker", JSONObject(agent.toString()).put("outdated", true)).toString()) {
            "ag1" !in hub.agents("s1").agents
        }
        assertTrue(hub.agents("s2").isEmpty())
    }

    @Test
    fun aSessionsChangeReachesTheList() {
        val hub = connected()
        val changed = LiveJson.session("s1", "Renamed\nsecond line", state = "busy", at = LiveJson.NOW) { put("busyWith", "Bash: npm test") }
        rig.push(JSONObject().put("topic", "chat.changed").put("chat", changed).toString()) { hub.session("s1")?.name == "Renamed" }
        val s = hub.sessions.first()
        assertEquals("s1", s.id)
        assertEquals(SessionState.Working, s.state)
        assertEquals(readableLine("Bash: npm test"), s.activity)

        val fresh = LiveJson.session("s3", "Brand new", at = LiveJson.NOW + 1)
        rig.push(JSONObject().put("topic", "chat.changed").put("chat", fresh).toString()) { hub.session("s3") != null }
        assertTrue(hub.consumeReveal(hub.session("s3")!!))
        assertFalse(hub.consumeReveal(hub.session("s3")!!))
    }

    @Test
    fun anApprovalReachesTheStateAndItsSession() {
        val hub = connected()
        rig.push(JSONObject().put("topic", "permit.opened").put("permit", LiveJson.approval("a9", "s2", "rm -rf build")).toString()) {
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
        rig.push(JSONObject().put("topic", "allowance.changed").put("allowance", usage).toString()) { hub.usage.sevenDay > 0.54f }
        val wire = Wire.usage(usage)!!
        val reported = UsageWindow.fiveHourReported(wire.fiveHour, wire.sevenDay)
        assertEquals(if (reported) 0.80f else 0.55f, hub.usage.fiveHour, 0.001f)
        assertEquals(0.55f, hub.usage.sevenDay, 0.001f)

        val providers = JSONArray()
            .put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "anthropic").put("shipped", true))
            .put(JSONObject().put("ref", "p2").put("handle", "Bedrock").put("category", "self_hosted"))
        rig.push(JSONObject().put("topic", "backends.changed").put("backends", providers).toString()) { hub.providers.size == 2 }
        assertEquals(listOf("anthropic", "p2"), hub.providers.map { it.id })
    }

    @Test
    fun everyOtherStateMessageReachesTheState() {
        val hub = connected()
        rig.push("""{"topic":"workspaces.changed","workspaces":[{"location":"/srv/one","handle":"one","recentTime":5},{"location":"/srv/two","handle":"two","recentTime":9}]}""") {
            hub.projects.size == 2
        }
        assertEquals(listOf("two", "one"), hub.projects.map { it.name })
        rig.push("""{"topic":"identity.changed","identity":{"condition":"capped","cap":{"bucket":"weekly_window","refillTime":1900000000000},"beganTime":7}}""") {
            hub.account.state == "capped"
        }
        val codex = JSONObject("""{"present":true,"isOn":true,"linked":true}""")
        rig.push(JSONObject().put("topic", "codex.changed").put("codex", codex).toString()) { hub.codex == CodexWire.state(codex) }
        val claude = JSONObject("""{"present":true,"release":"2.2.0"}""")
        rig.push(JSONObject().put("topic", "claude.changed").put("claude", claude).toString()) { hub.claude == ClaudeState.parse(claude) }
        rig.push("""{"topic":"power.changed","power":{"charge":80,"plugged":true,"onMains":true}}""") { hub.mac.battery?.percent == 80 }
        rig.push("""{"topic":"browsing.changed","browsing":{"openBeyondWorkspaces":true}}""") { hub.mac.browseOutsideProjects == true }
        val debug = JSONObject("""{"engaged":true,"endTime":1900000000000}""")
        rig.push(JSONObject().put("topic", "tracing.changed").put("tracing", debug).toString()) { hub.mac.debug == ServerDebug.parse(debug) }
        rig.push("""{"topic":"preferences.changed","engine":"claude"}""") { hub.agentSettingsVersion == 1 }
        rig.push("""{"topic":"latest_apk.changed","latestApk":{"build":200,"release":"2.0.0"}}""") { hub.appUpdate?.versionCode == 200 }
        assertEquals("srv-1", hub.appUpdate?.server)
        rig.push("""{"topic":"later.changed","scheduled":[{"ref":"d1","chatRef":"s1","content":"later"},{"ref":"d2","chatRef":"s2","content":"tomorrow"}]}""") {
            hub.deferredJson("s1").contains("d1")
        }
        assertFalse(hub.deferredJson("s1").contains("d2"))
        assertTrue(hub.scheduledJson().contains("d1") && hub.scheduledJson().contains("d2"))
        assertEquals("[]", hub.deferredJson("s9"))
        val note = JSONObject("""{"ref":"n1","handle":"Backups","content":"all done","toward":"handset"}""")
        rig.push(JSONObject().put("topic", "notice.raised").put("notice", note).toString()) {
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
        rig.server.reply("POST", "/api/phones/certificate", 200, certAnswer())
        val hub = connected(deviceId = "dev-1")
        val probes = rig.server.count("GET", "/api/health")

        rig.push(JSONObject().put("topic", "local_net.changed").put("localNet", lan("127.0.0.9", 47999, deviceCert = false)).toString()) {
            ConnLog.entries().any { it.text == "the Mac is at 127.0.0.9 on port 47999" }
        }
        rig.pump("the router to look again") { rig.server.count("GET", "/api/health") > probes }
        rig.idle(300)
        assertEquals("the message says nothing about the certificate", 0, rig.server.count("POST", "/api/phones/certificate"))
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aSnapshotHandsItsListenerToTheLinkWhichAsksForTheCertificate() {
        rig.server.reply("POST", "/api/phones/certificate", 200, certAnswer())
        val hub = connected(deviceId = "dev-1")
        assertEquals(0, rig.server.count("POST", "/api/phones/certificate"))

        val resync = JSONObject().put("topic", "overview.full").put("overview", LiveJson.snapshot(lan = lan("127.0.0.7", 47997, deviceCert = false)))
        rig.push(resync.toString()) { rig.server.count("POST", "/api/phones/certificate") == 1 }
        assertTrue(ConnLog.entries().any { it.text == "the Mac is at 127.0.0.7 on port 47997" })
        assertNotNull(rig.server.seen("POST", "/api/phones/certificate").single().json.optString("certRequest").takeIf { it.isNotEmpty() })
        rig.pump("the certificate kept") { DeviceCertStore(rig.platform.storage, rig.platform.keys, "srv-1").identity() != null }
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aRestSnapshotHandsItsListenerToTheLinkToo() {
        rig.server.reply("POST", "/api/phones/certificate", 200, certAnswer())
        rig.server.snapshot = LiveJson.snapshot(lan = lan("127.0.0.6", 47996, deviceCert = false))
        connected(deviceId = "dev-1")
        rig.pump("the certificate request") { rig.server.count("POST", "/api/phones/certificate") == 1 }
        assertTrue(ConnLog.entries().any { it.text == "the Mac is at 127.0.0.6 on port 47996" })
    }

    @Test
    fun aSnapshotOnTheSocketReloadsTheOpenSessionsHistoryButOneByRestDoesNot() {
        rig.server.reply("GET", "/api/chats/s1/posts") {
            rig.server.json(200, """{"posts":[{"ref":"h1","category":"user","stamp":1799999990000,"content":"trim the input"}]}""")
        }
        rig.server.reply("GET", "/api/chats/s1/workers", 200, """{"workers":[],"pipelines":[],"processes":[]}""")
        val hub = connected()
        hub.opened("s1")
        rig.pump("the history") { keys(hub, "s1") == listOf("h1") }
        assertEquals(1, rig.server.count("GET", "/api/chats/s1/posts"))

        val resync = JSONObject().put("topic", "overview.full").put(
            "overview",
            LiveJson.snapshot(sessions = listOf(LiveJson.session("s1", "Fix the parser, again"), LiveJson.session("s2", "Write the docs"))),
        )
        rig.push(resync.toString()) { rig.server.count("GET", "/api/chats/s1/posts") == 2 }
        assertEquals("Fix the parser, again", hub.session("s1")?.name)
        rig.pump("the reload to settle") { !hub.loadingTranscript("s1") }

        // A reconnect: the snapshot comes by REST, and the open session's history stays as it is.
        rig.now += 31_000
        hub.foreground(true)
        rig.pump("the reconnect") { rig.server.opened.get() == 2 && hub.link.state == LinkState.Connected }
        rig.idle(300)
        assertEquals(2, rig.server.count("GET", "/api/overview"))
        assertEquals(2, rig.server.count("GET", "/api/chats/s1/posts"))
    }

    @Test
    fun aPingIsAnsweredAfterEverythingBeforeIt() {
        val hub = connected()
        for (i in 1..20) rig.server.push(LiveJson.event("s1", "e$i", "line $i", LiveJson.NOW + i))
        rig.server.push(LiveJson.BEAT)
        var seenAtPong: List<String>? = null
        rig.pump("the pong") {
            if (rig.server.fromClient.contains(LiveJson.BEAT_BACK)) {
                seenAtPong = keys(hub, "s1")
                true
            } else {
                false
            }
        }
        assertEquals((1..20).map { "e$it" }, seenAtPong)
        assertEquals(listOf(LiveJson.BEAT_BACK), rig.server.fromClient.toList())
    }

    @Test
    fun messagesInTheOldWireNamesAreNoLongerRead() {
        // Change 4: protocol 1's names (`t`, `event`, `session`, `ping`…) mean nothing any more.
        val hub = connected()
        val oldEvent = JSONObject().put("t", "event").put("sessionId", "s1")
            .put("event", JSONObject().put("id", "old1").put("kind", "assistant").put("ts", LiveJson.NOW).put("text", "old words"))
        rig.server.push(oldEvent.toString())
        val oldSession = JSONObject().put("id", "s1").put("title", "Renamed the old way").put("state", "working")
        rig.server.push(JSONObject().put("t", "session").put("session", oldSession).toString())
        rig.server.push("""{"t":"ping"}""")
        // An event in the new names, written with the old `t` beside the new `topic`'s place left empty: not read either.
        rig.server.push(JSONObject(LiveJson.event("s1", "half", "half old")).apply { put("t", remove("topic")) }.toString())
        // The same event in the new names lands, after all of the above.
        rig.push(LiveJson.event("s1", "new1", "new words")) { keys(hub, "s1").contains("new1") }
        assertEquals(listOf("new1"), keys(hub, "s1"))
        assertEquals("Fix the parser", hub.session("s1")?.name)
        assertEquals(SessionState.Idle, hub.session("s1")?.state)
        rig.idle(200)
        assertTrue("an old ping is not answered", rig.server.fromClient.isEmpty())
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun aMessageThisAppDoesntKnowIsDropped() {
        val hub = connected()
        rig.server.push("""{"topic":"from.the.future","x":1}""")
        rig.server.push("not json at all")
        rig.push(LiveJson.event("s1", "after", "still here")) { keys(hub, "s1") == listOf("after") }
        assertEquals(LinkState.Connected, hub.link.state)
    }
}
