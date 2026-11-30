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
    private fun bare(): NetStation = NetStation(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }).also(rig::adopt)

    // ── The defaults ──

    @Test
    fun theDefaultServerIsTheLegacyOneWithItsOwnCertificateAndQueueKeys() {
        val hub = bare()
        assertEquals(Servers.LEGACY_ID, hub.serverId)
        assertEquals(rig.pairing(), hub.enrolment)
        // The certificate store reads its preferences file when made; the queue is in "hypernova".
        assertTrue(rig.platform.store.asked.contains("hypernova.cert"))
        assertTrue(rig.platform.store.asked.contains("hypernova"))
        rig.call { hub.deliver("s1", "typed before the link is up") }
        assertEquals(1, hub.pendingCount("s1"))
        assertNotNull(rig.platform.store.files["hypernova"]!!.getString("offlineQueue", null))
    }

    @Test
    fun aServerIdKeepsTheQueueAndCertificateApart() {
        val hub = rig.make(serverId = "srv-7")
        assertEquals("srv-7", hub.serverId)
        assertTrue(rig.platform.store.asked.contains("hypernova.cert.srv-7"))
        rig.call { hub.deliver("s1", "typed before the link is up") }
        val prefs = rig.platform.store.files["hypernova"]!!
        assertNotNull(prefs.getString("offlineQueue.srv-7", null))
        assertNull(prefs.getString("offlineQueue", null))
        // Another server's queue, read from the same storage, is its own (empty) one.
        val other = rig.make(serverId = "srv-8")
        assertEquals(0, other.pendingCount("s1"))
        assertEquals(1, hub.pendingCount("s1"))
    }

    @Test
    fun byDefaultTheAppIsOnScreenSoAnApprovalIsABannerNotOnApproval() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val called = CopyOnWriteArrayList<String>()
        val hub = NetStation(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { a, _ -> called += a.ref }).also(rig::adopt)
        val banners = CopyOnWriteArrayList<Alert>()
        rig.scope.launch { hub.alerts.collect { banners += it } }
        rig.connect(hub)
        rig.pump("the banner") { banners.isNotEmpty() }
        assertEquals("a:a1", banners.single().ref)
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
        HostWords.set(rig.platform.storage, Computer.DARWIN)
        val hub = bare()
        rig.connect(hub)
        assertEquals(Computer.LINUX, hub.computer.os)
        assertEquals(hub.computer.os, HostWords.os)
    }

    @Test
    fun anInactiveHubLeavesTheAppsWordsAlone() {
        HostWords.set(rig.platform.storage, Computer.DARWIN)
        rig.active = false
        rig.connect(rig.make())
        assertEquals(Computer.DARWIN, HostWords.os)
    }

    @Test
    fun onScreenDefaultsToIsVisible() {
        // Off screen (isVisible false, so onScreen too) and not held open: a failure waits for the app.
        rig.server.snapshotStatus = 500
        val hub = NetStation(
            rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> },
            isVisible = { false }, heldOpen = { false },
        ).also(rig::adopt)
        hub.start()
        rig.pump("the failure") { hub.reach.condition == ReachState.Cut && rig.server.count("GET", "/api/overview") == 1 }
        rig.idle(200)
        assertNull("no retry is scheduled", hub.reach.nextTryTime)
        assertEquals(1, rig.server.count("GET", "/api/overview"))
    }

    @Test
    fun heldOpenDefaultsToTrueSoOffScreenFailuresStillRetry() {
        rig.server.snapshotStatus = 500
        val hub = NetStation(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }, isVisible = { false }).also(rig::adopt)
        hub.start()
        rig.pump("a retry scheduled") { hub.reach.nextTryTime != null && rig.server.count("GET", "/api/overview") >= 2 }
    }

    @Test
    fun theOtherCallbacksDefaultToNothing() {
        // Every situation that reaches a defaulted callback, with none given: nothing breaks.
        rig.server.snapshot = LiveJson.snapshot(replaced = mapOf("old" to "s1"))
        val hub = NetStation(rig.platform, rig.scope, rig.pairing(), toast = {}, onApproval = { _, _ -> }, isVisible = { false }).also(rig::adopt)
        rig.connect(hub)
        rig.push(JSONObject().put("topic", "permit.opened").put("permit", LiveJson.approval("a2", "s1")).toString()) { hub.pendingApprovals.isNotEmpty() }
        rig.push("""{"topic":"permit.settled","ref":"a2","verdict":"grant"}""") { hub.pendingApprovals.isEmpty() }
        rig.push("""{"topic":"job.died","chatRef":"s1","cause":"exit 1","moment":1}""") { true }
        rig.idle(100)
        assertEquals(ReachState.Open, hub.reach.condition)
        assertEquals("s1", hub.replacedBy("old"))
    }

    // ── Each callback, reached by its situation ──

    @Test
    fun onApprovalHearsAnApprovalOffScreenWithItsSession() {
        val hub = rig.make()
        rig.connect(hub)
        rig.push(JSONObject().put("topic", "permit.opened").put("permit", LiveJson.approval("a1", "s1", "rm -rf build")).toString()) {
            rig.approvals.isNotEmpty()
        }
        val (a, s) = rig.approvals.single()
        assertEquals("a1", a.ref)
        assertEquals("rm -rf build", a.gist)
        assertEquals("s1", s?.ref)
        assertEquals("Fix the parser", s?.name)
    }

    @Test
    fun anApprovalOnScreenIsNotOnApproval() {
        rig.visible = true
        val hub = rig.make()
        rig.connect(hub)
        rig.push(JSONObject().put("topic", "permit.opened").put("permit", LiveJson.approval("a1", "s1")).toString()) { hub.pendingApprovals.isNotEmpty() }
        rig.idle(100)
        assertTrue(rig.approvals.isEmpty())
    }

    @Test
    fun onApprovalGoneHearsAnApprovalResolved() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        rig.push("""{"topic":"permit.settled","ref":"a1","chatRef":"s1","verdict":"grant","actor":"computer"}""") { rig.gone.isNotEmpty() }
        assertEquals(listOf("a1"), rig.gone.toList())
        assertTrue(hub.pendingApprovals.isEmpty())
    }

    @Test
    fun onApprovalGoneHearsAnApprovalASnapshotNoLongerHas() {
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        val resync = JSONObject().put("topic", "overview.full").put("overview", LiveJson.snapshot())
        rig.push(resync.toString()) { rig.gone.isNotEmpty() }
        assertEquals(listOf("a1"), rig.gone.toList())
    }

    @Test
    fun onNoticeHearsANoticeOffScreen() {
        val hub = rig.make()
        rig.connect(hub)
        val died = """{"topic":"job.died","chatRef":"s1","cause":"exit 1","moment":1800000000000}"""
        rig.push(died) { rig.notices.isNotEmpty() }
        // The notice is the host's own, made from the message and the session's name.
        val words = HostWords.wordedFor(rig.platform.strings, hub.computer.os)
        val expected = JobDied.parse(JSONObject(died))!!.notice(hub.chat("s1")!!.name, words.getString(Str.notice_job_died))
        assertEquals(expected, rig.notices.single())
        assertEquals("s1", rig.notices.single().chatId)
    }

    @Test
    fun onScreenTheNoticeIsABannerInstead() {
        rig.visible = true
        val hub = rig.make()
        val banners = CopyOnWriteArrayList<Alert>()
        rig.scope.launch { hub.alerts.collect { banners += it } }
        rig.connect(hub)
        rig.push("""{"topic":"job.died","chatRef":"s1","cause":"exit 1","moment":1800000000000}""") { banners.isNotEmpty() }
        assertTrue(rig.notices.isEmpty())
    }

    @Test
    fun onSessionReplacedHearsARewindsReplacement() {
        val hub = rig.make()
        rig.connect(hub)
        rig.push("""{"topic":"chat.gone","ref":"s2","replacedBy":"s9"}""") { rig.replaced.isNotEmpty() }
        assertEquals(listOf("s2"), rig.replaced.toList())
        assertEquals("s9", hub.replacedBy("s2"))
        assertNull(hub.chat("s2"))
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
        rig.push("""{"topic":"identity.changed","identity":{"condition":"signed_out","cause":"signed_out","beganTime":1}}""") { hub.identity.condition == "signed_out" }
        assertEquals(1, rig.accountFine.get())
        rig.push("""{"topic":"identity.changed","identity":{"condition":"fine","tier":"max"}}""") { hub.identity.success }
        assertEquals("fine again", 2, rig.accountFine.get())
    }

    @Test
    fun onServerUpdateFineHearsNoUpdateFailing() {
        val failing = JSONObject().put("automatic", true).put("present", true).put("condition", "resting").put("failure", JSONObject().put("marker", "v2").put("because", "disk full"))
        rig.server.snapshot = LiveJson.snapshot(update = failing)
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(0, rig.updateFine.get())
        assertEquals(ServerUpdate.parse(failing), hub.computer.update)
        val words = HostWords.wordedFor(rig.platform.strings, hub.computer.os)
        val said = serverUpdateFailedNotice(words, hub.computer.name, ServerUpdate.parse(failing)!!.failure!!)
        assertEquals("the failure is said off screen", listOf(said), rig.notices.toList())
        val fine = """{"automatic":true,"present":false,"condition":"resting"}"""
        rig.push(JSONObject().put("topic", "upgrade.changed").put("upgrade", JSONObject(fine)).toString()) { rig.updateFine.get() == 1 }
        assertEquals(ServerUpdate.parse(JSONObject(fine)), hub.computer.update)
    }

    @Test
    fun toastSaysAnActionsFailure() {
        val boom = LiveJson.refusal("boom", "the daemon fell over")
        rig.server.reply("POST", "/api/permits/a1", 500, boom)
        rig.server.snapshot = LiveJson.snapshot(approvals = listOf(LiveJson.approval("a1", "s1")))
        val hub = rig.make()
        rig.connect(hub)
        assertEquals(false, rig.call { hub.answerApproval("a1", Ruling.Grant) })
        assertEquals("the server's own words", listOf(Caller.refusalOf(500, boom).sentence), rig.toasts.toList())
    }
}
