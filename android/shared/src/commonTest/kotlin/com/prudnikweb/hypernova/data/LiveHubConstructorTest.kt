package com.prudnikweb.hypernova.data

import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Spec "Tests", 1: every constructor parameter, its default, and each callback reached by its situation. */
class LiveHubConstructorTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    /** A hub with nothing but the required arguments: every default in play. */
    private fun bare(): LiveHub = LiveHub(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }).also(rig::adopt)

    // ── The defaults ──

    @Test
    fun theDefaultServerIsTheLegacyOneWithItsOwnCertificateAndQueueKeys() {
        val hub = bare()
        assertEquals(Servers.LEGACY_ID, hub.serverId)
        assertEquals(rig.pairing(), hub.pairing)
        // The certificate store reads its preferences file when made; the queue is in "hypernova".
        assertTrue(rig.platform.store.asked.contains("hypernova.cert"))
        assertTrue(rig.platform.store.asked.contains("hypernova"))
        rig.call { hub.send("s1", "typed before the link is up") }
        assertEquals(1, hub.waitingCount("s1"))
        assertNotNull(rig.platform.store.files["hypernova"]!!.getString("offlineQueue", null))
    }

    @Test
    fun aServerIdKeepsTheQueueAndCertificateApart() {
        val hub = rig.make(serverId = "srv-7")
        assertEquals("srv-7", hub.serverId)
        assertTrue(rig.platform.store.asked.contains("hypernova.cert.srv-7"))
        rig.call { hub.send("s1", "typed before the link is up") }
        val prefs = rig.platform.store.files["hypernova"]!!
        assertNotNull(prefs.getString("offlineQueue.srv-7", null))
        assertNull(prefs.getString("offlineQueue", null))
        // Another server's queue, read from the same storage, is its own (empty) one.
        val other = rig.make(serverId = "srv-8")
        assertEquals(0, other.waitingCount("s1"))
        assertEquals(1, hub.waitingCount("s1"))
    }

    @Test
    fun byDefaultTheAppIsOnScreenSoAnApprovalIsABannerNotOnApproval() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val called = CopyOnWriteArrayList<String>()
        val hub = LiveHub(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { a, _ -> called += a.id }).also(rig::adopt)
        val banners = CopyOnWriteArrayList<Notice>()
        rig.scope.launch { hub.notices.collect { banners += it } }
        rig.connect(hub)
        rig.pump("the banner") { banners.isNotEmpty() }
        assertEquals("a:a1", banners.single().id)
        assertTrue(called.isEmpty())
    }

    @Test
    fun byDefaultTheClockIsTheWallClock() {
        val hub = bare()
        val before = System.currentTimeMillis()
        rig.connect(hub)
        val after = System.currentTimeMillis()
        assertTrue(hub.lastHeardAt in before..after)
    }

    @Test
    fun byDefaultTheHubIsActiveSoTheWordsFollowItsComputer() {
        ComputerWords.set(rig.platform.storage, Mac.DARWIN)
        val hub = bare()
        rig.connect(hub)
        assertEquals(Mac.LINUX, hub.mac.platform)
        assertEquals(hub.mac.platform, ComputerWords.platform)
    }

    @Test
    fun anInactiveHubLeavesTheAppsWordsAlone() {
        ComputerWords.set(rig.platform.storage, Mac.DARWIN)
        rig.active = false
        rig.connect(rig.make())
        assertEquals(Mac.DARWIN, ComputerWords.platform)
    }

    @Test
    fun onScreenDefaultsToIsVisible() {
        // Off screen (isVisible false, so onScreen too) and not held open: a failure waits for the app.
        rig.server.snapshotStatus = 500
        val hub = LiveHub(
            rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> },
            isVisible = { false }, heldOpen = { false },
        ).also(rig::adopt)
        hub.start()
        rig.pump("the failure") { hub.link.state == LinkState.Offline && rig.server.count("GET", "/v1/snapshot") == 1 }
        rig.idle(200)
        assertNull("no retry is scheduled", hub.link.retryAt)
        assertEquals(1, rig.server.count("GET", "/v1/snapshot"))
    }

    @Test
    fun heldOpenDefaultsToTrueSoOffScreenFailuresStillRetry() {
        rig.server.snapshotStatus = 500
        val hub = LiveHub(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }, isVisible = { false }).also(rig::adopt)
        hub.start()
        rig.pump("a retry scheduled") { hub.link.retryAt != null && rig.server.count("GET", "/v1/snapshot") >= 2 }
    }

    @Test
    fun theOtherCallbacksDefaultToNothing() {
        // Every situation that reaches a defaulted callback, with none given: nothing breaks.
        rig.server.snapshot = LiveJson.snapshot(replaced = mapOf("old" to "s1"))
        val hub = LiveHub(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }, isVisible = { false }).also(rig::adopt)
        rig.connect(hub)
        rig.push(JSONObject().put("t", "approval").put("approval", LiveJson.approval("a2", "s1")).toString()) { hub.pendingApprovals.isNotEmpty() }
        rig.push("""{"t":"approval.resolved","id":"a2","decision":"allow"}""") { hub.pendingApprovals.isEmpty() }
        rig.push("""{"t":"job.died","sessionId":"s1","reason":"exit 1","at":1}""") { true }
        rig.idle(100)
        assertEquals(LinkState.Connected, hub.link.state)
        assertEquals("s1", hub.replacedBy("old"))
    }

    // ── Each callback, reached by its situation ──

    @Test
    fun onApprovalHearsAnApprovalOffScreenWithItsSession() {
        val hub = rig.make()
        rig.connect(hub)
        rig.push(JSONObject().put("t", "approval").put("approval", LiveJson.approval("a1", "s1", "rm -rf build")).toString()) {
            rig.approvals.isNotEmpty()
        }
        val (a, s) = rig.approvals.single()
        assertEquals("a1", a.id)
        assertEquals("rm -rf build", a.summary)
        assertEquals("s1", s?.id)
        assertEquals("Fix the parser", s?.name)
    }

    @Test
    fun anApprovalOnScreenIsNotOnApproval() {
        rig.visible = true
        val hub = rig.make()
        rig.connect(hub)
        rig.push(JSONObject().put("t", "approval").put("approval", LiveJson.approval("a1", "s1")).toString()) { hub.pendingApprovals.isNotEmpty() }
        rig.idle(100)
        assertTrue(rig.approvals.isEmpty())
    }

    @Test
    fun onApprovalGoneHearsAnApprovalResolved() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        rig.push("""{"t":"approval.resolved","id":"a1","sessionId":"s1","decision":"allow","by":"mac"}""") { rig.gone.isNotEmpty() }
        assertEquals(listOf("a1"), rig.gone.toList())
        assertTrue(hub.pendingApprovals.isEmpty())
    }

    @Test
    fun onApprovalGoneHearsAnApprovalASnapshotNoLongerHas() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        val resync = JSONObject().put("t", "snapshot").put("snapshot", LiveJson.snapshot())
        rig.push(resync.toString()) { rig.gone.isNotEmpty() }
        assertEquals(listOf("a1"), rig.gone.toList())
    }

    @Test
    fun onNoticeHearsANoticeOffScreen() {
        val hub = rig.make()
        rig.connect(hub)
        val died = """{"t":"job.died","sessionId":"s1","reason":"exit 1","at":1800000000000}"""
        rig.push(died) { rig.notices.isNotEmpty() }
        // The notice is the host's own, made from the message and the session's name.
        val words = ComputerWords.wordedFor(rig.platform.strings, hub.mac.platform)
        val expected = JobDied.parse(JSONObject(died))!!.notice(hub.session("s1")!!.name, words.getString(Str.notice_job_died))
        assertEquals(expected, rig.notices.single())
        assertEquals("s1", rig.notices.single().sessionId)
    }

    @Test
    fun onScreenTheNoticeIsABannerInstead() {
        rig.visible = true
        val hub = rig.make()
        val banners = CopyOnWriteArrayList<Notice>()
        rig.scope.launch { hub.notices.collect { banners += it } }
        rig.connect(hub)
        rig.push("""{"t":"job.died","sessionId":"s1","reason":"exit 1","at":1800000000000}""") { banners.isNotEmpty() }
        assertTrue(rig.notices.isEmpty())
    }

    @Test
    fun onSessionReplacedHearsARewindsReplacement() {
        val hub = rig.make()
        rig.connect(hub)
        rig.push("""{"t":"session.removed","id":"s2","replacedBy":"s9"}""") { rig.replaced.isNotEmpty() }
        assertEquals(listOf("s2"), rig.replaced.toList())
        assertEquals("s9", hub.replacedBy("s2"))
        assertNull(hub.session("s2"))
    }

    @Test
    fun onSessionReplacedHearsTheSnapshotsReplacements() {
        rig.server.snapshot = LiveJson.snapshot(replaced = mapOf("s0" to "s1"))
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(listOf("s0"), rig.replaced.toList())
        assertEquals("s1", hub.replacedBy("s0"))
    }

    @Test
    fun onAccountFineHearsTheAccountNeedNothingFirstAndAgain() {
        val hub = rig.make()
        rig.connect(hub)
        assertEquals("the first word on the account", 1, rig.accountFine.get())
        rig.push("""{"t":"account","account":{"state":"logged_out","reason":"not_logged_in","since":1}}""") { hub.account.state == "logged_out" }
        assertEquals(1, rig.accountFine.get())
        rig.push("""{"t":"account","account":{"state":"ok","plan":"max"}}""") { hub.account.ok }
        assertEquals("fine again", 2, rig.accountFine.get())
    }

    @Test
    fun onServerUpdateFineHearsNoUpdateFailing() {
        val failing = JSONObject().put("auto", true).put("available", true).put("state", "idle").put("failure", JSONObject().put("tag", "v2").put("why", "disk full"))
        rig.server.snapshot = LiveJson.snapshot(update = failing)
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(0, rig.updateFine.get())
        assertEquals(ServerUpdate.parse(failing), hub.mac.update)
        val words = ComputerWords.wordedFor(rig.platform.strings, hub.mac.platform)
        val said = serverUpdateFailedNotice(words, hub.mac.name, ServerUpdate.parse(failing)!!.failure!!)
        assertEquals("the failure is said off screen", listOf(said), rig.notices.toList())
        val fine = """{"auto":true,"available":false,"state":"idle"}"""
        rig.push(JSONObject().put("t", "update").put("update", JSONObject(fine)).toString()) { rig.updateFine.get() == 1 }
        assertEquals(ServerUpdate.parse(JSONObject(fine)), hub.mac.update)
    }

    @Test
    fun toastSaysAnActionsFailure() {
        val boom = """{"error":{"code":"boom","message":"the daemon fell over"}}"""
        rig.server.reply("POST", "/v1/approvals/a1", 500, boom)
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(false, rig.call { hub.answerApproval("a1", Answer.Allow) })
        assertEquals("the server's own words", listOf(Api.errorOf(500, boom).serverMessage), rig.toasts.toList())
    }
}
