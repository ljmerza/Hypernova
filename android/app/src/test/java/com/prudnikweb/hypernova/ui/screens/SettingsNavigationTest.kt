package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.StationViewModel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.RootScreen
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.MotionChoices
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
 * Settings' sub pages through the whole app (ui/RootScreen.kt), not a stand-in for it: Home's Settings tab
 * opens them, the system's back gesture leaves them, the stack is the ViewModel's (so an Activity
 * recreated keeps them), and "Turn on in Settings" from another screen lands inside a server's page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h900dp")
class SettingsNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun pair(name: String, sessions: List<JSONObject> = emptyList()): FakeDaemon {
        val d = FakeDaemon(name).also(daemons::add)
        d.snapshot = snapshot(name, sessions = sessions) { getJSONObject("computer").put("browsing", JSONObject().put("openBeyondWorkspaces", false)) }
        Kernel.enrolled(Enrolment(d.base, "tok-$name", name, "m-$name", "dev-$name"))
        val deadline = System.nanoTime() + 10_000_000_000
        while (!Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced }) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("linked (${Kernel.statuses})")
            Thread.sleep(3)
        }
        return d
    }

    private fun show(): StationViewModel {
        val vm = StationViewModel(AndroidCore.app)
        rule.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        return vm
    }

    private fun settingsTab() {
        rule.onNodeWithText(str(R.string.prefs_page)).performClick()
        rule.waitForIdle()
    }

    private fun systemBack() {
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
    }

    @Test fun aServersPageAndThePhonesOpenFromTheTabAndTheSystemBackLeavesThem() {
        pair("vega")
        val vm = show()
        settingsTab()
        rule.onNodeWithText("vega").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.computer_address)).assertIsDisplayed()
        systemBack()
        assertEquals(Screen.Front, vm.navigator.current)
        // Back on the Settings tab it came from, not on the sessions.
        rule.onNodeWithText(str(R.string.st_top_bar)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(Screen.TopBarSettings, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_top_bar_context)).assertIsDisplayed()
        systemBack()
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_phone)).assertExists()
    }

    // The owner, 2026-11-09: "if I have a pop-up pressing back shouldn't try to exit out it should try to just close the pop-up first".
    @Test fun theSystemBackClosesTheNewSessionSheetBeforeAnythingElse() {
        pair("vega")
        show()
        val said = str(R.string.fresh_chat)
        rule.onAllNodes(hasClickAction() and (hasText(said) or hasContentDescription(said, substring = true))).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.begin)).assertIsDisplayed()
        systemBack()
        rule.onNodeWithText(str(R.string.begin)).assertDoesNotExist()
        // Not the first of the two presses that leave the app.
        rule.onNodeWithText(str(R.string.home_back_again)).assertDoesNotExist()
    }

    // Statistics moved here from the logo (owner, 2026-11-03).
    @Test fun statisticsOpensFromTheTabKeepsTheTabsAndBackIsTheTab() {
        pair("vega")
        val vm = show()
        settingsTab()
        rule.onNodeWithText(str(R.string.st_stats_desc, "vega")).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.tally_heading)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(Screen.Statistics, vm.navigator.current)
        rule.onNodeWithText(str(R.string.chats)).assertIsDisplayed()
        systemBack()
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_phone)).assertExists()
    }

    @Test fun scheduledIsARowBesideStatisticsAndOpensItsPage() {
        pair("vega")
        val vm = show()
        settingsTab()
        rule.onNodeWithText(str(R.string.st_scheduled_desc, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.scheduled_title)).performClick()
        rule.waitForIdle()
        assertEquals(Screen.Scheduled, vm.navigator.current)
    }

    @Test fun theLogoOnStatisticsGoesToTheSessionsList() {
        pair("vega", sessions = listOf(session("s1", state = "busy", title = "On vega")))
        val vm = show()
        settingsTab()
        rule.onNodeWithText(str(R.string.tally_heading)).performClick()
        rule.waitForIdle()
        assertEquals(Screen.Statistics, vm.navigator.current)
        rule.onNode(hasContentDescription(str(R.string.home_mark_label))).performClick()
        rule.waitForIdle()
        // The whole way, past the Settings tab it was opened from.
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText("On vega").assertIsDisplayed()
    }

    @Test fun withAllServersItsRowSaysEveryServer() {
        pair("vega")
        pair("atlas")
        val vm = show()
        vm.showAll()
        rule.waitForIdle()
        settingsTab()
        rule.onNodeWithText(str(R.string.st_stats_desc_all)).assertIsDisplayed()
    }

    @Test fun aSubPageIsStillThereWhenTheActivityIsRecreated() {
        pair("vega")
        val vm = StationViewModel(AndroidCore.app)
        val recreated = StateRestorationTester(rule)
        recreated.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        settingsTab()
        rule.onNodeWithText("vega").performClick()
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        // As a font size change does: the state saved and the screen composed anew over the same ViewModel, which keeps the stack.
        recreated.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.computer_address)).assertIsDisplayed()
        // Back is still the Settings tab.
        systemBack()
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_phone)).assertExists()
    }

    @Test fun turnOnInSettingsFromAnotherScreenLandsOnFilesInsideTheServersPage() {
        pair("vega")
        val vm = show()
        // Off another screen, as "Turn on in Settings" on a folder outside the projects: App's opener resets, then asks.
        vm.navigator.open(Screen.DialLog)
        rule.waitForIdle()
        vm.navigator.home()
        SettingsLink.request(SettingsLink.DOCUMENTS, Kernel.activeId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertIsDisplayed()
        assertEquals(null, SettingsLink.prompted)
        // The system's back: the Settings tab, not the sessions.
        systemBack()
        assertEquals(Screen.Front, vm.navigator.current)
        rule.onNodeWithText(str(R.string.st_all_phone)).assertExists()
    }

    // The tabs on Settings' pages (owner, 2026-11-03): "when in any setting some page I want the bottom
    // navigation bar [...] to always show", and "if somebody clicks settings again when you're in deeply nested
    // it just takes you back to the main settings page".

    private fun tab(name: Int) = rule.onNode(hasText(str(name)) and isSelectable())

    private fun tap(name: Int) {
        tab(name).performClick()
        rule.waitForIdle()
    }

    private fun tabsOn() {
        tab(R.string.prefs_page).assertIsDisplayed().assertIsSelected()
        tab(R.string.chats).assertIsDisplayed().assertIsNotSelected()
    }

    private fun push(vm: StationViewModel, r: Screen) {
        vm.navigator.open(r)
        rule.waitForIdle()
    }

    /** Settings' main page, at its top: its first row is on screen. */
    private fun mainPageAtItsTop(vm: StationViewModel) {
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())
        tabsOn()
        rule.onNodeWithText("vega").assertIsDisplayed()
    }

    /** Down the main page, its first row gone off the top (on a short screen), and in through Logs and the row inside. */
    private fun intoTheConnectionLogByTheRows(vm: StationViewModel) {
        settingsTab()
        rule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, with(rule.density) { 420.dp.toPx() }) }
        rule.waitForIdle()
        rule.onNodeWithText("vega").assertIsNotDisplayed()
        rule.onNodeWithText(str(R.string.st_logs)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.diallog_heading)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.diallog_heading)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Screen.Front, Screen.LogSettings, Screen.DialLog), vm.navigator.screens.toList())
    }

    @Test fun everySettingsPageHasTheTabsWithSettingsSelectedHoweverDeep() {
        pair("vega")
        val vm = show()
        settingsTab()
        val claude = "claude"
        for (r in listOf(
            Screen.ServerSettings(Kernel.activeId!!), Screen.Backends, Screen.BackendEdit(null, "self_hosted"), Screen.AgentSettings(claude),
            Screen.McpServers(claude), Screen.McpServerPage(claude, "m", "user", null), Screen.McpEdit(claude, null, null, null),
            Screen.Plugins(claude), Screen.PluginPage(claude, "p@m", "user", null, true), Screen.PluginBrowse(claude, null),
            Screen.Skills(claude), Screen.AgentEnv(claude), Screen.AgentRaw(claude),
            Screen.NotificationSettings, Screen.TopBarSettings, Screen.CardSwipeSettings, Screen.TypingVoiceSettings, Screen.LogSettings, Screen.DialLog, Screen.Tips,
            Screen.Page("about:blank", "Checklist"),
        )) {
            push(vm, r)
            assertEquals(r, vm.navigator.current)
            tabsOn()
        }
    }

    @Test fun aSessionsChatHasNoTabsNorDoesAPageOpenedOverIt() {
        pair("vega", sessions = listOf(session("s1")))
        val vm = show()
        push(vm, Screen.Chat("s1"))
        assertEquals(Screen.Chat("s1"), vm.navigator.current)
        tab(R.string.prefs_page).assertDoesNotExist()
        push(vm, Screen.Backends)
        assertEquals(Screen.Backends, vm.navigator.current)
        tab(R.string.prefs_page).assertDoesNotExist()
    }

    @Config(qualifiers = "+h480dp")
    @Test fun tappingSettingsFromDepthIsTheMainPagesTopInOneTap() {
        pair("vega")
        val vm = show()
        intoTheConnectionLogByTheRows(vm)
        tabsOn()
        tap(R.string.prefs_page)
        mainPageAtItsTop(vm)
    }

    @Config(qualifiers = "+h480dp")
    @Test fun anotherTabGoesThereAndSettingsAfterItIsTheMainPage() {
        pair("vega")
        val vm = show()
        intoTheConnectionLogByTheRows(vm)
        tap(R.string.past)
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())
        tab(R.string.past).assertIsSelected()
        tap(R.string.prefs_page)
        mainPageAtItsTop(vm)
    }

    @Config(qualifiers = "+h480dp")
    @Test fun backStillGoesUpOneLevelAndFromTheMainPageToSessions() {
        pair("vega")
        val vm = show()
        intoTheConnectionLogByTheRows(vm)
        systemBack()
        assertEquals(listOf(Screen.Front, Screen.LogSettings), vm.navigator.screens.toList())
        tabsOn()
        systemBack()
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())
        // Where it was: down the main page, the row it opened still in view.
        rule.onNodeWithText(str(R.string.st_logs)).assertIsDisplayed()
        rule.onNodeWithText("vega").assertIsNotDisplayed()
        tab(R.string.prefs_page).assertIsSelected()
        systemBack()
        tab(R.string.chats).assertIsSelected()
    }

    @Test fun jumpsLandInsideTheServersPageWithTheTabs() {
        pair("vega")
        val vm = show()
        push(vm, Screen.DialLog)
        vm.navigator.home()
        SettingsLink.request(SettingsLink.DOCUMENTS, Kernel.activeId)
        rule.waitForIdle()
        assertEquals(Screen.ServerSettings(Kernel.activeId!!), vm.navigator.current)
        rule.onNodeWithText(str(R.string.prefs_explore_heading)).assertIsDisplayed()
        tabsOn()
        // A failed server update's banner: from one page of Settings to the server's own card.
        push(vm, Screen.Backends)
        vm.navigator.home()
        SettingsLink.request(SettingsLink.SERVER, Kernel.activeId)
        rule.waitForIdle()
        assertEquals(listOf(Screen.Front, Screen.ServerSettings(Kernel.activeId!!)), vm.navigator.screens.toList())
        rule.onNodeWithText(str(R.string.computer_address)).assertIsDisplayed()
        tabsOn()
    }

    @Config(qualifiers = "+h480dp")
    @Test fun aRecreatedPageKeepsTheTabsAndTheirTap() {
        pair("vega")
        val vm = StationViewModel(AndroidCore.app)
        val recreated = StateRestorationTester(rule)
        recreated.setContent { CompositionLocalProvider(LocalMovement provides MotionChoices(subdued = true)) { RootScreen(vm) {} } }
        rule.waitForIdle()
        intoTheConnectionLogByTheRows(vm)
        recreated.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(Screen.DialLog, vm.navigator.current)
        tabsOn()
        tap(R.string.prefs_page)
        mainPageAtItsTop(vm)
    }

    private fun rawFile(d: FakeDaemon) = d.on("GET", "/api/engines/settings-file") {
        FakeDaemon.json(
            200,
            JSONObject("""{"engine":"claude","reach":"user","directory":"home","directories":[{"ref":"home","handle":"~"}],"place":"~/.claude/settings.json","maskText":"-","condition":"fine","digest":"h1","notShown":0,"undo":null}""")
                .put("content", "{\n  \"theme\": \"dark\"\n}\n"),
        )
    }

    private fun waitForRawLines() = rule.waitUntil(5_000) { rule.onAllNodes(hasContentDescription("line 1")).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aTabAsksAsBackDoesBeforeRawJsonLosesWhatsTyped() {
        rawFile(pair("vega"))
        val vm = show()
        settingsTab()
        push(vm, Screen.AgentRaw("claude"))
        waitForRawLines()
        // Nothing typed: straight there.
        tap(R.string.prefs_page)
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())

        push(vm, Screen.AgentRaw("claude"))
        waitForRawLines()
        rule.onNode(hasContentDescription("line 1")).performTextReplacement("{ \"typed\": 1,")
        rule.waitForIdle()
        for (other in listOf(R.string.prefs_page, R.string.past)) {
            tap(other)
            assertEquals(Screen.AgentRaw("claude"), vm.navigator.current)
            rule.onNodeWithText(str(R.string.raw_discard_title)).assertIsDisplayed()
            rule.onNodeWithText(str(R.string.abort)).performClick()
            rule.waitForIdle()
            // Staying keeps what's typed.
            assertEquals(Screen.AgentRaw("claude"), vm.navigator.current)
            rule.onNodeWithText("typed", substring = true).assertExists()
        }
        tap(R.string.past)
        rule.onNodeWithText(str(R.string.raw_discard_action)).performClick()
        rule.waitForIdle()
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())
        tab(R.string.past).assertIsSelected()
    }

    @Test fun aProvidersFormHoldsWhatsTypedThroughATabAsThroughBack() {
        pair("vega")
        val vm = show()
        settingsTab()
        val form = Screen.BackendEdit(null, "self_hosted")
        push(vm, form)
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("typed name")
        rule.waitForIdle()
        systemBack()
        push(vm, form)
        rule.onNodeWithText("typed name").assertExists()
        tap(R.string.prefs_page)
        push(vm, form)
        rule.onNodeWithText("typed name").assertExists()
    }

    @Config(qualifiers = "+h480dp")
    @Test fun aLongPagesLastRowClearsTheTabsWithoutRoomToSpare() {
        pair("vega")
        val vm = show()
        settingsTab()
        push(vm, Screen.TopBarSettings)
        rule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        val last = rule.onNodeWithText(str(R.string.st_top_bar_model_week)).assertIsDisplayed().getBoundsInRoot()
        val bar = tab(R.string.prefs_page).getBoundsInRoot()
        val gap = bar.top - last.bottom
        assertTrue("the last row ends over the tabs, by ${-gap}", gap >= 0.dp)
        assertTrue("$gap between the last row and the tabs: the room counted twice", gap < 90.dp)
    }

    @Test fun theSystemBackAsksAsTheArrowDoesBeforeRawJsonLosesWhatsTyped() {
        rawFile(pair("vega"))
        val vm = show()
        settingsTab()
        push(vm, Screen.AgentRaw("claude"))
        waitForRawLines()
        // Nothing typed: straight back.
        systemBack()
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())

        push(vm, Screen.AgentRaw("claude"))
        waitForRawLines()
        rule.onNode(hasContentDescription("line 1")).performTextReplacement("{ \"typed\": 1,")
        rule.waitForIdle()
        systemBack()
        assertEquals(Screen.AgentRaw("claude"), vm.navigator.current)
        rule.onNodeWithText(str(R.string.raw_discard_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        rule.waitForIdle()
        // Staying keeps what's typed.
        assertEquals(Screen.AgentRaw("claude"), vm.navigator.current)
        rule.onNodeWithText("typed", substring = true).assertExists()
        systemBack()
        rule.onNodeWithText(str(R.string.raw_discard_action)).performClick()
        rule.waitForIdle()
        assertEquals(listOf<Screen>(Screen.Front), vm.navigator.screens.toList())
    }

    /** The keyboard, [height] tall, as the system tells the window (which doesn't resize: enableEdgeToEdge). */
    private fun keyboard(height: androidx.compose.ui.unit.Dp) {
        val px = with(rule.density) { height.roundToPx() }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
        rule.runOnIdle {
            val compose = rule.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            ViewCompat.dispatchApplyWindowInsets(compose.getChildAt(0), insets)
        }
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h640dp")
    @Test fun aFieldLowOnAPageScrollsClearOfTheKeyboardAndTheTabsStayWhereTheyAre() {
        pair("vega")
        val vm = show()
        settingsTab()
        push(vm, Screen.BackendEdit(null, "self_hosted"))
        val up = 280.dp
        val page = rule.onRoot().getBoundsInRoot().bottom
        val bar = tab(R.string.prefs_page).getBoundsInRoot()
        // The lowest field on screen above the tabs: the keyboard will be over it.
        val fields = rule.onAllNodes(hasSetTextAction())
        val low = fields.fetchSemanticsNodes().withIndex()
            .filter { with(rule.density) { it.value.boundsInRoot.bottom.toDp() } < bar.top }
            .maxBy { it.value.boundsInRoot.bottom }.index
        assertTrue("the field is under where the keyboard goes", fields[low].getBoundsInRoot().bottom > page - up)
        fields[low].performClick()
        rule.waitForIdle()
        keyboard(up)
        assertTrue("${fields[low].getBoundsInRoot().bottom} is under the keyboard, from ${page - up}", fields[low].getBoundsInRoot().bottom <= page - up)
        assertTrue("and under the top bar's blur only if it has to", fields[low].getBoundsInRoot().top > 0.dp)
        assertEquals(bar, tab(R.string.prefs_page).getBoundsInRoot())
    }
}
