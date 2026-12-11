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
        val vega = FakeDaemon("vega")
        val pico = FakeDaemon("pico")
        try {
            vega.snapshot = snapshot("vega")
            // pico has Browse outside projects (off) and a newer app than this one.
            pico.snapshot = snapshot("pico") {
                getJSONObject("computer")
                    .put("browsing", JSONObject().put("openBeyondWorkspaces", false))
                    .put("latestApk", JSONObject().put("build", 2_000_000_000).put("release", "9.9.9"))
            }
            Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
            val vegaId = Kernel.activeId!!
            Kernel.enrolled(Enrolment(pico.base, "tok-pico", "pico", "m-pico", "dev-2"))
            val picoId = Kernel.activeId!!
            until("both linked") { Kernel.allHubs.size == 2 && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
            // vega picked, then All servers: Settings' "active" hub is vega's.
            Kernel.switchTo(vegaId)
            Kernel.showAll()
            assertTrue(Kernel.all)
            assertEquals(vegaId, Kernel.activeId)

            // The plan from every server's facts, as each server's page builds it: Files only on pico's.
            val hubs = Kernel.everyHub.associate { it.first.id to it.second }
            val facts = Kernel.everyHub.map { (s, h) -> SettingsPlan.ServerFacts(h.serverId, s.state, h.computer.browseOutsideWorkspaces != null) }
            val parts = facts.flatMap { SettingsPlan.serverParts(it, all = true, testing = false) }
            val files = parts.filterIsInstance<SettingsPlan.Files>().single()
            assertEquals(picoId, files.server)

            // Its switch writes to pico, not to vega on screen.
            pico.ok("POST", "/api/computer/browsing", JSONObject().put("browsing", JSONObject().put("openBeyondWorkspaces", true)))
            val set = Kernel.jobs.async { hubs.getValue(files.server).allowBeyondWorkspaces(true) }
            until("the switch") { set.isCompleted }
            assertTrue(set.getCompleted().isSuccess)
            assertEquals(true, pico.calls("POST", "/api/computer/browsing").single().json.getBoolean("openBeyondWorkspaces"))
            assertEquals(0, vega.count("POST", "/api/computer/browsing"))
            assertEquals(true, hubs.getValue(picoId).computer.browseOutsideWorkspaces)
            assertEquals(null, hubs.getValue(vegaId).computer.browseOutsideWorkspaces)

            // About: vega (picked) offers nothing, pico a newer app: pico's, downloaded from pico.
            val offer = AboutUpdate.newest(Kernel.everyHub.sortedBy { it.first.id != vegaId }.map { it.second.appUpgrade })!!
            assertEquals(picoId, offer.server)
            shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
            AppUpgrader.begin(app, offer)
            until("the download's answer") { AppUpgrader.step is UpgradeState.Broke }
            assertEquals(1, pico.count("GET", UpgradeRules.DOWNLOAD_FILE))
            assertEquals(0, vega.count("GET", UpgradeRules.DOWNLOAD_FILE))
            AppUpgrader.setAside(app)

            // Forget on pico's page: pico is told and forgotten; vega stays paired and on screen.
            pico.ok("DELETE", "/api/phones/self")
            val vm = StationViewModel(app)
            var reached: Boolean? = null
            vm.dropServer(picoId) { reached = it }
            until("forgotten") { reached != null }
            assertEquals(true, reached)
            assertEquals(1, pico.count("DELETE", "/api/phones/self"))
            assertEquals(0, vega.count("DELETE", "/api/phones/self"))
            assertEquals(listOf(vegaId), Kernel.servers.map { it.id })
            assertEquals(vegaId, Kernel.activeId)
        } finally {
            AppUpgrader.sweep(app)
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            vega.close()
            pico.close()
        }
    }
}
