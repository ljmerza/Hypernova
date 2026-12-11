package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.settings.AboutBuild
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.ui.theme.TextSize
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * The whole of Settings (ui/settings/OptionsTab.kt), as RootScreen.kt shows it: the app's own [StationViewModel]
 * over [Kernel], with real hubs linked to scripted daemons (data/live/FakeDaemon). The tab with one
 * server, All servers and nothing paired, every sub page, jumps; each page's clicks reach its own
 * server. The daemons listen on fixed ports, since the server's card shows its address; About shows a
 * pinned build ([AboutBuild]), since each build has its own number.
 */
@RunWith(RobolectricTestRunner::class)
// Tall enough for every part of a page at once: the pages are lazy lists, and a part off screen isn't there to click.
@Config(qualifiers = "+h2200dp")
class SettingsTabTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()
    private val build = AboutBuild.name to AboutBuild.code
    /** The screen's own context: its words, as the tab draws them. */
    private var ui: android.content.Context? = null

    private fun str(id: Int, vararg args: Any): String = (ui ?: context).getString(id, *args)

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        AboutBuild.name = "1.2.3"
        AboutBuild.code = 4242
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
        TextSize.set(context, TextSize.SMALL)
        AboutBuild.name = build.first
        AboutBuild.code = build.second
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

    /** A server on [port] (shown on its card) whose snapshot is [more]'s, answering the checklist. */
    private fun server(name: String, port: Int, more: JSONObject.() -> Unit = {}): FakeDaemon {
        val d = FakeDaemon(name, port = port).also(daemons::add)
        d.snapshot = snapshot(name, more = more)
        d.on("GET", "/v1/qa") { json(200, JSONObject().put("url", "http://127.0.0.1:47321/qa?k=key-$name")) }
        return d
    }

    /** Pairs [d] (it becomes the one on screen) and returns its id. */
    private fun pair(d: FakeDaemon): String {
        Kernel.enrolled(Enrolment(d.base, "tok-${d.name}", d.name, "m-${d.name}", "dev-${d.name}"))
        return Kernel.activeId!!
    }

    private fun linked() = until("every server linked") { Kernel.allHubs.isNotEmpty() && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }

    private fun JSONObject.files(on: Boolean) = apply { getJSONObject("computer").put("browsing", JSONObject().put("openBeyondWorkspaces", on)) }

    private fun show(): StationViewModel {
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent {
            ui = androidx.compose.ui.platform.LocalContext.current
            Harness(spy) { SettingsHost(vm) }
        }
        rule.waitForIdle()
        return vm
    }

    private fun isSwitch(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    /** Clicks the [index]th node (top down) with [text], scrolled to first. */
    private fun clickText(text: String, index: Int = 0) {
        rule.onAllNodesWithText(text)[index].performScrollTo().performClick()
        rule.waitForIdle()
    }

    /** Back, the page's own button. */
    private fun back() {
        rule.onNode(hasContentDescription(str(R.string.go_previous))).performClick()
        rule.waitForIdle()
    }

    // ─── One server ───

    @Test fun aboutLinksToTheProjectsPage() {
        pair(server("vega", 47391) { files(false) })
        linked()
        show()
        rule.onNodeWithText(str(R.string.about_github_repo)).performScrollTo().performClick()
        rule.waitForIdle()
        val page = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, page.action)
        assertEquals("https://github.com/ljmerza/Hypernova", page.dataString)
    }

    @Test fun holdingTheBuildCopiesItWhole() {
        pair(server("vega", 47391) { files(false) })
        linked()
        show()
        val words = str(R.string.info_app_compile, "1.2.3", 4242)
        rule.onNodeWithText(words).performScrollTo().performTouchInput { longClick() }
        rule.waitForIdle()
        val clip = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSystemService(android.content.ClipboardManager::class.java).primaryClip!!
        assertEquals(words, clip.getItemAt(0).text.toString())
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun oneServerIsARowThenThePhonesPartsInOrder() {
        pair(server("vega", 47391) { files(false) })
        linked()
        val vm = show()
        val order = listOf(
            str(R.string.computer), "vega", str(R.string.st_all_phone), str(R.string.shade_prefs), str(R.string.st_top_bar), str(R.string.st_card_swipes),
            str(R.string.st_typing_voice), str(R.string.st_logs), str(R.string.st_display), str(R.string.info),
        )
        val tops = order.map { rule.topOf(it) }
        assertEquals("Settings' parts top down", tops.sorted(), tops)
        // A server's settings aren't on the tab; About's the phone's.
        rule.onNodeWithText(str(R.string.unlist_computer)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.backends)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.info_app_compile, "1.2.3", 4242)).assertExists()
        // Nothing of All servers.
        rule.onNodeWithText(str(R.string.st_servers)).assertDoesNotExist()
        rule.snap("settings_tab_one_server")
        // Its page: its card, its versions, its providers, its files.
        clickText("vega")
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.backends_blurb, Kernel.running!!.backends.size)).assertExists()
        rule.onNodeWithText("1.0.0").assertExists()
        rule.onNodeWithText(str(R.string.unlist_computer)).assertExists()
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertExists()
        rule.onNodeWithText(str(R.string.st_all_waiting)).assertDoesNotExist()
        rule.snap("settings_server_page")
    }

    /**
     * The inventory: every section the old long page had, on the page it lives on now. A section that
     * goes missing or moves fails here by name.
     */
    @Test fun everySectionIsReachable() {
        pair(server("vega", 47391) { files(false) })
        linked()
        val vm = show()
        val id = Kernel.activeId!!
        // What new sessions start in is each agent's own setting on each server: it's not the phone's.
        rule.onNode(hasText("NEW SESSIONS")).assertDoesNotExist()
        for ((text, section) in listOf(R.string.st_display to "Display", R.string.info to "About", R.string.st_term_engine to "Terminal engine")) {
            rule.onNode(hasText(str(text))).assertExists("the tab: $section")
        }
        val pages = listOf(
            "vega" to (Screen.ServerSettings(id) to listOf(R.string.computer_address, R.string.unlist_computer, R.string.backends, R.string.prefs_explore_heading, R.string.testing_qa, R.string.info_server_app)),
            str(R.string.shade_prefs) to (Screen.NotificationSettings to listOf(R.string.bg_heading, R.string.nc_which)),
            str(R.string.st_top_bar) to (Screen.TopBarSettings to listOf(R.string.st_top_bar_context, R.string.st_top_bar_desc, R.string.st_top_bar_model_week)),
            str(R.string.st_card_swipes) to (Screen.CardSwipeSettings to listOf(R.string.st_swipe_left, R.string.st_swipe_right)),
            str(R.string.st_typing_voice) to (Screen.TypingVoiceSettings to listOf(R.string.st_enter_key, R.string.voice_engine)),
            str(R.string.tips_title) to (Screen.Tips to listOf(R.string.tips_intro)),
            str(R.string.st_logs) to (Screen.LogSettings to listOf(R.string.diallog_heading, R.string.debuglog_switch)),
        )
        for ((row, target) in pages) {
            val (route, inside) = target
            clickText(row)
            assertEquals(row, route, vm.navigator.current)
            for (text in inside) assertTrue("$row holds ${str(text)}", rule.onAllNodesWithText(str(text)).fetchSemanticsNodes().isNotEmpty())
            // Back, to the tab.
            back()
            assertEquals(row, Screen.Front, vm.navigator.current)
            rule.onNodeWithText(str(R.string.st_all_phone)).assertExists()
        }
    }

    @Test fun whatItKeepsSurvivesAwayAndBackOnAPage() {
        pair(server("vega", 47391))
        linked()
        val vm = show()
        clickText(str(R.string.st_typing_voice))
        clickText(str(R.string.st_enter_newline))
        assertEquals(com.prudnikweb.hypernova.data.EnterKey.NewLine, com.prudnikweb.hypernova.ui.components.EnterKeyPref.state(context).value)
        back()
        clickText(str(R.string.st_typing_voice))
        assertEquals(Screen.TypingVoiceSettings, vm.navigator.current)
        clickText(str(R.string.st_enter_send))
        assertEquals(com.prudnikweb.hypernova.data.EnterKey.Send, com.prudnikweb.hypernova.ui.components.EnterKeyPref.state(context).value)
    }

    @Test fun oneServerRowsOpenTheirScreensAndTheChecklistItsPage() {
        val vega = server("vega", 47391)
        pair(vega)
        linked()
        val vm = show()
        clickText("vega")
        clickText(str(R.string.backends))
        assertEquals(Screen.Backends, vm.navigator.current)
        vm.navigator.home()
        rule.waitForIdle()
        clickText(str(R.string.st_logs))
        clickText(str(R.string.diallog_heading))
        assertEquals(Screen.DialLog, vm.navigator.current)
        vm.navigator.home()
        rule.waitForIdle()
        // The checklist: its page on this server, opened in the app.
        clickText("vega")
        clickText(str(R.string.testing_qa))
        rule.waitUntil(5_000) { spy.opened.isNotEmpty() }
        assertEquals(listOf("web:${vega.base}/qa?k=key-vega"), spy.opened)
        // A server that can't give it says why.
        vega.on("GET", "/v1/qa") { FakeDaemon.refusal(500, "oops", "The checklist isn't there.") }
        clickText(str(R.string.testing_qa))
        rule.waitUntil(5_000) { spy.toasts.isNotEmpty() }
        assertEquals(listOf("The checklist isn't there."), spy.toasts)
    }

    @Test fun browseOutsideProjectsOffAtOnceOnOnlyAfterAConfirm() {
        val vega = server("vega", 47391) { files(true) }
        vega.ok("POST", "/api/computer/browsing", JSONObject().put("browsing", JSONObject().put("openBeyondWorkspaces", false)))
        pair(vega)
        linked()
        show()
        clickText("vega")
        val browse = str(R.string.prefs_explore_heading)
        rule.onNode(isSwitch(browse)).performScrollTo().performClick()
        rule.waitUntil(5_000) { vega.count("POST", "/api/computer/browsing") == 1 }
        assertFalse(vega.calls("POST", "/api/computer/browsing").single().json.getBoolean("openBeyondWorkspaces"))
        rule.waitUntil(5_000) { Kernel.running?.computer?.browseOutsideWorkspaces == false }
        // On asks first, saying what it opens; nothing goes until it's pressed.
        rule.onNode(isSwitch(browse)).performScrollTo().performClick()
        rule.waitForIdle()
        val ask = spy.confirms.single()
        assertEquals(str(R.string.prefs_explore_verify_heading), ask.heading)
        assertEquals(str(R.string.prefs_explore_verify_under), ask.mainText)
        assertTrue(ask.risky)
        assertEquals(1, vega.count("POST", "/api/computer/browsing"))
        vega.ok("POST", "/api/computer/browsing", JSONObject().put("browsing", JSONObject().put("openBeyondWorkspaces", true)))
        ask.onYes()
        rule.waitUntil(5_000) { vega.count("POST", "/api/computer/browsing") == 2 }
        assertTrue(vega.calls("POST", "/api/computer/browsing").last().json.getBoolean("openBeyondWorkspaces"))
    }

    @Test fun thePhonesOwnPartsKeepWhatsPicked() {
        pair(server("vega", 47391))
        linked()
        val vm = show()
        // Display: the text size.
        clickText(str(R.string.st_text_large))
        assertEquals(TextSize.LARGE, TextSize.state(context).value)
        // Stay connected in the background: off, and back on.
        clickText(str(R.string.shade_prefs))
        assertTrue(vm.behind)
        rule.onNode(isSwitch(str(R.string.bg_heading))).performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(vm.behind)
        assertFalse(Kernel.behind)
        rule.onNode(isSwitch(str(R.string.bg_heading))).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(Kernel.behind)
    }

    @Test fun forgetAsksFirstThenTheServerForgetsThisPhone() {
        val vega = server("vega", 47391)
        vega.ok("DELETE", "/api/phones/self", JSONObject().put("success", true))
        pair(vega)
        linked()
        val vm = show()
        clickText("vega")
        clickText(str(R.string.unlist_computer))
        val ask = spy.confirms.single()
        assertEquals(str(R.string.unlist_q, "vega"), ask.heading)
        assertTrue(ask.risky)
        assertEquals(0, vega.count("DELETE", "/api/phones/self"))
        ask.onYes()
        until("forgotten") { Kernel.servers.isEmpty() }
        rule.waitUntil(5_000) { vega.count("DELETE", "/api/phones/self") == 1 }
        // Its page is gone with it: back on the tab.
        until("back on the tab") { vm.navigator.current == Screen.Front }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.not_enrolled)).performScrollTo().assertExists()
        assertTrue(spy.toasts.isEmpty())
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun notPairedIsTheCardAndThePhonesParts() {
        show()
        rule.onNodeWithText(str(R.string.not_enrolled)).assertExists()
        rule.onNodeWithText(str(R.string.backends)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.testing_qa)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.shade_prefs)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.st_top_bar)).assertExists()
        rule.onNodeWithText(str(R.string.st_display)).assertExists()
        rule.snap("settings_tab_not_paired")
    }

    // ─── All servers ───

    /** vega then pico paired, vega picked, then All servers: pico has Browse outside projects. */
    private fun twoServers(): Pair<FakeDaemon, FakeDaemon> {
        val vega = server("vega", 47391)
        val pico = server("pico", 47392) { files(false) }
        val vegaId = pair(vega)
        pair(pico)
        linked()
        Kernel.switchTo(vegaId)
        Kernel.showAll()
        return vega to pico
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun allServersIsARowPerServerThenThisPhone() {
        twoServers()
        val vm = show()
        // The servers, one row each in the order they were paired, then This phone.
        val order = listOf(str(R.string.st_servers), "vega", "pico", str(R.string.st_all_phone), str(R.string.st_display), str(R.string.info))
        val tops = order.map { rule.topOf(it) }
        assertEquals(tops.sorted(), tops)
        assertEquals(2, rule.onAllNodesWithText(str(R.string.st_server_row_desc)).fetchSemanticsNodes().size)
        // Nothing of a server's own on the tab, and one way to the connection log, for all.
        rule.onNodeWithText(str(R.string.backends)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.unlist_computer)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.diallog_blurb)).assertDoesNotExist()
        rule.snap("settings_tab_all_servers")
        // Each server's row opens its own page, with its versions, and pico alone has Files.
        val ids = Kernel.everyHub.map { it.first.id }
        clickText("vega")
        assertEquals(Screen.ServerSettings(ids[0]), vm.navigator.current)
        rule.onNodeWithText("1.0.0").assertExists()
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertDoesNotExist()
        back()
        clickText("pico")
        assertEquals(Screen.ServerSettings(ids[1]), vm.navigator.current)
        rule.onNodeWithText("1.0.0").assertExists()
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertExists()
        back()
        assertEquals(Screen.Front, vm.navigator.current)
    }

    @Test fun allServersEachPageActsOnItsOwnServer() {
        val (vega, pico) = twoServers()
        val picoId = Kernel.servers.single { it.pairing.computerName == "pico" }.id
        val vm = show()
        clickText("pico")
        // pico's Browse outside projects: on asks first, so nothing reaches either until it's pressed.
        rule.onNode(isSwitch(str(R.string.prefs_explore_heading))).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(str(R.string.prefs_explore_verify_heading), spy.confirms.single().heading)
        assertEquals(0, vega.count("POST", "/api/computer/browsing") + pico.count("POST", "/api/computer/browsing"))
        // pico's checklist: pico's page.
        clickText(str(R.string.testing_qa))
        rule.waitUntil(5_000) { spy.opened.isNotEmpty() }
        assertEquals(listOf("web:${pico.base}/qa?k=key-pico"), spy.opened)
        assertEquals(0, vega.count("GET", "/v1/qa"))
        // pico's providers: its screens are pico's (a visit, as a session's from Home).
        clickText(str(R.string.backends))
        assertEquals(Screen.Backends, vm.navigator.current)
        assertEquals(picoId, Kernel.activeId)
        assertTrue(Kernel.all)
        // So its agents' settings are pico's to answer, and vega isn't asked.
        pico.ok("GET", "/api/engines/preferences", JSONObject("""{"reach":"user","claude":{"condition":"absent","readings":[],"gist":null},"codex":{"condition":"absent","readings":[],"gist":null}}"""))
        val fromPico = kotlinx.coroutines.runBlocking { vm.hubOf(picoId)!!.agentSettings() }
        assertEquals(com.prudnikweb.hypernova.data.AgentSettingsFile.MISSING, fromPico.getOrThrow().claude.state)
        assertEquals(1, pico.count("GET", "/api/engines/preferences"))
        assertEquals(0, vega.count("GET", "/api/engines/preferences"))
        Kernel.backToPicked()
        vm.navigator.home()
        rule.waitForIdle()
        // Forget on pico's page names pico and forgets it alone.
        pico.ok("DELETE", "/api/phones/self", JSONObject().put("success", true))
        clickText("pico")
        clickText(str(R.string.unlist_computer))
        val ask = spy.confirms.last()
        assertEquals(str(R.string.unlist_q, "pico"), ask.heading)
        ask.onYes()
        until("pico forgotten") { Kernel.servers.size == 1 }
        until("pico told") { pico.count("DELETE", "/api/phones/self") == 1 }
        assertEquals(0, vega.count("DELETE", "/api/phones/self"))
        assertEquals(listOf("vega"), Kernel.servers.map { it.pairing.computerName })
    }

    @Test fun aServerThatCantBeReachedKeepsItsCardAloneAndRetry() {
        val (_, pico) = twoServers()
        show()
        clickText("pico")
        pico.down = true
        pico.closeSocket()
        until("pico away") { Kernel.statuses.single { it.name == "pico" }.state != ReachState.Open }
        rule.waitForIdle()
        // Its card says the rest comes back; its providers, files and checklist are left out.
        rule.onNodeWithText(str(R.string.st_all_waiting)).performScrollTo().assertExists()
        rule.onNodeWithText(str(R.string.backends)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.unlist_computer)).assertExists()
        // Retry now tries pico again at once.
        val before = pico.count("GET", "/api/overview") + pico.count("GET", "/v1/health")
        pico.down = false
        if (rule.onAllNodesWithText(str(R.string.redo_now)).fetchSemanticsNodes().isNotEmpty()) {
            clickText(str(R.string.redo_now))
            until("pico tried again") { pico.count("GET", "/api/overview") + pico.count("GET", "/v1/health") > before }
        }
        until("pico back") { Kernel.statuses.single { it.name == "pico" }.state == ReachState.Open }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.st_all_waiting)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.backends)).assertExists()
    }

    // ─── Jumps ───

    /** Short, so a part further down the page is off screen until it's scrolled to. */
    @Config(qualifiers = "+h640dp")
    @Test fun aJumpToFilesOpensTheServersPageAtFiles() {
        pair(server("vega", 47391) { files(false) })
        linked()
        val vm = show()
        SettingsLink.request(SettingsLink.DOCUMENTS, Kernel.activeId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertIsDisplayed()
        assertEquals("once", null, SettingsLink.prompted)
        // Back is the tab, with nothing asked again.
        back()
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_phone)).assertIsDisplayed()
    }

    @Config(qualifiers = "+h640dp")
    @Test fun withAllServersAJumpLandsOnTheServerItWasAskedFor() {
        twoServers()
        val picoId = Kernel.servers.single { it.pairing.computerName == "pico" }.id
        val vm = show()
        // Picked is vega; "Turn on in Settings" from a session of pico's.
        SettingsLink.request(SettingsLink.DOCUMENTS, picoId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(picoId), vm.navigator.current)
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertIsDisplayed()
        assertEquals(null, SettingsLink.prompted)
    }

    private fun JSONObject.loginContinue(on: Boolean) = apply { put("claude", JSONObject().put("present", true).put("release", "2.1.317").put("hasAgentKit", true).put("asJobs", true).put("loginContinue", on)) }
    private fun FakeDaemon.takesLoginContinue() = on("POST", "/api/claude-engine") { r -> json(200, JSONObject().put("claude", JSONObject().put("present", true).put("loginContinue", r.json.getBoolean("loginContinue")))) }

    @Test fun continueAfterSigningInIsAServersOwnSwitch() {
        val vega = server("vega", 47391) { loginContinue(true) }
        vega.takesLoginContinue()
        pair(vega)
        linked()
        show()
        clickText("vega")
        val title = str(R.string.lc_title)
        rule.onNode(isSwitch(title)).performScrollTo().performClick()
        rule.waitUntil(5_000) { vega.count("POST", "/api/claude-engine") == 1 }
        assertFalse(vega.calls("POST", "/api/claude-engine").single().json.getBoolean("loginContinue"))
        rule.waitUntil(5_000) { Kernel.running?.claude?.loginContinue == false }
    }

    @Test fun anOlderServerSaysItNeedsUpdatingForContinueAfterSigningIn() {
        pair(server("vega", 47391))
        linked()
        show()
        clickText("vega")
        rule.onNodeWithText(str(R.string.lc_too_old, "vega")).performScrollTo().assertIsDisplayed()
        assertEquals(0, rule.onAllNodes(isSwitch(str(R.string.lc_title))).fetchSemanticsNodes().size)
    }

    @Test fun aServersUpdateNoticeOpensItsCard() {
        twoServers()
        val picoId = Kernel.servers.single { it.pairing.computerName == "pico" }.id
        val vm = show()
        vm.openServerSettings(picoId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(picoId), vm.navigator.current)
        rule.onNodeWithText(str(R.string.computer_address)).assertIsDisplayed()
        assertEquals(null, SettingsLink.prompted)
    }

    @Test fun aJumpToWhatAServerWaitingHasntGotStaysAtTheTop() {
        val (_, pico) = twoServers()
        val picoId = Kernel.servers.single { it.pairing.computerName == "pico" }.id
        val vm = show()
        pico.down = true
        pico.closeSocket()
        until("pico away") { Kernel.statuses.single { it.name == "pico" }.state != ReachState.Open }
        SettingsLink.request(SettingsLink.DOCUMENTS, picoId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(picoId), vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_waiting)).assertIsDisplayed()
        assertEquals(null, SettingsLink.prompted)
    }

    /**
     * The tab and a server's page as the owner sees them (docs/DESIGN.md, "The kit"): over the star chart, at the owner's
     * width (about 378dp) and small text size (0.85); the page over the chart stepped back, as behind any pushed screen.
     */
    @Config(qualifiers = "w378dp-h1500dp")
    @Test fun theTabAndAServersPageOverTheChart() {
        pair(server("vega", 47391) { files(false) })
        linked()
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent {
            ui = androidx.compose.ui.platform.LocalContext.current
            Harness(spy) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        com.prudnikweb.hypernova.ui.fx.AtlasBackground(
                            0.2f, androidx.compose.ui.Modifier.fillMaxSize(),
                            strength = { if (vm.navigator.current == Screen.Front) 1f else 0.45f },
                            chart = com.prudnikweb.hypernova.ui.fx.AtlasChart(), clock = { 1_794_000_000_000L },
                        )
                        SettingsHost(vm)
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.snap("kit_settings_over_chart")
        clickText("vega")
        rule.snap("kit_settings_server_over_chart")
    }

    @Test fun aJumpNamingAServerNoLongerPairedFallsBackToTheOneOnScreen() {
        pair(server("vega", 47391))
        linked()
        val vm = show()
        SettingsLink.request(SettingsLink.SERVER, "gone")
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        assertEquals(null, SettingsLink.prompted)
    }
}
