package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.RootScreen
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.MotionChoices
import com.prudnikweb.hypernova.ui.theme.TextSize
import org.json.JSONArray
import org.json.JSONObject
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

/**
 * Isolated sessions' own settings page (owner, 2026-12-09), through the whole app (ui/RootScreen.kt) and a scripted
 * server: a server that offers them has an "Isolated sessions" row on its settings page, saying their state, which opens
 * their page; an older server has none; the Claude Code part no longer carries them; and the New session sheet's
 * not-ready note opens the same page for its server. At the owner's small text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1400dp")
class IsolatedSettingsPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val daemons = mutableListOf<FakeDaemon>()
    private var shown = false

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        TextSize.set(context, TextSize.SMALL)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            // Only once something is drawn: before that Compose waits two seconds for a first screen, each time.
            if (shown) rule.waitForIdle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what")
            Thread.sleep(3)
        }
    }

    /** protocol/fixtures' isolated setup: off, no token, no image, the local network off. */
    private fun fixture(name: String = "rest-isolated-setup"): JSONObject = ScreenFixtures.json(name)

    private fun JSONObject.field(name: String): JSONObject {
        val a: JSONArray = getJSONArray("fields")
        return (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("field") == name }
    }

    /** Ready to start one: on, the token stored, the image built. */
    private fun ready(): JSONObject = fixture().apply {
        put("isReady", true)
        remove("obstacle")
        remove("guidance")
        field("isolated").put("setTo", true)
        field("token").put("condition", "stored")
        field("image").put("condition", "built")
    }

    /**
     * A server named vega with Claude Code installed, which answers [setup] for its isolated sessions; null: a server from
     * before them, which answers that path as it does any it doesn't know.
     */
    private fun pair(setup: JSONObject?): FakeDaemon {
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot("vega") {
            getJSONObject("computer").put("browsing", JSONObject().put("openBeyondWorkspaces", false))
            put("claude", JSONObject().put("present", true).put("release", "2.1.341").put("hasAgentKit", true))
            put("workspaces", JSONArray().put(JSONObject().put("location", "/home/owner/projects/app").put("handle", "app").put("recentTime", 2_000).put("chatCount", 1)))
            put("workspacesBase", "/home/owner/projects")
        }
        if (setup != null) d.on("GET", IsolatedCalls.SETUP) { json(200, setup) }
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        until("linked") { Kernel.allHubs.isNotEmpty() && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
        return d
    }

    private fun show(): StationViewModel {
        val vm = StationViewModel(AndroidCore.app)
        shown = true
        rule.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        return vm
    }

    /** Settings › the server's page, once it has asked the server about isolated sessions. */
    private fun serversPage(d: FakeDaemon): StationViewModel {
        val vm = show()
        rule.onNodeWithText(str(R.string.prefs_page)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("vega").performClick()
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        until("the server was asked") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        return vm
    }

    private val title get() = str(R.string.iso_settings_title)

    /** The row: its title with a click, on the server's page (the page's own switch has the same words, with role Switch). */
    private fun row() = rule.onNode(hasText(title) and hasClickAction() and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    private fun isSwitch(name: String) = hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun rowSays(words: String) {
        until("the row says $words") { rule.onAllNodes(hasText(title) and hasText(words)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aServerWithIsolatedSessionsListsTheirPageWithTheirStateBelowClaudeCode() {
        val d = pair(fixture())
        serversPage(d)
        rowSays(str(R.string.iso_sum_off))
        // Beside Claude Code: after its part, before Providers.
        val rowTop = row().fetchSemanticsNode().boundsInRoot.top
        // "Claude Code" is the card's fact too: its part's heading is the lowest of them.
        val claudeCode = rule.onAllNodesWithText(str(R.string.ccs_title)).fetchSemanticsNodes().maxOf { it.boundsInRoot.top }
        assertTrue("after Claude Code", claudeCode < rowTop)
        assertTrue("before Providers", rowTop < rule.topOf(str(R.string.backends)))
        // The settings themselves aren't on the server's page any more: not under Claude Code, not anywhere.
        rule.onAllNodesWithText("Allow local network").assertCountEquals0()
        rule.onAllNodesWithText("hypernova isolated token --setup").assertCountEquals0()
        rule.onAllNodes(isSwitch(title)).assertCountEquals0()
    }

    @Test fun theRowSaysOnWithItsNetworkOnceReady() {
        val d = pair(ready())
        serversPage(d)
        rowSays(str(R.string.iso_sum_on, str(R.string.iso_net_internet_short)))
    }

    @Test fun theRowSaysTheLocalNetworkWhenItsAllowed() {
        val d = pair(ready().apply { field("isolatedLocalNetwork").put("setTo", true) })
        serversPage(d)
        rowSays(str(R.string.iso_sum_on, str(R.string.iso_net_lan_short)))
    }

    @Test fun theRowSaysItNeedsSettingUpWhenOnButNotReady() {
        val d = pair(fixture().apply { field("isolated").put("setTo", true); put("obstacle", "isolated_token_missing") })
        serversPage(d)
        rowSays(str(R.string.iso_sum_setup))
    }

    @Test fun anOlderServerHasNoIsolatedSessionsRow() {
        val d = pair(null)
        serversPage(d)
        rule.onNodeWithText(str(R.string.backends)).performScrollTo()
        rule.onAllNodesWithText(title).assertCountEquals0()
        rule.onAllNodesWithText(str(R.string.iso_sum_off)).assertCountEquals0()
    }

    @Test fun theRowOpensThePageWithTheSwitchTheNetworkAndTheTokenAndBackLeavesIt() {
        val d = pair(fixture())
        val vm = serversPage(d)
        rowSays(str(R.string.iso_sum_off))
        row().performScrollTo().performClick()
        rule.waitForIdle()
        val id = Kernel.activeId!!
        assertEquals(Screen.IsolatedSettings(id), vm.navigator.current)
        until("the page's parts") { rule.onAllNodes(isSwitch("Allow local network")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(isSwitch(title)).assertExists()
        rule.onNodeWithText("hypernova isolated token --setup", useUnmergedTree = true).assertExists()
        // The token and the image are both "not set".
        assertEquals(2, rule.onAllNodesWithText(str(R.string.iso_cond_absent), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(id), vm.navigator.current)
    }

    @Test fun theNewSessionsNotReadyNoteOpensThePageForItsServer() {
        val d = pair(fixture())
        val vm = show()
        val said = str(R.string.fresh_chat)
        rule.onAllNodes(hasClickAction() and (hasText(said) or hasContentDescription(said, substring = true))).onFirst().performClick()
        until("the server was asked") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        val link = str(R.string.iso_open_settings)
        until("the link") { rule.onAllNodesWithText(link).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(link).performClick()
        rule.waitForIdle()
        // The sheet goes, and the page is the one on screen, for this server.
        rule.onAllNodesWithText(str(R.string.begin)).assertCountEquals0()
        assertEquals(Screen.IsolatedSettings(Kernel.activeId!!), vm.navigator.current)
        until("the page's parts") { rule.onAllNodes(isSwitch("Allow local network")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aReadyServerHasNoLinkInTheNewSession() {
        val d = pair(ready())
        show()
        val said = str(R.string.fresh_chat)
        rule.onAllNodes(hasClickAction() and (hasText(said) or hasContentDescription(said, substring = true))).onFirst().performClick()
        until("the server was asked") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        until("the switch can be used") { rule.onAllNodesWithText(str(R.string.iso_switch_about)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText(str(R.string.iso_open_settings)).assertCountEquals0()
    }

    /**
     * The row and the page as pictures, over the app's plain ground (Harness, SettingsHost) rather than RootScreen:
     * RootScreen's star chart turns with the wall clock, so a picture of it differs from one run to the next. At the
     * owner's small text size (0.85), as SettingsTabTest draws it.
     */
    @Test fun theRowAndThePageAsPictures() {
        pair(fixture())
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent {
            Harness(AppSpy()) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    SettingsHost(vm)
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("vega").performClick()
        rowSays(str(R.string.iso_sum_off))
        row().performScrollTo().snap("iso_settings_row")
        row().performClick()
        until("the page's parts") { rule.onAllNodes(isSwitch("Allow local network")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(Screen.IsolatedSettings(Kernel.activeId!!), vm.navigator.current)
        rule.snap("iso_settings_page")
    }

    // ─── "Isolated sessions at once" (owner, 2026-12-20) ───

    private val heading = "Isolated sessions at once"

    /** The page of a server that says [setup], open; [puts] gets what the app asks the server to set, and [refuse] is what the server answers instead. */
    private fun limitPage(setup: JSONObject, puts: MutableList<JSONObject> = mutableListOf(), refuse: String? = null): StationViewModel {
        val d = pair(setup)
        d.on("PUT", IsolatedCalls.SETUP) { req ->
            puts += req.json
            if (refuse != null) FakeDaemon.refusal(400, "setting_wrong", refuse)
            else {
                setup.field(req.json.getString("field")).put("setTo", req.json.get("setTo"))
                json(200, setup)
            }
        }
        val vm = serversPage(d)
        rowSays(str(R.string.iso_sum_off))
        row().performScrollTo().performClick()
        rule.waitForIdle()
        until("the page's parts") { rule.onAllNodes(isSwitch("Allow local network")).fetchSemanticsNodes().isNotEmpty() }
        return vm
    }

    private fun slider() = rule.onNode(hasContentDescription(heading) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))

    private fun sliderSays(words: String) = until("the slider says $words") {
        runCatching { assertEquals(words, slider().fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }) }.isSuccess
    }

    @Test fun thePageHasASliderWithFiveStopsThatSaysItsValueAndSetsTheServer() {
        val puts = mutableListOf<JSONObject>()
        limitPage(fixture(), puts)
        slider().performScrollTo()
        val info = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0f..4f, info.range)
        assertEquals(3, info.steps)
        sliderSays(str(R.string.iso_limit_at_once, "1"))
        rule.onAllNodesWithText(str(R.string.iso_limit_at_once, "1")).fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        until("the server was asked") { puts.size == 1 }
        assertEquals("isolatedCommandLimit", puts.single().getString("field"))
        assertEquals(3, puts.single().getInt("setTo"))
        sliderSays(str(R.string.iso_limit_at_once, "3"))
        // Between two stops is the nearest stop, never a place between.
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(2.7f) }
        until("a second call") { puts.size == 2 }
        assertEquals(10, puts.last().getInt("setTo"))
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
        until("a third call") { puts.size == 3 }
        assertEquals("unlimited", puts.last().getString("setTo"))
        sliderSays(str(R.string.iso_limit_unlimited))
        assertTrue(puts.all { it.get("setTo") in listOf(1, 3, 5, 10, "unlimited") })
    }

    /** Tall enough for the whole page: a tap lands where the finger is, and the bottom bar lies over what is just scrolled to. */
    @Config(qualifiers = "w378dp-h1800dp")
    @Test fun aTapOnTheTrackGoesToTheNearestStopAndNeverBetween() {
        val puts = mutableListOf<JSONObject>()
        limitPage(fixture(), puts)
        slider().performScrollTo()
        val n = slider().fetchSemanticsNode()
        val inset = 34f * rule.density.density
        val step = (n.size.width - 2 * inset) / 4
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(inset + 2.4f * step, n.size.height / 2f)) }
        until("the server was asked") { puts.size == 1 }
        assertEquals(5, puts.single().getInt("setTo"))
        slider().performTouchInput { click(androidx.compose.ui.geometry.Offset(inset + 2.6f * step, n.size.height / 2f)) }
        until("a second call") { puts.size == 2 }
        assertEquals(10, puts.last().getInt("setTo"))
        sliderSays(str(R.string.iso_limit_at_once, "10"))
    }

    @Test fun whenTheServerRefusesTheSliderGoesBackAndSaysWhy() {
        val puts = mutableListOf<JSONObject>()
        val why = "Isolated sessions at once is 1, 3, 5, 10 or unlimited."
        limitPage(fixture().apply { field("isolatedCommandLimit").put("setTo", 3) }, puts, refuse = why)
        slider().performScrollTo()
        sliderSays(str(R.string.iso_limit_at_once, "3"))
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        until("the refusal said") { rule.onAllNodesWithText(why, substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("unlimited", puts.single().getString("setTo"))
        sliderSays(str(R.string.iso_limit_at_once, "3"))
        assertEquals(1f, slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
    }

    @Test fun aServerFromBeforeTheLimitHasNoSlider() {
        val old = fixture()
        val kept = JSONArray()
        for (i in 0 until old.getJSONArray("fields").length()) {
            val f = old.getJSONArray("fields").getJSONObject(i)
            if (f.getString("field") != "isolatedCommandLimit") kept.put(f)
        }
        old.put("fields", kept)
        limitPage(old)
        rule.onAllNodesWithText(heading).assertCountEquals0()
        assertEquals(0, rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().size)
    }

    /** The slider as a picture, at 3, over the app's plain ground at the owner's small text size, as the page's own picture is drawn. */
    @Test fun theSliderAsAPicture() {
        pair(fixture().apply { field("isolatedCommandLimit").put("setTo", 3) })
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent {
            Harness(AppSpy()) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    SettingsHost(vm)
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("vega").performClick()
        rowSays(str(R.string.iso_sum_off))
        row().performClick()
        until("the page's parts") { rule.onAllNodes(isSwitch("Allow local network")).fetchSemanticsNodes().isNotEmpty() }
        slider().performScrollTo()
        sliderSays(str(R.string.iso_limit_at_once, "3"))
        rule.onRoot().captureRoboImage("src/test/snapshots/iso_settings_limit.png")
    }

    // ─── What agents are told: three choices (the owner, 2026-12-22) ───

    private fun choiceRow(word: String) = hasText(word) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test fun whatAgentsAreToldIsThreeRowsAndTheThirdAsksTheServersConfirm() {
        val setup = ready().apply {
            field("isolatedCommand").put("setTo", true)
            field("isolatedNoteMode").getJSONArray("choices").getJSONObject(2).remove("needs")
        }
        val puts = mutableListOf<JSONObject>()
        val words = fixture("rest-isolated-setup-note-always-confirm").getJSONObject("refusal").getString("sentence")
        val d = pair(setup)
        d.on("PUT", IsolatedCalls.SETUP) { req ->
            puts += req.json
            if (!req.json.getBoolean("sure")) FakeDaemon.refusal(403, "confirm_needed", words)
            else {
                setup.field("isolatedNoteMode").put("setTo", req.json.getString("setTo"))
                json(200, setup)
            }
        }
        serversPage(d)
        rowSays(str(R.string.iso_sum_on, str(R.string.iso_net_internet_short)))
        row().performScrollTo().performClick()
        until("the three rows") { rule.onAllNodes(choiceRow("Always use isolated agents")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(choiceRow("Off") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).assertExists()
        rule.onNode(choiceRow("Tell them they can")).assertExists()
        rule.onAllNodes(isSwitch("Tell agents about it")).assertCountEquals0()
        rule.onNode(choiceRow("Always use isolated agents")).performScrollTo().performClick()
        until("the server's confirm") { rule.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(str(R.string.iso_settings_confirm_yes)).performClick()
        until("the third chosen") {
            rule.onAllNodes(choiceRow("Always use isolated agents") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(false, true), puts.map { it.getBoolean("sure") })
        assertTrue(puts.all { it.getString("field") == "isolatedNoteMode" && it.getString("setTo") == "always" })
    }

    @Test fun anOlderServerStillHasTheSwitchForTellingAgents() {
        val old = fixture()
        val kept = JSONArray()
        for (i in 0 until old.getJSONArray("fields").length()) {
            val f = old.getJSONArray("fields").getJSONObject(i)
            if (f.getString("field") != "isolatedNoteMode") kept.put(f)
        }
        old.put("fields", kept)
        limitPage(old)
        rule.onNode(isSwitch("Tell agents about it")).assertExists()
        rule.onAllNodes(choiceRow("Tell them they can")).assertCountEquals0()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals0() {
        assertEquals(0, fetchSemanticsNodes().size)
    }
}
