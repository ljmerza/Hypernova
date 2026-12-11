package com.prudnikweb.hypernova.data.live

import android.os.Looper
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeTrouble
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState
import okhttp3.mockwebserver.MockResponse
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * [Kernel] itself (the app's process starts it: HypernovaApp.onCreate), its hubs on the main thread:
 * two computers paired, the switcher, "All servers" and where an answer goes; the in-app update from
 * the active one. Core is the process's and outlives a test in the same sandbox, so each test
 * forgets every computer it paired.
 */
@RunWith(RobolectricTestRunner::class)
class CoreServersTest {
    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    /**
     * The in-app update (data/AppUpgrader.kt) from the active computer: the permission first, then
     * the download over its route, and a 404 or a file Android can't read is a failure it can say.
     */
    @Test fun theAppUpdateAsksForThePermissionThenDownloadsAndSaysWhatWentWrong() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        val app = AndroidCore.app
        val vega = FakeDaemon("vega")
        try {
            vega.snapshot = snapshot("vega", sessions = listOf(session("z-1")))
            Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
            until("linked") { Kernel.running?.reach?.condition == ReachState.Open }
            val u = AppOffer("9.9.9", 2_000_000_000, vega.base + "/download/android")
            val pm = shadowOf(app.packageManager)

            pm.setCanRequestPackageInstalls(false)
            AppUpgrader.begin(app, u)
            assertEquals(UpgradeState.AwaitingLeave(u.build), AppUpgrader.step)

            // Allowed in the system's settings, back in the app: the download, and the server has none.
            pm.setCanRequestPackageInstalls(true)
            AppUpgrader.cameBack(app)
            until("the 404") { AppUpgrader.step is UpgradeState.Broke }
            assertEquals(UpgradeTrouble.Absent, (AppUpgrader.step as UpgradeState.Broke).trouble)
            assertEquals(1, vega.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.setAside(app)
            assertEquals(UpgradeState.Quiet, AppUpgrader.step)

            // A file that isn't an APK Android can read.
            vega.on("GET", UpgradeRules.DOWNLOAD_FILE) { MockResponse().setResponseCode(200).setBody("not an apk") }
            AppUpgrader.begin(app, u)
            until("the check") { AppUpgrader.step is UpgradeState.Broke }
            assertEquals(UpgradeTrouble.Corrupt, (AppUpgrader.step as UpgradeState.Broke).trouble)
            assertEquals(2, vega.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.setAside(app)
        } finally {
            AppUpgrader.sweep(app)
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            vega.close()
        }
    }

    @Test fun twoComputersPairedTheSwitcherAllServersAndAnswersGoingToTheRightOne() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        val vega = FakeDaemon("vega")
        val atlas = FakeDaemon("atlas")
        try {
            vega.snapshot = snapshot("vega", sessions = listOf(session("z-1", state = "busy")))
            atlas.snapshot = snapshot("atlas", sessions = listOf(session("g-1", state = "busy")))
            Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
            val vegaId = Kernel.activeId!!
            Kernel.enrolled(Enrolment(atlas.base, "tok-atlas", "atlas", "m-atlas", "dev-2"))
            val atlasId = Kernel.activeId!!
            assertTrue(vegaId != atlasId)
            assertEquals(listOf(vegaId, atlasId), Kernel.servers.map { it.id })
            until("both linked") { Kernel.allHubs.size == 2 && Kernel.allHubs.all { it.reach.condition == ReachState.Open } && vega.socket != null && atlas.socket != null }

            // The newest pairing is on screen; the other is watched.
            assertEquals("atlas", Kernel.running!!.computer.name)
            assertEquals(listOf(atlasId, vegaId), Kernel.statuses.map { it.id })
            assertEquals(listOf(true, false), Kernel.statuses.map { it.active })
            assertEquals("vega", Kernel.nameOf(vegaId))

            // An approval on the watched one: the widget's answer (no computer named) goes there.
            vega.push(msg("permit.opened") { put("permit", approval("z-a1", "z-1")) })
            until("vega's approval") { Kernel.hub(vegaId)!!.pendingApprovals.isNotEmpty() }
            assertEquals(1, Kernel.statuses.single { it.id == vegaId }.needsYou)
            assertTrue(Kernel.hubForApproval(null, "z-a1") === Kernel.hub(vegaId))
            assertTrue(Kernel.hubForApproval(atlasId, "z-a1") === Kernel.hub(atlasId))
            vega.ok("POST", "/api/permits/z-a1")
            val answered = Kernel.jobs.async { Kernel.hubForApproval(null, "z-a1")!!.answerApproval("z-a1", Ruling.Refuse) }
            until("the answer") { answered.isCompleted }
            assertEquals("refuse", vega.calls("POST", "/api/permits/z-a1").single().json.getString("verdict"))
            assertEquals(0, atlas.requests.count { it.bare.startsWith("/api/permits/") })

            // The switcher: vega on screen, atlas watched, both still linked (no reconnect).
            Kernel.switchTo(vegaId)
            assertEquals("vega", Kernel.running!!.computer.name)
            assertEquals(1, vega.opened.get())
            assertEquals(1, atlas.opened.get())

            // "All servers": Home shows both; a session of atlas opened from it makes atlas the one on
            // screen without becoming the one picked; back on Home, vega again.
            Kernel.showAll()
            assertTrue(Kernel.all)
            assertEquals(2, Kernel.everyHub.size)
            Kernel.visit(atlasId)
            assertEquals(atlasId, Kernel.activeId)
            Kernel.backToPicked()
            assertEquals(vegaId, Kernel.activeId)
            Kernel.switchTo(atlasId)
            assertFalse("one computer picked: Home is that one's alone", Kernel.all)

            // Forgetting the active one shows the other; its hub stops.
            Kernel.forget(atlasId)
            assertEquals(vegaId, Kernel.activeId)
            assertEquals(listOf(vegaId), Kernel.servers.map { it.id })
            assertEquals(1, Kernel.allHubs.size)
        } finally {
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            vega.close()
            atlas.close()
        }
    }
}
