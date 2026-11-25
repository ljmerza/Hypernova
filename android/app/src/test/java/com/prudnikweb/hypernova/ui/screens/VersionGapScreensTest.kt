package com.prudnikweb.hypernova.ui.screens

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.ComputerWords
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.data.HubViewModel
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.LiveHub
import com.prudnikweb.hypernova.data.Pairing
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.components.AttentionStore
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.home.offlineAttention
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * A paired server and this app that don't speak the same protocol (door-spec.md 2.2 and 2.3), on the phone: Home, the
 * link chip and the server's Settings page say "Update this server" or "Update the app", a swipe never hides it, the app
 * sends the server nothing but the version check, and the link comes back by itself once they match. Through the real
 * [Core] and hubs over [FakeDaemon], whose [FakeDaemon.wire] is the protocol it speaks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1400dp")
class VersionGapScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        online()
        ComputerWords.clear(AndroidCore.app.storage)
        AttentionStore.undo("offline")
    }

    @After fun tearDown() {
        for (s in Core.servers.toList()) Core.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
        AttentionStore.undo("offline")
    }

    /** A validated Wi-Fi network, as HubRig has it: a failure is then the server's, not "no network". */
    private fun online() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return
        val wifi = ShadowNetworkCapabilities.newInstance().also {
            val s = shadowOf(it)
            s.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            s.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            s.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(cm).setNetworkCapabilities(net, wifi)
    }

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Core.statuses})")
            Thread.sleep(3)
        }
    }

    /** A server speaking protocol [wire], paired and on screen; its hub once its link has settled on [problem]. */
    private fun paired(wire: Int, problem: Problem?, latestApk: Pair<Int, String>? = null): Pair<FakeDaemon, LiveHub> {
        val d = FakeDaemon("z2").also(daemons::add)
        d.wire = wire
        d.latestApk = latestApk
        d.snapshot = snapshot("z2")
        Core.paired(Pairing(d.base, "tok-z2", "z2", "m-z2", "dev-z2"))
        val hub = Core.hub(Core.activeId!!)!!
        until("the link on $problem") {
            if (problem == null) hub.link.state == LinkState.Connected && hub.synced
            else hub.link.state == LinkState.Offline && hub.link.problem == problem
        }
        return d to hub
    }

    private fun home(hub: LiveHub) {
        rule.setContent { Harness(spy) { HomeScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}) } }
        rule.waitForIdle()
    }

    /** Only the version checks reached [d]: nothing of protocol 1 or 2 beyond them. */
    private fun onlyTheVersionCheck(d: FakeDaemon) {
        val asked = d.requests.map { it.bare }.toSet()
        assertEquals(asked.toString(), emptySet<String>(), asked - setOf("/api/health", "/v1/health"))
    }

    @Test fun anOldServerSaysUpdateThisServerOnHomeAndInItsChip() {
        val (d, hub) = paired(wire = 1, problem = Problem.ServerOutdated)
        home(hub)
        // The note's title and the chip's word.
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_server_body, "z2"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_server_step_auto), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.link_offline)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.cant_reach, "z2")).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertDoesNotExist()
        rule.snap("home_version_gap_server")
        onlyTheVersionCheck(d)
        assertTrue(d.calls("GET", "/v1/health").isNotEmpty())
    }

    @Test fun homeSaysNothingAboutSessionsWhileTheGapStands() {
        val (_, hub) = paired(wire = 1, problem = Problem.ServerOutdated)
        home(hub)
        rule.onNodeWithText(str(R.string.gap_server_body, "z2"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.empty_title)).assertDoesNotExist()
    }

    @Test fun aChatOpenWhenItsServerTurnsOutOfStepSaysWhichToUpdate() {
        val d = FakeDaemon("z2").also(daemons::add)
        d.snapshot = snapshot("z2", sessions = listOf(FakeDaemon.session("s1", state = "resting", title = "Fix the parser")))
        Core.paired(Pairing(d.base, "tok-z2", "z2", "m-z2", "dev-z2"))
        val hub = Core.hub(Core.activeId!!)!!
        until("linked") { hub.link.state == LinkState.Connected && hub.synced && hub.session("s1") != null }
        rule.setContent {
            Harness(spy) { com.prudnikweb.hypernova.ui.session.SessionScreen(hub, "s1", onBack = {}, usageOf = { _, _ -> null }, todosOf = { Result.success(emptyList()) }) }
        }
        rule.waitForIdle()
        // The server is put back to an older Hypernova: the chat's link word says so, not "Offline".
        d.wire = 1
        d.closeSocket()
        until("down") { hub.link.state != LinkState.Connected }
        hub.retry()
        until("the link on ServerOutdated") { hub.link.state == LinkState.Offline && hub.link.problem == Problem.ServerOutdated }
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        rule.onNodeWithText(str(R.string.link_offline), substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun anOldServerComesBackByItselfOnceItSpeaksThisAppsProtocol() {
        val (d, hub) = paired(wire = 1, problem = Problem.ServerOutdated)
        d.wire = 2
        hub.retry()
        until("linked") { hub.link.state == LinkState.Connected && hub.synced }
        assertTrue(d.calls("GET", "/api/overview").isNotEmpty())
    }

    @Test fun aSwipedAwayOfflineCardNeverHidesTheUpdateNote() {
        val (_, hub) = paired(wire = 1, problem = Problem.ServerOutdated)
        // The offline card was swiped away in this very state.
        AttentionStore.dismiss("offline", offlineAttention(hub.link))
        AttentionStore.settle("offline")
        home(hub)
        rule.onNodeWithText(str(R.string.gap_server_body, "z2"), substring = true).assertExists()
    }

    @Test fun aNewerServerSaysUpdateTheAppAndOffersItsUpdate() {
        val (d, hub) = paired(wire = 3, problem = Problem.AppOutdated, latestApk = (BuildConfig.VERSION_CODE + 1) to "9.9.9")
        assertEquals(BuildConfig.VERSION_CODE + 1, hub.link.offer?.versionCode)
        home(hub)
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_app_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_app_body, "z2"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertExists()
        rule.onNodeWithText(str(R.string.link_offline)).assertDoesNotExist()
        rule.snap("home_version_gap_app")
        // Its version check said newer: nothing else was asked of it.
        assertEquals(0, d.count("GET", "/api/live"))
        assertEquals(setOf("/api/health"), d.requests.map { it.bare }.toSet())
    }

    @Test fun aNewerServerWithNothingNewerOnOfferHasNoButton() {
        val (_, hub) = paired(wire = 3, problem = Problem.AppOutdated)
        home(hub)
        rule.onNodeWithText(str(R.string.gap_app_body, "z2"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertDoesNotExist()
    }

    @Test fun theServersSettingsListAndPageSayUpdateThisServer() {
        paired(wire = 1, problem = Problem.ServerOutdated)
        val vm = HubViewModel(AndroidCore.app)
        rule.setContent { Harness(spy) { SettingsHost(vm) } }
        rule.waitForIdle()
        // The servers' list: its row's chip.
        rule.onNodeWithText(str(R.string.gap_server_title), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("z2").performScrollTo().performClick()
        rule.waitForIdle()
        // Its page: the chip in the bar and the note in place of the offline panel, with no Retry now.
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_server_body, "z2"), substring = true).performScrollTo().assertExists()
        rule.onNodeWithText(str(R.string.retry_now)).assertDoesNotExist()
    }

    @Test fun anUnreachableServerStillSaysOffline() {
        val d = FakeDaemon("z2").also(daemons::add)
        d.down = true
        Core.paired(Pairing(d.base, "tok-z2", "z2", "m-z2", "dev-z2"))
        val hub = Core.hub(Core.activeId!!)!!
        until("down") { hub.link.state == LinkState.Offline || hub.link.state == LinkState.Reconnecting }
        home(hub)
        val word = str(if (hub.link.state == LinkState.Offline) R.string.link_offline else R.string.link_reconnecting)
        rule.onNodeWithText(word, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_server_title)).assertDoesNotExist()
    }
}
