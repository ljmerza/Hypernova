package io.github.ljmerza.nebrio.ui.screens

import io.github.ljmerza.nebrio.data.ChatCalls
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.data.ChatStage
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.data.TtyLine
import io.github.ljmerza.nebrio.ui.session.ChatScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Rewind to here (docs/PROTOCOL.md, "Rewind"), beyond ChatMoreTest's own: what the
 * confirm sheet says of what a session is at, and a screen on a session a rewind replaced.
 */
@RunWith(RobolectricTestRunner::class)
class RewindSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        // ChatRepo (Rewind) asks Core for the computer: none is paired here.
        AndroidCore.init(RuntimeEnvironment.getApplication())
    }

    private val conversation = listOf(
        Post.Mine("u1", "Sketch the lexer"),
        Post.Reply("a1", "Here is a **sketch**."),
        Post.Mine("u2", "Now make it faster"),
        Post.Reply("a2", "Done."),
    )

    private fun chat(hub: Station, id: String) {
        rule.setContent { Harness(spy) { ChatScreen(hub, id, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
    }

    private fun longPress(text: String) {
        rule.onAllNodes(hasAnyDescendant(hasText(text, substring = true)) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick), useUnmergedTree = true)
            .onLast().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    private fun rewindSheetOf(s: Chat) {
        chat(DemoStation(sessions = listOf(s), approvals = emptyMap(), transcripts = mapOf(s.ref to conversation)), s.ref)
        longPress("Now make it faster")
        rule.onNodeWithText(str(R.string.thread_backtrack)).performClick()
        rule.waitForIdle()
    }

    @Test fun aRewindOfAWorkingSessionSaysItStopsIt() {
        rewindSheetOf(Samples.session("s-work", "At work", ChatState.Busy, 0).copy(tty = TtyLine("t-work", computerCols = 0, handsetCols = 0)))
        rule.onNodeWithText(str(R.string.chat_rewind_working)).assertExists()
        rule.onNodeWithText(str(R.string.chat_rewind_closes)).assertExists()
        rule.onNodeWithText(str(R.string.thread_backtrack_documents)).assertExists()
    }

    @Test fun aRewindOfASessionWaitingOnYouOrWithAgentsAtWorkSaysItStopsIt() {
        rewindSheetOf(Samples.session("s-ask", "Asking", ChatState.YourTurn, 0).copy(stage = ChatStage.YourTurn))
        rule.onNodeWithText(str(R.string.chat_rewind_waiting)).assertExists()
    }

    @Test fun aRewindWithItsAgentsStillAtWorkSaysItStopsThem() {
        rewindSheetOf(Samples.session("s-agents", "Agents", ChatState.Resting, 0).copy(busyWorkerCount = 2))
        rule.onNodeWithText(str(R.string.chat_rewind_working)).assertExists()
    }

    @Test fun aRewindOfASessionInATerminalNothingHoldsSaysItStays() {
        rewindSheetOf(Samples.session("s-out", "Out there", ChatState.Busy, 0).copy(startedIn = "tty", tty = null, agentJob = null))
        rule.onNodeWithText(str(R.string.chat_rewind_stays)).assertExists()
        // "Rewinding stops it" would be untrue here.
        rule.onNodeWithText(str(R.string.chat_rewind_working)).assertDoesNotExist()
    }

    @Test fun anEndedSessionHasNothingToStop() {
        rewindSheetOf(Samples.session("s-over", "Over", ChatState.Resting, 0).copy(stage = ChatStage.Over))
        rule.onNodeWithText(str(R.string.chat_rewind_working)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.chat_rewind_closes)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.chat_rewind_stays)).assertDoesNotExist()
    }

    @Test fun aScreenOnASessionARewindReplacedLandsOnTheNewOne() {
        val base = DemoStation(sessions = listOf(Samples.session("s-new", "Same title", ChatState.Resting, 0)), approvals = emptyMap())
        val hub = object : Station by base {
            override fun replacedBy(id: String) = if (id == "s-old") "s-new" else null
        }
        chat(hub, "s-old")
        assertEquals(listOf("switch:s-new"), spy.opened)
    }

    @Test fun aScreenOnASessionThatIsSimplyGoneGoesBackWithoutAWord() {
        var back = 0
        rule.setContent { Harness(spy) { ChatScreen(DemoStation(sessions = emptyList(), approvals = emptyMap()), "s-gone", onBack = { back++ }, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
        assertEquals(1, back)
        assertTrue(spy.toasts.isEmpty())
        assertTrue(spy.opened.isEmpty())
    }
}
