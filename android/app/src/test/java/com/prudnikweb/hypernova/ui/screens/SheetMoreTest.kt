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
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.BlockedCall
import com.prudnikweb.hypernova.data.AlwaysScope
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.ModelSwitch
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.After
import com.prudnikweb.hypernova.data.SessionState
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
 * The session sheet's pickers and the owner's check (FEATURES S2, S4, A2): the model picker driven
 * from the sheet, Auto and Bypass asked about twice, and an Always rule saved from its sheet.
 */
@RunWith(RobolectricTestRunner::class)
class SheetMoreTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private class SheetHub(val base: FakeHub) : Hub by base {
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
        override suspend fun setModel(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<ModelSwitch> {
            base.calls += "setModel($sessionId, $model${if (confirmSwitch) ", confirmed" else ""})"
            if (asks && !confirmSwitch) return Result.failure(com.prudnikweb.hypernova.data.SwitchAsked("Claude Code asked", "Switch model?", ASKED))
            return Result.success(ModelSwitch(model, nextTurn = false))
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
    private fun incidents(list: List<com.prudnikweb.hypernova.ui.components.Incident>?) {
        com.prudnikweb.hypernova.ui.components.Incidents::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(null, list)
    }

    private fun sheet(hub: Hub, id: String) {
        val s = hub.session(id)!!
        rule.setContent { Harness(spy) { SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = {}) } }
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.session_sheet_permissions)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performScrollTo().performClick()
        rule.waitForIdle()
    }

    /** The sheet's Compact (owner, 2026-11-03: "add a compact button to the session top bar menu"), at any fullness. */
    private fun compactSheet(s: com.prudnikweb.hypernova.data.Session, compacted: () -> Unit, dismissed: () -> Unit = {}) {
        rule.setContent { Harness(spy) { SessionSheet(FakeHub(sessions = listOf(s)), s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = dismissed, onCompact = compacted) } }
        rule.waitForIdle()
    }

    @Test fun compactIsInTheSheetAndClosesIt() {
        var compacted = 0
        var dismissed = 0
        compactSheet(Samples.session("c", "c", SessionState.Idle, 1), { compacted++ }, { dismissed++ })
        rule.onNodeWithText(str(R.string.chat_compact)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, compacted)
        assertEquals(1, dismissed)
    }

    @Test fun aCodexSessionHasNoCompactInTheSheet() {
        compactSheet(Samples.session("c", "c", SessionState.Idle, 1).copy(agent = "codex"), {})
        rule.onNodeWithText(str(R.string.chat_compact)).assertDoesNotExist()
    }

    private fun mode(label: Int) {
        rule.onNodeWithText(str(label), useUnmergedTree = true).performClick()
        rule.waitForIdle()
    }

    // ─── S4: Auto and Bypass, asked about twice ───

