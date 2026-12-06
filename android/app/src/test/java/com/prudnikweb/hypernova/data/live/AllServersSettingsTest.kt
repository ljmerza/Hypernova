package com.prudnikweb.hypernova.data.live

import android.os.Looper
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.AboutUpdate
import com.prudnikweb.hypernova.data.AppUpgrader
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.UpgradeRules
import com.prudnikweb.hypernova.data.UpgradeState
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.settings.SettingsPlan
import kotlinx.coroutines.async
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Settings with "All servers" (ui/settings/SettingsPlan.kt, OptionsTab.kt) against two scripted
 * daemons: each server's page reads and writes its own server, never the one picked; About offers
 * the newest app any server has and downloads it from that server; Forget on a page forgets that one.
 */
@RunWith(RobolectricTestRunner::class)
class AllServersSettingsTest {
    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    @Test fun eachServersPageActsOnItsOwnServer() {
        AndroidCore.init(RuntimeEnvironment.getApplication())
        val app = AndroidCore.app
        HostWords.reset(app.storage)
        val z2 = FakeDaemon("z2")
        val shed = FakeDaemon("shed")
        try {
            z2.snapshot = snapshot("z2")
            // shed has Browse outside projects (off) and a newer app than this one.
            shed.snapshot = snapshot("shed") {
                getJSONObject("computer")
                    .put("browsing", JSONObject().put("openBeyondWorkspaces", false))
                    .put("latestApk", JSONObject().put("build", 2_000_000_000).put("release", "9.9.9"))
            }
            Kernel.enrolled(Enrolment(z2.base, "tok-z2", "z2", "m-z2", "dev-1"))
            val z2Id = Kernel.activeId!!
            Kernel.enrolled(Enrolment(shed.base, "tok-shed", "shed", "m-shed", "dev-2"))
            val shedId = Kernel.activeId!!
            until("both linked") { Kernel.allHubs.size == 2 && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
            // z2 picked, then All servers: Settings' "active" hub is z2's.
            Kernel.switchTo(z2Id)
            Kernel.showAll()
            assertTrue(Kernel.all)
            assertEquals(z2Id, Kernel.activeId)

            // The plan from every server's facts, as each server's page builds it: Files only on shed's.
            val hubs = Kernel.everyHub.associate { it.first.id to it.second }
            val facts = Kernel.everyHub.map { (s, h) -> SettingsPlan.ServerFacts(h.serverId, s.state, h.computer.browseOutsideWorkspaces != null) }
            val parts = facts.flatMap { SettingsPlan.serverParts(it, all = true, testing = false) }
            val files = parts.filterIsInstance<SettingsPlan.Files>().single()
            assertEquals(shedId, files.server)

            // Its switch writes to shed, not to z2 on screen.
            shed.ok("POST", "/api/computer/browsing", JSONObject().put("browsing", JSONObject().put("openBeyondWorkspaces", true)))
            val set = Kernel.jobs.async { hubs.getValue(files.server).allowBeyondWorkspaces(true) }
            until("the switch") { set.isCompleted }
            assertTrue(set.getCompleted().isSuccess)
            assertEquals(true, shed.calls("POST", "/api/computer/browsing").single().json.getBoolean("openBeyondWorkspaces"))
            assertEquals(0, z2.count("POST", "/api/computer/browsing"))
            assertEquals(true, hubs.getValue(shedId).computer.browseOutsideWorkspaces)
            assertEquals(null, hubs.getValue(z2Id).computer.browseOutsideWorkspaces)

            // About: z2 (picked) offers nothing, shed a newer app: shed's, downloaded from shed.
            val offer = AboutUpdate.newest(Kernel.everyHub.sortedBy { it.first.id != z2Id }.map { it.second.appUpgrade })!!
            assertEquals(shedId, offer.server)
            shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
            AppUpgrader.begin(app, offer)
            until("the download's answer") { AppUpgrader.step is UpgradeState.Broke }
            assertEquals(1, shed.count("GET", UpgradeRules.DOWNLOAD_FILE))
            assertEquals(0, z2.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.setAside(app)

            // Forget on shed's page: shed is told and forgotten; z2 stays paired and on screen.
            shed.ok("DELETE", "/api/phones/self")
            val vm = StationViewModel(app)
            var reached: Boolean? = null
            vm.dropServer(shedId) { reached = it }
            until("forgotten") { reached != null }
            assertEquals(true, reached)
            assertEquals(1, shed.count("DELETE", "/api/phones/self"))
            assertEquals(0, z2.count("DELETE", "/api/phones/self"))
            assertEquals(listOf(z2Id), Kernel.servers.map { it.id })
            assertEquals(z2Id, Kernel.activeId)
        } finally {
            AppUpgrader.sweep(app)
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            z2.close()
            shed.close()
        }
    }
}
