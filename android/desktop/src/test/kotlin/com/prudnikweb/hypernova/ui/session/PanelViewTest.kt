package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag as semanticsTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.ui.fx.AmbientClock
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.MotionPrefs
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.AgentState
import com.prudnikweb.hypernova.data.AgentView
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.PhaseState
import com.prudnikweb.hypernova.data.PhaseView
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Todo
import com.prudnikweb.hypernova.data.TodoStatus
import com.prudnikweb.hypernova.data.TurnNow
import com.prudnikweb.hypernova.data.TurnStep
import com.prudnikweb.hypernova.data.WAgent
import com.prudnikweb.hypernova.data.WorkflowView
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelViewTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = testSetUp()

    private class FakeHub(var board: AgentBoard = AgentBoard.Empty) {
        var stops = 0
        val hub: Hub = testHub(board = { board }, onInterrupt = { stops++ })
    }

    private val opened = mutableListOf<Pair<String, String>>()
    private var counter = 0
    private fun sid() = "s${System.nanoTime()}-${counter++}"

    private fun working(
        id: String = sid(), activity: String = "Bash: npm test", origin: String? = "hypernova", turn: TurnNow? = null, start: Long = 0L,
        shared: Boolean = false, codex: Boolean = false,
    ) =
        testSession(id, SessionState.Working, activity, origin = origin, turn = turn, turnStartedAt = start, shared = shared, codex = codex)

    @Composable
    private fun Panel(hub: FakeHub, session: Session, items: List<Item> = emptyList(), away: String? = null, height: Int = 700) {
        CompositionLocalProvider(LocalOpener provides testOpener { s, a -> opened += s to a }) {
            Box(Modifier.size(400.dp, height.dp)) {
                Column(Modifier.testTag("col")) {
                    val bar = rememberStatusBar(hub.hub, session, items, sending = false, away = away)
                    ChatStatusBar(hub.hub, session, bar, Modifier.testTag("panel"))
                }
            }
        }
    }

    private fun show(hub: FakeHub, session: Session, items: List<Item> = emptyList(), away: String? = null, height: Int = 700) {
        rule.setContent { Panel(hub, session, items, away, height) }
        rule.waitForIdle()
    }

    private fun desc(text: String, substring: Boolean = false) = hasContentDescription(text, substring = substring)
    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
    private fun clickLabel(text: String) = SemanticsMatcher("click label $text") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == text
    }

    // A composable that takes 1.5 s in its first composition, like a slow device's first screen.
    @Composable
    private fun SlowFirstComposition() {
        remember { Thread.sleep(1_500); Unit }
    }

    private fun agent(id: String, label: String, activity: String?, startedAt: Long, type: String = "Explore", tokens: Long? = null) =
        WAgent(id, "s", null, null, null, null, label, type, null, false, "running", activity, startedAt, null, startedAt, tokens, null, null)

    private fun board(vararg a: WAgent) = AgentBoard(a.associateBy { it.id }, emptyMap())

    private fun av(id: String, label: String, state: AgentState, activity: String? = null) =
        AgentView(id, label, "t", state, activity, 0, null, null, null, null)

    private fun workflow() = WorkflowView(
        "w", "survey", null, AgentState.Running, System.currentTimeMillis(), null, null, 3, 1,
        listOf(PhaseView("p", null, listOf(av("1", "Reader", AgentState.Running, "Read: a.kt"), av("2", "Writer", AgentState.Done)), 1, PhaseState.Live)),
        finished = 1,
        loose = listOf(av("3", "Broken", AgentState.Failed), av("4", "Halted", AgentState.Stopped), av("5", "Idle one", AgentState.Running)),
    )

    private fun stateShow(model: BarModel, todos: List<Todo>, open: Boolean = false, height: Int = 700) {
        val s = working(activity = "Thinking")
        val hub = FakeHub()
        rule.setContent {
            CompositionLocalProvider(LocalOpener provides testOpener()) {
                Box(Modifier.size(400.dp, height.dp)) {
                    var o by androidx.compose.runtime.remember { mutableStateOf(open) }
                    ChatStatusBar(hub.hub, s, StatusBarState(model, todos, o, { o = !o }), Modifier.testTag("panel"))
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun headRowPlainDetails() {
        show(FakeHub(), working())
        rule.onNode(desc("Running npm test. 0:00 elapsed")).assertExists()
            .assert(state("Folded")).assert(clickLabel("Show the details"))
        rule.onNode(desc("Running npm test. 0:00 elapsed")).performClick()
        rule.onNode(desc("Running npm test. 0:00 elapsed")).assert(state("Open")).assert(clickLabel("Fold the details"))
    }

    @Test fun headRowNotExpandableCantTap() {
        show(FakeHub(), working(activity = "Thinking"))
        val node = rule.onNode(desc("Thinking. 0:00 elapsed")).fetchSemanticsNode()
        assertEquals(null, node.config.getOrNull(SemanticsActions.OnClick))
        assertEquals(null, node.config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(null, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun headRowMainAndAgents() {
        val hub = FakeHub(board(agent("a1", "Survey part 1", "Read: part1.kt", 1)))
        show(hub, working())
        rule.onNode(desc("Main agent and 1 agent at work. ", substring = true)).assertExists()
            .assert(clickLabel("Show the main agent and its agents"))
    }

    @Test fun headRowTodos() {
        val todos = listOf(Todo("1", "a", null, TodoStatus.Done), Todo("2", "b", "Doing b", TodoStatus.Active))
        stateShow(statusBar(BarInput(Phase.Working, SessionState.Working, "Thinking", todos = todos))!!, todos)
        rule.onNode(desc("Thinking. 1 of 2 to-dos done. 0:", substring = true)).assertExists()
            .assert(clickLabel("Show the to-do list")).assert(state("Folded"))
    }

    @Test fun headRowWorkflow() {
        val w = workflow()
        show(FakeHub(), working(activity = "Thinking"), items = listOf(Item.WorkflowCard("w", w)))
        rule.onNode(desc("Workflow survey, 1 of 3 agents finished. ", substring = true)).assertExists()
            .assert(clickLabel("Show the workflow's agents"))
    }

    @Test fun headRowWorkflowWhileWaiting() {
        val w = workflow()
        show(FakeHub(), testSession(sid(), SessionState.NeedsYou, ""), items = listOf(Item.WorkflowCard("w", w)))
        val node = rule.onNode(desc("Waiting for you. Workflow survey, 1 of 3 agents finished. ", substring = true)).fetchSemanticsNode()
        assertTrue(node.config.getOrNull(SemanticsProperties.LiveRegion) != null)
    }

    @Test fun headRowQuestion() {
        val s = testSession(sid(), SessionState.NeedsYou, "", questionText = "Ship it?")
        show(FakeHub(), s)
        rule.onNode(desc("Waiting for your reply: Ship it?. 0:00 elapsed")).assertExists()
            .assert(clickLabel("Show the whole question")).assert(state("Folded"))
    }

    @Test fun headRowErrorTapsWithFoldLabel() {
        show(FakeHub(), testSession(sid(), SessionState.Idle, "", phase = Phase.Error))
        rule.onNode(desc("Stopped on an error. 0:00 elapsed")).assertExists().assert(clickLabel("Show the to-do list"))
    }

    @Test fun openIsPerSessionAndDroppedWhenLeft() {
        val a = working(); val b = working(activity = "Grep: x")
        var shown by mutableStateOf(true)
        var showB by mutableStateOf(true)
        val hub = FakeHub()
        rule.setContent {
            Column {
                if (shown) Panel(hub, a, height = 300)
                if (showB) Panel(hub, b, height = 300)
            }
        }
        val d = desc("Running npm test. 0:00 elapsed")
        val db = desc("Searching x. 0:00 elapsed")
        rule.onNode(d).performClick()
        rule.onNode(d).assert(state("Open"))
        rule.onNode(db).assert(state("Folded"))
        // the other session's panel leaving doesn't fold this one
        showB = false
        rule.waitForIdle()
        rule.onNode(d).assert(state("Open"))
        // this one leaving folds it
        shown = false
        rule.waitForIdle()
        shown = true
        rule.onNode(d).assert(state("Folded"))
    }

    @Test fun stopComesBackWhenTurnEnds() {
        val hub = FakeHub()
        val id = sid()
        var s by mutableStateOf(working(id))
        rule.setContent { Panel(hub, s) }
        rule.onNode(desc("Stop Claude")).performClick()
        rule.onNode(desc("Stopping…")).assertExists()
        s = testSession(id, SessionState.Idle, "", origin = "hypernova")
        rule.waitForIdle()
        s = working(id)
        rule.waitForIdle()
        rule.onNode(desc("Stop Claude")).assertIsEnabled()
        assertEquals(1, hub.stops)
    }

    @Test fun stopNamesCodex() {
        show(FakeHub(), working(codex = true))
        rule.onNode(desc("Stop Codex")).assertExists()
    }

    @Test fun questionShortFoldedIsOneLine() {
        val hub = FakeHub()
        val s = testSession(sid(), SessionState.NeedsYou, "", questionText = "Ship it?")
        rule.setContent {
            Column {
                Panel(hub, s, height = 300)
                HText("x", Modifier.clearAndSetSemantics { semanticsTag = "one-line" }, style = Type.small)
            }
        }
        rule.waitForIdle()
        val one = rule.onNode(hasTestTag("one-line"), useUnmergedTree = true).getBoundsInRoot()
        val tagged = rule.onNode(hasTestTag(REPLY_TAG), useUnmergedTree = true).getBoundsInRoot()
        assertEquals((one.bottom - one.top).value, (tagged.bottom - tagged.top).value, 0.5f)
    }

    @Test fun workflowRowsAndHeadingReplaced() {
        show(FakeHub(), working(activity = "Thinking"), items = listOf(Item.WorkflowCard("w", workflow())))
        rule.onNode(desc("Workflow survey", substring = true)).performClick()
        rule.onNode(desc("Writer, done")).assertExists()
        rule.onNode(hasText("Writer")).assertDoesNotExist()
        rule.onNode(hasText("done")).assertDoesNotExist()
    }

    @Test fun todoHeadingReplaced() {
        val todos = listOf(Todo("1", "a", null, TodoStatus.Done), Todo("2", "b", "Doing b", TodoStatus.Active))
        val model = statusBar(BarInput(Phase.Working, SessionState.Working, "Thinking", todos = todos, agentsRunning = 1))!!
        stateShow(model, todos, open = true)
        rule.onNode(desc("To-do list, 1 of 2 done")).assertExists()
        rule.onNode(hasText("1/2") and desc("To-do list, 1 of 2 done")).assertDoesNotExist()
    }

    @Test fun detailsFactLines() {
        val now = System.currentTimeMillis()
        val turn = TurnNow(tokens = 81_200, step = TurnStep("Bash", "npm test", now, 2))
        show(FakeHub(), working(activity = "Read: a.kt", turn = turn, start = now))
        rule.onNode(desc("Reading a.kt. ", substring = true)).performClick()
        rule.onNode(desc("This turn, 0 seconds")).assertExists()
        rule.onNode(desc("Tokens, 81 thousand tokens")).assertExists()
        rule.onNode(desc("This step, 0 seconds")).assertExists()
        rule.onNode(desc("At once, 2 commands")).assertExists()
        // a command isn't shown as words
        rule.onNodeWithText("$ npm test", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun agentRowsSayAndOpen() {
        val now = System.currentTimeMillis()
        val hub = FakeHub(board(agent("a1", "Survey part 1", "Read: part1.kt", now, tokens = 1_500), agent("a2", "Survey part 2", null, now + 1)))
        val s = working()
        val items = listOf(Item.AgentCard("c", AgentView("a2", "Survey part 2", "Explore", AgentState.Running, null, now, null, null, null, null, asking = true)))
        show(hub, s, items)
        rule.onNode(desc("Main agent and 2 agents at work. ", substring = true)).performClick()
        rule.onNode(desc("main, Running npm test, ", substring = true)).assertExists()
        rule.onNode(desc("Survey part 1, Explore, Reading part1.kt, 0 seconds, 2 thousand tokens")).assertExists()
        rule.onNode(desc("Survey part 2, Explore, Waiting for you, 0 seconds")).assertExists()
            .assert(clickLabel("Open the agent")).performClick()
        assertEquals(listOf(s.id to "a2"), opened)
    }

    @Test fun workflowAgentRows() {
        show(FakeHub(), working(activity = "Thinking"), items = listOf(Item.WorkflowCard("w", workflow())))
        rule.onNode(desc("Workflow survey", substring = true)).performClick()
        rule.onNode(desc("Reader, running: Read: a.kt")).assertExists()
        rule.onNode(desc("Idle one, running")).assertExists()
        rule.onNode(desc("Writer, done")).assertExists()
        rule.onNode(desc("Broken, failed")).assertExists()
        rule.onNode(desc("Halted, stopped")).assertExists()
    }

    @Test fun todoHeadingIsAHeading() {
        val todos = listOf(Todo("1", "a", null, TodoStatus.Done), Todo("2", "b", "Doing b", TodoStatus.Active))
        val model = statusBar(BarInput(Phase.Working, SessionState.Working, "Thinking", todos = todos, agentsRunning = 1))!!
        stateShow(model, todos, open = true)
        rule.onNode(desc("To-do list, 1 of 2 done")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun statusPanelRoomGivesWhatMaxPxSays() {
        val d = rule.density.density
        var rem by mutableStateOf(364)
        rule.setContent {
            Box(Modifier.width(300.dp).height(rem.dp)) {
                Box(Modifier.testTag("room").statusPanelRoom(40.dp) { (100 * d).toInt() }) {
                    Box(Modifier.size(300.dp, 1_000.dp))
                }
            }
        }
        for ((remaining, expected) in listOf(364 to 197, 340 to 182, 240 to 123, 190 to 90, 86 to 71, 70 to 0)) {
            rem = remaining
            rule.waitForIdle()
            val want = statusPanelMaxPx((remaining * d).toInt(), (100 * d).toInt(), (40 * d).toInt(), (71 * d).toInt(), (52 * d).toInt())
            val b = rule.onNodeWithTag("room").getBoundsInRoot()
            assertEquals(want / d, (b.bottom - b.top).value, 0.5f)
            assertEquals(expected.toFloat(), (b.bottom - b.top).value, 1f)
        }
    }

    // ─── host-proof versions of the tests in PanelViewStandInTest (Change 3) ─
    // They assert what this code decides and hands over, not how a host piece draws it: words handed to a host piece are found as a
    // substring in the unmerged tree, case as given, on or under the node that should hold them; boxes are measured against a host Card
    // in the same composition; pixels are compared with each other, never with colours.

    /** Words this code handed to a host piece, on or under the node matching [owner]. */
    private fun wordsIn(owner: SemanticsMatcher, words: String) =
        rule.onNode(hasText(words, substring = true) and (owner or hasAnyAncestor(owner)), useUnmergedTree = true)

    /** The node matching [owner] keeps text, merged as a screen reader takes it (its words were merged, not replaced). */
    private fun keepsText(owner: SemanticsMatcher) = rule.onNode(owner).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))

    /** No text at all in the node matching [owner], merged as a screen reader takes it (its words were replaced). */
    private fun noTextIn(owner: SemanticsMatcher) =
        rule.onNode(owner).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))

    /** A host Card 400 dp wide holding a full-width 1 dp box: its insets as the host draws them. */
    @Composable
    private fun ReferenceCard() {
        Card(Modifier.width(400.dp).testTag("ref-card")) { Box(Modifier.fillMaxWidth().height(1.dp).testTag("ref-inside")) }
    }

    /** The reference card's insets in px: top, bottom, left, right. */
    private fun cardInsetsPx(): FloatArray {
        val c = rule.onNodeWithTag("ref-card", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val i = rule.onNodeWithTag("ref-inside", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return floatArrayOf(i.top - c.top, c.bottom - i.bottom, i.left - c.left, c.right - i.right)
    }

    private fun heightDp(tag: String) = rule.onNode(hasTestTag(tag), useUnmergedTree = true).getBoundsInRoot().let { (it.bottom - it.top).value }

    @Test fun panelJustShownReads0_00EvenWhenComposingIsSlow() {
        val hub = FakeHub()
        val s = working(activity = "Thinking", start = 0L)
        rule.setContent {
            Column {
                SlowFirstComposition()
                Panel(hub, s)
                SlowFirstComposition()
            }
        }
        rule.waitForIdle()
        val head = desc("Thinking. 0:00 elapsed")
        rule.onNode(head).assertExists()
        wordsIn(head, "0:00").assertExists()
    }

    @Test fun redPanelFoldsAfter30Seconds() {
        show(FakeHub(), testSession(sid(), SessionState.Idle, "", phase = Phase.Error))
        val red = desc("Stopped on an error. ", substring = true)
        rule.onNode(red).assertExists()
        rule.mainClock.advanceTimeBy(29_000)
        rule.onNode(red).assertExists()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.onNode(red).assertDoesNotExist()
    }

    @Test fun redPanelStaysWhenTapped() {
        show(FakeHub(), testSession(sid(), SessionState.Idle, "", phase = Phase.Error))
        val red = desc("Stopped on an error. ", substring = true)
        rule.onNode(red).performClick()
        rule.mainClock.advanceTimeBy(40_000)
        rule.waitForIdle()
        rule.onNode(red).assertExists()
        // un-keeping starts the 30 seconds again
        rule.onNode(red).performClick()
        rule.mainClock.advanceTimeBy(20_000)
        rule.onNode(red).assertExists()
        rule.mainClock.advanceTimeBy(11_000)
        rule.waitForIdle()
        rule.onNode(red).assertDoesNotExist()
    }

    @Test fun stopInterruptsOnceAndComesBackAfter3Seconds() {
        val hub = FakeHub()
        show(hub, working())
        rule.onNode(desc("Stop Claude")).assertIsEnabled().performClick()
        assertEquals(1, hub.stops)
        rule.onNode(desc("Stopping…")).assertIsNotEnabled().performClick()
        assertEquals(1, hub.stops)
        wordsIn(desc("Stopping…"), "Stopping…").assertExists()
        rule.mainClock.advanceTimeBy(3_100)
        rule.waitForIdle()
        rule.onNode(desc("Stop Claude")).assertIsEnabled()
        wordsIn(desc("Stop Claude"), "Stop").assertExists()
        rule.onNode(desc("Stopping…")).assertDoesNotExist()
    }

    @Test fun noStopWhenAwayOrNotStoppable() {
        show(FakeHub(), working(origin = null))
        rule.onNode(desc("Running npm test. 0:00 elapsed")).assertExists()
        rule.onNode(desc("Stop Claude")).assertDoesNotExist()
        rule.onNode(desc("Stopping…")).assertDoesNotExist()
    }

    @Test fun noStopWhenAway() {
        show(FakeHub(), working(), away = "Not linked")
        rule.onNode(desc("Stop Claude")).assertDoesNotExist()
        rule.onNode(desc("Not linked. 0:00 elapsed")).assertExists()
    }

    @Test fun stopStoppableThroughTerminal() {
        show(FakeHub(), working(origin = null, shared = true))
        rule.onNode(desc("Stop Claude")).assertIsEnabled()
        wordsIn(desc("Stop Claude"), "Stop").assertExists()
    }

    @Test fun stopIsExactly30dpTall() {
        show(FakeHub(), working())
        rule.onNode(desc("Stop Claude")).assertHeightIsEqualTo(30.dp)
    }

    @Test fun headTapAreaAtLeast48AndDrawn12Up() {
        val hub = FakeHub()
        val s = working()
        rule.setContent {
            Column {
                Panel(hub, s, height = 300)
                ReferenceCard()
            }
        }
        rule.waitForIdle()
        val d = rule.density.density
        val inset = cardInsetsPx().map { it / d }
        val panel = rule.onNodeWithTag("panel").getBoundsInRoot()
        val node = rule.onNode(desc("Running npm test. 0:00 elapsed")).fetchSemanticsNode()
        val tap = node.size.height / d
        assertTrue(tap >= 48f, "tap area $tap dp")
        // the card's top inset, less the 12 dp rise
        assertEquals(inset[0] - 12f, node.positionInRoot.y / d - panel.top.value, 0.5f)
        // folded: the tap area less the 12 dp rise, the card's insets, 2 + 3 dp of line, 10 dp under the card
        assertEquals(tap - 12f + inset[0] + inset[1] + 5f + 10f, (panel.bottom - panel.top).value, 0.5f)
    }

    @Test fun questionTwoLinesFoldedWholeOpened() {
        val q = (1..40).joinToString(" ") { "word$it" }
        val hub = FakeHub()
        val s = testSession(sid(), SessionState.NeedsYou, "", questionText = q)
        rule.setContent {
            Column {
                Panel(hub, s, height = 500)
                // references, silent, found by their own tags: two lines, and the question laid out as the panel lays it out
                // (in a host Card as wide as the panel, 19 dp before the words and 8 dp after them)
                HText("x\ny", Modifier.clearAndSetSemantics { semanticsTag = "two-lines" }, style = Type.small)
                Card(Modifier.width(400.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.width(19.dp))
                        HText(q, Modifier.weight(1f).clearAndSetSemantics { semanticsTag = "whole" }, style = Type.small)
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
        val twoLines = heightDp("two-lines")
        val whole = rule.onNode(hasTestTag("whole"), useUnmergedTree = true).getBoundsInRoot()
        val wholeHeight = (whole.bottom - whole.top).value
        assertTrue(wholeHeight > twoLines + 10f, "the question is longer than two lines")
        // the tag is on the text itself: exactly two lines folded, as wide as the words' room
        val folded = rule.onNode(hasTestTag(REPLY_TAG), useUnmergedTree = true).getBoundsInRoot()
        assertEquals(twoLines, (folded.bottom - folded.top).value, 0.5f)
        assertEquals((whole.right - whole.left).value, (folded.right - folded.left).value, 0.5f)
        rule.onNode(desc("Waiting for your reply: ", substring = true)).performClick()
        rule.waitForIdle()
        assertEquals(wholeHeight, heightDp(REPLY_TAG), 0.5f)
        // silent to a screen reader: only the test tag
        rule.onNode(hasText(q)).assertDoesNotExist()
        val node = rule.onNode(hasTestTag(REPLY_TAG), useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(setOf(SemanticsProperties.TestTag.name), node.config.map { it.key.name }.toSet())
    }

    @Test fun headRowWordsFoundAsText() {
        val s = testSession(sid(), SessionState.NeedsYou, "", questionText = "Ship it?")
        show(FakeHub(), s)
        val head = desc("Waiting for your reply: Ship it?. 0:00 elapsed")
        rule.onNode(head).assertExists().assert(state("Folded")).assert(clickLabel("Show the whole question"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        // merged, not replaced: the head row keeps text, and the words handed to the host's text are under it
        keepsText(head)
        wordsIn(head, "Waiting for your reply").assertExists()
        wordsIn(head, "0:00").assertExists()
    }

    @Test fun headRowWordsFoundAsTextWhileWorking() {
        show(FakeHub(), working())
        val head = desc("Running npm test. 0:00 elapsed")
        rule.onNode(head).assert(clickLabel("Show the details"))
        keepsText(head)
        wordsIn(head, "Running npm test").assertExists()
        assertEquals(null, rule.onNode(head).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun agentRowKeepsWordsOtherRowsReplaced() {
        val now = System.currentTimeMillis()
        val hub = FakeHub(board(agent("a1", "Survey part 1", "Read: part1.kt", now, tokens = 1_500)))
        show(hub, working(turn = TurnNow(tokens = 81_200), start = now))
        val head = desc("Main agent and 1 agent at work. ", substring = true)
        rule.onNode(head).performClick()
        rule.waitForIdle()
        // an agent's row: merged, its title and words still under it
        val row = desc("Survey part 1, Explore, Reading part1.kt, 0 seconds, 2 thousand tokens")
        rule.onNode(row).assertExists().assert(clickLabel("Open the agent"))
        keepsText(row)
        wordsIn(row, "Survey part 1").assertExists()
        wordsIn(row, "Reading part1.kt").assertExists()
        // the main row and the fact lines: replaced, no text at all under them
        val main = desc("main, Running npm test, ", substring = true)
        rule.onNode(main).assertExists()
        noTextIn(main)
        val tokens = desc("Tokens, 81 thousand tokens")
        rule.onNode(tokens).assertExists()
        noTextIn(tokens)
        // the head row still keeps its words
        keepsText(head)
        wordsIn(head, "main + 1 agent").assertExists()
    }

    @Test fun detailsShowsToolLine() {
        show(FakeHub(), working(activity = "Grep: needle"))
        val head = desc("Searching needle. ", substring = true)
        rule.onNode(head).performClick()
        rule.onNode(hasText("Grep: needle", substring = true) and !hasAnyAncestor(head), useUnmergedTree = true).assertExists()
    }

    /** The panel in a box [extra] dp taller than the panel is folded; returns the folded height in dp. */
    private fun showWithRoom(hub: FakeHub, s: Session, extra: Float): Float {
        var box by mutableStateOf(700.dp)
        rule.setContent {
            CompositionLocalProvider(LocalOpener provides testOpener()) {
                Box(Modifier.size(400.dp, box)) {
                    val bar = rememberStatusBar(hub.hub, s, emptyList(), false)
                    ChatStatusBar(hub.hub, s, bar, Modifier.testTag("panel"))
                }
            }
        }
        rule.waitForIdle()
        val folded = heightDp("panel")
        box = (folded + extra).dp
        rule.waitForIdle()
        return folded
    }

    @Test fun bodyNeverASliver() {
        val hub = FakeHub(board(agent("a1", "Survey part 1", "Read: part1.kt", 1)))
        // 40 dp more than the folded panel: less than 52 dp of room for the body
        val folded = showWithRoom(hub, working(), 40f)
        rule.onNode(desc("Main agent and 1 agent at work. ", substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(desc("main, ", substring = true)).assertDoesNotExist()
        assertEquals(folded, heightDp("panel"), 0.5f)
    }

    @Test fun bodyShowsWithRoom() {
        val hub = FakeHub(board(agent("a1", "Survey part 1", "Read: part1.kt", 1)))
        val folded = showWithRoom(hub, working(), 69f)
        rule.onNode(desc("Main agent and 1 agent at work. ", substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(desc("main, ", substring = true)).assertExists()
        assertTrue(heightDp("panel") <= folded + 69f + 0.5f)
    }

    /**
     * The panel's pixels at [D] px per dp over black (small enough that the whole panel fits the test window), and its line's start,
     * middle row and width in px, found from a host Card's insets measured in the same composition (drawn under the black box).
     */
    private class Line(val px: PixelMap, val x: Int, val y: Int, val w: Int)
    private val D = 2

    private fun lineOnHost(model: BarModel, motion: MotionPrefs = MotionPrefs(), clock: AmbientClock = AmbientClock()): Line {
        val s = working(activity = "Thinking")
        val hub = FakeHub()
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(D.toFloat()),
                LocalOpener provides testOpener(),
                LocalMotion provides motion,
                LocalAmbient provides clock,
            ) {
                Box(Modifier.size(400.dp, 300.dp)) {
                    ReferenceCard()
                    Box(Modifier.matchParentSize().background(Color.Black)) {
                        ChatStatusBar(hub.hub, s, StatusBarState(model, emptyList(), false, {}), Modifier.testTag("panel"))
                    }
                }
            }
        }
        rule.waitForIdle()
        val image = rule.onNodeWithTag("panel").captureToImage()
        assertEquals(400 * D, image.width)
        val (_, bottom, left, right) = cardInsetsPx().map { Math.round(it) }
        // the line: 2 dp in from the card's sides, 3 dp tall, then the card's bottom inset and 10 dp under the card
        val x = left + 2 * D
        val y = image.height - 10 * D - bottom - 3 * D / 2
        val w = image.width - left - right - 4 * D
        return Line(image.toPixelMap(), x, y, w)
    }

    /** The line's top row of pixels. */
    private val Line.top get() = y - 3 * D / 2

    @Test fun breathingStretchStartsOneGapInWithNothingDone() {
        val model = BarModel(BarTone.Working, Say(SayKind.Thinking), done = 0, total = 1, canStop = false)
        val l = lineOnHost(model, motion = MotionPrefs(reduced = true))
        // the 1.5 dp gap holds only the track; the breathing stretch after it is brighter
        val gap = ink(l.px[l.x + 1, l.y])
        val breath = ink(l.px[l.x + 3 * D, l.y])
        assertTrue(breath > gap + 0.15f, "gap $gap, breath $breath")
    }

    @Test fun highlightIsNotClipped() {
        // the 30% highlight with its middle on the line's start (whatever the width): half of it falls before the line
        val model = BarModel(BarTone.Working, Say(SayKind.Thinking), done = 0, total = 0, canStop = false)
        val l = lineOnHost(model, clock = AmbientClock(0.15f / 1.3f * 1.7f))
        val before = ink(l.px[l.x - D, l.y])
        val above = ink(l.px[l.x - D, l.y - 4 * D])
        // drawn where it falls: in the 2 dp before the line, brighter than the card just above it
        assertTrue(before > above + 0.3f, "before the line $before, above $above")
        // at full height, square-cornered: its corner pixel is lit as much as the row under it
        val corner = ink(l.px[l.x, l.top])
        assertTrue(corner > above + 0.3f, "corner $corner")
        // the far end of the line has no highlight, only the track
        assertTrue(ink(l.px[l.x + l.w - 50, l.y]) < before - 0.3f)
    }

    @Test fun stillLineIsRoundedNotClipped() {
        val model = BarModel(BarTone.NeedsYou, Say(SayKind.WaitYou), done = 0, total = 0, canStop = false)
        val l = lineOnHost(model)
        val bg = ink(l.px[l.x + 20, l.y - 4 * D])
        val mid = ink(l.px[l.x + 20, l.y])
        // whole in the tone: full in the middle, the corners rounded (the top-left pixel barely touched)
        assertTrue(mid > bg + 0.3f, "middle $mid, card $bg")
        val corner = ink(l.px[l.x, l.top]) - bg
        val edge = ink(l.px[l.x + 20, l.top]) - bg
        assertTrue(corner < 0.5f * edge, "corner $corner, edge $edge")
    }

    private fun ink(c: Color) = c.red + c.green + c.blue
}
