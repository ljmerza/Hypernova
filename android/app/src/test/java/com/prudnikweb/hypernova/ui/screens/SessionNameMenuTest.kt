@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.LlmChange
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.SwitchAsked
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.ui.session.ChatScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The session's name in the chat's top bar opens the menu its card on Home opens with a long press (owner, 2026-12-15). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1600dp")
class SessionNameMenuTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private val usage = ChatSpend(
        llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
        promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
    )

    private fun chat(hub: Station, id: String = Samples.ZETA) {
        rule.setContent { Harness(spy) { ChatScreen(hub, id, onBack = {}, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
    }

    private fun name(words: String = NAME) = rule.onNode(hasText(words) and hasClickLabel(str(R.string.session_menu)))
    private fun strip() = rule.onNode(hasContentDescription(str(R.string.allowance_naming_sevenday), substring = true))
    private fun renameRow() = rule.onNode(hasText(str(R.string.session_rename)) and hasClickAction())
    private fun sheetTab() = rule.onNodeWithText(str(R.string.session_sheet_tab_overview))
    private fun tapName() { name().performClick(); rule.waitForIdle() }

    @Test fun aTapOnTheNameOpensTheMenuWithRename() {
        chat(DemoStation())
        tapName()
        renameRow().assertIsDisplayed()
        rule.onNodeWithText(str(R.string.session_stop)).assertExists()
        sheetTab().assertDoesNotExist()
        rule.snap("chat_name_menu")
    }

    @Test fun renameFromThereRenamesTheSession() {
        val hub = DemoStation()
        chat(hub)
        tapName()
        renameRow().performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText(NAME)).performTextReplacement("Flags gone")
        rule.onNodeWithText(str(R.string.store)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("renameSession(${Samples.ZETA}, Flags gone)"), hub.calls)
        renameRow().assertDoesNotExist()
    }

    /** A finger at this place on the whole screen, whatever is drawn there. */
    private fun touch(x: Dp, y: Dp) {
        rule.onRoot().performTouchInput { click(Offset(x.toPx(), y.toPx())) }
        rule.waitForIdle()
    }
    /** "hypernova@vega ta", the line under the name: it starts where the name ends, downwards. */
    private fun where() = rule.onNode(hasText("@vega", substring = true)).getBoundsInRoot()

    /**
     * The name's line is thinner than a finger, and the chat's list lies under the whole header: a tap a little under
     * the letters must still be the name's, not the list's.
     */
    @Test fun theNameHasAFullTouchTarget() {
        chat(DemoStation())
        name().assertTouchHeightIsEqualTo(48.dp)
        touch(where().left + 12.dp, where().top + 6.dp)
        renameRow().assertExists()
    }

    @Test fun aShortNameHasAFullTouchTargetAndBackKeepsItsOwn() {
        val ci = Samples.session(TDD, "CI", ChatState.Resting, 2)
        var backs = 0
        rule.setContent { Harness(spy) { ChatScreen(DemoStation(sessions = listOf(ci), approvals = emptyMap()), TDD, onBack = { backs++ }, usageOf = { _, _ -> usage }) } }
        rule.waitForIdle()
        val back = rule.onNode(hasClickLabel(str(R.string.go_previous))).getBoundsInRoot()
        touch(back.right - 2.dp, (back.top + back.bottom) / 2)
        assertEquals(1, backs)
        renameRow().assertDoesNotExist()
        touch(where().left + 40.dp, where().top - 6.dp)
        assertEquals(1, backs)
        renameRow().assertExists()
    }

    /** The touch target takes no room: a long name wraps the same with it and without, also once the terminal's key comes. */
    @Test fun theTouchTargetMovesNothing() {
        val long = "A rather long name that needs more than one line in the bar of a phone"
        val hub = DemoStation(sessions = listOf(Samples.session(TDD, long, ChatState.Resting, 2)), approvals = emptyMap())
        chat(hub, TDD)
        fun places(link: ReachState): List<DpRect> {
            hub.linkState = Reach(link)
            rule.waitForIdle()
            return listOf(rule.onNodeWithText(long, useUnmergedTree = true).getBoundsInRoot(), where())
        }
        val plain = places(ReachState.Cut)
        assertEquals(plain, places(ReachState.Open))
        hub.sessionList = hub.sessionList.map { it.copy(tty = TtyLine("t-name", computerCols = 0, handsetCols = 0)) }
        val narrower = places(ReachState.Open)
        assertTrue("$plain $narrower", narrower != plain)
        assertEquals(places(ReachState.Cut), narrower)
    }

    @Test fun aTapOnTheRestOfTheBarOpensTheSessionSheet() {
        chat(DemoStation())
        // At the strip's very top, the part nearest the name.
        strip().performTouchInput { click(Offset(40.dp.toPx(), 1.dp.toPx())) }
        rule.waitForIdle()
        sheetTab().assertExists()
        renameRow().assertDoesNotExist()
    }

    @Test fun offlineTheNameDoesNothingAndTheStripStillOpensTheSheet() {
        chat(DemoStation(link = Reach(ReachState.Cut)))
        name().assertDoesNotExist()
        rule.onNodeWithText(NAME).performClick()
        rule.waitForIdle()
        renameRow().assertDoesNotExist()
        sheetTab().assertDoesNotExist()
        strip().performClick()
        rule.waitForIdle()
        sheetTab().assertExists()
    }

    /** As on Home: a computer only reconnecting still has its menu. */
    @Test fun reconnectingItStillOpens() {
        chat(DemoStation(link = Reach(ReachState.Reopening)))
        tapName()
        renameRow().assertExists()
    }

    @Test fun theMenuKeepsTheDraftAndTheScrollPlace() {
        val talk = (1..40).flatMap { listOf(Post.Mine("u$it", "Question number $it"), Post.Reply("r$it", "Answer number $it")) }
        chat(DemoStation(transcripts = mapOf(Samples.ZETA to talk)))
        rule.onNode(hasSetTextAction()).performTextInput("half a thought")
        repeat(2) { rule.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() } }
        rule.waitForIdle()
        val before = shown()
        assertTrue(before.toString(), before.isNotEmpty() && 40 !in before)
        tapName()
        renameRow().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.abort)).performClick()
        rule.waitForIdle()
        renameRow().assertDoesNotExist()
        rule.onNode(hasSetTextAction()).assertTextContains("half a thought")
        assertEquals(before, shown())
    }

    /** Where each question on screen stands. */
    private fun shown(): Map<Int, Float> = (1..40).mapNotNull { n ->
        rule.onAllNodesWithText("Question number $n", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { n to it.boundsInRoot.top }
    }.toMap()

    /** The chat has a model picker of its own: only the menu's shows what Claude Code asks before it switches. */
    @Test fun theMenusModelSwitchAsksOnce() {
        val tdd = Samples.session(TDD, "tdd", ChatState.Resting, 2, project = "tdd")
        val base = DemoStation(sessions = listOf(tdd), approvals = emptyMap())
        val hub = object : Station by base {
            override suspend fun changeLlm(sessionId: String, model: String?, confirmPaid: Boolean, confirmSwitch: Boolean): Result<LlmChange> {
                base.calls += "setModel($model, $confirmSwitch)"
                if (!confirmSwitch) return Result.failure(SwitchAsked("Claude Code asked", "Switch model?", listOf("It's cached.")))
                return Result.success(LlmChange(model, fromNextRound = false))
            }
        }
        chat(hub, TDD)
        name("tdd").performClick()
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.llm)) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Switch model?").assertCountEquals(1)
        rule.onNodeWithText(str(R.string.model_switch_ok)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setModel(sonnet, false)", "setModel(sonnet, true)"), base.calls)
        rule.onNodeWithText("Switch model?").assertDoesNotExist()
        renameRow().assertDoesNotExist()
    }

    private companion object {
        const val NAME = "Zeta cleanup"
        const val TDD = "s-tdd-name"
    }
}
