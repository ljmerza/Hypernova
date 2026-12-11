package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.ClientLogTooOld
import com.prudnikweb.hypernova.data.DialLog
import com.prudnikweb.hypernova.data.DebugHead
import com.prudnikweb.hypernova.data.DebugLog
import com.prudnikweb.hypernova.data.DebugLogger
import com.prudnikweb.hypernova.data.DebugSendFlow
import com.prudnikweb.hypernova.data.DebugSendState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Transfer
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

/**
 * The debug log with the real hub, the real socket and the real requests: what a session's content does
 * to the file (nothing), and Send logs, end to end, against a daemon that takes it and one that's too old.
 */
@RunWith(RigRunner::class)
class DebugLogHubTest {
    private val daemon = FakeDaemon("vega")
    private val rig by lazy { HubRig(daemon) }
    private val root: File = Files.createTempDirectory("debug-hub").toFile()
    private lateinit var logger: DebugLogger

    @Before fun setUp() {
        logger = DebugLogger(File(root, "logs"), rig.storage.prefs("debuglog-hub-test"), DebugHead("1.2.3 (45)", "debug build", "Test OS", "Test Model"))
        DebugLog.use(logger)
    }

    @After fun tearDown() {
        logger.turnOff()
        logger.flush()
        DebugLog.use(null)
        rig.close()
        root.deleteRecursively()
    }

    private fun turnOn() {
        logger.turnOn()
        DebugLog.use(logger)
    }

    private fun text(): String {
        assertTrue(logger.flush(10_000))
        return File(logger.folder, "debug.log").readText()
    }

    /** A session whose every word of content is planted. */
    private fun planted(id: String) = session(id, state = "busy", title = "PLANTEDTITLE") {
        put("workFolder", "/home/me/PLANTEDFOLDER").put("workspaceName", "PLANTEDPROJECT").put("busyWith", "Bash: PLANTEDACTIVITY").put("handle", "PLANTEDNAME")
    }

    @Test fun whatASessionSaysStaysOutOfTheFile() {
        turnOn()
        daemon.snapshot = snapshot(sessions = listOf(planted("s1")), approvals = listOf(approval("a1", "s1", summary = "Bash: PLANTEDCOMMAND")))
        rig.connect()
        // The live feed: a reply, a tool's arguments, a new session, an approval, a broken message.
        rig.push(msg("post.added") { put("chatRef", "s1").put("post", JSONObject().put("ref", "e1").put("category", "assistant").put("content", "PLANTEDREPLY")) }) { true }
        rig.push(msg("post.added") { put("chatRef", "s1").put("post", JSONObject().put("ref", "e2").put("category", "call").put("function", "Bash").put("toolArgs", JSONObject().put("command", "PLANTEDARGS")).put("printout", "PLANTEDOUTPUT")) }) { true }
        rig.push(msg("chat.changed") { put("chat", planted("s2")) }) { rig.hub.chat("s2") != null }
        daemon.socket!!.send("{\"t\":\"event\" PLANTEDBROKEN")
        // Requests with content going out and a refusal with the server's words coming back.
        daemon.on("POST", "/api/chats/s1/say") { refusal(409, "occupied", "PLANTEDSERVERWORDS") }
        rig.call { rig.hub.deliver("s1", "PLANTEDPROMPT") }
        daemon.on("POST", "/api/chats/s1/retitle") { refusal(400, "handle_wrong", "PLANTEDSERVERWORDS") }
        rig.call { rig.hub.renameSession("s1", "PLANTEDNEWNAME") }
        daemon.on("POST", "/api/uploads") { FakeDaemon.json(200, JSONObject().put("upload", JSONObject().put("location", "/x/PLANTEDATTACHED").put("handle", "PLANTEDATTACHED").put("byteCount", 1))) }
        rig.call { rig.hub.transfer(Transfer("PLANTEDFILE.txt", "text/plain", 1) { it.write(65) }) }
        daemon.closeSocket(1001, "going away PLANTEDREASON")
        waitFor("the requests' lines") { text().contains("/api/chats/s1/retitle") }

        val text = text()
        // It is logging: the things that should be there are.
        assertTrue(text, text.contains("\"chat.changed\","))
        assertTrue(text, text.contains("\"post.added\","))
        assertTrue(text, text.contains("session s1"))
        assertTrue(text, text.contains("\"unreadable\""))
        assertTrue(text, text.contains("POST /api/chats/s1/say"))
        assertTrue(text, text.contains("POST /api/uploads"))
        assertTrue(text, text.contains("live socket to vega open"))
        assertTrue(text, text.contains("GET /api/overview: 200"))
        // The connection log's events come along.
        assertTrue(text, text.contains("starting the link") || text.contains("the live socket is open"))
        // And nothing of the content, or the token.
        assertFalse(text.lines().firstOrNull { "PLANTED" in it }.orEmpty(), text.contains("PLANTED"))
        assertFalse(text, text.contains(rig.pairing.secret))
    }

    @Test fun offNothingIsWrittenHoweverBusyItIs() {
        daemon.snapshot = snapshot(sessions = listOf(planted("s1")))
        rig.connect()
        rig.push(msg("chat.changed") { put("chat", planted("s2")) }) { rig.hub.chat("s2") != null }
        DialLog.clear()
        assertTrue(logger.flush())
        assertFalse(logger.folder.exists())
    }

