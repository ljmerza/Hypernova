package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.AgentFolds
import io.github.ljmerza.nebrio.data.AgentFoldState
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.row
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.AGENT_TAG
import io.github.ljmerza.nebrio.desktop.ui.LIST_TAG
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.SHEET_TAG
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The fold on a session's row (data/AgentFold.kt, ui/home/AgentsMark.kt), through the real screen and hub over real mutual TLS:
 * the mark only where there are agents, a click that opens and shuts, what's remembered, and what each row opens.
 */
@OptIn(ExperimentalTestApi::class)
class AgentFoldRowsTest {
    private lateinit var d: FakeDaemon

    private val plain = "Alpha release"
    private val main = "Release notes"
    private val kid1 = "Check the links"
    private val kid2 = "Fix the typos"
    private val last = "Zeta cleanup"
    private val agents = listOf("Review the parser", "Survey the callers", "Write the changelog")

    private fun isolated(by: String) = JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", by)

    private fun sessions(running: Int = 3) = listOf(
        session("s1", state = "resting", title = plain),
        session("s2", state = "busy", title = main) { put("busyWorkerCount", running) },
        session("s3", state = "busy", title = kid1) { put("isolation", isolated("s2")) },
        session("s4", state = "busy", title = kid2) { put("isolation", isolated("s2")) },
        session("s5", state = "resting", title = last),
    )

