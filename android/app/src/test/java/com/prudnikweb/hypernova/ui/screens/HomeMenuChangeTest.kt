@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.LlmChange
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.SwitchAsked
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Mode, Model and Effort in a Home card's long-press menu (owner, 2026-11-13, option 1; docs/DECISIONS.md, "Mode, model and
 * effort from a Home card's menu"): each with the session's value, each opening the session sheet's own picker and calling
 * the same hub method, Claude Code's "Switch?" asked as in the sheet, dimmed with the sheet's reason where it can't change,
 * and acting on the card's own server with All servers. At the owner's width (about 378dp) and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class HomeMenuChangeTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        // The mic's first tip shows once per install: off, so the pictures don't depend on which test ran first.
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    /** The model, effort and Codex calls a [DemoStation] doesn't make, recorded in its calls; Claude Code asks first when [asks]. */
    private class MenuHub(val base: DemoStation) : Station by base {
        var asks = false
        override suspend fun changeLlm(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<LlmChange> {
            base.calls += "setModel($sessionId, $model${if (confirmSwitch) ", confirmed" else ""})"
            if (asks && !confirmSwitch) return Result.failure(SwitchAsked("Claude Code asked", "Switch model?", MODEL_ASKED))
            return Result.success(LlmChange(model, fromNextRound = false))
        }
        override suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean): Result<Boolean> {
            base.calls += "setEffort($sessionId, $effort${if (confirmSwitch) ", confirmed" else ""})"
            if (asks && !confirmSwitch) return Result.failure(SwitchAsked("Claude Code asked", "Change effort level?", EFFORT_ASKED))
            return Result.success(false)
        }
        override suspend fun codexLlms(fresh: Boolean): Result<List<CodexLlm>> = Result.success(
            listOf(
                CodexLlm("gpt-5.5-codex", "GPT-5.5 Codex", "For code", listOf("low", "medium", "high"), "medium", isUsual = true),
                CodexLlm("gpt-5.5-mini", "GPT-5.5 mini", "Quicker and cheaper", listOf("low", "medium"), "low", isUsual = false),
            ),
        )
        override suspend fun changeCodexLlm(sessionId: String, model: String?, effort: String?): Result<LlmChange> {
            base.calls += "setCodexModel($sessionId, $model, $effort)"
            return Result.success(LlmChange(model, fromNextRound = false))
        }
    }

    private companion object {
        const val SMALL = 0.85f
        const val TDD = "s-tdd"
        const val CODEX = "s-codex"
        val MODEL_ASKED = listOf("This conversation is cached for the current model. Switching means the full history gets re-read.")
        val EFFORT_ASKED = listOf("Your next response will be slower and use more tokens", "This conversation is cached for the current effort level. Switching to low means the full history gets re-read.")
    }

    /** As the owner's screenshot: "tdd" in a shared terminal Hypernova holds, Opus 5.5, asking first, at high. */
    private fun tdd() = Samples.session(TDD, "tdd", ChatState.Idle, 2, project = "tdd").copy(effort = "high", tty = TtyLine("t-tdd", computerCols = 0, handsetCols = 0))

    private fun codex() = Samples.session(CODEX, "Lint the parser", ChatState.Idle, 3, project = "tdd", mode = "workspace-write")
        .copy(engine = "codex", llm = "gpt-5.5-codex", tty = TtyLine("t-codex", computerCols = 0, handsetCols = 0))

    private fun home(hub: Station, everywhere: Everywhere? = null) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    HomeScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {}, everywhere = everywhere)
                }
            }
        }
        rule.waitForIdle()
    }

    private fun longPress(name: String) {
        rule.onNode(hasText(name)).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    private fun row(title: Int) = rule.onNode(hasText(str(title)) and tappable())
    /** A row, enabled or not (a dimmed one keeps its click, refused, and says it's disabled). */
    private fun tappable() = androidx.compose.ui.test.hasClickAction()

    private fun tap(title: Int) {
        row(title).performClick()
        rule.waitForIdle()
    }

    private fun menuHub(vararg sessions: Session): Pair<DemoStation, MenuHub> {
        val base = DemoStation(sessions = sessions.toList(), approvals = emptyMap())
        return base to MenuHub(base)
    }

    // ─── The rows and their values ───

    @Test fun aClaudeSessionsMenuHasModeModelAndEffortWithTheirValuesBetweenRenameAndMcp() {
        val (_, hub) = menuHub(tdd())
        home(hub)
        longPress("tdd")
        row(R.string.session_menu_mode).assert(hasText(str(R.string.mode_label_default))).assertIsEnabled()
        row(R.string.model).assert(hasText("Opus 5.5")).assertIsEnabled()
        row(R.string.effort).assert(hasText(str(R.string.cx_effort_high))).assertIsEnabled()
        // Between Rename and MCP servers, as the owner asked.
        val top = { t: Int -> rule.onNode(hasText(str(t)) and tappable()).fetchSemanticsNode().boundsInRoot.top }
        val order = listOf(R.string.session_rename, R.string.session_menu_mode, R.string.model, R.string.effort, R.string.as_mcp).map(top)
        assertEquals(order.sorted(), order)
        rule.snap("home_menu_change_claude")
    }

    @Test fun aCodexSessionsMenuHasItsModeAndModelAndNoEffortAsTheSheet() {
        val (_, hub) = menuHub(codex())
        home(hub)
        longPress("Lint the parser")
        row(R.string.session_menu_mode).assert(hasText(str(R.string.cx_mode_label_can_edit))).assertIsEnabled()
        row(R.string.model).assertIsEnabled()
        // Codex's effort goes with its model, as in the session sheet.
        rule.onNode(hasText(str(R.string.effort)) and tappable()).assertDoesNotExist()
        rule.snap("home_menu_change_codex")
    }

    @Test fun anotherProvidersSessionHasNoEffortAsTheSheet() {
        val (_, hub) = menuHub(tdd().copy(backendRef = "openrouter"))
        home(hub)
        longPress("tdd")
        row(R.string.model).assertIsEnabled()
        rule.onNode(hasText(str(R.string.effort)) and tappable()).assertDoesNotExist()
    }

    // ─── Where they can't change ───

    @Test fun anEndedSessionsRowsAreDimmedWithTheSheetsReason() {
        // An ended session on Home is one a restart of the server cut short; the others are in History, with no menu.
        val (base, hub) = menuHub(tdd().copy(stage = ChatStage.Ended, closedBy = com.prudnikweb.hypernova.data.COMPUTER_RESTART))
        home(hub)
        longPress("tdd")
        row(R.string.session_menu_mode).assertIsNotEnabled()
        row(R.string.model).assertIsNotEnabled()
        row(R.string.effort).assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.session_sheet_mode_ended)).assertExists()
        row(R.string.model).performClick()
        rule.waitForIdle()
        assertTrue(base.calls.isEmpty())
    }

    @Test fun aTerminalItOnlyWatchesIsDimmedWithTheSheetsReason() {
        val (_, hub) = menuHub(tdd().copy(tty = null, startedIn = "tty"))
        home(hub)
        longPress("tdd")
        row(R.string.session_menu_mode).assertIsNotEnabled()
        row(R.string.model).assertIsNotEnabled()
        row(R.string.effort).assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.session_sheet_mode_watched)).assertExists()
    }

    @Test fun aServerThatCantBeReachedHasNoMenuAtAll() {
        // With All servers, an offline computer's cards only open, as the menu's other actions already are.
        val z2 = DemoStation(sessions = listOf(Samples.session("s-z2", "On z2", ChatState.Idle, 1)), approvals = emptyMap())
        val mini = DemoStation(sessions = listOf(tdd()), approvals = emptyMap(), link = com.prudnikweb.hypernova.data.Reach(ReachState.Offline))
        home(z2, everywhere(z2, mini, miniOnline = false))
        rule.onNode(hasText("tdd")).assert(androidx.compose.ui.test.SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        rule.onNode(hasText(str(R.string.session_menu_mode)) and tappable()).assertDoesNotExist()
    }

    // ─── Each opens the sheet's picker and calls what the sheet calls ───

    @Test fun modeOpensTheSheetsPickerAndSetsTheMode() {
        val (base, hub) = menuHub(tdd())
        home(hub)
        longPress("tdd")
        tap(R.string.session_menu_mode)
        rule.onNodeWithText(str(R.string.mode)).assertExists()
        rule.onNodeWithText(str(R.string.mode_accept), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode($TDD, acceptEdits)"), base.calls)
        // Done, with nothing more to say: the sheet goes.
        rule.onNodeWithText(str(R.string.mode_accept), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun bypassFromTheMenuKeepsItsThinkTwiceCard() {
        val (base, hub) = menuHub(tdd())
        home(hub)
        longPress("tdd")
        tap(R.string.session_menu_mode)
        rule.onNodeWithText(str(R.string.mode_bypass), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.think_keep)).performClick()
        rule.waitForIdle()
        assertTrue("Keep asking changes nothing", base.calls.isEmpty())
        rule.onNodeWithText(str(R.string.mode_bypass), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.think_use_bypass)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode($TDD, bypassPermissions)"), base.calls)
    }

    @Test fun aRefusedModeChangeIsSaidInTheSheetInTheServersWords() {
        val base = DemoStation(sessions = listOf(tdd()), approvals = emptyMap())
        val hub = object : Station by base {
            override suspend fun changeMode(sessionId: String, mode: String): Result<Boolean> =
                Result.failure(com.prudnikweb.hypernova.data.StationException("Claude is showing something in the terminal"))
        }
        home(hub)
        longPress("tdd")
        tap(R.string.session_menu_mode)
        rule.onNodeWithText(str(R.string.mode_accept), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        // Under the picker, which stays: not a toast behind the sheet.
        rule.onNodeWithText("Claude is showing something in the terminal").assertExists()
        rule.onNodeWithText(str(R.string.mode_accept), useUnmergedTree = true).assertExists()
    }

    @Test fun modelOpensTheSheetsPickerAndSwitchesTheModel() {
        val (base, hub) = menuHub(tdd())
        home(hub)
        longPress("tdd")
        tap(R.string.model)
        rule.snap("home_menu_model_picker")
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel($TDD, sonnet)"), base.calls)
    }

    @Test fun whenClaudeCodeAsksBeforeSwitchingTheMenusPickerShowsItsWordsAndSwitchConfirms() {
        val (base, hub) = menuHub(tdd())
        hub.asks = true
        home(hub)
        longPress("tdd")
        tap(R.string.model)
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Switch model?").assertExists()
        for (p in MODEL_ASKED) rule.onNodeWithText(p).assertExists()
        rule.onNodeWithText(str(R.string.model_switch_ok)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel($TDD, sonnet)", "setModel($TDD, sonnet, confirmed)"), base.calls)
        rule.onNodeWithText("Switch model?").assertDoesNotExist()
        // The menu has gone with it: Home again.
        rule.onNode(hasText(str(R.string.session_menu_mode)) and tappable()).assertDoesNotExist()
    }

    @Test fun effortOpensTheSheetsPickerAndItsQuestionAsTheSheetDoes() {
        val (base, hub) = menuHub(tdd())
        hub.asks = true
        home(hub)
        longPress("tdd")
        tap(R.string.effort)
        rule.onAllNodes(hasContentDescription("Low. ", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Change effort level?").assertExists()
        for (p in EFFORT_ASKED) rule.onNodeWithText(p).assertExists()
        rule.onNodeWithText(str(R.string.model_switch_ok)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setEffort($TDD, low)", "setEffort($TDD, low, confirmed)"), base.calls)
        rule.onNodeWithText("Change effort level?").assertDoesNotExist()
    }

    @Test fun codexsModeIsItsOwnTwoAndItsModelPickerIsCodexs() {
        val (base, hub) = menuHub(codex())
        home(hub)
        longPress("Lint the parser")
        tap(R.string.session_menu_mode)
        rule.onNodeWithText(str(R.string.mode_bypass), useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.cx_mode_read_only), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode($CODEX, read-only)"), base.calls)

        longPress("Lint the parser")
        tap(R.string.model)
        rule.onNodeWithText(str(R.string.cx_models_line)).assertExists()
        rule.onNode(hasContentDescription("GPT-5.5 mini", substring = true)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.cx_done)).performClick()
        rule.waitForIdle()
        assertEquals("setCodexModel($CODEX, gpt-5.5-mini, null)", base.calls.last())
    }

    // ─── All servers ───

    private fun everywhere(z2: Station, mini: Station, miniOnline: Boolean = true) = Everywhere(
        listOf(
            ServerStatus("z2", "z2", ReachState.Connected, needsYou = 0, active = true) to z2,
            ServerStatus("mini", "mini", if (miniOnline) ReachState.Connected else ReachState.Offline, needsYou = 0, active = false) to mini,
        ),
        pickedName = "z2",
        onOpen = { _, _ -> },
        onNewSession = {},
    )

    @Config(qualifiers = "w378dp-h1400dp")
    @Test fun withAllServersTheRowsActOnTheCardsOwnServer() {
        val z2 = DemoStation(sessions = listOf(Samples.session("s-z2", "On z2", ChatState.Idle, 1)), approvals = emptyMap())
        val miniBase = DemoStation(sessions = listOf(tdd()), approvals = emptyMap())
        val mini = MenuHub(miniBase)
        home(z2, everywhere(z2, mini))
        longPress("tdd")
        tap(R.string.session_menu_mode)
        rule.onNodeWithText(str(R.string.mode_plan), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        longPress("tdd")
        tap(R.string.model)
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        longPress("tdd")
        tap(R.string.effort)
        rule.onAllNodes(hasContentDescription("Low. ", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode($TDD, plan)", "setModel($TDD, sonnet)", "setEffort($TDD, low)"), miniBase.calls)
        assertTrue("nothing on the computer picked", z2.calls.isEmpty())
    }
}