    // ── Send logs ──

    /** The flow as Settings has it, with the rig's scope and the hubs given. */
    private fun flow(vararg hubs: Pair<String, Station>) = DebugSendFlow(rig.scope, { logger }, {
        hubs.map { (name, h) -> ServerStatus(name, name, ReachState.Open, 0, false) to h }
    })

    private fun untilSettled(f: DebugSendFlow) = rig.until("the send to settle") {
        val s = f.state
        s !is DebugSendState.Sending && s !is DebugSendState.Idle && s !is DebugSendState.Choosing
    }

    private val saved = JSONObject().put("journal", JSONObject().put("location", "/srv/support/client-logs/dev-1/2027-x.log").put("handle", "2027-x.log").put("byteCount", 10).put("moment", 1_800_000_000_000L))

    @Test fun sendGoesToTheOneServerAsPlainTextAndSaysWhereItLanded() {
        rig.connect()
        turnOn()
        logger.put(com.prudnikweb.hypernova.data.DebugLevel.I, "t", "a line to send", null)
        logger.crashed(Thread.currentThread(), IllegalStateException("x"))
        daemon.ok("POST", "/api/phone-logs", saved)
        val f = flow("vega" to rig.hub)
        f.send()
        untilSettled(f)
        val sent = f.state as DebugSendState.Sent
        assertEquals("vega", sent.server)
        assertEquals("/srv/support/client-logs/dev-1/2027-x.log", sent.saved.path)
        val req = daemon.calls("POST", "/api/phone-logs").single()
        // The client chooses nothing about where it goes.
        assertEquals("/api/phone-logs", req.path)
        assertTrue(req.headers["content-type"].orEmpty(), req.headers["content-type"].orEmpty().startsWith("text/plain"))
        assertEquals("Bearer ${rig.pairing.secret}", req.auth)
        assertTrue(req.body, req.body.contains("a line to send"))
        assertTrue("the crash goes along", req.body.contains("=== Crash"))
        // Nothing's left behind to send twice.
        assertFalse(File(logger.folder, "outgoing").exists())
    }

    @Test fun withMoreThanOneServerItAsksAndOnlyThatOneGetsIt() {
        val other = FakeDaemon("pico")
        val rig2 = HubRig(other, serverId = "pico", dispatcher = rig.dispatcher)
        try {
            rig.connect()
            rig2.connect()
            turnOn()
            logger.put(com.prudnikweb.hypernova.data.DebugLevel.I, "t", "x", null)
            daemon.ok("POST", "/api/phone-logs", saved)
            other.ok("POST", "/api/phone-logs", saved)
            val f = flow("vega" to rig.hub, "pico" to rig2.hub)
            f.send()
            val choosing = f.state as DebugSendState.Choosing
            assertEquals(listOf("vega", "pico"), choosing.servers.map { it.name })
            assertEquals("nothing's sent before a server is picked", 0, daemon.count("POST", "/api/phone-logs") + other.count("POST", "/api/phone-logs"))
            f.sendTo("pico")
            untilSettled(f)
            assertEquals("pico", (f.state as DebugSendState.Sent).server)
            assertEquals(1, other.count("POST", "/api/phone-logs"))
            assertEquals(0, daemon.count("POST", "/api/phone-logs"))
        } finally {
            rig2.close()
            other.close()
        }
    }

    @Test fun anOlderServerSaysItNeedsUpdating() {
        rig.connect()
        turnOn()
        logger.put(com.prudnikweb.hypernova.data.DebugLevel.I, "t", "x", null)
        // No route for it: FakeDaemon answers 404, as a daemon from before this does.
        val f = flow("vega" to rig.hub)
        f.send()
        untilSettled(f)
        assertEquals(DebugSendState.TooOld("vega"), f.state)
        assertTrue(rig.call { rig.hub.sendClientLog(Transfer("x", "text/plain", 1) { it.write(65) }) }.exceptionOrNull() is ClientLogTooOld)
    }

    @Test fun aRefusalSaysTheServersWordsAndAnUnreachableServerSaysThat() {
        rig.connect()
        turnOn()
        logger.put(com.prudnikweb.hypernova.data.DebugLevel.I, "t", "x", null)
        daemon.on("POST", "/api/phone-logs") { refusal(429, "too_many_logs", "That's a lot of logs in an hour.") }
        val f = flow("vega" to rig.hub)
        f.send()
        untilSettled(f)
        assertEquals(DebugSendState.Failed("vega", "That's a lot of logs in an hour."), f.state)
        f.dismiss()
        assertEquals(DebugSendState.Idle, f.state)

        daemon.on("POST", "/api/phone-logs") { refusal(500, "failure_inside", null) }
        f.send()
        untilSettled(f)
        assertEquals(DebugSendState.Failed("vega", rig.res.getString(Str.debuglog_send_failed)), f.state)
    }

    @Test fun nothingIsSentWithoutATap() {
        rig.connect()
        turnOn()
        logger.put(com.prudnikweb.hypernova.data.DebugLevel.I, "t", "x", null)
        logger.flush()
        rig.pump()
        assertEquals(0, daemon.count("POST", "/api/phone-logs"))
    }

    private fun waitFor(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what: ${text()}")
            rig.pump()
            Thread.sleep(5)
        }
    }
}
