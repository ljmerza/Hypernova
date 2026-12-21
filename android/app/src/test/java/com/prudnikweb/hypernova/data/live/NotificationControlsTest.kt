package com.prudnikweb.hypernova.data.live

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ConnectionService
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.NotificationPrefs
import com.prudnikweb.hypernova.data.NotificationPrefsStore
import com.prudnikweb.hypernova.data.AndroidNotifier
import com.prudnikweb.hypernova.data.NotifyActions
import com.prudnikweb.hypernova.data.NotifyGroup
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.upgradeAlerted
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.widget.WidgetPush
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Which notifications reach the shade (data/NotificationPrefs.kt), through [Kernel] and the real
 * [Alerter] against [FakeDaemon]s: only alerts change, so what a server says still arrives, and
 * what's turned off leaves the shade. Banners and the once-only memories with [HubRig].
 */
@RunWith(RobolectricTestRunner::class)
class NotificationControlsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val vega = FakeDaemon("vega")
    private val atlas = FakeDaemon("atlas")
    private lateinit var vegaId: String
    private lateinit var atlasId: String
    private val shade get() = app.getSystemService(NotificationManager::class.java)
    private val nm get() = shadowOf(shade)

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what")
            Thread.sleep(3)
        }
    }

    @Before fun pair() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidCore.init(app)
        HostWords.reset(app.storage)
        NotificationPrefsStore.set(app.storage, NotificationPrefs())
        Kernel.markInView(false)
        vega.snapshot = snapshot("vega", sessions = listOf(session("z1", state = "busy", title = "Fix the parser")))
        atlas.snapshot = snapshot("atlas", sessions = listOf(session("g1", state = "busy", title = "Nightly build")))
        Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
        vegaId = Kernel.activeId!!
        Kernel.enrolled(Enrolment(atlas.base, "tok-atlas", "atlas", "m-atlas", "dev-1"))
        atlasId = Kernel.activeId!!
        Kernel.switchTo(vegaId)
        until("both linked") { Kernel.allHubs.size == 2 && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
        // A first look's approvals and the like are done with.
        shade.cancelAll()
    }

    @After fun forget() {
        Kernel.setNotifications(NotificationPrefs())
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        // The ten seconds an answer's test lets pass start one more widget picture, drawn off the main thread: cut off at the
        // test's end it would keep every later one in this process from being drawn. As NotifyActionsTest: one more, done.
        var isDone = false
        WidgetPush.repaint(app) { isDone = true }
        until("the widget's last picture") { isDone }
        shade.cancelAll()
        vega.close()
        atlas.close()
    }

    private fun prefs() = NotificationPrefsStore.get(app.storage)

    /** The id of a session's notice on [server] (Notifier.noticeId). */
    private fun noticeId(server: String, key: String) = ("session:" + (if (server == Servers.LEGACY_ID) key else "$server:$key")).hashCode()

    private fun approvalArrives(d: FakeDaemon, id: String, session: String, server: String) {
        d.push(msg("permit.opened") { put("permit", approval(id, session)) })
        until("$id arrives") { Kernel.hub(server)!!.pendingApprovals.any { it.ref == id } }
    }

    private fun errorArrives(d: FakeDaemon, session: String, server: String) {
        d.push(msg("chat.changed") { put("chat", session(session, state = "broke") { put("latestWords", "It crashed") }) })
        until("the error arrives") { Kernel.hub(server)!!.chat(session)?.stage == ChatStage.Broke }
    }

    @Test fun switchesOffPostNothingFromAnyServerWhileItsStateStillArrives() {
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Answers, on = false).withDefault(NotifyGroup.Errors, on = false))
        // The server being looked at and the one watched in the background alike.
        for ((d, session, server) in listOf(Triple(atlas, "g1", atlasId), Triple(vega, "z1", vegaId))) {
            val approval = "a-$session"
            approvalArrives(d, approval, session, server)
            errorArrives(d, session, server)
            assertNull(nm.getNotification(approval.hashCode()))
            assertNull(nm.getNotification(noticeId(server, session)))
            // The app and the widget read this: the approval is there to answer.
            assertEquals(listOf(approval), Kernel.hub(server)!!.pendingApprovals.map { it.ref })
        }
    }

    @Test fun aSwitchGatesByKindOnEveryServer() {
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Errors, on = false))
        for ((d, session, server) in listOf(Triple(atlas, "g1", atlasId), Triple(vega, "z1", vegaId))) {
            val approval = "a-$session"
            approvalArrives(d, approval, session, server)
            errorArrives(d, session, server)
            assertNotNull("approvals stay on", nm.getNotification(approval.hashCode()))
            assertNull("errors are off", nm.getNotification(noticeId(server, session)))
        }
    }

    @Test fun aSwitchBackOnReachesEveryServer() {
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Errors, on = false))
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Errors, on = true))
        errorArrives(atlas, "g1", atlasId)
        errorArrives(vega, "z1", vegaId)
        assertNotNull(nm.getNotification(noticeId(atlasId, "g1")))
        assertNotNull(nm.getNotification(noticeId(vegaId, "z1")))
    }

    @Test fun aJobThatDiedIsAnErrorAndFollowsItsSwitch() {
        fun died(at: Long) = msg("job.died") { put("chatRef", "g1").put("chore", "j1").put("cause", "API error 529").put("moment", at) }
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Errors, on = false))
        atlas.push(died(7_000L))
        // The next approval's arrival says everything before it has been handled.
        approvalArrives(atlas, "a1", "g1", atlasId)
        assertNull(nm.getNotification(noticeId(atlasId, "g1")))
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Errors, on = true))
        atlas.push(died(8_000L))
        until("the notice") { nm.getNotification(noticeId(atlasId, "g1")) != null }
    }

    @Test fun theUpdatedNoticeOfTheAppItselfFollowsTheDefaults() {
        val kept = app.getSharedPreferences("hypernova", android.content.Context.MODE_PRIVATE)
        fun replaced() {
            kept.edit().putInt("selfUpdateFrom", BuildConfig.VERSION_CODE - 1).apply()
            app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName))
            shadowOf(Looper.getMainLooper()).idle()
        }
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Updates, on = false))
        replaced()
        assertNull(nm.getNotification(4733))
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Updates, on = true))
        replaced()
        assertNotNull(nm.getNotification(4733))
        // And it goes with the switch, as the rest do.
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Updates, on = false))
        assertNull(nm.getNotification(4733))
    }

    private fun showing(server: String, kind: Alert.Sort, session: String) =
        Kernel.alerts.alert(Alert("$kind:$session", kind, session, "A session", "Words"), server = server)

    @Test fun aGroupTurnedOffCancelsWhatsShowingFromThatGroupAloneOnEveryServer() {
        showing(vegaId, Alert.Sort.Done, "z1")
        showing(atlasId, Alert.Sort.Done, "g1")
        showing(vegaId, Alert.Sort.Broke, "vega")
        approvalArrives(vega, "a1", "z1", vegaId)
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Finished, on = false))
        assertNull(nm.getNotification(noticeId(vegaId, "z1")))
        assertNull(nm.getNotification(noticeId(atlasId, "g1")))
        assertNotNull(nm.getNotification(noticeId(vegaId, "vega")))
        assertNotNull(nm.getNotification("a1".hashCode()))
    }

    /**
     * Allow on approval [id]'s notification, as Android delivers it, to its very end. An answer goes
     * the widget's way, which draws before and after it holding WidgetSync's lock, and it outlives a
     * test: dropped halfway by a test that ends early, the lock stays held for the rest of the
     * process, and the next test's answer or picture never comes.
     */
    private fun allowFromTheNotification(id: String, server: String) {
        val pictures = AtomicInteger()
        WidgetPush.drawn = { pictures.incrementAndGet() }
        app.sendBroadcast(Intent(app, NotifyActions::class.java).setAction(NotifyActions.ACTION_GRANT).putExtra(NotifyActions.EXTRA_SERVER, server).putExtra(NotifyActions.EXTRA_PERMIT, id))
        until("the answer's two pictures") { pictures.get() >= 2 }
        WidgetPush.drawn = null
        // The lock let go, and a failed answer's note, 8 s on the app's clock, gone.
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
    }

    @Test fun needsYourAnswerOffCancelsEveryServersAndTheirApprovalsGoOnWorking() {
        approvalArrives(atlas, "m1", "g1", atlasId)
        approvalArrives(vega, "m2", "z1", vegaId)
        assertNotNull(nm.getNotification("m1".hashCode()))
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Answers, on = false))
        assertNull(nm.getNotification("m1".hashCode()))
        assertNull(nm.getNotification("m2".hashCode()))
        // An Allow on the notification, tapped just before: it still reaches the server.
        atlas.ok("POST", "/api/permits/m1")
        allowFromTheNotification("m1", atlasId)
        assertEquals("grant", atlas.calls("POST", "/api/permits/m1").single().json.getString("verdict"))
    }

    @Test fun anAnswerThatFailedSaysNothingWithNeedsYourAnswerOffSinceItsCardHasIt() {
        approvalArrives(atlas, "m3", "g1", atlasId)
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Answers, on = false))
        atlas.on("POST", "/api/permits/m3") { FakeDaemon.refusal(500, "oops", "No") }
        allowFromTheNotification("m3", atlasId)
        assertEquals(1, atlas.count("POST", "/api/permits/m3"))
        assertNull(nm.getNotification("m3".hashCode()))
        assertEquals(listOf("m3"), Kernel.hub(atlasId)!!.pendingApprovals.map { it.ref })
    }

    @Test fun theMasterOffCancelsEverythingButTheConnectionsOwn() {
        val c = Robolectric.buildService(ConnectionService::class.java).create()
        until("the permanent notification") { nm.getNotification(AndroidNotifier.CONNECTION_ID) != null }
        showing(vegaId, Alert.Sort.Done, "z1")
        approvalArrives(atlas, "a1", "g1", atlasId)
        Kernel.setNotifications(prefs().copy(master = false))
        assertNull(nm.getNotification(noticeId(vegaId, "z1")))
        assertNull(nm.getNotification("a1".hashCode()))
        assertNotNull("Android requires it", nm.getNotification(AndroidNotifier.CONNECTION_ID))
        // Nothing new either, from either server.
        approvalArrives(vega, "a2", "z1", vegaId)
        assertNull(nm.getNotification("a2".hashCode()))
        c.destroy()
    }

    @Test fun aReplyThatFailedIsSaidWhateverTheSwitchesSayAndStays() {
        Kernel.setNotifications(prefs().copy(master = false))
        Kernel.alerts.replyBroke("z1", "Fix the parser", "Didn't send", server = vegaId)
        assertNotNull(nm.getNotification(noticeId(vegaId, "z1")))
        Kernel.alerts.cancelSilenced()
        assertNotNull(nm.getNotification(noticeId(vegaId, "z1")))
    }

    @Test fun aSilencedNoticeStillTakesTheLastOnesPlace() {
        showing(vegaId, Alert.Sort.Pending, "z1")
        assertNotNull(nm.getNotification(noticeId(vegaId, "z1")))
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Finished, on = false))
        assertNotNull("Waiting is still on", nm.getNotification(noticeId(vegaId, "z1")))
        // The session moved on: it isn't waiting any more, and Finished is off.
        showing(vegaId, Alert.Sort.Done, "z1")
        assertNull(nm.getNotification(noticeId(vegaId, "z1")))
    }

    @Test fun aWaitingMessagesNoteFollowsItsSwitchOnEveryServer() {
        val note = { id: String ->
            JSONObject().put("ref", id).put("routineRef", JSONObject.NULL).put("executionRef", JSONObject.NULL).put("handle", "Waiting message").put("content", "A waiting message needs you before it can go.").put("toward", "handset").put("moment", System.currentTimeMillis()).put("checkFirst", JSONObject.NULL)
        }
        fun notes() = nm.allNotifications.filter { it.channelId == "notes" }
        // Off: neither server's note says anything.
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Later, on = false))
        atlas.push(msg("notice.raised") { put("notice", note("n1")) })
        approvalArrives(atlas, "a1", "g1", atlasId)
        vega.push(msg("notice.raised") { put("notice", note("n0")) })
        approvalArrives(vega, "a0", "z1", vegaId)
        assertTrue(notes().isEmpty())
        // On, once however many times it's said.
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Later, on = true))
        vega.push(msg("notice.raised") { put("notice", note("n2")) })
        vega.push(msg("notice.raised") { put("notice", note("n2")) })
        until("the note") { notes().size == 1 }
        // Off from now on: what it posted goes, and the next one isn't posted.
        Kernel.setNotifications(prefs().withDefault(NotifyGroup.Later, on = false))
        assertTrue(notes().isEmpty())
        vega.push(msg("notice.raised") { put("notice", note("n3")) })
        approvalArrives(vega, "a2", "z9", vegaId)
        assertTrue(notes().isEmpty())
    }

    // ─── With the hub's own view: banners, and what's remembered once. ───

    private fun rig(block: (HubRig, FakeDaemon) -> Unit) {
        val d = FakeDaemon("pico")
        d.snapshot = snapshot("pico", sessions = listOf(session("s1", state = "busy")))
        val rig = HubRig(d, serverId = "pico")
        try {
            shadowOf(rig.context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            rig.connect()
            block(rig, d)
        } finally {
            rig.close()
        }
    }

    @Test fun aBannerStillShowsWithTheMasterOffAndTheApprovalStaysInTheHub() = rig { rig, d ->
        NotificationPrefsStore.set(app.storage, prefs().copy(master = false))
        rig.push(msg("permit.opened") { put("permit", approval("a1", "s1")) }) { rig.banners.any { it.ref == "a:a1" } }
        assertEquals(listOf("a1"), rig.hub.pendingApprovals.map { it.ref })
        // An error on screen too.
        d.push(msg("chat.changed") { put("chat", session("s1", state = "broke") { put("latestWords", "It crashed") }) })
        rig.until("its banner") { rig.banners.any { it.category == Alert.Sort.Broke } }
    }

    @Test fun anUpdateSilencedOffScreenIsntUsedUpForTheBannerOrAnotherServer() = rig { rig, _ ->
        NotificationPrefsStore.set(app.storage, prefs().withDefault(NotifyGroup.Updates, on = false))
        rig.visible = false
        val code = 2_000_000_101
        val offer = JSONObject().put("build", code).put("release", "9.9.11")
        rig.push(msg("latest_apk.changed") { put("latestApk", offer) }) { rig.hub.appUpgrade != null }
        assertTrue(rig.notices.none { it.category == Alert.Sort.Upgrade })
        assertTrue("the app's banner still has it", upgradeAlerted(rig.context.storage, code))
    }
}