    @Test fun autoAsksToThinkTwiceFirst() {
        val hub = FakeHub()
        sheet(hub, Samples.ZETA)
        mode(R.string.mode_auto)
        rule.onNodeWithText(str(R.string.think_use_auto)).assertExists()
        // No picture: the card tells a story picked at random (Incidents.next).
        // Keep asking: nothing changes.
        rule.onNodeWithText(str(R.string.think_keep)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
        mode(R.string.mode_auto)
        rule.onNodeWithText(str(R.string.think_use_auto)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, auto)"), hub.calls)
    }

    @Test fun bypassAsksToThinkTwiceAndOnlyThenGoes() {
        val hub = FakeHub()
        sheet(hub, Samples.ZETA)
        mode(R.string.mode_bypass)
        // Keep asking: nothing changes.
        rule.onNodeWithText(str(R.string.think_keep)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
        mode(R.string.mode_bypass)
        rule.onNodeWithText(str(R.string.think_use_bypass)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, bypassPermissions)"), hub.calls)
    }

    @Test fun withNoCaseToShowAutoGoesOnAndBypassDoesnt() {
        incidents(emptyList())
        val hub = FakeHub()
        sheet(hub, Samples.ZETA)
        mode(R.string.mode_bypass)
        assertTrue("Bypass never goes without its card", hub.calls.isEmpty())
        mode(R.string.mode_auto)
        assertEquals(listOf("setMode(${Samples.ZETA}, auto)"), hub.calls)
    }

    @Test fun planNeedsNoSecondThought() {
        val hub = FakeHub()
        sheet(hub, Samples.ZETA)
        mode(R.string.mode_accept)
        rule.onNodeWithText(str(R.string.think_keep)).assertDoesNotExist()
        assertEquals(listOf("setMode(${Samples.ZETA}, acceptEdits)"), hub.calls)
    }

    // ─── A2: an Always rule is saved from its sheet, which is its confirm ───

    @Test fun anAlwaysRuleIsSavedFromItsSheetAndCancelSendsNothing() {
        val hub = FakeHub()
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.BUILD, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.always)).performClick()
        rule.waitForIdle()
        assertTrue("nothing until it's pressed", hub.calls.isEmpty())
        rule.onNodeWithText(str(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue("cancelled: not answered", hub.calls.isEmpty())
        rule.onNodeWithText(str(R.string.always)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.always_save)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answer(${Samples.BUILD}, ap-test, ${Answer.AlwaysAs(AlwaysScope.Project, listOf("Bash(npm test *)"))})"), hub.calls)
        assertTrue("the sheet was the confirm", spy.confirms.isEmpty())
    }

    @Test fun anAlwaysWithNoRuleConfirmsBesideTheWholeCommand() {
        val hub = object : Hub by FakeHub() {
            val answers = mutableListOf<Answer>()
            override fun transcript(id: String): List<com.prudnikweb.hypernova.data.Item> =
                listOf(com.prudnikweb.hypernova.data.Item.Approval("ap-x", tool = "Bash", detail = "npm test -- --watch=false\nnpm run lint", reason = "", approvalId = "ap-x", canAlways = true))
            override fun answer(sessionId: String, item: com.prudnikweb.hypernova.data.Item.Approval, answer: Answer) { answers += answer }
        }
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.BUILD, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.always)).performClick()
        rule.waitForIdle()
        val ask = spy.confirms.single()
        assertEquals(str(R.string.always_confirm_title), ask.title)
        assertTrue(ask.danger)
        assertTrue(ask.body, ask.body.contains("npm test -- --watch=false\nnpm run lint"))
        assertTrue(ask.body, ask.body.contains(str(R.string.always_means)))
        assertTrue("nothing until it's pressed", hub.answers.isEmpty())
        ask.onConfirm()
        rule.waitForIdle()
        assertEquals(listOf<Answer>(Answer.Always), hub.answers)
    }

    // ─── S2: the model picker, from the sheet ───

    @Config(qualifiers = "+h1600dp")
    @Test fun theSheetsModelOpensThePickerAndSwitchesTheModel() {
        val base = FakeHub()
        val hub = SheetHub(base)
        val usage = com.prudnikweb.hypernova.data.SessionUsage("claude-opus-5-5", "Opus 5.5", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.usage_name_seven), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasClickLabel(str(R.string.model_change))).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel(${Samples.ZETA}, sonnet)"), base.calls.filter { it.startsWith("setModel") })
    }

    /** Opens the sheet's model picker on Zeta and picks Sonnet, Claude Code asking first. */
    private fun pickWhileClaudeCodeAsks(): FakeHub {
        val base = FakeHub()
        val hub = SheetHub(base).apply { asks = true }
        val usage = com.prudnikweb.hypernova.data.SessionUsage("claude-opus-5-5", "Opus 5.5", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.usage_name_seven), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasClickLabel(str(R.string.model_change))).performClick()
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
    private fun pickEffort(asks: Boolean = true): FakeHub {
        val base = FakeHub()
        val hub = SheetHub(base).apply { this.asks = asks }
        val usage = com.prudnikweb.hypernova.data.SessionUsage("claude-opus-4-6", "Opus 4.6", 84_000, 200_000, 42, true, 12_000, 3_400, 60_000, 8_000, 0, null, false)
        rule.setContent { Harness(spy) { SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.usage_name_seven), substring = true)).performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Effort:", substring = true) and hasClickLabel(str(R.string.ns_change))).performScrollTo().performClick()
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
        val base = FakeHub(sessions = Samples.sessions().map { if (it.id == Samples.ZETA) it.copy(blockedCalls = 2) else it })
        val hub = SheetHub(base)
        var retried = 0
        var emptied = 0
        val s = hub.session(Samples.ZETA)!!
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
