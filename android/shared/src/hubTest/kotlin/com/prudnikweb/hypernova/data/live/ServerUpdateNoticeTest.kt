package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.SERVER_UPDATE_NOTICE
import com.prudnikweb.hypernova.data.ServerUpdate
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import kotlinx.coroutines.test.StandardTestDispatcher
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A server's own update as the hub tells of it (docs/PROTOCOL.md, "The server's own update"): one
 * that failed is a banner or a notification, once per release and once more when the server gives
 * up, each server's its own; nothing while an update goes well. And an approval a daemon restart
 * took away, its session still asking in its own dialog, is said again.
 */
@RunWith(RigRunner::class)
class ServerUpdateNoticeTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private fun fx(name: String) = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    private fun update(state: String = "resting", target: String? = null, failure: JSONObject? = null) = JSONObject()
        .put("automatic", true).put("present", true).put("cause", JSONObject.NULL)
        .put("condition", state).put("aim", target ?: JSONObject.NULL).put("previous", JSONObject.NULL)
        .put("failure", failure ?: JSONObject.NULL)

    private fun failure(tag: String = "v0.14.0", next: Long? = 1_800_003_600_000L) = JSONObject()
        .put("marker", tag).put("because", "the new daemon didn’t answer, so the old one is back; still 0.13.1")
        .put("moment", 1_800_000_000_000L).put("remedy", next ?: JSONObject.NULL)

    private fun message(u: JSONObject) = JSONObject().put("topic", "upgrade.changed").put("upgrade", u)

    private fun connect(r: HubRig = rig, u: JSONObject? = update()) {
        r.daemon.snapshot = snapshot(name = r.daemon.name) { if (u != null) getJSONObject("computer").put("upgrade", u) }
        r.connect()
    }

    @Test fun onScreen_aFailureIsABannerOncePerRelease_andOnceMoreWhenItGivesUp() {
        connect()
        rig.push(fx("ws-update-failed")) { rig.banners.isNotEmpty() }
        val n = rig.banners.single()
        assertEquals(SERVER_UPDATE_NOTICE, n.ref)
        assertEquals(Alert.Sort.ServerUpdateFailed, n.category)
        assertEquals("vega", n.heading)
        assertTrue(n.content, n.content.startsWith(rig.res.getString(Str.su_failed_why, "0.9.0", "the new daemon didn’t answer, so the old one is back; still 0.5.0")))
        assertTrue(n.content, n.content.endsWith(rig.res.getString(Str.su_failed_again)))
        assertTrue("no notification while on screen", rig.notices.isEmpty())
        assertEquals(ServerUpdate.Failure("v0.9.0", "the new daemon didn’t answer, so the old one is back; still 0.5.0", 1_800_000_000_000L, 1_800_003_600_000L), rig.hub.computer.update?.failure)

        // The same failure again (the next try's, a reconnect's): not said again.
        rig.push(fx("ws-update-failed"))  { true }
        rig.sync()
        assertEquals(1, rig.banners.size)

        // It gives up on that release.
        rig.push(message(update(failure = failure("v0.9.0", next = null)))) { rig.banners.size == 2 }
        assertTrue(rig.banners[1].content, rig.banners[1].content.endsWith(rig.res.getString(Str.su_failed_final)))

        // A newer release fails: news again.
        rig.push(message(update(failure = failure("v0.10.0")))) { rig.banners.size == 3 }
    }

    @Test fun offScreen_aFailureIsANotification_fromASnapshotToo_andOnceAcrossRestartsOfTheApp() {
        rig.visible = false
        connect(u = update(failure = failure()))
        rig.until("the notice") { rig.notices.isNotEmpty() }
        val n = rig.notices.single()
        assertEquals(Alert.Sort.ServerUpdateFailed, n.category)
        assertTrue(rig.banners.isEmpty())
        // The app started again, the same failure in the snapshot: remembered on the phone.
        val again = HubRig(FakeDaemon("vega"), dispatcher = StandardTestDispatcher())
        try {
            again.visible = false
            connect(again, update(failure = failure()))
            again.sync()
            assertTrue(again.notices.isEmpty())
        } finally {
            again.close()
        }
    }

    @Test fun eachWatchedServerSaysItsOwn() {
        val dispatcher = StandardTestDispatcher()
        val vega = HubRig(FakeDaemon("vega"), serverId = Servers.LEGACY_ID, dispatcher = dispatcher)
        val atlas = HubRig(FakeDaemon("atlas"), serverId = "atlas", dispatcher = dispatcher).also { it.visible = false }
        try {
            connect(vega, update(failure = failure()))
            connect(atlas, update(failure = failure()))
            vega.until("vega's banner") { vega.banners.isNotEmpty() }
            atlas.until("atlas's notification") { atlas.notices.isNotEmpty() }
            assertEquals("vega", vega.banners.single().heading)
            assertEquals("atlas", atlas.notices.single().heading)
            assertTrue(atlas.banners.isEmpty())
        } finally {
            vega.close()
            atlas.close()
        }
    }

    @Test fun anUpdateGoingWell_orAnOlderDaemon_saysNothing() {
        connect(u = update())
        rig.push(message(update(state = "setting_up", target = "v0.14.0"))) { rig.hub.computer.update?.state == ServerUpdate.INSTALLING }
        rig.sync()
        assertTrue(rig.banners.isEmpty())
        assertTrue(rig.notices.isEmpty())
        // A daemon from before: "queued_up" for a quiet moment, no failure field.
        rig.push(message(JSONObject().put("automatic", true).put("present", true).put("condition", "queued_up").put("aim", "v0.14.0"))) { rig.hub.computer.update?.state == ServerUpdate.WAITING }
        rig.sync()
        assertNull(rig.hub.computer.update?.failure)
        assertTrue(rig.banners.isEmpty())
        // A state this app doesn't know: idle.
        rig.push(message(update(state = "something-new", target = "v0.14.0"))) { rig.hub.computer.update?.state == ServerUpdate.IDLE }
        assertNull(rig.hub.computer.update?.target)
    }

    @Test fun anApprovalARestartTookAway_itsSessionStillAsking_isSaidAgain() {
        rig.visible = false
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), approvals = listOf(approval("a1", "s1")))
        rig.connect()
        rig.until("its notification") { rig.notified.isNotEmpty() }
        // The daemon restarted: the hook's gone, and Claude Code asks in its own dialog.
        daemon.snapshot = snapshot(sessions = listOf(session("s1") { put("condition", "your_turn") }))
        val opened = daemon.opened.get()
        daemon.closeSocket()
        rig.until("back") { daemon.opened.get() > opened }
        rig.until("the approval's notification goes") { rig.gone.contains("a1") }
        rig.until("said again") { rig.notices.any { it.category == Alert.Sort.Pending && it.chatId == "s1" } }
        assertNotNull(rig.notices.single { it.category == Alert.Sort.Pending })
    }

    @Test fun anApprovalAnsweredWhileAway_isNotSaidAgain() {
        rig.visible = false
        daemon.snapshot = snapshot(sessions = listOf(session("s1")), approvals = listOf(approval("a1", "s1")))
        rig.connect()
        rig.until("its notification") { rig.notified.isNotEmpty() }
        daemon.snapshot = snapshot(sessions = listOf(session("s1") { put("condition", "busy") }))
        val opened = daemon.opened.get()
        daemon.closeSocket()
        rig.until("back") { daemon.opened.get() > opened }
        rig.until("the approval's notification goes") { rig.gone.contains("a1") }
        rig.sync()
        assertTrue(rig.notices.none { it.category == Alert.Sort.Pending })
    }
}
