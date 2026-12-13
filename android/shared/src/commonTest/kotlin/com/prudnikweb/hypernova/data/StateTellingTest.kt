package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.StateKit.mac
import com.prudnikweb.hypernova.data.StateKit.obj
import com.prudnikweb.hypernova.data.StateKit.provider
import com.prudnikweb.hypernova.data.StateKit.session
import com.prudnikweb.hypernova.data.StateKit.snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateTellingTest {
    private fun StateHarness.battery(percent: Int, draining: Boolean = true) =
        msg("""{"topic":"power.changed","power":{"charge":$percent,"plugged":${!draining},"onMains":${!draining}}}""")

    private fun StateHarness.warned(): Boolean = platform.storage.prefs("hypernova").getBoolean(Servers.scoped("macBatteryWarned", serverId), false)

    // ── The battery ──

    @Test fun batteryThresholds() {
        val h = StateHarness(visible = false)
        h.snap(snapshot())
        h.battery(21)
        assertTrue(h.events.notices.isEmpty())
        assertFalse(h.warned())
        h.battery(20)
        assertEquals(listOf(Alert("battery", Alert.Sort.Power, null, "server", h.word(Str.alert_computer_power, 20))), h.events.notices)
        assertTrue(h.warned())
        h.battery(12)
        assertEquals("warned once", 1, h.events.notices.size)
        h.battery(25)
        assertTrue("25 % isn't above 25 %", h.warned())
        h.battery(26)
        assertFalse(h.warned())
        h.battery(19)
        assertEquals(2, h.events.notices.size)
        h.battery(10, draining = false)
        assertFalse("on the charger: cleared", h.warned())
        assertEquals(2, h.events.notices.size)
    }

    @Test fun batteryFlagHoldsAcrossANewState() {
        val first = StateHarness(visible = false, serverId = "box")
        first.snap(snapshot())
        first.battery(15)
        assertEquals(1, first.events.notices.size)
        val again = StateHarness(visible = false, platform = first.platform, serverId = "box", resetGlobals = false)
        again.snap(snapshot(mac = mac("power" to obj("charge" to 14, "plugged" to false, "onMains" to false))))
        assertTrue(again.events.notices.isEmpty())
        // Another server has its own flag.
        val other = StateHarness(visible = false, platform = first.platform, serverId = "other", resetGlobals = false)
        other.snap(snapshot())
        other.battery(14)
        assertEquals(1, other.events.notices.size)
    }

    @Test fun batteryOnScreenIsABannerAndLinuxWordsAreTheServers() {
        val h = StateHarness(visible = true)
        h.snap(snapshot(mac = mac("os" to "linux", "handle" to "box")))
        h.battery(5)
        // The words are the host's for a Linux computer.
        assertEquals(listOf(Alert("battery", Alert.Sort.Power, null, "box", h.words(Computer.LINUX).getString(Str.alert_computer_power, 5))), h.banners())
    }

    @Test fun noBatteryNothingSaid() {
        val h = StateHarness(visible = false)
        h.snap(snapshot())
        h.battery(15)
        h.msg("""{"topic":"power.changed","power":null}""")
        assertNull(h.state.mac(true, "local", null).power)
        assertTrue("the flag stays", h.warned())
        assertEquals(1, h.events.notices.size)
    }

    // ── The server's own update ──

    @Test fun aFailedServerUpdateIsSaidOnce() {
        val h = StateHarness(visible = false)
        h.snap(snapshot())
        val fine = h.events.serverUpdateFine
        val failed = """{"topic":"upgrade.changed","upgrade":{"automatic":true,"present":true,"condition":"resting","failure":{"marker":"v0.9.0","because":"the new daemon didn't answer","remedy":1800003600000}}}"""
        h.msg(failed)
        h.msg(failed)
        val failure = ServerUpdate.parse(JSONObject(failed).getJSONObject("upgrade"))!!.failure!!
        assertEquals(listOf(serverUpdateFailedNotice(h.words(), "server", failure)), h.events.notices)
        assertEquals(fine, h.events.serverUpdateFine)
        // Without a failure: fine when the host reads its state as resting (ServerUpdate.IDLE).
        var expectFine = fine
        for (u in listOf("""{"automatic":true,"present":false,"condition":"resting"}""", """{"automatic":true,"present":false,"condition":"setting_up"}""")) {
            val read = ServerUpdate.parse(JSONObject(u))!!
            if (read.failure == null && read.state == ServerUpdate.IDLE) expectFine++
            h.msg("""{"topic":"upgrade.changed","upgrade":$u}""")
            assertEquals(u, expectFine, h.events.serverUpdateFine)
        }
        h.state.updateChanged(null)
        assertNull(h.state.serverUpdate)
        assertEquals(expectFine, h.events.serverUpdateFine)
        h.state.updateChanged(ServerUpdate(auto = true, available = false, state = ServerUpdate.IDLE))
        assertEquals(expectFine + 1, h.events.serverUpdateFine)
    }

    @Test fun aFailedServerUpdateOnScreenIsABanner() {
        val h = StateHarness(visible = true)
        val update = obj("automatic" to true, "present" to true, "condition" to "resting", "failure" to obj("marker" to "v1"))
        h.snap(snapshot(mac = mac("handle" to "box", "upgrade" to update)))
        assertEquals(listOf(serverUpdateFailedNotice(h.words(), "box", ServerUpdate.parse(update)!!.failure!!)), h.banners())
        assertTrue(h.events.notices.isEmpty())
    }

    // ── The app's own update ──

    @Test fun theAppUpdateIsOfferedOnce() {
        val h = StateHarness(visible = false)
        val snap = snapshot(mac = mac("latestApk" to obj("build" to 200, "release" to "2.0")))
        h.snap(snap)
        h.snap(snap)
        h.msg("""{"topic":"latest_apk.changed","latestApk":{"build":200,"release":"2.0"}}""")
        val update = AppOffer("2.0", 200, "https://pair.example/download/android", server = "srv")
        assertEquals(update, h.state.appUpdate)
        assertEquals(listOf(upgradeAlert(h.platform.strings, update)), h.events.notices)
    }

    // Change 12: on screen too, with its own memory (`updateNotified` in "hypernova", not scoped by server).

    private fun StateHarness.notified(): Int = platform.storage.prefs("hypernova").getInt("updateNotified", 0)

    private fun StateHarness.offer(build: Int, release: String = "") =
        AppOffer(release, build, "https://pair.example/download/android", server = serverId)

    private fun StateHarness.apk(build: Int) =
        msg("""{"topic":"latest_apk.changed","latestApk":{"build":$build}}""")

    @Test fun theAppUpdateIsOfferedOnScreenTooButNotWithItsNotificationsOff() {
        val shown = StateHarness(visible = true)
        shown.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertEquals("a notification, on screen too", listOf(upgradeAlert(shown.platform.strings, shown.offer(200))), shown.events.notices)
        assertTrue("never a banner from here", shown.banners().isEmpty())

        val h = StateHarness(visible = true)
        NotificationPrefsStore.set(h.platform.storage, NotificationPrefs(off = setOf(NotifyGroup.Updates)))
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        h.visible = false
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertTrue(h.events.notices.isEmpty())
        assertTrue(h.banners().isEmpty())
        assertEquals("the version isn't used up", 0, h.notified())
        assertFalse(h.platform.storage.prefs("hypernova").contains("updateNotified"))
        // Its notifications back on: told, on screen as well.
        NotificationPrefsStore.set(h.platform.storage, NotificationPrefs())
        h.visible = true
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertEquals(h.offer(200), h.state.appUpdate)
        assertEquals(listOf(upgradeAlert(h.platform.strings, h.offer(200))), h.events.notices)
        assertTrue(h.banners().isEmpty())
        assertEquals(200, h.notified())
    }

    @Test fun change12ToldOnceOnScreenOffScreenBySnapshotAndAppChanged() {
        val h = StateHarness(visible = true)
        val snap = snapshot(mac = mac("latestApk" to obj("build" to 200, "release" to "2.0")))
        h.snap(snap)
        h.visible = false
        h.snap(snap)
        h.msg("""{"topic":"latest_apk.changed","latestApk":{"build":200,"release":"2.0"}}""")
        h.visible = true
        h.msg("""{"topic":"latest_apk.changed","latestApk":{"build":200,"release":"2.0"}}""")
        h.snap(snap)
        assertEquals(listOf(upgradeAlert(h.platform.strings, h.offer(200, "2.0"))), h.events.notices)
        assertTrue(h.banners().isEmpty())
    }

    @Test fun change12AVersionTheBannerHadIsStillToldAndLeavesItsMemoryAlone() {
        val h = StateHarness(visible = false)
        // The banner (another part of the app) has had build 200 already.
        assertTrue(upgradeAlerted(h.platform.storage, 200))
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertEquals(listOf(upgradeAlert(h.platform.strings, h.offer(200))), h.events.notices)

        // Telling a build doesn't use up the banner's own memory for it.
        val other = StateHarness(visible = true)
        other.snap(snapshot(mac = mac("latestApk" to obj("build" to 300))))
        assertEquals(1, other.events.notices.size)
        assertTrue(upgradeAlerted(other.platform.storage, 300))
    }

    @Test fun change12AHigherBuildIsToldAgainALowerOneIsNot() {
        val h = StateHarness(visible = false)
        h.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        h.apk(300)
        h.apk(250)
        h.apk(300)
        h.apk(301)
        assertEquals(listOf(200, 300, 301).map { upgradeAlert(h.platform.strings, h.offer(it)) }, h.events.notices)
        assertEquals(301, h.notified())
    }

    @Test fun change12ANewStateOnTheSameStorageDoesntTellTheSameBuildAgain() {
        val first = StateHarness(visible = false, serverId = "box")
        first.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertEquals(1, first.events.notices.size)
        val again = StateHarness(visible = true, platform = first.platform, serverId = "box", resetGlobals = false)
        again.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertTrue(again.events.notices.isEmpty())
        // Not scoped by server: another server offering the same build doesn't tell it either.
        val other = StateHarness(visible = false, platform = first.platform, serverId = "other", resetGlobals = false)
        other.snap(snapshot(mac = mac("latestApk" to obj("build" to 200))))
        assertTrue(other.events.notices.isEmpty())
        other.apk(201)
        assertEquals(listOf(upgradeAlert(other.platform.strings, other.offer(201))), other.events.notices)
    }

    // ── Providers' news ──

    @Test fun providersNewsIsSaid() {
        val h = StateHarness(visible = false)
        val ex = provider("x", "Ex")
        h.snap(snapshot(listOf(session("s", "resting", "backendRef" to "x", "heldUp" to obj("cause" to "backend", "content" to "t"))),
            extra = arrayOf("backends" to JSONArray().put(StateKit.anthropic()).put(ex))))
        // One stored session on x is blocked: x's paused count is 1, the others' 0.
        val paused = mapOf("x" to 1)
        var before: List<BackendInfo> = listOf(Decode.backend(StateKit.anthropic()), Decode.backend(ex))
        val notified = ArrayList<Alert>()
        val bannered = ArrayList<Alert>()
        /** Sends [p] (already in the state's order), working out what the host's BackendText says of each, on a copy of the storage as it is now. */
        fun send(vararg p: JSONObject) {
            val after = p.map { Decode.backend(it) }
            val storage = h.platform.storage.copy()
            val news = after.mapNotNull { a -> BackendText.alert(h.platform.strings, storage, before.firstOrNull { it.ref == a.ref }, a, paused[a.ref] ?: 0, h.now()) }
            (if (h.visible) bannered else notified) += news
            before = after
            h.msg(JSONObject().put("topic", "backends.changed").put("backends", JSONArray(p.toList())).toString())
            assertEquals(notified, h.events.notices)
            assertEquals(bannered, h.banners())
        }
        send(StateKit.anthropic(), ex)
        send(StateKit.anthropic(), provider("x", "Ex", status = obj("condition" to "credit_out", "content" to "Out of credit")))
        h.visible = true
        send(StateKit.anthropic(), provider("y", "Why"))
        send(StateKit.anthropic(), provider("y", "Why", status = obj("condition" to "unreachable_now", "content" to "Down")))
    }
}
