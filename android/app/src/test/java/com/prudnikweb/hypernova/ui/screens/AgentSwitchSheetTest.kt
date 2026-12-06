package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.MoveDryRun
import com.prudnikweb.hypernova.data.MoveRefused
import com.prudnikweb.hypernova.ui.session.EngineMoveSheet
import com.prudnikweb.hypernova.ui.session.CodexLlmPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Switching agents (ui/session/AgentSwitchSheet.kt): the preview asked for as the sheet opens and
 * again for Entire and None, the Switch with how the other agent starts, a session at work stopped
 * first, and the Mac's refusals; and a Codex session's model picker.
 */
@RunWith(RobolectricTestRunner::class)
class AgentSwitchSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val switched = mutableListOf<String>()
    private var dismissed = 0

    @Before fun setUp() = resetPrefs()

    private fun sheet(hub: FeatureHub, sessionId: String = Samples.MID, to: String = EngineKind.CODEX) {
        rule.setContent {
            Harness(spy) {
                val s = hub.chat(sessionId)!!
                EngineMoveSheet(hub, s, to, onSwitched = { switched += it }, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
    }

    private fun switchPill() = rule.onAllNodesWithText(str(R.string.engine_move)).onFirst()

    @Test fun theRecentPartIsReadAsItOpensAndSwitchSendsItWithCodexsDefaults() {
        val hub = FeatureHub()
        sheet(hub)
        assertEquals(listOf("switchPreview(${Samples.MID}, codex, latest)"), hub.calls)
        rule.onNode(hasText("User: fix the parser\nClaude: Trimmed its input.")).assertExists()
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.engine_messages, 2, 2)).assertExists()
        rule.snap("switch_to_codex")
        switchPill().performClick()
        rule.waitForIdle()
        assertEquals("switchAgent(${Samples.MID}, codex, 47, null, null, read-only)", hub.calls.last())
        assertEquals(listOf("s-new"), switched)
    }

    @Test fun entireAndNoneAreAskedForAgain() {
        val hub = FeatureHub()
        sheet(hub)
        rule.onNodeWithText(str(R.string.engine_bring_all)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.engine_bring_none)).performClick()
        rule.waitForIdle()
        assertEquals(
            listOf("switchPreview(${Samples.MID}, codex, latest)", "switchPreview(${Samples.MID}, codex, whole)", "switchPreview(${Samples.MID}, codex, nothing)"),
            hub.calls,
        )
    }

    @Test fun moreThanTheMacTakesIsSaidAndSwitchWaits() {
        val hub = FeatureHub()
        hub.previews = { Result.success(MoveDryRun("x".repeat(2_048), 40, 2_048, 1_024)) }
        sheet(hub)
        rule.onNodeWithText(str(R.string.engine_too_lengthy, "1.0 KB")).assertExists()
        switchPill().assertIsNotEnabled()
    }

    @Test fun aRefusalIsSaidUnderTheFieldAndOneThatWentOnOpensThatSession() {
        val hub = FeatureHub()
        hub.switchAnswer = Result.failure(MoveRefused("That’s more than 96 KB.", "window_overflow", byteCap = 98_304))
        sheet(hub)
        switchPill().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.engine_too_lengthy, "96 KB")).assertExists()
        assertTrue(switched.isEmpty())

        hub.switchAnswer = Result.failure(MoveRefused("It went on already.", "moved_on", toward = "s-there"))
        switchPill().performClick()
        rule.waitForIdle()
        assertEquals(listOf("s-there"), switched)
    }

    @Test fun aSessionAtWorkIsStoppedFirstThenSwitched() {
        val hub = FeatureHub()
        sheet(hub, sessionId = Samples.PARSER)
        rule.onNodeWithText(str(R.string.engine_halt_first, str(R.string.anthropic_agent)), substring = true).assertExists()
        rule.onAllNodesWithText(str(R.string.engine_halt_and_move)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals("interrupt(${Samples.PARSER})", hub.calls.last())
        assertTrue("not before it has stopped", hub.calls.none { it.startsWith("switchAgent") })
        // It rests (the live link says so): the switch goes.
        hub.base.sessionList = hub.base.sessionList.map { if (it.ref == Samples.PARSER) it.copy(condition = ChatState.Resting, stage = com.prudnikweb.hypernova.data.ChatStage.from(ChatState.Resting), turnStartedAt = 0L) else it }
        rule.waitForIdle()
        rule.waitUntil(3_000) { switched.isNotEmpty() }
        assertTrue(hub.calls.last().startsWith("switchAgent(${Samples.PARSER}, codex"))
    }

    @Test fun aCodexSessionGoesToClaudeWithClaudesMode() {
        val hub = FeatureHub()
        hub.base.sessionList = hub.base.sessionList.map { if (it.ref == Samples.MID) it.copy(engine = EngineKind.CODEX, permissionLevel = EngineKind.READ_ONLY, llm = "gpt-test") else it }
        sheet(hub, to = EngineKind.CLAUDE)
        assertEquals("switchPreview(${Samples.MID}, claude, latest)", hub.calls.single())
        switchPill().performClick()
        rule.waitForIdle()
        assertEquals("switchAgent(${Samples.MID}, claude, 47, null, null, default)", hub.calls.last())
    }

    @Test fun aSwitchToClaudeTakesBypassWithItsThinkTwiceCardAndNothingElse() {
        val hub = FeatureHub()
        hub.base.sessionList = hub.base.sessionList.map { if (it.ref == Samples.MID) it.copy(engine = EngineKind.CODEX, permissionLevel = EngineKind.READ_ONLY, llm = "gpt-test") else it }
        sheet(hub, to = EngineKind.CLAUDE)
        rule.onNode(androidx.compose.ui.test.hasContentDescription(str(R.string.starter_level_spoken, str(R.string.level_caption_standard)), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription(str(R.string.level_heading_bypass) + ".", substring = true)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.caution_employ_bypass)).performClick()
        rule.waitForIdle()
        switchPill().performClick()
        rule.waitForIdle()
        assertEquals("switchAgent(${Samples.MID}, claude, 47, null, null, bypassPermissions)", hub.calls.last())
    }

    /** The other agent starts as the New session sheet would: this server's value for it. */
    @Test fun aSwitchStartsOnThisServersValueForTheOtherAgent() {
        val hub = FeatureHub()
        hub.codexState = hub.codexState!!.copy(startMode = EngineKind.WORKSPACE_WRITE)
        sheet(hub)
        switchPill().performClick()
        rule.waitForIdle()
        assertEquals("switchAgent(${Samples.MID}, codex, 47, null, null, workspace-write)", hub.calls.last())
    }

    @Test fun aCodexSessionsModelPickerSwitchesItsModelAndEffort() {
        val hub = FeatureHub()
        hub.base.sessionList = hub.base.sessionList.map { if (it.ref == Samples.MID) it.copy(engine = EngineKind.CODEX, permissionLevel = EngineKind.READ_ONLY, llm = "gpt-test") else it }
        rule.setContent { Harness(spy) { CodexLlmPicker(hub, hub.chat(Samples.MID)!!, onDismiss = { dismissed++ }) } }
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.starter_line_spoken, "GPT-Other"))).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.engine_complete)).onFirst().performClick()
        rule.waitForIdle()
        // Its one effort, so none is chosen: the model's own.
        assertEquals("setCodexModel(${Samples.MID}, gpt-other, null)", hub.calls.last())
        assertEquals(1, dismissed)
    }
}
