@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.BlockedCall
import com.prudnikweb.hypernova.data.AlwaysScope
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.LlmChange
import com.prudnikweb.hypernova.ui.session.ChatScreen
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.After
import com.prudnikweb.hypernova.data.ChatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The session sheet's pickers and the owner's check: the model picker driven
 * from the sheet, Auto and Bypass asked about twice, and an Always rule saved from its sheet.
 */
@RunWith(RobolectricTestRunner::class)
class SheetMoreTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private class SheetHub(val base: DemoStation) : Station by base {
        var calls = listOf(
            BlockedCall("b1", Samples.ZETA, "Bash", "git push origin main", BlockedCall.AUTO_MODE, "Pushes to the default branch", Samples.NOW - 60_000),
            BlockedCall("b2", Samples.ZETA, "WebFetch", "https://example.com/spec", BlockedCall.AUTO_MODE, null, Samples.NOW - 120_000),
        )
        override suspend fun blocked(sessionId: String): Result<List<BlockedCall>> = Result.success(calls)
        override suspend fun retryBlocked(sessionId: String, id: String): Result<List<BlockedCall>> {
            base.calls += "retryBlocked($sessionId, $id)"
            calls = calls.filter { it.id != id }
            return Result.success(calls)
        }
        override suspend fun dismissBlocked(sessionId: String, id: String): Result<List<BlockedCall>> {
            base.calls += "dismissBlocked($sessionId, $id)"
            calls = calls.filter { it.id != id }
            return Result.success(calls)
        }
        /** Claude Code asks "Switch model?" before an unconfirmed switch, in its own words. */
        var asks = false
        override suspend fun changeLlm(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<LlmChange> {
            base.calls += "setModel($sessionId, $model${if (confirmSwitch) ", confirmed" else ""})"
            if (asks && !confirmSwitch) return Result.failure(com.prudnikweb.hypernova.data.SwitchAsked("Claude Code asked", "Switch model?", ASKED))
            return Result.success(LlmChange(model, fromNextRound = false))
        }
        /** The same for the effort: "Change effort level?". */
        override suspend fun setEffort(sessionId: String, effort: String, confirmSwitch: Boolean): Result<Boolean> {
            base.calls += "setEffort($sessionId, $effort${if (confirmSwitch) ", confirmed" else ""})"
            if (asks && !confirmSwitch) return Result.failure(com.prudnikweb.hypernova.data.SwitchAsked("Claude Code asked", "Change effort level?", EFFORT_ASKED))
            return Result.success(false)
        }
    }

    @Before fun setUp() = resetPrefs()

    @After fun tearDown() = incidents(null)

    /** What the think-twice card has to pick from, as a damaged file would leave it (null: read the file again). */
    private fun incidents(list: List<com.prudnikweb.hypernova.ui.components.Fault>?) {
        com.prudnikweb.hypernova.ui.components.Faults.loaded = list
    }

