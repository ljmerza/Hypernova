@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.ThresholdValidator
import com.github.takahirom.roborazzi.captureRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.changes.ChangedPath
import com.prudnikweb.hypernova.data.changes.FileState
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.LlmWeek
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.Allowance
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.ui.session.ChatScreen
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.Task
import com.prudnikweb.hypernova.data.TaskStatus
import com.prudnikweb.hypernova.ui.session.TopBarChoice
import com.prudnikweb.hypernova.ui.session.TopBarItem
import com.prudnikweb.hypernova.ui.session.TopBarPref
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A session's chat (ui/session/SessionScreen.kt) with a fake hub: its rows, its asks, the box and the top bar. */
@RunWith(RobolectricTestRunner::class)
class SessionScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var backs = 0

    @Before fun setUp() = resetPrefs()

    @After fun tearDown() { EncloseDrafts.claim(BUSY) }

    /** What the Mac says of the session's usage (the strip's numbers): 42% of the context, Opus 5.5. */
    private val usage = ChatSpend(
        llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
        promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
    )

    private fun chat(hub: DemoStation, id: String, withUsage: Boolean = true, gitOf: suspend (String) -> Result<ChangeList> = { gitAsks++; gitAnswer }) {
        rule.setContent {
            Harness(spy) {
                ChatScreen(hub, id, onBack = { backs++ }, usageOf = { _, _ -> if (withUsage) usage else null }, gitOf = gitOf)
            }
        }
        rule.waitForIdle()
    }

    /** What the changes route is asked, and answers, for the top bar's git item. */
    private var gitAsks = 0
    private var gitAnswer = Result.success(
        ChangeList(
            inRepository = true, branch = "main", justThisSession = true,
            files = List(2) { ChangedPath("f$it.kt", FileState.Edited, false, 60, 15, false, true) },
            elsewhereCount = 0, secretCount = 0, cutShort = false, linesAdded = 120, linesRemoved = 30, worktree = "topbar-items",
        ),
    )

    private fun gitOn() = TopBarPref.set(TopBarChoice.DEFAULT.set(TopBarItem.GIT, true))

    /** Past the settling, so an ask that's due has been made. */
    private fun settle(ms: Long = 2_000) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun DemoStation.turn(state: ChatState) {
        sessionList = sessionList.map { if (it.ref == Samples.ZETA) it.copy(condition = state, stage = ChatStage.from(state)) else it }
    }

    // ─── The rows ───

    @Config(qualifiers = "+h2000dp")
    @Test fun messagesRenderEachAsItsKind() {
        chat(DemoStation(), Samples.BUILD)
        rule.onNodeWithText("The build fails on main, can you fix it?", substring = true).assertExists()
        rule.onNodeWithText("I'll look at the failing test first.", substring = true).assertExists()
        // The Read row, the error line in the terminal and the diff card each name the file.
        rule.onAllNodesWithText("parser.ts", substring = true, useUnmergedTree = true).assertCountEquals(3)
        rule.onNodeWithText("npm run build", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("/effort", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Fixed the type. Running the tests now.", substring = true).assertExists()
        // The header: its name and project.
        rule.onNodeWithText("Fix the build").assertExists()
        rule.snap("chat_rows")
    }

    // ─── MCP calls fold, named by server ───

    private fun pluralStr(id: Int, n: Int): String = context.resources.getQuantityString(id, n, n)

    /** A session asking Home Assistant about the kitchen: three MCP calls, the last still running while [live]. */
    private fun lights(live: Boolean): DemoStation {
        val ha = Samples.session("s-ha", "Kitchen lights", if (live) ChatState.Busy else ChatState.Resting, 0, project = "home",
            activity = if (live) "mcp__home-assistant__ha_get_state: light.kitchen" else "Idle")
        fun call(k: String, tool: String, target: String, running: Boolean = false) = Post.Call(k, tool, target, inFlight = running, server = "home-assistant")
        val items = listOfNotNull(
            Post.Mine("u1", "Are the kitchen lights on?"),
            Post.Reply("a1", "Let me check Home Assistant."),
            call("m1", "ha_search", "kitchen"),
            call("m2", "ha_get_state", "light.kitchen_counter"),
            call("m3", "ha_get_state", "light.kitchen", running = live),
            if (live) null else Post.Reply("a2", "Both kitchen lights are on."),
        )
        return DemoStation(sessions = listOf(ha), approvals = emptyMap(), transcripts = mapOf("s-ha" to items))
    }

    @Test fun aLiveMcpRunFoldsWithItsLatestCallUnderIt() {
        chat(lights(live = true), "s-ha")
        // The fold is one tool row: "● Using 3 tools home-assistant ×3".
        rule.onNodeWithText(pluralStr(R.plurals.run_calls_now, 3) + " home-assistant ×3", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("ha_get_state · light.kitchen", useUnmergedTree = true).assertExists()
        // Folded: the calls' own rows aren't drawn.
        rule.onNodeWithText("light.kitchen_counter", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.snap("chat_mcp_live")
    }

    @Test fun aFinishedMcpRunReadsAsItsServer() {
        chat(lights(live = false), "s-ha")
        rule.onNodeWithText(pluralStr(R.plurals.run_calls_done, 3) + " home-assistant ×3", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("ha_get_state · light.kitchen", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Both kitchen lights are on.", substring = true).assertExists()
        rule.snap("chat_mcp_done")
    }

    @Test fun aTapOpensTheFoldToEachCall() {
        chat(lights(live = false), "s-ha")
        rule.onNodeWithText("home-assistant ×3", substring = true, useUnmergedTree = true).performClick()
        rule.waitForIdle()
        // Each call as a tool row of its own: "● ha_get_state(light.kitchen)".
        rule.onNodeWithText("ha_get_state(light.kitchen_counter)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("ha_get_state(light.kitchen)", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("ha_get_state(", substring = true, useUnmergedTree = true).assertCountEquals(2)
        rule.snap("chat_mcp_open")
    }

    // ─── The approval card ───

    @Test fun approvalCardAllowAnswersIt() {
        val hub = DemoStation()
        chat(hub, Samples.BUILD)
        rule.onNodeWithText(str(R.string.refuse)).assertExists()
        rule.onNodeWithText(str(R.string.forever)).assertExists()
        rule.onNodeWithText(str(R.string.let)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.BUILD}, ap-test, Grant)"), hub.calls)
        rule.snap("chat_approval")
    }

    @Test fun approvalCardDenyAnswersIt() {
        val hub = DemoStation()
        chat(hub, Samples.BUILD)
        rule.onNodeWithText(str(R.string.refuse)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.BUILD}, ap-test, Refuse)"), hub.calls)
    }

    @Test fun alwaysOpensTheAlwaysSheetWithTheSuggestedRule() {
        val hub = DemoStation()
        chat(hub, Samples.BUILD)
        rule.onNodeWithText(str(R.string.forever)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.always_save)).assertExists()
        rule.onNodeWithText("Bash(npm test *)", substring = true, useUnmergedTree = true).assertExists()
        // Nothing is answered until the rule is saved.
        assertTrue(hub.calls.isEmpty())
        rule.snap("chat_always_sheet")
    }

    // ─── Claude Code's own dialog in the terminal ───

    @Test fun terminalAskCardAllowPressesYes() {
        val hub = DemoStation()
        chat(hub, Samples.DEPLOY)
        rule.onNodeWithText("kubectl get pods -n prod", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Yes, and don't ask again for kubectl get", substring = true, useUnmergedTree = true).assertExists()
        rule.snap("chat_terminal_ask")
        rule.onNodeWithText(str(R.string.let)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerMenu(${Samples.DEPLOY}, m-deploy, 0, false)"), hub.calls)
    }

    // Claude Code's checklist in the terminal (owner, 2026-11-09: "I need to be able to select these and submit").
    private fun checklist(bravo: Boolean) = com.prudnikweb.hypernova.data.Dialog(
        ref = "m-mcp", heading = "3 new MCP servers found in this project",
        mainText = listOf("Select any you wish to enable.", "MCP servers may execute code or access system resources. All tool calls require approval. Learn more in the MCP documentation."),
        alternatives = listOf(
            com.prudnikweb.hypernova.data.Dialog.Choice("home-assistant", null, false, checked = true),
            com.prudnikweb.hypernova.data.Dialog.Choice("a-server-with-a-name-long-enough-to-need-a-second-line-on-a-phone", null, false, checked = bravo),
            com.prudnikweb.hypernova.data.Dialog.Choice("nodered", null, false, checked = true),
            com.prudnikweb.hypernova.data.Dialog.Choice("Enable selected", null, false),
        ),
        caret = 0, beyondShown = false, backOut = false, alternate = null, submit = 3,
    )

    @Test fun aChecklistTicksRowsInTheTerminalAndSubmitsWithItsOwnWords() {
        val s = Samples.session("s-mcp", "Look at the servers", ChatState.YourTurn, 1).copy(tty = com.prudnikweb.hypernova.data.TtyLine("t-mcp", computerCols = 0, handsetCols = 0), dialog = checklist(bravo = true))
        val hub = DemoStation(sessions = listOf(s))
        // The mic's first tip shows once per run, so whether it's in the picture would depend on the tests before.
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
        chat(hub, s.ref)
        rule.onNodeWithText("home-assistant").assertIsOn()
        rule.onNodeWithText("nodered").assertIsOn()
        // Enable selected is the button, not the last row's subtitle; the rows wrap, never cut.
        rule.onAllNodesWithText("Enable selected").assertCountEquals(1)
        rule.snap("chat_terminal_checklist")
        rule.onNodeWithText("a-server-with-a-name", substring = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerMenu(s-mcp, m-mcp, 1, false)"), hub.calls)
        // No guess: the tick is the terminal's until it reads back otherwise.
        rule.onNodeWithText("a-server-with-a-name", substring = true).assertIsOn()
        hub.sessionList = listOf(s.copy(dialog = checklist(bravo = false)))
        rule.waitForIdle()
        rule.onNodeWithText("a-server-with-a-name", substring = true).assertIsOff().assertIsEnabled()
        rule.onNodeWithText("Enable selected").performClick()
        rule.waitForIdle()
        assertEquals("answerMenu(s-mcp, m-mcp, 3, false)", hub.calls.last())
    }

    @Test fun terminalAskCardOpensTheTerminal() {
        chat(DemoStation(), Samples.DEPLOY)
        rule.onNodeWithText(str(R.string.picker_view_tty)).performClick()
        assertEquals(listOf("terminal:${Samples.DEPLOY}"), spy.opened)
    }

    // ─── /btw, a side question ───

    @Test fun btwAsksAsideAndItsCardShows() {
        // A session of its own: side questions are kept app-wide (Asides), and would show in other tests' sheets.
        val btw = Samples.session("s-btw", "Side questions", com.prudnikweb.hypernova.data.ChatState.Resting, 2).copy(agentJob = "j-btw", agentRunning = true)
        val hub = DemoStation(sessions = listOf(btw)).apply { asideAnswer = "The flags lived in config.ts." }
        chat(hub, btw.ref)
        rule.onNode(hasSetTextAction()).performTextInput("/btw where were the flags?")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("askAside(s-btw, where were the flags?)"), hub.calls)
        rule.onNodeWithText("The flags lived in config.ts.", substring = true, useUnmergedTree = true).assertExists()
        rule.snap("chat_btw_aside")
    }

    // ─── The box's Enter key, as Settings has it ───

    @Test fun enterSendsWhenTheSettingIsSend() {
        val hub = DemoStation()
        chat(hub, Samples.ZETA)
        rule.onNode(hasSetTextAction()).performTextInput("ship it")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, ship it)"), hub.calls)
    }

    /** A long chat, and what a send puts at its end. */
    private fun longChat() = List(120) { Post.Reply("a$it", "Reply number $it") }

    private fun sendAndArrive(hub: DemoStation, chatItems: List<Post>) {
        box().performTextInput("carry on")
        box().performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, carry on)"), hub.calls.filter { it.startsWith("send(") })
        rule.runOnIdle { hub.transcriptMap = hub.transcriptMap + (Samples.ZETA to chatItems + Post.Mine("u-new", "carry on")) }
        settle()
    }

    /** The owner: "allow me to be able to send messages but it'll stay where I'm at". */
    @Test fun sendingWhileScrolledBackLeavesTheChatWhereItIs() {
        val items = longChat()
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to items))
        chat(hub, Samples.ZETA)
        // A finger, as only a drag or a scroll that went backward stops following.
        repeat(2) { rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Reply number", substring = true))).performTouchInput { swipeDown() } }
        settle()
        rule.onNodeWithText(str(R.string.leap_newest)).assertIsDisplayed()
        val first = rule.onAllNodes(hasText("Reply number", substring = true)).onFirst()
        val words = first.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }
        val top = first.getUnclippedBoundsInRoot().top
        sendAndArrive(hub, items)
        assertEquals(top, rule.onNodeWithText(words).getUnclippedBoundsInRoot().top)
        rule.onNodeWithText(str(R.string.leap_newest)).assertIsDisplayed()
    }

    @Test fun sendingAtTheEndKeepsFollowing() {
        val items = longChat()
        val hub = DemoStation(transcripts = mapOf(Samples.ZETA to items))
        chat(hub, Samples.ZETA)
        settle()
        sendAndArrive(hub, items)
        rule.onNodeWithText("carry on").assertIsDisplayed()
    }

    @Test fun enterIsANewLineWhenTheSettingIsNewLine() {
        EnterKeyPref.set(context, EnterKey.NewLine)
        val hub = DemoStation()
        chat(hub, Samples.ZETA)
        rule.onNode(hasSetTextAction()).performTextInput("ship it")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertTrue(hub.calls.none { it.startsWith("send(") })
    }

    // ─── An ended session, opened from History: read, and written in to resume ───

    private fun endedHub() = DemoStation(sessions = Samples.sessions().map { if (it.ref == Samples.MID) it.copy(stage = com.prudnikweb.hypernova.data.ChatStage.Over, agentJob = null, agentRunning = null) else it })

    @Test fun anEndedSessionSaysItIsntRunningAndWritingInItResumesIt() {
        val hub = endedHub()
        chat(hub, Samples.MID)
        rule.onNodeWithText(str(R.string.condition_concluded), substring = true, ignoreCase = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.prompt_hint_ended), useUnmergedTree = true).assertExists()
        rule.snap("chat_ended_reading")
        assertTrue("opening it starts nothing", hub.calls.none { it.startsWith("send(") })
        rule.onNode(hasSetTextAction()).performTextInput("carry on")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.MID}, carry on)"), hub.calls.filter { it.startsWith("send(") })
    }

    @Test fun aResumeRefusedBecauseItsFolderHasGoneSaysSoAndTheWordsGoBack() {
        val hub = endedHub()
        hub.sendAnswer = Result.failure(com.prudnikweb.hypernova.data.StationException("The folder it ran in is gone from the server."))
        chat(hub, Samples.MID)
        rule.onNode(hasSetTextAction()).performTextInput("carry on")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("The folder it ran in is gone from the server."), spy.toasts)
        rule.onNode(hasSetTextAction()).assert(hasText("carry on"))
    }

    // ─── The top bar, as Settings → Session top bar has it ───

    private fun strip() = rule.onNode(hasContentDescription(str(R.string.allowance_naming_sevenday), substring = true))

    private fun stripSaid(): String = strip().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString(" ")

    @Test fun topBarShowsTheDefaultItems() {
        chat(DemoStation(), Samples.ZETA)
        val said = stripSaid()
        assertTrue(said, said.contains(str(R.string.allowance_naming_fivehr)))
        assertTrue(said, said.contains(str(R.string.allowance_naming_sevenday)))
        assertFalse(said, said.contains(str(R.string.facts_llm_spoken, "Opus 5.5")))
        rule.snap("chat_top_bar_default")
    }

    /** Every part of the top bar on, at the owner's width (about 378dp): one line, and it scrolls sideways (owner, 2026-11-10). */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun topBarAtTheOwnersWidthWithEveryPart() {
        TopBarPref.set(TopBarChoice(TopBarChoice.DEFAULT.order, TopBarItem.entries.toSet()))
        chat(DemoStation(), Samples.ZETA)
        rule.snap("chat_top_bar_owner_width")
        // One line: the band is one line of keys and values tall (its 6dp above and below, a 36dp key's box at most),
        // and it scrolls sideways to its last part.
        val band = rule.onNode(hasClickLabel(str(R.string.session_sheet_open))).getBoundsInRoot()
        assertTrue("one line: $band", band.height < 64.dp)
        val sideways = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { it.config[androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange].maxValue().takeIf { m -> m > 0f } }
        assertTrue("the band scrolls sideways to its last part", sideways.isNotEmpty())
    }

    /** The attachment choices, open over the box, at the owner's width. */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun theAttachmentChoicesOpenOverTheBox() {
        chat(DemoStation(), Samples.ZETA)
        rule.onNode(hasContentDescription(str(R.string.enclose))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.enclose_images)).assertIsDisplayed()
        rule.snap("chat_attach_tray")
    }

    @Test fun topBarHidesFiveHoursWhenNotReported() {
        chat(DemoStation(usage = Samples.usage(fiveHourReported = false)), Samples.ZETA)
        val said = stripSaid()
        assertFalse(said, said.contains(str(R.string.allowance_naming_fivehr)))
        assertTrue(said, said.contains(str(R.string.allowance_naming_sevenday)))
        rule.snap("chat_top_bar_no_five")
    }

    @Test fun topBarFollowsTheChosenItemsAndOrder() {
        // The model on and first; the 5-hour window off.
        val choice = TopBarChoice.DEFAULT.set(TopBarItem.MODEL, true).set(TopBarItem.FIVE_HOUR, false).let { c ->
            (0 until c.order.indexOf(TopBarItem.MODEL)).fold(c) { acc, _ -> acc.move(TopBarItem.MODEL, -1) }
        }
        TopBarPref.set(choice)
        chat(DemoStation(), Samples.ZETA)
        // The Console status band (2026-11-10) says the state first ("IDLE."), then the parts in their order.
        val said = stripSaid().substringAfter(". ")
        assertTrue(said, said.startsWith(str(R.string.facts_llm_spoken, "Opus 5.5")))
        assertFalse(said, said.contains(str(R.string.allowance_naming_fivehr)))
        rule.snap("chat_top_bar_model_first")
    }

    @Test fun topBarWeekPaceSaysTheDayAndThePoints() {
        TopBarPref.set(TopBarChoice.DEFAULT.set(TopBarItem.WEEK_PACE, true))
        // Samples.usage: 18% used, three days left of the week, so 57% of it gone.
        chat(DemoStation(), Samples.ZETA)
        val said = stripSaid()
        assertTrue(said, said.contains("Day 4 of 7, 39 points under an even week."))
    }

    @Test fun topBarWeekPaceHidesWhenThePlanIsStale() {
        TopBarPref.set(TopBarChoice.DEFAULT.set(TopBarItem.WEEK_PACE, true))
        chat(DemoStation(usage = Samples.usage().copy(old = true)), Samples.ZETA)
        rule.onNode(hasContentDescription("Day ", substring = true)).assertDoesNotExist()
    }

    @Test fun topBarGitSaysTheBranchWorktreeAndLines() {
        gitOn()
        chat(DemoStation(), Samples.ZETA)
        val said = stripSaid()
        assertTrue(said, said.contains(str(R.string.session_sheet_branch_said, "main")))
        assertTrue(said, said.contains("In worktree topbar-items."))
        assertTrue(said, said.contains("120 lines added and 30 removed."))
    }

    @Test fun topBarGitLeavesOutLinesThatDidNotChange() {
        gitOn()
        gitAnswer = gitAnswer.map { it.copy(files = emptyList(), linesAdded = 0, linesRemoved = 0, worktree = null) }
        chat(DemoStation(), Samples.ZETA)
        val said = stripSaid()
        assertTrue(said, said.contains(str(R.string.session_sheet_branch_said, "main")))
        assertFalse(said, said.contains("added"))
        assertFalse(said, said.contains("worktree"))
    }

    @Test fun topBarGitNeverAsksWhileOff() {
        val hub = DemoStation()
        chat(hub, Samples.ZETA)
        hub.turn(ChatState.Busy)
        settle()
        hub.turn(ChatState.Resting)
        settle()
        assertEquals(0, gitAsks)
        // Turning it on in an open chat asks once, at once.
        gitOn()
        rule.waitForIdle()
        assertEquals(1, gitAsks)
    }

    @Test fun topBarGitAsksAtTheChatOpeningAndATurnsEndNotItsStart() {
        gitOn()
        val hub = DemoStation()
        chat(hub, Samples.ZETA)
        assertEquals("the chat opened", 1, gitAsks)
        hub.turn(ChatState.Busy)
        settle()
        assertEquals("a turn starting says nothing new", 1, gitAsks)
        hub.turn(ChatState.Resting)
        settle()
        assertEquals("the turn ended", 2, gitAsks)
    }

    @Test fun topBarGitAsksAfterAnEditInATurnAtMostOnceAMinute() {
        gitOn()
        val hub = DemoStation()
        chat(hub, Samples.ZETA)
        hub.turn(ChatState.Busy)
        settle()
        val before = hub.transcriptMap[Samples.ZETA].orEmpty()
        hub.transcriptMap = hub.transcriptMap + (Samples.ZETA to before + Post.Patch("edit", "parser.ts", 3, 1, emptyList()))
        settle()
        assertEquals("the last ask was just now", 1, gitAsks)
        settle(60_000)
        assertEquals("a minute on", 2, gitAsks)
    }

    @Test fun topBarGitDrawsNothingOutsideARepository() {
        gitOn()
        gitAnswer = gitAnswer.map { it.copy(inRepository = false) }
        chat(DemoStation(), Samples.ZETA)
        assertEquals(1, gitAsks)
        val said = stripSaid()
        assertFalse(said, said.contains(str(R.string.session_sheet_branch_said, "main")))
    }

    @Test fun topBarGitDrawsNothingWhenTheRouteFails() {
        gitOn()
        gitAnswer = Result.failure(IllegalStateException("no answer"))
        chat(DemoStation(), Samples.ZETA)
        assertEquals(1, gitAsks)
        val said = stripSaid()
        assertFalse(said, said.contains(str(R.string.session_sheet_branch_said, "main")))
        assertFalse(said, said.contains("no answer"))
    }

    /** The three items alone, so a picture holds them all; the session runs Fable, whose week ends in [resetIn] ms. */
    private fun threeItems(resetIn: Long): DemoStation {
        TopBarPref.set(
            TopBarChoice(TopBarChoice.DEFAULT.order, setOf(TopBarItem.WEEK_PACE, TopBarItem.GIT, TopBarItem.MODEL_WEEK)),
        )
        val fable = listOf(LlmWeek("Fable", 0.41f, Samples.NOW + resetIn))
        return DemoStation(usage = Samples.usage().copy(perLlm = fable)).also { hub ->
            hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(llm = "claude-fable-5-1") else it }
        }
    }

    private fun threeSaid() = rule.onNode(hasContentDescription("Day ", substring = true)).fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString(" ")

    @Config(qualifiers = "w816dp-h392dp-land-hdpi")
    @Test fun topBarAllThreeNewItemsTogether() {
        // A reset under a day off reads as a countdown, the same on every run; a wide screen fits all three.
        chat(threeItems(5 * 3_600_000L + 30_000), Samples.ZETA)
        val said = threeSaid()
        assertTrue(said, said.contains("Day 4 of 7, 39 points under an even week."))
        assertTrue(said, said.contains(str(R.string.session_sheet_branch_said, "main")))
        assertTrue(said, said.contains(str(R.string.allowance_naming_llm, "Fable") + " 41% used, resets in"))
        rule.snap("chat_top_bar_three_items")
    }

    @Test fun topBarModelWeekSaysItsResetsDayWhenItsFarOff() {
        chat(threeItems(3 * 24 * 3_600_000L), Samples.ZETA)
        val said = threeSaid()
        assertTrue(said, said.contains(str(R.string.allowance_naming_llm, "Fable") + " 41% used, resets on "))
    }

    @Test fun topBarModelWeekHidesForAModelWithoutOne() {
        val hub = threeItems(5 * 3_600_000L)
        hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(llm = "claude-opus-5-5") else it }
        chat(hub, Samples.ZETA)
        val said = threeSaid()
        assertFalse(said, said.contains("week 41%"))
    }

    @Test fun topBarGitCutsALongBranchNameShortOnScreenButSaysItWhole() {
        val long = "feature/a-rather-long-branch-name-for-a-small-bar"
        gitAnswer = gitAnswer.map { it.copy(branch = long) }
        chat(threeItems(5 * 3_600_000L + 30_000), Samples.ZETA)
        val said = threeSaid()
        assertTrue(said, said.contains(str(R.string.session_sheet_branch_said, long)))
        rule.snap("chat_top_bar_long_branch")
    }

    @Test fun topBarOpensTheSessionSheet() {
        chat(DemoStation(), Samples.ZETA)
        strip().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.session_sheet_tab_overview)).assertExists()
    }

    @Test fun backLeaves() {
        chat(DemoStation(), Samples.ZETA)
        rule.onNode(hasContentDescription(str(R.string.go_previous))).performClick()
        assertEquals(1, backs)
    }

    // ─── The status bar's room: the prompt box always has it ───

    private companion object {
        const val BUSY = "s-busy"
    }

    private val manyTodos = List(11) { Task("t$it", "To-do $it of the turn's list", null, if (it < 10) TaskStatus.Finished else TaskStatus.Ongoing) }

    // Started "later" than now, so their clocks stay at 0s and the pictures hold still.
    private fun barAgent(n: Int) = WorkerRecord(
        "a$n", BUSY, null, null, null, null, "Survey part $n", "Explore", null, true, "in_flight", "Read: src/part$n.kt",
        Samples.NOW + 3_600_000, null, Samples.NOW, null, null, null,
    )

    /** A long turn: a long chat, six agents at work and eleven to-dos. */
    private fun busyHub(): FeatureHub {
        val s = Samples.session(BUSY, "Long turn", ChatState.Busy, 0, activity = "Bash: npm test")
        val talk = (1..12).flatMap { listOf(Post.Mine("u$it", "Question number $it"), Post.Reply("r$it", "Answer number $it")) }
        return FeatureHub(DemoStation(sessions = listOf(s), approvals = emptyMap(), transcripts = mapOf(BUSY to talk)))
            .apply { board = WorkerBoard((1..6).map(::barAgent).associateBy { it.ref }, emptyMap()) }
    }

    private lateinit var rootView: View

    /** The busy chat, its status bar opened; [fontScale] as the phone's font size. */
    private fun openedPanel(fontScale: Float = 1f) {
        val hub = busyHub()
        rule.setContent {
            rootView = LocalView.current
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    ChatScreen(hub, BUSY, onBack = {}, usageOf = { _, _ -> usage }, todosOf = { Result.success(manyTodos) })
                }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasClickLabel(str(R.string.status_expand_main))).performClick()
        rule.waitForIdle()
    }

    /**
     * Scrolled back in a busy chat, Jump to latest sits above the working panel, not between it and the box (owner, 2026-11-10:
     * "jump to latest should be above the menu not in the middle"): the messages, Jump to latest, the panel, the box.
     */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun jumpToLatestSitsAboveTheWorkingPanel() {
        val hub = busyHub()
        rule.setContent { Harness(spy) { ChatScreen(hub, BUSY, onBack = {}, usageOf = { _, _ -> usage }, todosOf = { Result.success(manyTodos) }) } }
        rule.waitForIdle()
        repeat(2) { rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("Answer number", substring = true))).performTouchInput { swipeDown() } }
        settle()
        snapPanel("chat_jump_above_panel")
        val jump = rule.onNodeWithText(str(R.string.leap_newest)).assertIsDisplayed().getBoundsInRoot()
        val panel = rule.onNode(hasClickLabel(str(R.string.status_expand_main))).getBoundsInRoot()
        assertTrue("Jump to latest ($jump) above the panel ($panel)", jump.bottom <= panel.top)
    }

    /**
     * The keyboard, [height] of it from the window's bottom, as the system would report it to the window; with a
     * navigation bar of [navBar] under it, as a real phone has (the keyboard's inset then covers the bar's).
     */
    private fun keyboard(height: Dp, navBar: Dp = 0.dp) {
        rule.runOnUiThread {
            val d = rootView.resources.displayMetrics.density
            val px = (height.value * d).toInt()
            val navPx = (navBar.value * d).toInt()
            val ime = WindowInsetsCompat.Type.ime()
            val nav = WindowInsetsCompat.Type.navigationBars()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, px)).setVisible(ime, true)
                .setInsets(nav, Insets.of(0, 0, 0, navPx)).setVisible(nav, navPx > 0).build()
            rootView.dispatchApplyWindowInsets(insets.toWindowInsets())
        }
        rule.waitForIdle()
    }

    /**
     * A picture with the bar's clock in it, which reads the real time (0:00 or 0:01, by how slow the
     * machine is): allowed that much of a difference, a digit's pixels, and no more.
     */
    private fun snapPanel(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(
            "src/test/snapshots/$name.png",
            roborazziOptions = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(resultValidator = ThresholdValidator(0.001f))),
        )
    }

    private fun box() = rule.onNode(hasSetTextAction())
    private fun panelToggle() = rule.onNode(hasClickLabel(str(R.string.status_fold_main)))
    private fun panelList() = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("npm test", substring = true) or hasContentDescription("Explore", substring = true) or hasContentDescription("To-do", substring = true)))

    /** The box is whole, inside the window and above the keyboard, and the bar ends above it. */
    private fun assertBoxHasRoom(keyboard: Dp = 0.dp) {
        val window = rule.onRoot().getBoundsInRoot()
        val b = box().getUnclippedBoundsInRoot()
        assertTrue("the box's top ${b.top} is on screen", b.top >= 0.dp)
        assertTrue("the box's bottom ${b.bottom} is above the keyboard at ${window.bottom - keyboard}", b.bottom <= window.bottom - keyboard)
        // A line of the Console box's 13sp monospaced words is about 17dp (2026-11-10; the old 15sp sans words' was over 20).
        assertTrue("the box is at least a line tall (${b.height})", b.height >= 16.dp)
        rule.onAllNodes(hasClickLabel(str(R.string.status_fold_main))).fetchSemanticsNodes().forEach {
            val barBottom = with(rule.density) { it.boundsInRoot.bottom.toDp() }
            assertTrue("the bar's row ends at $barBottom, above the box at ${b.top}", barBottom <= b.top)
        }
    }

    /** The list stops above the bar's progress line: 8dp clear, the 3dp line, 10dp and the 10dp between the card and the box's stack. */
    private fun assertListClearsTheLine() {
        val listBottom = panelList().getUnclippedBoundsInRoot().bottom
        assertTrue("the list ends at $listBottom, with the line under it, above the box", listBottom + 31.dp <= box().getUnclippedBoundsInRoot().top)
    }

    @Test fun anOpenPanelTakesItsShareOfTheRoomAndScrollsToItsLastRow() {
        openedPanel()
        assertBoxHasRoom()
        val headerBottom = rule.onNodeWithText("Long turn").getUnclippedBoundsInRoot().bottom
        val boxTop = box().getUnclippedBoundsInRoot().top
        val panelTop = panelToggle().getUnclippedBoundsInRoot().top
        assertTrue("its share of the room or less, with chat above it: the panel starts at $panelTop, between $headerBottom and $boxTop", panelTop - headerBottom >= (boxTop - headerBottom) * 0.4f)
        assertListClearsTheLine()
        snapPanel("chat_status_panel_open")
        // The last to-do is reachable, whole, and stops short of the line.
        panelList().performScrollToNode(hasText("To-do 10", substring = true))
        rule.waitForIdle()
        val last = rule.onNodeWithText("To-do 10", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the last to-do ends at ${last.bottom}, in the list", last.bottom <= panelList().getUnclippedBoundsInRoot().bottom)
        assertListClearsTheLine()
        snapPanel("chat_status_panel_end")
    }

    /** On a phone with a navigation bar the box still sits above the keyboard (owner, 2026-11-23: "can't see input when keyboard is up"). */
    @Test fun theKeyboardOverANavigationBarStillLeavesTheBoxAboveIt() {
        openedPanel()
        keyboard(320.dp, navBar = 48.dp)
        assertBoxHasRoom(320.dp)
        assertListClearsTheLine()
        keyboard(0.dp, navBar = 48.dp)
        assertBoxHasRoom(48.dp)
    }

    @Test fun theKeyboardLeavesTheBoxAndSomeOfTheChat() {
        openedPanel()
        keyboard(320.dp)
        assertBoxHasRoom(320.dp)
        assertListClearsTheLine()
        val headerBottom = rule.onNodeWithText("Long turn").getUnclippedBoundsInRoot().bottom
        val boxTop = box().getUnclippedBoundsInRoot().top
        val panelTop = panelToggle().getUnclippedBoundsInRoot().top
        assertTrue("some chat: the panel starts at $panelTop, between $headerBottom and $boxTop", panelTop - headerBottom >= (boxTop - headerBottom) * 0.4f)
        snapPanel("chat_status_panel_keyboard")
        // Its row still folds and opens it.
        panelToggle().performClick()
        rule.waitForIdle()
        panelList().assertDoesNotExist()
        rule.onNode(hasClickLabel(str(R.string.status_expand_main))).performClick()
        rule.waitForIdle()
        panelList().assertExists()
        assertBoxHasRoom(320.dp)
    }

    @Config(qualifiers = "+h560dp")
    @Test fun aShortPhoneWithTheKeyboardKeepsTheBox() {
        openedPanel()
        keyboard(260.dp)
        assertBoxHasRoom(260.dp)
        snapPanel("chat_status_panel_short")
    }

    @Test fun aLargeFontKeepsTheBox() {
        openedPanel(fontScale = 1.3f)
        keyboard(320.dp)
        assertBoxHasRoom(320.dp)
        assertListClearsTheLine()
    }

    @Config(qualifiers = "w816dp-h392dp-land-hdpi")
    @Test fun landscapeWithTheKeyboardKeepsTheBox() {
        openedPanel()
        keyboard(190.dp)
        assertBoxHasRoom(190.dp)
        snapPanel("chat_status_panel_landscape")
    }

    /** Eight lines (the box shows six) and a file in its strip. */
    private fun growTheBox() {
        EncloseDrafts.put(BUSY, DraftDocument(EncloseDrafts.freshId(), "shot.png", picture = true).apply { broke = "no" })
        box().performTextInput((1..8).joinToString("\n") { "Line $it" })
        rule.waitForIdle()
    }

    @Test fun aGrownBoxWinsOverThePanel() {
        openedPanel()
        keyboard(320.dp)
        val oneLine = box().getUnclippedBoundsInRoot().height
        growTheBox()
        assertBoxHasRoom(320.dp)
        val grown = box().getUnclippedBoundsInRoot().height
        assertTrue("six lines' height, not cut for the panel: $oneLine became $grown", grown >= oneLine * 5.5f)
        snapPanel("chat_status_panel_box_grown")
    }

    @Config(qualifiers = "+h560dp")
    @Test fun aGrownBoxOnAShortPhoneStaysOnScreen() {
        openedPanel()
        keyboard(260.dp)
        growTheBox()
        assertBoxHasRoom(260.dp)
    }

    @Config(qualifiers = "w816dp-h392dp-land-hdpi")
    @Test fun aGrownBoxInLandscapeStaysOnScreen() {
        openedPanel(fontScale = 1.3f)
        keyboard(190.dp)
        growTheBox()
        assertBoxHasRoom(190.dp)
    }
}