    private fun board() = JSONObject().put(
        "workers",
        JSONArray(agents.mapIndexed { i, name ->
            JSONObject().put("ref", "a0$i").put("chatRef", "s2").put("caption", name).put("variety", "general-purpose").put("progress", "in_flight")
                .put("launchTime", System.currentTimeMillis() - 90_000L - i * 60_000L).put("recentTime", System.currentTimeMillis()).put("busyWith", "Read: Parser.kt")
        }),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions())
        d.ok("GET", "/api/chats/s2/workers", board())
        d.ok("GET", "/api/chats/s2/posts", JSONObject().put("posts", JSONArray()))
        // What a past run of the window kept.
        shut()
    }

    @After fun tearDown() {
        shut()
        DesktopRig.reset()
        d.close()
    }

    /** Nothing open, as a window that has never opened a row. */
    private fun shut() {
        val server = Kernel.activeId ?: return
        val kept = AgentFoldState.keptIn(Kernel.platform.storage, server)
        for (id in AgentFolds.open(kept, server)) AgentFolds.toggle(kept, server, id)
        AgentFoldState.of(Kernel.platform.storage, server).reload()
    }

    private fun ComposeUiTest.up(count: Int = 5) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= count }
        shut()
        waitForIdle()
    }

    /** The marks in the list: every node there that says "agents, show" or "agents, hide" (or "agent, …"). */
    private fun ComposeUiTest.marks() = onAllNodes(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(", show", substring = true) or
        (hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(", hide", substring = true)))

    private fun ComposeUiTest.mark(said: String): SemanticsNodeInteraction = onNode(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(said))

    private fun ComposeUiTest.has(name: String) = runCatching { row(name).assertExists() }.isSuccess

    private fun ComposeUiTest.open() {
        mark("2 isolated sessions, 3 agents, show").performClick()
        waitForIdle()
        until("its agents") { has(agents.first()) }
    }

    // ── The mark ─────────────────────────────────────────────────────────────────────────────────

    @Test fun onlyASessionWithAgentsHasTheMarkAndItSaysHowManyThereAre() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertEquals("one mark on the whole list", 1, marks().fetchSemanticsNodes().size)
        // Its two isolated sessions and the three agents that run.
        mark("2 isolated sessions, 3 agents, show").assertExists()
    }

    @Test fun anOldServerWithNoCountAndNothingStartedShowsNoMark() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", title = plain), session("s2", state = "busy", title = main)))
        up(2)
        assertEquals(0, marks().fetchSemanticsNodes().size)
    }

    @Test fun oneAgentAloneIsOneAgentWithNothingStartedByIt() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", title = plain) { put("busyWorkerCount", 1) }))
        up(1)
        mark("1 agent, show").assertExists()
    }

    // ── Shut and open ────────────────────────────────────────────────────────────────────────────

    @Test fun shutItShowsOnlyTheMarkNotTheIsolatedSessionsNorTheAgents() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertTrue(has(main))
        assertFalse(has(kid1))
        assertFalse(has(kid2))
        assertFalse(has(agents.first()))
        assertEquals("nothing asked of the server for a row that's shut", 0, d.count("GET", "/api/chats/s2/workers"))
    }

    @Test fun aClickOpensItAndASecondOneShutsIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        for (name in listOf(kid1, kid2) + agents) assertTrue(name, has(name))
        mark("2 isolated sessions, 3 agents, hide").assertExists()
        val top = { n: String -> row(n).fetchSemanticsNode().boundsInRoot.top }
        // The agents run longest first, as the sheet lists them.
        assertTrue("the isolated sessions right under it, then the agents, then the next session", listOf(main, kid1, kid2, agents[2], agents[1], agents[0], last).map(top).let { it == it.sorted() })
        assertTrue("indented", row(kid1).fetchSemanticsNode().boundsInRoot.left > row(main).fetchSemanticsNode().boundsInRoot.left)
        assertEquals(1, d.count("GET", "/api/chats/s2/workers"))
        mark("2 isolated sessions, 3 agents, hide").performClick()
        waitForIdle()
        assertFalse(has(kid1))
        assertFalse(has(agents.first()))
        mark("2 isolated sessions, 3 agents, show").assertExists()
    }

    @Test fun anAgentsRowSaysItsNameItsStateAndHowLong() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        row(agents.first()).assertExists()
        // What it does isn't drawn (the owner, 2026-12-21: smaller cards for agents), only heard; and how long it has run: 90 seconds on the board, a little more by now.
        onAllNodes(hasText("Read: Parser.kt") and hasAnyAncestor(hasTestTag(LIST_TAG))).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        onAllNodes(hasContentDescription("Read: Parser.kt", substring = true) and hasAnyAncestor(hasTestTag(LIST_TAG))).fetchSemanticsNodes().let { assertEquals(3, it.size) }
        onAllNodes(SemanticsMatcher("a time of 1:30 or so") { n -> (if (SemanticsProperties.Text in n.config) n.config[SemanticsProperties.Text] else null)?.any { Regex("1:[3-5]\\d").matches(it.text) } == true } and hasAnyAncestor(hasTestTag(LIST_TAG))).fetchSemanticsNodes().let { assertTrue("a time at the end", it.isNotEmpty()) }
    }

    // ── Remembered ───────────────────────────────────────────────────────────────────────────────

    @Test fun whatIsOpenIsKeptForThatSessionOnThisComputer() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        val server = Kernel.activeId!!
        val kept = AgentFoldState.keptIn(Kernel.platform.storage, server)
        assertEquals(setOf("s2"), AgentFolds.open(kept, server))
        mark("2 isolated sessions, 3 agents, hide").performClick()
        waitForIdle()
        assertEquals(emptySet<String>(), AgentFolds.open(kept, server))
    }

    @Test fun aRowKeptOpenIsOpenWhenTheWindowComesBack() = runDesktopComposeUiTest(1200, 800) {
        val server = "vega-kept"
        AgentFolds.toggle(AgentFoldState.keptIn(Kernel.platform.storage, server), server, "s2")
        // The state a window makes for a server it has met before.
        assertTrue("s2" in AgentFoldState.of(Kernel.platform.storage, server).open)
        AgentFolds.toggle(AgentFoldState.keptIn(Kernel.platform.storage, server), server, "s2")
        AgentFoldState.of(Kernel.platform.storage, server).reload()
    }

    // ── Show agents in the session list ─────────────────────────────────────────────────

    /** Settings' "Show agents in the session list" at [on] for [body], then off again, as a computer has it. */
    private fun withSetting(on: Boolean, body: () -> Unit) {
        val setting = io.github.ljmerza.nebrio.data.AgentsInList.of(Kernel.platform.storage)
        try {
            setting.set(on)
            body()
        } finally {
            Kernel.activeId?.let { AgentFoldState.of(Kernel.platform.storage, it).unflipAll() }
            setting.set(false)
        }
    }

    @Test fun withShowAgentsInTheListOnEveryRowIsOpenAndAClickStillShutsOne() = runDesktopComposeUiTest(1200, 800) {
        withSetting(true) {
            up()
            until("listed with no click") { has(kid1) && has(agents.first()) }
            mark("2 isolated sessions, 3 agents, hide").performClick()
            waitForIdle()
            assertFalse(has(kid1))
            mark("2 isolated sessions, 3 agents, show").assertExists()
        }
    }

    @Test fun withItOffTheMouseOpensEachRow() = runDesktopComposeUiTest(1200, 800) {
        withSetting(false) {
            up()
            assertFalse("shut until a click", has(kid1))
            open()
            assertTrue("open by the click", has(kid1))
            mark("2 isolated sessions, 3 agents, hide").assertExists()
        }
    }

    // ── What each row opens ──────────────────────────────────────────────────────────────────────

    @Test fun anIsolatedSessionsRowOpensThatSession() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        choose(kid2)
        assertEquals("s4", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun anAgentsRowOpensItsSessionWithThatAgentsPage() = runDesktopComposeUiTest(1600, 900) {
        up()
        open()
        choose(agents[1])
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
        until("the agent's page") { runCatching { onNode(hasText(agents[1]) and hasAnyAncestor(hasTestTag(AGENT_TAG))).assertExists() }.isSuccess }
        // In the page's place, not the sheet's.
        onNode(hasTestTag(SHEET_TAG)).assertDoesNotExist()
    }

    // ── The keys ─────────────────────────────────────────────────────────────────────────────────

    @Test fun theRightArrowOpensTheRowTheKeysAreOnAndTheLeftShutsIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(main)
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        until("open by the key") { has(kid1) }
        mark("2 isolated sessions, 3 agents, hide").assertExists()
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.DirectionLeft) }
        waitForIdle()
        assertFalse(has(kid1))
        mark("2 isolated sessions, 3 agents, show").assertExists()
    }

    @Test fun theArrowKeysWalkOnlyTheRowsThatAreShown() = runDesktopComposeUiTest(1200, 800) {
        up()
        // Working comes before Completed, as the groups do.
        for (name in listOf(main, plain, last)) {
            onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
            row(name).assertIsSelected()
        }
    }

    // ── A search ─────────────────────────────────────────────────────────────────────────────────

    @Test fun aSearchShowsWhatItFoundUnderAShutRowWithNoMarks() = runDesktopComposeUiTest(1200, 800) {
        up()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(LIST_TAG))).performTextInput("links")
        waitForIdle()
        assertTrue(has(kid1))
        assertEquals(0, marks().fetchSemanticsNodes().size)
    }

    // ── Pictures: 2 isolated sessions and 3 agents, shut and open, three sizes ───────────────────

    private fun ComposeUiTest.pictures(name: String) {
        up()
        render("agent-fold-$name-shut")
        open()
        render("agent-fold-$name-open")
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { pictures("1600x900") }

    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { pictures("1200x800") }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) { pictures("600x700") }
}
