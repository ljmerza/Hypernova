package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentsInList
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.IsolatedFolder
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.StartScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * "Show agents in the session list" (owner, 2026-12-20: "instead of a button just have a setting for the phone to show agents
 * in the list view or not"), through Home's real list: on, which it is by default, every session's isolated sessions and
 * agents in progress are listed under it with no tap; off, none are, and the small mark still says how many; the mark is
 * plain text, not a button; the setting is kept on the phone. The mark's size is AgentsMarkHeightTest's, the switch is
 * SettingsTest's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class AgentsInListTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
        AgentsInList.of(Kernel.platform.storage).apply { set(true); reload() }
    }

    @After fun tearDown() {
        AgentsInList.of(Kernel.platform.storage).set(true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val main = "Release notes"
    private val kidName = "Check the links"
    private val agentName = "Survey the callers"

    private fun starter(): Chat = Samples.session("s-main", main, ChatState.Busy, 6, activity = "Started an isolated session")
    private fun kid(): Chat = Samples.session("s-kid", kidName, ChatState.Busy, 1, activity = "Bash: npm run links")
        .copy(isolation = Isolation(Isolation.INTERNET, listOf(IsolatedFolder("/home/owner/projects/hypernova", true)), startedBy = "s-main"))

    private fun running(id: String, caption: String) = WorkerRecord(
        ref = id, chatRef = "s-main", callRef = null, parentWorkerRef = null, pipelineRef = null, stage = null, caption = caption,
        variety = "general-purpose", llm = null, detached = true, progress = "in_flight", busyWith = null,
        // Two hours on: its time is told in minutes, so a slow machine draws the same picture.
        launchTime = Samples.NOW - 7_290_000L, closeTime = null, recentTime = Samples.NOW - 60_000L, units = null, callCount = null, finalWords = null,
    )

    /** A starter with one isolated session; the agent on the board runs for every session the fake hub is asked of. */
    private fun home() {
        val hub = FeatureHub(DemoStation(sessions = listOf(starter(), kid()), approvals = emptyMap()))
        hub.board = WorkerBoard(mapOf("a-callers" to running("a-callers", agentName)), emptyMap())
        rule.setContent { Harness(spy) { StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}) } }
        rule.waitForIdle()
    }

    private fun listed(name: String) = rule.onAllNodes(hasText(name) and !hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun said(n: Int) = context.resources.getQuantityString(R.plurals.agents_mark_said, n, n)
    private fun marks() = rule.onAllNodes(hasContentDescription(" in progress", substring = true)).fetchSemanticsNodes()
    private fun turn(on: Boolean) {
        AgentsInList.of(Kernel.platform.storage).set(on)
        rule.waitForIdle()
    }

    @Test fun onByDefaultItListsEveryRowsIsolatedSessionsAndAgentsWithNoTap() {
        home()
        assertTrue("the isolated session", listed(kidName))
        assertTrue("the agent", listed(agentName))
        // The isolated session and the agent hang on their starter's line.
        rule.snap("home_agents_in_list")
    }

    @Test fun theCardsMenuHidesThatSessionsAgentsAloneWhileTheSettingShowsThem() {
        home()
        assertTrue(listed(kidName))
        rule.onNodeWithText(main).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.snap("home_card_menu_agents")
        rule.onNodeWithText(context.getString(R.string.session_agents_hide)).performClick()
        rule.waitForIdle()
        assertFalse("its isolated session", listed(kidName))
        assertFalse("its agent", listed(agentName))
        // The menu now offers the other way, and it puts them back.
        rule.onNodeWithText(main).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.session_agents_show)).performClick()
        rule.waitForIdle()
        assertTrue(listed(kidName))
    }

    @Test fun theCardsMenuShowsThatSessionsAgentsAloneWhileTheSettingHidesThem() {
        turn(false)
        home()
        assertFalse(listed(kidName))
        rule.onNodeWithText(main).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.session_agents_show)).performClick()
        rule.waitForIdle()
        assertTrue("its isolated session", listed(kidName))
        assertTrue("its agent", listed(agentName))
    }

    @Test fun offItListsNoneAndTheSmallMarkStillSaysHowMany() {
        turn(false)
        home()
        assertFalse(listed(kidName))
        assertFalse(listed(agentName))
        // The starter's isolated session and its agent, together: 2. The isolated session isn't listed, so its own mark isn't either.
        assertEquals(listOf(listOf(said(2))), marks().map { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
    }

    @Test fun theListFollowsTheSettingAtOnceWhileItIsUp() {
        home()
        turn(false)
        assertFalse(listed(kidName))
        assertFalse(listed(agentName))
        turn(true)
        assertTrue(listed(kidName))
        assertTrue(listed(agentName))
    }

    @Test fun theMarkIsPlainTextWithTheTotalAndNoButton() {
        turn(false)
        home()
        val node = marks().first { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(said(2)) }
        assertEquals("2", node.config.getOrNull(SemanticsProperties.Text).orEmpty().single().text)
        assertEquals(null, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals(null, node.config.getOrNull(SemanticsActions.OnClick))
    }

    @Test fun whatItIsSetToIsKeptOnThePhoneForTheNextTimeTheAppRuns() {
        val prefs = Kernel.platform.storage.prefs("hypernova.agents_list")
        assertTrue("a new reader of the same storage, never set: on", AgentsInList(prefs).on)
        turn(false)
        assertFalse("a new reader of the same storage: what a restart is", AgentsInList(prefs).on)
        turn(true)
        assertTrue(AgentsInList(prefs).on)
    }
}
