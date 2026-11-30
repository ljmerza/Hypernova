package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Aside
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The session sheet's BTW tab (ui/session/BtwTab.kt; owner, 2026-11-12, option 1; docs/DECISIONS.md, "The BTW tab"): the
 * side questions asked, oldest first over the box, older answers folded, and what's typed kept while the sheet closes and
 * opens again. At the owner's width (about 378dp) and small text size (0.85). Side questions are kept app-wide (Asides), so
 * each test has a session of its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class BtwTabTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private companion object {
        const val SMALL = 0.85f
        const val MIN = 60_000L
        const val LONG_ANSWER = "The flags are read once, in config.ts, when the daemon starts: loadFlags() reads the file, " +
            "fills in each default that's missing, and keeps the result for the life of the process. Nothing reads them again, " +
            "so a change to the file only takes after a restart. The phone's settings page asks the daemon for them over the " +
            "local route, which is why it shows the old value until then. Two of them, codex and lan, are also checked at " +
            "every request, through settings.ts, so those two take at once."
    }

    @Before fun setUp() {
        resetPrefs()
        // The mic's first tip shows once per install: off, so the pictures don't depend on which test ran first.
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    /** A Claude Code session in a `claude agents` job: one a side question reaches. */
    private fun session(id: String, reach: Boolean = true): Chat =
        Samples.session(id, "Side questions", ChatState.Resting, 2).let { if (reach) it.copy(agentJob = "j-$id", agentRunning = true) else it }

    private fun aside(id: String, q: String, agoMin: Long, state: String = Aside.ANSWERED, answer: String? = null, clipped: Boolean = false) =
        Aside(id, q, state, answer, null, clipped, Samples.NOW - agoMin * MIN)

    /** The sheet on its BTW tab, at the owner's text size; [open] closes and opens it. */
    private var open by mutableStateOf(true)

    private fun sheet(hub: DemoStation, s: Chat) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    if (open) SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { open = false })
                }
            }
        }
        rule.waitForIdle()
        tab(R.string.session_sheet_tab_btw)
    }

    private fun tab(label: Int) {
        rule.onNode(hasText(str(label)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitForIdle()
    }

    private fun question(q: String) = rule.onNodeWithText(str(R.string.aside_question, q), useUnmergedTree = true)

    private fun box() = rule.onNode(hasSetTextAction())

    // ─── The tab ───

    @Test fun withNoneAskedItSaysWhatASideQuestionIs() {
        val s = session("s-btw-empty")
        sheet(DemoStation(sessions = listOf(s)), s)
        rule.onNodeWithText(str(R.string.aside_empty), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.aside_intro), useUnmergedTree = true).assertExists()
        box().assertExists()
        rule.snap("btw_empty")
    }

    @Test fun theQuestionsAreOldestFirstAndTheNewestSitsJustOverTheBox() {
        val s = session("s-btw-order")
        Asides.note(s.ref, aside("o2", "and the tests?", 5, answer = "They mock it."))
        Asides.note(s.ref, aside("o1", "where are the flags read?", 9, answer = "In config.ts."))
        Asides.note(s.ref, aside("o3", "is lan one of them?", 1, answer = "Yes."))
        sheet(DemoStation(sessions = listOf(s)), s)
        val tops = listOf("where are the flags read?", "and the tests?", "is lan one of them?").map { question(it).getUnclippedBoundsInRoot().top }
        assertEquals(tops.sorted(), tops)
        // The newest answer ends above the box.
        assertTrue(rule.onNodeWithText("Yes.", useUnmergedTree = true).getUnclippedBoundsInRoot().bottom < box().getUnclippedBoundsInRoot().top)
        rule.onAllNodesWithText(str(R.string.aside_empty), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun anOlderLongAnswerIsFoldedAndATapOpensItWholeAndFoldsItAgain() {
        val s = session("s-btw-fold")
        Asides.note(s.ref, aside("f1", "where are the flags read?", 9, answer = LONG_ANSWER))
        Asides.note(s.ref, aside("f2", "say it again, longer", 1, answer = LONG_ANSWER))
        sheet(DemoStation(sessions = listOf(s)), s)
        // Only the older one folds: the newest shows whole, with nothing to open.
        rule.onAllNodesWithText(str(R.string.aside_unfold)).assertCountEquals(1)
        val answers = rule.onAllNodesWithText(LONG_ANSWER, useUnmergedTree = true)
        answers.assertCountEquals(2)
        val folded = answers[0].getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val whole = answers[1].getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("folded ($folded) is shorter than whole ($whole)", folded < whole)
        rule.onNodeWithText(str(R.string.aside_unfold)).performScrollTo().performClick()
        rule.waitForIdle()
        val opened = rule.onAllNodesWithText(LONG_ANSWER, useUnmergedTree = true)[0].getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(whole, opened)
        rule.onNodeWithText(str(R.string.aside_fold)).performScrollTo().performClick()
        rule.waitForIdle()
        val again = rule.onAllNodesWithText(LONG_ANSWER, useUnmergedTree = true)[0].getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(folded, again)
        rule.onAllNodesWithText(str(R.string.aside_unfold)).assertCountEquals(1)
    }

    @Test fun threeQuestionsOneFoldedOneBeingAnswered() {
        val s = session("s-btw-three")
        Asides.note(s.ref, aside("t1", "where are the flags read?", 12, answer = LONG_ANSWER))
        Asides.note(s.ref, aside("t2", "why did the last build fail?", 6, state = Aside.UNSEEN))
        val asking = aside("t3", "is lan checked at every request too?", 0, state = Aside.ASKING)
        Asides.note(s.ref, asking)
        // The server still has it being answered.
        sheet(DemoStation(sessions = listOf(s)).apply { asideNow = asking }, s)
        rule.onNodeWithText(str(R.string.aside_unfold)).assertExists()
        rule.onNodeWithText(str(R.string.aside_unseen), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.aside_asking), useUnmergedTree = true).assertExists()
        // As it opens: at the foot, the newest just over the box.
        rule.snap("btw_three")
        // Scrolled up to the oldest: its answer folded to its first lines, then the way to open it.
        question("where are the flags read?").performScrollTo()
        rule.waitForIdle()
        rule.snap("btw_three_oldest")
    }

    // ─── The box ───

    @Test fun aTypedQuestionOutlivesTheSheetClosingAndOpeningAgain() {
        val s = session("s-btw-draft")
        sheet(DemoStation(sessions = listOf(s)), s)
        box().performTextInput("why is the build slow")
        rule.waitForIdle()
        // Closed, as to answer an approval in the chat behind it.
        rule.onNodeWithText(str(R.string.chat_close)).performClick()
        rule.waitForIdle()
        assertEquals(false, open)
        box().assertDoesNotExist()
        open = true
        rule.waitForIdle()
        tab(R.string.session_sheet_tab_btw)
        rule.onNode(hasSetTextAction() and hasText("why is the build slow")).assertExists()
        assertEquals("why is the build slow", Asides.draft(s.ref))
        rule.snap("btw_draft")
        Asides.draft(s.ref, "")
    }

    @Test fun askingSendsTheQuestionAndClearsTheBox() {
        val s = session("s-btw-ask")
        val hub = DemoStation(sessions = listOf(s)).apply { asideAnswer = "In config.ts, once at start." }
        sheet(hub, s)
        box().performTextInput("  where are the flags read? ")
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.aside_ask)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("askAside(${s.ref}, where are the flags read?)"), hub.calls)
        assertEquals("", Asides.draft(s.ref))
        rule.onNodeWithText("In config.ts, once at start.", useUnmergedTree = true).assertExists()
        question("where are the flags read?").assertExists()
    }

    @Test fun askingAfterTheSheetClosedAndOpenedAgainClearsTheBox() {
        // Owner, 2026-11-17: a Needs-you popup made him close the sheet mid-question; once he sent it, the words stayed.
        val s = session("s-btw-reopen")
        val hub = DemoStation(sessions = listOf(s)).apply { asideAnswer = "Once, at start." }
        sheet(hub, s)
        box().performTextInput("where are the flags read?")
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.chat_close)).performClick()
        rule.waitForIdle()
        open = true
        rule.waitForIdle()
        tab(R.string.session_sheet_tab_btw)
        rule.onNode(hasText(str(R.string.aside_ask)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("askAside(${s.ref}, where are the flags read?)"), hub.calls)
        assertEquals("", Asides.draft(s.ref))
        rule.onNode(hasSetTextAction() and hasText("where are the flags read?")).assertDoesNotExist()
        // Closed and opened once more: still empty.
        rule.onNodeWithText(str(R.string.chat_close)).performClick()
        rule.waitForIdle()
        open = true
        rule.waitForIdle()
        tab(R.string.session_sheet_tab_btw)
        rule.onNode(hasSetTextAction() and hasText("where are the flags read?")).assertDoesNotExist()
        assertEquals("", Asides.draft(s.ref))
    }

    @Test fun aQuestionTheServerRefusedSaysWhyOverTheBoxWithTheTerminalATapAway() {
        // Owner, 2026-11-17: "it says there's a question in the terminal but there's no question". The server now names it.
        val s = session("s-btw-refused")
        val why = "Claude is asking in the terminal: “Do you want to make this edit to config.ts?” (1. Yes · 2. Yes, allow all edits " +
            "during this session · 3. No). Answer it first, in the chat or in the terminal."
        val hub = DemoStation(sessions = listOf(s)).apply { asideRefusal = why }
        sheet(hub, s)
        box().performTextInput("why is the build slow")
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.aside_ask)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.aside_not_asked), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(why, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.open_terminal)).assertExists()
        // Not asked, so what was typed stays for the next try.
        assertEquals("why is the build slow", Asides.draft(s.ref))
        rule.snap("btw_refused")
        // Asked again once the way is clear: the note goes.
        hub.asideRefusal = null
        rule.onNode(hasText(str(R.string.aside_ask)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.aside_not_asked), useUnmergedTree = true).assertCountEquals(0)
        assertEquals("", Asides.draft(s.ref))
    }

    @Test fun oneStillAnsweringThatTheServerNoLongerHasIsUnseen() {
        // The server restarted mid-question (it keeps side questions in memory): the phone stops saying it's being answered.
        val s = session("s-btw-forgot")
        Asides.note(s.ref, aside("g1", "where are the flags read?", 1, state = Aside.ASKING))
        sheet(DemoStation(sessions = listOf(s)), s)
        rule.onNodeWithText(str(R.string.aside_unseen), useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText(str(R.string.aside_asking), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun askSitsInTheCloseRowUnderTheBox() {
        // Owner, 2026-11-15: "the buttons for the by the way just make them in line with the close button".
        val s = session("s-btw-row")
        sheet(DemoStation(sessions = listOf(s)), s)
        val ask = rule.onNode(hasText(str(R.string.aside_ask)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .getUnclippedBoundsInRoot()
        val close = rule.onNodeWithText(str(R.string.chat_close)).getUnclippedBoundsInRoot()
        val field = box().getUnclippedBoundsInRoot()
        // One line: the same middle, Ask before Close, both under the box.
        assertEquals(((close.top + close.bottom) / 2).value, ((ask.top + ask.bottom) / 2).value, 1f)
        assertTrue(ask.right <= close.left)
        assertTrue(ask.top >= field.bottom)
        rule.snap("btw_close_row")
    }

    @Test fun otherTabsKeepCloseAloneAtTheEnd() {
        val s = session("s-btw-other")
        sheet(DemoStation(sessions = listOf(s)), s)
        tab(R.string.session_sheet_tab_overview)
        rule.onAllNodesWithText(str(R.string.aside_ask)).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.chat_close)).assertExists()
    }

    @Test fun whereNoneCanBeAskedItSaysWhyAndStillListsThem() {
        val s = session("s-btw-away", reach = false)
        Asides.note(s.ref, aside("w1", "where are the flags read?", 9, answer = "In config.ts."))
        sheet(DemoStation(sessions = listOf(s)), s)
        rule.onNodeWithText(str(R.string.aside_unreachable), useUnmergedTree = true).assertExists()
        question("where are the flags read?").assertExists()
        box().assertDoesNotExist()
    }

    // ─── The Commands tab ───

    @Test fun theCommandsTabNoLongerAsksOnTheSide() {
        val s = session("s-btw-commands")
        sheet(DemoStation(sessions = listOf(s)), s)
        tab(R.string.session_sheet_tab_commands)
        rule.onNodeWithText("/compact", substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText(str(R.string.aside_seam), useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.aside_placeholder), useUnmergedTree = true).assertCountEquals(0)
    }
}
