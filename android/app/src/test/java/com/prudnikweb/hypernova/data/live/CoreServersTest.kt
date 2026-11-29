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
     * The in-app update (data/AppUpdater.kt) from the active computer: the permission first, then
     * the download over its route, and a 404 or a file Android can't read is a failure it can say.
     */
    @Test fun theAppUpdateAsksForThePermissionThenDownloadsAndSaysWhatWentWrong() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        val app = AndroidCore.app
        val z2 = FakeDaemon("z2")
        try {
            z2.snapshot = snapshot("z2", sessions = listOf(session("z-1")))
            Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-1"))
            until("linked") { Kernel.running?.reach?.condition == ReachState.Connected }
            val u = AppOffer("9.9.9", 2_000_000_000, z2.base + "/download/android")
            val pm = shadowOf(app.packageManager)

            pm.setCanRequestPackageInstalls(false)
            AppUpgrader.start(app, u)
            assertEquals(UpgradeState.AwaitingLeave(u.build), AppUpgrader.state)

            // Allowed in the system's settings, back in the app: the download, and the server has none.
            pm.setCanRequestPackageInstalls(true)
            AppUpgrader.resumed(app)
            until("the 404") { AppUpgrader.state is UpdateState.Broke }
            assertEquals(UpgradeTrouble.Missing, (AppUpgrader.state as UpdateState.Broke).trouble)
            assertEquals(1, z2.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.dismiss(app)
            assertEquals(UpgradeState.Quiet, AppUpgrader.state)

            // A file that isn't an APK Android can read.
            z2.on("GET", UpgradeRules.DOWNLOAD_FILE) { MockResponse().setResponseCode(200).setBody("not an apk") }
            AppUpgrader.start(app, u)
            until("the check") { AppUpgrader.state is UpdateState.Broke }
            assertEquals(UpgradeTrouble.Damaged, (AppUpgrader.state as UpdateState.Broke).trouble)
            assertEquals(2, z2.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.dismiss(app)
        } finally {
            AppUpgrader.cleanUp(app)
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            z2.close()
        }
    }

    @Test fun twoComputersPairedTheSwitcherAllServersAndAnswersGoingToTheRightOne() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        val z2 = FakeDaemon("z2")
        val gym = FakeDaemon("gym")
        try {
            z2.snapshot = snapshot("z2", sessions = listOf(session("z-1", state = "busy")))
            gym.snapshot = snapshot("gym", sessions = listOf(session("g-1", state = "busy")))
            Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-1"))
            val z2Id = Kernel.activeId!!
            Kernel.enrolled(Enrolment(gym.base, "tok-gym", "gym", "m-gym", "dev-2"))
            val gymId = Kernel.activeId!!
            assertTrue(z2Id != gymId)
            assertEquals(listOf(z2Id, gymId), Kernel.servers.map { it.id })
            until("both linked") { Kernel.allHubs.size == 2 && Kernel.allHubs.all { it.reach.condition == ReachState.Connected } && z2.socket != null && gym.socket != null }

            // The newest pairing is on screen; the other is watched.
            assertEquals("gym", Kernel.running!!.computer.name)
            assertEquals(listOf(gymId, z2Id), Kernel.statuses.map { it.id })
            assertEquals(listOf(true, false), Kernel.statuses.map { it.active })
            assertEquals("z2", Kernel.nameOf(z2Id))

            // An approval on the watched one: the widget's answer (no computer named) goes there.
            z2.push(msg("permit.opened") { put("permit", approval("z-a1", "z-1")) })
            until("z2's approval") { Kernel.hub(z2Id)!!.pendingApprovals.isNotEmpty() }
            assertEquals(1, Kernel.statuses.single { it.id == z2Id }.needsYou)
            assertTrue(Kernel.hubForApproval(null, "z-a1") === Kernel.hub(z2Id))
            assertTrue(Kernel.hubForApproval(gymId, "z-a1") === Kernel.hub(gymId))
            z2.ok("POST", "/api/permits/z-a1")
            val answered = Kernel.jobs.async { Kernel.hubForApproval(null, "z-a1")!!.answerApproval("z-a1", Ruling.Refuse) }
            until("the answer") { answered.isCompleted }
            assertEquals("refuse", z2.calls("POST", "/api/permits/z-a1").single().json.getString("verdict"))
            assertEquals(0, gym.requests.count { it.bare.startsWith("/api/permits/") })

            // The switcher: z2 on screen, gym watched, both still linked (no reconnect).
            Kernel.switchTo(z2Id)
            assertEquals("z2", Kernel.running!!.computer.name)
            assertEquals(1, z2.opened.get())
            assertEquals(1, gym.opened.get())

            // "All servers": Home shows both; a session of gym opened from it makes gym the one on
            // screen without becoming the one picked; back on Home, z2 again.
            Kernel.showAll()
            assertTrue(Kernel.all)
            assertEquals(2, Kernel.everyHub.size)
            Kernel.visit(gymId)
            assertEquals(gymId, Kernel.activeId)
            Kernel.backToPicked()
            assertEquals(z2Id, Kernel.activeId)
            Kernel.switchTo(gymId)
            assertFalse("one computer picked: Home is that one's alone", Kernel.all)

            // Forgetting the active one shows the other; its hub stops.
            Kernel.forget(gymId)
            assertEquals(z2Id, Kernel.activeId)
            assertEquals(listOf(z2Id), Kernel.servers.map { it.id })
            assertEquals(1, Kernel.allHubs.size)
        } finally {
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            z2.close()
            gym.close()
        }
    }
}
