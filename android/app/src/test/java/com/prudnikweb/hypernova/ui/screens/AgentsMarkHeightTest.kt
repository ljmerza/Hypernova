package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentsInList
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.IsolatedFolder
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.theme.TextSize
import org.junit.After
import org.junit.Assert.assertEquals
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
 * The agents mark on Home's card (ui/home/AgentsMark.kt, docs/DESIGN.md "The agents mark") is a small glyph and one number,
 * no button (owner, 2026-12-20: "instead of a button just have a setting", "a small little thing"): it takes no more
 * height than the line it ends, so a card with agents is as tall as one with the same content and none, it has no touch
 * target past its own drawing and no action, it is plain text to a screen reader, and a tap elsewhere on the card opens
 * the card. Through StartScreen, at the owner's width and small text size. (It was a 48dp pill that toggled the agents.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class AgentsMarkHeightTest {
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

    // Two cards of the same content, to the letter's count: one has an isolated session it started, the other nothing.
    private val withAgents = "Notes with"
    private val without = "Notes alone"
    private val kidName = "Check the links"

    private fun session(id: String, name: String): Chat = Samples.session(id, name, ChatState.Resting, 6, activity = "Tagged v0.9.0")
    private fun kid(): Chat = Samples.session("s-kid", kidName, ChatState.Busy, 1, activity = "All 12 are checked")
        .copy(isolation = Isolation(Isolation.INTERNET, listOf(IsolatedFolder("/home/owner/projects/hypernova", true)), startedBy = "s-with"))

    private fun home(size: Float = TextSize.SMALL) {
        val hub = DemoStation(sessions = listOf(session("s-with", withAgents), session("s-alone", without), kid()), approvals = emptyMap())
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, size)) {
                    StartScreen(hub, project = null, onClearProject = {}, onOpen = { spy.opened += "session:$it" }, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
    }

    private fun card(name: String) = hasText(name) and !hasSetTextAction()
    private fun bounds(name: String) = rule.onNode(card(name)).fetchSemanticsNode().boundsInRoot
    private fun inProgress(n: Int) = context.resources.getQuantityString(R.plurals.agents_mark_said, n, n)
    private val mark get() = hasContentDescription(inProgress(1))
    private fun markBounds() = rule.onNode(mark).fetchSemanticsNode().boundsInRoot
    private fun dp(n: Float) = n * rule.density.density

    private fun tapAt(at: Offset) {
        rule.onRoot().performTouchInput { click(at) }
        rule.waitForIdle()
    }

    // ── 1: the height ──

    @Test fun aCardWithAgentsIsAsTallAsOneWithoutThem() {
        home()
        assertTrue("the mark is there", rule.onAllNodes(mark).fetchSemanticsNodes().size == 1)
        assertEquals(bounds(without).height, bounds(withAgents).height, 1f * rule.density.density)
    }

    @Test fun andAtTheDefaultTextSize() {
        home(TextSize.DEFAULT)
        assertEquals(bounds(without).height, bounds(withAgents).height, 1f * rule.density.density)
    }

    @Test fun andAtTheLargeTextSize() {
        home(TextSize.LARGE)
        assertEquals(bounds(without).height, bounds(withAgents).height, 1f * rule.density.density)
    }

    @Test fun theMarkIsALittleGlyphAndANumberNoTallerThanItsLineAndNoWiderThanAFinger() {
        home()
        val m = markBounds()
        assertTrue("the mark is ${m.height / rule.density.density}dp tall", m.height <= dp(14f) + 1f)
        assertTrue("the mark is ${m.width / rule.density.density}dp wide", m.width < dp(48f))
    }

    // ── 2: no button ──

    @Test fun itHasNoTargetPastItsDrawingAndNoAction() {
        home()
        val node = rule.onNode(mark).fetchSemanticsNode()
        val t = node.touchBoundsInRoot
        assertTrue("touch bounds ${t} past the mark ${node.boundsInRoot}", t.height <= node.boundsInRoot.height + 1f && t.width <= node.boundsInRoot.width + 1f)
        assertEquals(null, node.config.getOrNull(SemanticsActions.OnClick))
        assertEquals(null, node.config.getOrNull(SemanticsActions.OnLongClick))
    }

    @Test fun aReaderHearsPlainTextWithNoRoleAndNoClickAction() {
        home()
        val node = rule.onAllNodes(mark).fetchSemanticsNodes().single()
        assertEquals("1 agent in progress", node.config.getOrNull(SemanticsProperties.ContentDescription)?.single())
        assertEquals(null, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals(null, node.config.getOrNull(SemanticsActions.OnClick))
        assertEquals(listOf("1"), node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
    }

    @Test fun aTapOnTheMarkToggleNothingAndTheAgentsStayListed() {
        home()
        tapAt(markBounds().center)
        assertEquals("still listed, with no tap to open them", true, rule.onAllNodes(card(kidName)).fetchSemanticsNodes().isNotEmpty())
    }

    // ── a tap elsewhere on the card opens it ──

    @Test fun aTapElsewhereOnTheCardOpensIt() {
        home()
        tapAt(Offset(bounds(withAgents).left + dp(40f), bounds(withAgents).center.y))
        assertEquals(listOf("session:s-with"), spy.opened)
    }

    // ── Kinds: one number for isolated sessions and agents together; only what goes on counts ──

    private fun homeOf(vararg sessions: Chat) {
        val hub = DemoStation(sessions = sessions.toList(), approvals = emptyMap())
        rule.setContent { Harness(spy) { StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}) } }
        rule.waitForIdle()
    }

    private fun marks() = rule.onAllNodes(hasContentDescription(" in progress", substring = true)).fetchSemanticsNodes()

    @Test fun theMarkSaysOneNumberForBothKindsTogether() {
        homeOf(session("s-with", withAgents).copy(busyWorkerCount = 2), session("s-alone", without), kid())
        val node = marks().single()
        assertEquals(listOf("3 agents in progress"), node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(listOf("3"), node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
    }

    @Test fun anIsolatedSessionThatEndedIsNeitherCountedNorListedAndLeavesNoMark() {
        val ended = kid().copy(condition = ChatState.Resting, stage = ChatStage.Over, closedBy = "computer_restart")
        homeOf(session("s-with", withAgents), session("s-alone", without), ended)
        assertEquals("no mark", 0, marks().size)
    }
}
