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
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.unreachableCallout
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
 * [Kernel] and hubs over [FakeDaemon], whose [FakeDaemon.wire] is the protocol it speaks.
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
        HostWords.reset(AndroidCore.app.storage)
        CalloutStore.restore("offline")
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
        CalloutStore.restore("offline")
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
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    /** A server speaking protocol [wire], paired and on screen; its hub once its link has settled on [problem]. */
    private fun paired(wire: Int, problem: Issue?, latestApk: Pair<Int, String>? = null): Pair<FakeDaemon, NetStation> {
        val d = FakeDaemon("vega").also(daemons::add)
        d.wire = wire
        d.latestApk = latestApk
        d.snapshot = snapshot("vega")
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        val hub = Kernel.hub(Kernel.activeId!!)!!
        until("the link on $problem") {
            if (problem == null) hub.reach.condition == ReachState.Open && hub.synced
            else hub.reach.condition == ReachState.Cut && hub.reach.issue == problem
        }
        return d to hub
    }

    private fun home(hub: NetStation) {
        rule.setContent { Harness(spy) { StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}) } }
        rule.waitForIdle()
    }

    /** Only the version checks reached [d]: nothing of protocol 1 or 2 beyond them. */
    private fun onlyTheVersionCheck(d: FakeDaemon) {
        val asked = d.requests.map { it.bare }.toSet()
        assertEquals(asked.toString(), emptySet<String>(), asked - setOf("/api/health", "/v1/health"))
    }

    @Test fun anOldServerSaysUpdateThisServerOnHomeAndInItsChip() {
        val (d, hub) = paired(wire = 1, problem = Issue.ServerOutdated)
        home(hub)
        // The note's title and the chip's word.
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_server_body, "vega"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_server_step_auto), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.tether_disconnected)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.unable_contact, "vega")).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertDoesNotExist()
        rule.snap("home_version_gap_server")
        onlyTheVersionCheck(d)
        assertTrue(d.calls("GET", "/v1/health").isNotEmpty())
    }

    @Test fun homeSaysNothingAboutSessionsWhileTheGapStands() {
        val (_, hub) = paired(wire = 1, problem = Issue.ServerOutdated)
        home(hub)
        rule.onNodeWithText(str(R.string.gap_server_body, "vega"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.blank_heading)).assertDoesNotExist()
    }

    @Test fun aChatOpenWhenItsServerTurnsOutOfStepSaysWhichToUpdate() {
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot("vega", sessions = listOf(FakeDaemon.session("s1", state = "resting", title = "Fix the parser")))
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        val hub = Kernel.hub(Kernel.activeId!!)!!
        until("linked") { hub.reach.condition == ReachState.Open && hub.synced && hub.chat("s1") != null }
        rule.setContent {
            Harness(spy) { com.prudnikweb.hypernova.ui.session.ChatScreen(hub, "s1", onBack = {}, usageOf = { _, _ -> null }, todosOf = { Result.success(emptyList()) }) }
        }
        rule.waitForIdle()
        // The server is put back to an older Hypernova: the chat's link word says so, not "Offline".
        d.wire = 1
        d.closeSocket()
        until("down") { hub.reach.condition != ReachState.Open }
        hub.tryAgain()
        until("the link on ServerOutdated") { hub.reach.condition == ReachState.Cut && hub.reach.issue == Issue.ServerOutdated }
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        rule.onNodeWithText(str(R.string.tether_disconnected), substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun anOldServerComesBackByItselfOnceItSpeaksThisAppsProtocol() {
        val (d, hub) = paired(wire = 1, problem = Issue.ServerOutdated)
        d.wire = 2
        hub.tryAgain()
        until("linked") { hub.reach.condition == ReachState.Open && hub.synced }
        assertTrue(d.calls("GET", "/api/overview").isNotEmpty())
    }

    @Test fun aSwipedAwayOfflineCardNeverHidesTheUpdateNote() {
        val (_, hub) = paired(wire = 1, problem = Issue.ServerOutdated)
        // The offline card was swiped away in this very state.
        CalloutStore.hide("offline", unreachableCallout(hub.reach))
        CalloutStore.finalise("offline")
        home(hub)
        rule.onNodeWithText(str(R.string.gap_server_body, "vega"), substring = true).assertExists()
    }

    @Test fun aNewerServerSaysUpdateTheAppAndOffersItsUpdate() {
        val (d, hub) = paired(wire = 3, problem = Issue.AppOutdated, latestApk = (BuildConfig.VERSION_CODE + 1) to "9.9.9")
        assertEquals(BuildConfig.VERSION_CODE + 1, hub.reach.offer?.build)
        home(hub)
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_app_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_app_body, "vega"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertExists()
        rule.onNodeWithText(str(R.string.tether_disconnected)).assertDoesNotExist()
        rule.snap("home_version_gap_app")
        // Its version check said newer: nothing else was asked of it.
        assertEquals(0, d.count("GET", "/api/live"))
        assertEquals(setOf("/api/health"), d.requests.map { it.bare }.toSet())
    }

    @Test fun aNewerServerWithNothingNewerOnOfferHasNoButton() {
        val (_, hub) = paired(wire = 3, problem = Issue.AppOutdated)
        home(hub)
        rule.onNodeWithText(str(R.string.gap_app_body, "vega"), substring = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_app_get)).assertDoesNotExist()
    }

    @Test fun theServersSettingsListAndPageSayUpdateThisServer() {
        paired(wire = 1, problem = Issue.ServerOutdated)
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent { Harness(spy) { SettingsHost(vm) } }
        rule.waitForIdle()
        // The servers' list: its row's chip.
        rule.onNodeWithText(str(R.string.gap_server_title), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("vega").performScrollTo().performClick()
        rule.waitForIdle()
        // Its page: the chip in the bar and the note in place of the offline panel, with no Retry now.
        assertTrue(rule.onAllNodesWithText(str(R.string.gap_server_title), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size >= 2)
        rule.onNodeWithText(str(R.string.gap_server_body, "vega"), substring = true).performScrollTo().assertExists()
        rule.onNodeWithText(str(R.string.redo_now)).assertDoesNotExist()
    }

    @Test fun anUnreachableServerStillSaysOffline() {
        val d = FakeDaemon("vega").also(daemons::add)
        d.down = true
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        val hub = Kernel.hub(Kernel.activeId!!)!!
        until("down") { hub.reach.condition == ReachState.Cut || hub.reach.condition == ReachState.Reopening }
        home(hub)
        val word = str(if (hub.reach.condition == ReachState.Cut) R.string.tether_disconnected else R.string.tether_rejoining)
        rule.onNodeWithText(word, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.gap_server_title)).assertDoesNotExist()
    }
}
