package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentFoldState
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.HomeFolds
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
 * The agents mark on Home's card (ui/home/AgentsMark.kt, docs/DESIGN.md "The agents mark") takes no more height than the
 * line it ends: a card with agents is as tall as one with the same content and none. It is still a 48dp target for a
 * finger, past its own drawing, that toggles the agents without opening the card or its menu (HomeCards.kt's guardMark),
 * and a tap elsewhere on the card still opens it. Through StartScreen, at the owner's width and small text size.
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
    }

    @After fun tearDown() {
        for (scope in listOf(HomeFolds.ONE, HomeFolds.ALL) + Kernel.servers.map { it.id }) {
            AgentFoldState.of(Kernel.platform.storage, scope).let { fold -> fold.open.toList().forEach { fold.set(it, false) } }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    // Two cards of the same content, to the letter's count: one has an isolated session it started, the other nothing.
    private val withAgents = "Notes with"
    private val without = "Notes alone"
    private val kidName = "Check the links"

    private fun session(id: String, name: String): Chat = Samples.session(id, name, ChatState.Resting, 6, activity = "Tagged v0.9.0")
    private fun kid(): Chat = Samples.session("s-kid", kidName, ChatState.Resting, 1, activity = "All 12 are checked")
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
    private val show get() = hasContentDescription(said(R.string.agents_fold_show_said, context.resources.getQuantityString(R.plurals.agents_fold_isolated, 1, 1)))
    private val hide get() = hasContentDescription(said(R.string.agents_fold_hide_said, context.resources.getQuantityString(R.plurals.agents_fold_isolated, 1, 1)))
    private fun said(id: Int, what: String) = context.resources.getString(id, what)
    private fun mark() = rule.onNode(show).fetchSemanticsNode().boundsInRoot
    private val dp48 get() = 48f * rule.density.density
    private fun dp(n: Float) = n * rule.density.density

    private fun tapAt(at: Offset) {
        rule.onRoot().performTouchInput { click(at) }
        rule.waitForIdle()
    }

    private fun kidShown() = rule.onAllNodes(card(kidName)).fetchSemanticsNodes().isNotEmpty()

    // ── 1: the height ──

    @Test fun aCardWithAgentsIsAsTallAsOneWithoutThem() {
        home()
        assertTrue("the mark is there", rule.onAllNodes(show).fetchSemanticsNodes().size == 1)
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

    @Test fun theMarkIsAPillAtLeast48dpWideAnd32dpTallThatSpillsPastItsLineNotIntoTheCardsHeight() {
        home()
        val m = mark()
        assertTrue("the pill is ${m.width / rule.density.density}dp wide", m.width >= dp48 - 1f)
        assertTrue("the pill is ${m.height / rule.density.density}dp tall", m.height >= dp(32f) - 1f)
        // Still no taller card for it: the first test above, and its line is what the card keeps.
        assertTrue("the pill is a pill, not a bar: ${m.height / rule.density.density}dp", m.height < dp(40f))
    }

    // ── 2: the target for a finger ──

    @Test fun theTargetIsAFingersEvenThoughTheMarkIsSmall() {
        home()
        val node = rule.onNode(show).fetchSemanticsNode()
        assertTrue("touch bounds ${node.touchBoundsInRoot}", node.touchBoundsInRoot.height >= dp48 - 1f && node.touchBoundsInRoot.width >= dp48 - 1f)
    }

    @Test fun aTapAboveTheGlyphButInsideTheTargetTogglesAndDoesNotOpenTheCard() {
        home()
        val m = mark()
        val at = Offset(m.center.x, m.center.y - dp(16f))
        assertTrue("that point is on the card", bounds(withAgents).contains(at))
        tapAt(at)
        assertEquals("the agents open", true, kidShown())
        assertEquals("the card stays shut", emptyList<String>(), spy.opened)
    }

    @Test fun aTapBelowTheGlyphButInsideTheTargetTogglesAndDoesNotOpenTheCard() {
        home()
        val m = mark()
        val at = Offset(m.center.x, m.center.y + dp(16f))
        assertTrue("that point is on the card", bounds(withAgents).contains(at))
        tapAt(at)
        assertEquals(true, kidShown())
        assertEquals(emptyList<String>(), spy.opened)
    }

    @Test fun aTapJustPastThePillsEdgeIsInsideTheFingersReachAndTogglesWithoutOpeningTheCard() {
        home()
        val m = mark()
        // Above: 20dp from the pill's centre, 4dp past its edge. Below: the card's own edge is nearer than that, so halfway to it.
        val below = (m.bottom + bounds(withAgents).bottom) / 2f
        for ((n, y) in listOf(m.center.y - dp(20f), below).withIndex()) {
            val at = Offset(m.center.x, y)
            assertTrue("that point is on the card", bounds(withAgents).contains(at))
            assertTrue("and past the pill's own edge", at.y < m.top || at.y > m.bottom)
            assertTrue("and inside the finger's reach, 24dp from the centre", kotlin.math.abs(at.y - m.center.y) <= dp(24f))
            tapAt(at)
            assertEquals("the agents toggle (tap $n)", n == 0, kidShown())
            assertEquals("the card stays shut", emptyList<String>(), spy.opened)
        }
    }

    @Test fun aTapBesideTheGlyphButInsideTheTargetTogglesAndDoesNotOpenTheCard() {
        home()
        val m = mark()
        val at = Offset(m.center.x + dp(21f), m.center.y)
        assertTrue("that point is on the card", bounds(withAgents).contains(at))
        tapAt(at)
        assertEquals(true, kidShown())
        assertEquals(emptyList<String>(), spy.opened)
    }

    @Test fun aTapOnTheGlyphItselfStillTogglesAndShutsItAgain() {
        home()
        tapAt(mark().center)
        assertEquals(true, kidShown())
        tapAt(rule.onNode(hide).fetchSemanticsNode().boundsInRoot.center)
        assertEquals(false, kidShown())
        assertEquals(emptyList<String>(), spy.opened)
    }

    @Test fun aLongPressWithinTheTargetDoesNotOpenTheCardsMenuNorTheCard() {
        home()
        val m = mark()
        val at = Offset(m.center.x, m.center.y - dp(16f))
        rule.onRoot().performTouchInput { longClick(at) }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), spy.opened)
    }

    // ── a tap elsewhere on the card opens it ──

    @Test fun aTapElsewhereOnTheCardOpensItAndLeavesTheAgentsAlone() {
        home()
        tapAt(Offset(bounds(withAgents).left + dp(40f), bounds(withAgents).center.y))
        assertEquals(listOf("session:s-with"), spy.opened)
        assertEquals(false, kidShown())
    }

    @Test fun aTapJustOutsideTheTargetOnTheCardOpensIt() {
        home()
        val m = mark()
        // 24dp is the target's half; a few dp more is the card's.
        val at = Offset(m.center.x, m.center.y - dp(30f))
        assertTrue("that point is on the card and outside the target", bounds(withAgents).contains(at))
        tapAt(at)
        assertEquals(listOf("session:s-with"), spy.opened)
        assertEquals(false, kidShown())
    }

    // ── 3: for a reader, nothing changes ──

    @Test fun aReaderStillGetsOneButtonWithTheSameWordsAndAction() {
        home()
        val nodes = rule.onAllNodes(show).fetchSemanticsNodes()
        assertEquals(1, nodes.size)
        val c = nodes.single().config
        assertEquals(Role.Button, c.getOrNull(SemanticsProperties.Role))
        assertEquals(listOf("1 isolated session, show"), c.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("1 isolated session, show", c.getOrNull(SemanticsActions.OnClick)?.label)
    }

    // ── Kinds: the words and the pill name which are isolated sessions and which are agents; only what goes on counts ──

    private fun homeOf(vararg sessions: Chat) {
        val hub = DemoStation(sessions = sessions.toList(), approvals = emptyMap())
        rule.setContent { Harness(spy) { StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}) } }
        rule.waitForIdle()
    }

    private fun marks() = rule.onAllNodes(hasContentDescription(", show", substring = true)).fetchSemanticsNodes()

    @Test fun theMarkNamesBothKindsWithEachCount() {
        homeOf(session("s-with", withAgents).copy(busyWorkerCount = 2), session("s-alone", without), kid())
        val said = marks().single().config.getOrNull(SemanticsProperties.ContentDescription)
        assertEquals(listOf("1 isolated session, 2 agents, show"), said)
        assertEquals(listOf("1", "2"), marks().single().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
    }

    @Test fun anIsolatedSessionThatEndedIsNeitherCountedNorListedAndLeavesNoMark() {
        val ended = kid().copy(condition = ChatState.Resting, stage = ChatStage.Over, closedBy = "computer_restart")
        homeOf(session("s-with", withAgents), session("s-alone", without), ended)
        assertEquals("no mark", 0, marks().size)
    }

    private fun Rect.contains(o: Offset) = o.x in left..right && o.y in top..bottom
}