    private fun sheet(hub: Station, id: String) {
        val s = hub.chat(id)!!
        rule.setContent { Harness(spy) { SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = {}) } }
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.session_sheet_permissions)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitForIdle()
    }

    /** The sheet's Compact (owner, 2026-11-03: "add a compact button to the session top bar menu"), at any fullness. */
    private fun compactSheet(s: com.prudnikweb.hypernova.data.Chat, compacted: () -> Unit, dismissed: () -> Unit = {}) {
        rule.setContent { Harness(spy) { SessionSheet(DemoStation(sessions = listOf(s)), s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = dismissed, onCompact = compacted) } }
        rule.waitForIdle()
    }

    @Test fun compactIsInTheSheetAndClosesIt() {
        var compacted = 0
        var dismissed = 0
        compactSheet(Samples.session("c", "c", ChatState.Resting, 1), { compacted++ }, { dismissed++ })
        rule.onNodeWithText(str(R.string.thread_condense)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, compacted)
        assertEquals(1, dismissed)
    }

    @Test fun aCodexSessionHasNoCompactInTheSheet() {
        compactSheet(Samples.session("c", "c", ChatState.Resting, 1).copy(engine = "codex"), {})
        rule.onNodeWithText(str(R.string.thread_condense)).assertDoesNotExist()
    }

    private fun mode(label: Int) {
        rule.onNodeWithText(str(label), useUnmergedTree = true).performClick()
        rule.waitForIdle()
    }

    // ─── S4: Auto and Bypass, asked about twice ───

    @Test fun autoAsksToThinkTwiceFirst() {
        val hub = DemoStation()
        sheet(hub, Samples.ZETA)
        mode(R.string.level_auto)
        rule.onNodeWithText(str(R.string.caution_employ_auto)).assertExists()
        // No picture: the card tells a story picked at random (Incidents.next).
        // Keep asking: nothing changes.
        rule.onNodeWithText(str(R.string.caution_retain)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
        mode(R.string.level_auto)
        rule.onNodeWithText(str(R.string.caution_employ_auto)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, auto)"), hub.calls)
    }

    @Test fun bypassAsksToThinkTwiceAndOnlyThenGoes() {
        val hub = DemoStation()
        sheet(hub, Samples.ZETA)
        mode(R.string.level_bypass)
        // Keep asking: nothing changes.
        rule.onNodeWithText(str(R.string.caution_retain)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
        mode(R.string.level_bypass)
        rule.onNodeWithText(str(R.string.caution_employ_bypass)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, bypassPermissions)"), hub.calls)
    }

    @Test fun withNoCaseToShowAutoGoesOnAndBypassDoesnt() {
        incidents(emptyList())
        val hub = DemoStation()
        sheet(hub, Samples.ZETA)
        mode(R.string.level_bypass)
        assertTrue("Bypass never goes without its card", hub.calls.isEmpty())
        mode(R.string.level_auto)
        assertEquals(listOf("setMode(${Samples.ZETA}, auto)"), hub.calls)
    }

    @Test fun planNeedsNoSecondThought() {
        val hub = DemoStation()
        sheet(hub, Samples.ZETA)
        mode(R.string.level_take)
        rule.onNodeWithText(str(R.string.caution_retain)).assertDoesNotExist()
        assertEquals(listOf("setMode(${Samples.ZETA}, acceptEdits)"), hub.calls)
    }

    // ─── A2: an Always rule is saved from its sheet, which is its confirm ───

    @Test fun anAlwaysRuleIsSavedFromItsSheetAndCancelSendsNothing() {
        val hub = DemoStation()
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.BUILD, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.forever)).performClick()
        rule.waitForIdle()
        assertTrue("nothing until it's pressed", hub.calls.isEmpty())
        rule.onNodeWithText(str(R.string.abort)).performClick()
        rule.waitForIdle()
        assertTrue("cancelled: not answered", hub.calls.isEmpty())
        rule.onNodeWithText(str(R.string.forever)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.always_save)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.BUILD}, ap-test, ${Ruling.AlwaysAs(AlwaysScope.Project, listOf("Bash(npm test *)"))})"), hub.calls)
        assertTrue("the sheet was the confirm", spy.confirms.isEmpty())
    }

    @Test fun anAlwaysWithNoRuleConfirmsBesideTheWholeCommand() {
        val hub = object : Station by DemoStation() {
            val answers = mutableListOf<Ruling>()
            override fun posts(id: String): List<com.prudnikweb.hypernova.data.Post> =
                listOf(com.prudnikweb.hypernova.data.Post.Permit("ap-x", function = "Bash", subline = "npm test -- --watch=false\nnpm run lint", cause = "", permitId = "ap-x", canRemember = true))
            override fun settle(sessionId: String, item: com.prudnikweb.hypernova.data.Post.Permit, answer: Ruling) { answers += answer }
        }
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.BUILD, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.forever)).performClick()
        rule.waitForIdle()
        val ask = spy.confirms.single()
        assertEquals(str(R.string.always_confirm_title), ask.heading)
        assertTrue(ask.risky)
        assertTrue(ask.mainText, ask.mainText.contains("npm test -- --watch=false\nnpm run lint"))
        assertTrue(ask.mainText, ask.mainText.contains(str(R.string.forever_means)))
        assertTrue("nothing until it's pressed", hub.answers.isEmpty())
        ask.onYes()
        rule.waitForIdle()
        assertEquals(listOf<Ruling>(Ruling.Remember), hub.answers)
    }

    // ─── S2: the model picker, from the sheet ───

    @Config(qualifiers = "+h1600dp")
    @Test fun theSheetsModelOpensThePickerAndSwitchesTheModel() {
        val base = DemoStation()
        val hub = SheetHub(base)
        val usage = com.prudnikweb.hypernova.data.ChatSpend("claude-opus-5-5", "Opus 5.5", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.allowance_naming_sevenday), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasClickLabel(str(R.string.llm_alter))).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel(${Samples.ZETA}, sonnet)"), base.calls.filter { it.startsWith("setModel") })
    }

    /** Opens the sheet's model picker on Zeta and picks Sonnet, Claude Code asking first. */
    private fun pickWhileClaudeCodeAsks(): DemoStation {
        val base = DemoStation()
        val hub = SheetHub(base).apply { asks = true }
        val usage = com.prudnikweb.hypernova.data.ChatSpend("claude-opus-5-5", "Opus 5.5", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.allowance_naming_sevenday), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasClickLabel(str(R.string.llm_alter))).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        return base
    }

    // The owner, 2026-11-09: "selected a different model and the app and it got stuck with the terminal asking are you sure".
    @Config(qualifiers = "+h1600dp")
    @Test fun whenClaudeCodeAsksBeforeSwitchingThePickerShowsItsWordsAndSwitchConfirms() {
        val base = pickWhileClaudeCodeAsks()
        // Claude Code's own words, whole, in the picker, with Switch and Keep.
        rule.onNodeWithText("Switch model?").assertExists()
        for (p in ASKED) rule.onNodeWithText(p).assertExists()
        // At the small text size the owner uses (the phone's default), wrapped, not cut.
        rule.snap("model_picker_switch_asked")
        rule.onNodeWithText(str(R.string.model_switch_ok)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel(${Samples.ZETA}, sonnet)", "setModel(${Samples.ZETA}, sonnet, confirmed)"), base.calls.filter { it.startsWith("setModel") })
        // Done: the picker has closed with it.
        rule.onNodeWithText("Switch model?").assertDoesNotExist()
        rule.onNodeWithText(str(R.string.model_switch_ok)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun whenClaudeCodeAsksBeforeSwitchingKeepDoesNothingMore() {
        val base = pickWhileClaudeCodeAsks()
        rule.onNodeWithText(str(R.string.model_switch_keep)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel(${Samples.ZETA}, sonnet)"), base.calls.filter { it.startsWith("setModel") })
        rule.onNodeWithText("Switch model?").assertDoesNotExist()
    }

    /** Opens the sheet's effort picker on Zeta and picks Low, Claude Code asking first when [asks]. */
    private fun pickEffort(asks: Boolean = true): DemoStation {
        val base = DemoStation()
        val hub = SheetHub(base).apply { this.asks = asks }
        val usage = com.prudnikweb.hypernova.data.ChatSpend("claude-opus-4-6", "Opus 4.6", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.allowance_naming_sevenday), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Effort:", substring = true) and hasClickLabel(str(R.string.starter_alter))).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasContentDescription("Low. ", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        return base
    }

    // The same fix for the effort (owner-approved 2026-11-09): Claude Code 2.1.321 asks "Change effort level?" too.
    @Config(qualifiers = "+h1600dp")
    @Test fun whenClaudeCodeAsksBeforeChangingTheEffortThePickerShowsItsWordsAndSwitchConfirms() {
        val base = pickEffort()
        rule.onNodeWithText("Change effort level?").assertExists()
        for (p in EFFORT_ASKED) rule.onNodeWithText(p).assertExists()
        // At the small text size the owner uses (the phone's default), wrapped, not cut.
        rule.snap("effort_picker_switch_asked")
        rule.onNodeWithText(str(R.string.model_switch_ok)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setEffort(${Samples.ZETA}, low)", "setEffort(${Samples.ZETA}, low, confirmed)"), base.calls.filter { it.startsWith("setEffort") })
        // Done: the picker has closed with it.
        rule.onNodeWithText("Change effort level?").assertDoesNotExist()
        rule.onNodeWithText(str(R.string.model_switch_ok)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun whenClaudeCodeAsksBeforeChangingTheEffortKeepDoesNothingMore() {
        val base = pickEffort()
        rule.onNodeWithText(str(R.string.model_switch_keep)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setEffort(${Samples.ZETA}, low)"), base.calls.filter { it.startsWith("setEffort") })
        rule.onNodeWithText("Change effort level?").assertDoesNotExist()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun anEffortClaudeCodeDoesntAskAboutChangesAtOnceAndThePickerCloses() {
        val base = pickEffort(asks = false)
        assertEquals(listOf("setEffort(${Samples.ZETA}, low)"), base.calls.filter { it.startsWith("setEffort") })
        rule.onNodeWithText(str(R.string.model_switch_ok)).assertDoesNotExist()
        rule.onAllNodes(hasContentDescription("Low. ", substring = true)).assertCountEquals(0)
    }

    // ─── S5: blocked calls in the sheet ───

    @Config(qualifiers = "+h1600dp")
    @Test fun blockedCallsAreAllowedAndRetriedOrDismissedFromTheSheet() {
        val base = DemoStation(sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(blockedCalls = 2) else it })
        val hub = SheetHub(base)
        var retried = 0
        var emptied = 0
        val s = hub.chat(Samples.ZETA)!!
        rule.setContent { Harness(spy) { SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = { retried++ }, onEmptied = { emptied++ }, onDismiss = {}, atBlocked = true) } }
        rule.waitForIdle()
        rule.onNodeWithText("git push origin main", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Pushes to the default branch", substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText(str(R.string.blocked_retry)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("retryBlocked(${Samples.ZETA}, b1)"), base.calls)
        assertEquals(1, retried)
        rule.onNodeWithText("git push origin main", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.blocked_dismiss)).performClick()
        rule.waitForIdle()
        assertEquals("dismissBlocked(${Samples.ZETA}, b2)", base.calls.last())
        assertEquals(1, emptied)
    }
}

/** Claude Code 2.1.321's words in its "Switch model?" dialog, as the Mac reads them off its screen. */
private val ASKED = listOf(
    "Your next response will be slower and use more tokens",
    "This conversation is cached for the current model. Switching to Sonnet 5.5 means the full history gets re-read.",
)

/** Claude Code 2.1.321's words in its "Change effort level?" dialog, as the Mac reads them off its screen (Opus 4.6). */
private val EFFORT_ASKED = listOf(
    "Your next response will be slower and use more tokens",
    "This conversation is cached for the current effort level. Switching to low means the full history gets re-read.",
)
