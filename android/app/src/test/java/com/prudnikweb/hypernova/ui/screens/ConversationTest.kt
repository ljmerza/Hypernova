package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.WentBack
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The session pop-up's Conversation section (owner, 2026-11-10): Compact, Rewind… with its
 * list of the owner's messages and its confirm, and Clear… with its confirm, each refusal shown in place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1400dp")
class ConversationTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var dismissed = 0
    private val rewinds = mutableListOf<String>()
    private var rewindAnswer: Result<WentBack> = Result.success(WentBack(NEW, "Now make it faster", emptyList()))

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
    }

    private val conversation = listOf(
        Post.Mine("u1", "Sketch the lexer\nwith a token for each keyword"),
        Post.Reply("a1", "Here is a **sketch**."),
        Post.Mine("u2", "Now make it faster: the benchmark in bench/lexer.kt takes four seconds on the large fixture, and it should take under one"),
        Post.Reply("a2", "Done."),
        Post.Reply("a3", "The benchmark now takes 0.7 seconds."),
        // Claude Code's own command isn't a turn of the conversation: not listed.
        Post.Mine("c1", "/effort high", invocation = com.prudnikweb.hypernova.data.ShortcutCall("effort", "high", "local")),
        Post.Mine("u3", "And document it"),
    )

    private fun claude(state: ChatState = ChatState.Resting, term: TtyLine? = TtyLine("t-conv", computerCols = 0, handsetCols = 0)): Chat =
        Samples.session(ID, "Lexer", state, 1).copy(tty = term)

    private fun sheet(s: Chat = claude(), hub: DemoStation = DemoStation(sessions = listOf(s, Samples.session(NEW, "Lexer", ChatState.Resting, 0)), approvals = emptyMap(), transcripts = mapOf(ID to conversation))): DemoStation {
        rule.setContent {
            Harness(spy) {
                SessionSheet(
                    hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ },
                    onCompact = {},
                    rewindOf = { id, event -> rewinds += "$id/$event"; rewindAnswer },
                )
            }
        }
        rule.waitForIdle()
        return hub
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun plural(id: Int, n: Int) = context.resources.getQuantityString(id, n, n)

    private fun top(text: String) = rule.onNode(hasText(text, substring = true)).fetchSemanticsNode().boundsInRoot.top

    @Test fun thePopUpOffersCompactRewindAndClear() {
        sheet()
        rule.onNodeWithText(str(R.string.conv_seam), useUnmergedTree = true).performScrollTo().assertExists()
        rule.onNodeWithText(str(R.string.thread_condense)).assertExists()
        rule.onNodeWithText(str(R.string.conv_rewind)).assertExists()
        rule.onNodeWithText(str(R.string.conv_clear)).assertExists()
        // Compact moved into the section: it's there once.
        assertEquals(1, rule.onAllNodes(hasText(str(R.string.thread_condense))).fetchSemanticsNodes().size)
        rule.onNodeWithText(str(R.string.conv_clear)).performScrollTo()
        rule.snap("conversation_section")
    }

    @Test fun aCodexSessionHasNoConversationSection() {
        sheet(claude().copy(engine = "codex"))
        rule.onNodeWithText(str(R.string.conv_seam), useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.conv_rewind)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.conv_clear)).assertDoesNotExist()
    }

    @Test fun theRewindListShowsYourMessagesNewestFirstWithTheRepliesAfterEach() {
        sheet()
        tap(str(R.string.conv_rewind))
        rule.onNodeWithText(str(R.string.conv_rewind_list_title)).assertExists()
        // The first line of each, whole; the command isn't there.
        val long = "Now make it faster: the benchmark in bench/lexer.kt takes four seconds on the large fixture, and it should take under one"
        rule.onNodeWithText("And document it").assertExists()
        rule.onNodeWithText(long).assertExists()
        rule.onNodeWithText("Sketch the lexer").assertExists()
        rule.onNodeWithText("with a token for each keyword", substring = true).assertDoesNotExist()
        rule.onNodeWithText("/effort high", substring = true).assertDoesNotExist()
        assertTrue("newest first", top("And document it") < top(long) && top(long) < top("Sketch the lexer"))
        // How many replies came after each.
        rule.onNodeWithText(str(R.string.conv_no_replies)).assertExists()
        rule.onNodeWithText(plural(R.plurals.conv_replies_after, 2)).assertExists()
        // The first message has nothing before it: said in place of its count, and not offered.
        rule.onNodeWithText(str(R.string.conv_rewind_first)).assertExists()
        rule.onNodeWithText(plural(R.plurals.conv_replies_after, 3)).assertDoesNotExist()
        rule.snap("conversation_rewind_list")
        tap("Sketch the lexer")
        rule.onNodeWithText(str(R.string.conv_rewind_line)).assertDoesNotExist()
        assertTrue(rewinds.isEmpty())
    }

    @Test fun theListSaysWhenEachWasSaid() {
        val hub = DemoStation(sessions = listOf(claude()), approvals = emptyMap(), transcripts = mapOf(ID to conversation))
        hub.timesMap = mapOf(ID to com.prudnikweb.hypernova.data.ChatTimes.of(listOf(com.prudnikweb.hypernova.data.PostRecord.Mine("u3", System.currentTimeMillis() - 1_000, "And document it"))))
        sheet(hub = hub)
        tap(str(R.string.conv_rewind))
        rule.onNodeWithText(str(R.string.chat_time_today), substring = true).assertExists()
    }

    @Test fun pickingOneAndConfirmingRewindsToThatMessage() {
        sheet()
        tap(str(R.string.conv_rewind))
        tap("And document it")
        rule.onNodeWithText(str(R.string.thread_backtrack_heading)).assertExists()
        rule.onNodeWithText(str(R.string.conv_rewind_line)).assertExists()
        // Its terminal closes: the existing rewind's words.
        rule.onNodeWithText(str(R.string.chat_rewind_closes)).assertExists()
        rule.snap("conversation_rewind_confirm")
        tap(str(R.string.thread_backtrack_go))
        rule.waitUntil(5_000) { spy.opened.isNotEmpty() }
        assertEquals(listOf("$ID/u3"), rewinds)
        assertEquals(listOf("switch:$NEW"), spy.opened)
        assertTrue("the sheet goes", dismissed > 0)
        // The message is back in the box of the session that carries on.
        assertEquals("Now make it faster", EncloseDrafts.reclaim(NEW))
    }

    @Test fun aRewindRefusedSaysWhyInThePopUp() {
        rewindAnswer = Result.failure(StationException("Claude Code couldn’t go back to that point in this conversation."))
        sheet()
        tap(str(R.string.conv_rewind))
        tap("And document it")
        tap(str(R.string.thread_backtrack_go))
        rule.onNodeWithText("Claude Code couldn’t go back to that point in this conversation.").assertExists()
        // Still open, to try again or cancel.
        rule.onNodeWithText(str(R.string.thread_backtrack_go)).assertExists()
        assertTrue(spy.opened.isEmpty())
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun clearAsksFirstThenTypesClearIntoTheSession() {
        val hub = sheet()
        tap(str(R.string.conv_clear))
        rule.onNodeWithText(str(R.string.conv_clear_title)).assertExists()
        rule.onNodeWithText(str(R.string.conv_clear_line)).assertExists()
        rule.onNodeWithText(str(R.string.conv_clear_working)).assertDoesNotExist()
        rule.snap("conversation_clear_confirm")
        assertTrue(hub.calls.none { it.startsWith("send") })
        tap(str(R.string.conv_clear_go))
        rule.waitUntil(5_000) { dismissed > 0 }
        assertEquals(listOf("send($ID, /clear)"), hub.calls.filter { it.startsWith("send") })
    }

    @Test fun clearGoesToTheSessionTheTerminalCarriesOnIn() {
        val hub = DemoStation(sessions = listOf(claude(), Samples.session(NEW, "Lexer", ChatState.Resting, 0)), approvals = emptyMap(), transcripts = mapOf(ID to conversation))
        hub.sendAnswer = Result.success(NEW)
        sheet(hub = hub)
        tap(str(R.string.conv_clear))
        tap(str(R.string.conv_clear_go))
        rule.waitUntil(5_000) { spy.opened.isNotEmpty() }
        assertEquals(listOf("switch:$NEW"), spy.opened)
    }

    @Test fun aClearWhileClaudeWorksSaysWhenItHappens() {
        sheet(claude(ChatState.Busy))
        tap(str(R.string.conv_clear))
        rule.onNodeWithText(str(R.string.conv_clear_working)).assertExists()
    }

    @Test fun aClearRefusedSaysWhyInThePopUp() {
        val hub = DemoStation(sessions = listOf(claude()), approvals = emptyMap(), transcripts = mapOf(ID to conversation))
        hub.sendAnswer = Result.failure(StationException("There’s unsent text in this session’s terminal on the vega. Send or clear it there first."))
        sheet(hub = hub)
        tap(str(R.string.conv_clear))
        tap(str(R.string.conv_clear_go))
        rule.onNodeWithText("There’s unsent text in this session’s terminal on the vega. Send or clear it there first.").assertExists()
        rule.onNodeWithText(str(R.string.conv_clear_title)).assertExists()
        assertEquals(0, dismissed)
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun clearWithoutATerminalSaysWhyInsteadOfOffering() {
        // A session the server runs through the SDK: nothing to type /clear into.
        val hub = sheet(claude(term = null))
        rule.onNodeWithText(str(R.string.conv_clear_no_terminal)).performScrollTo().assertExists()
        tap(str(R.string.conv_clear))
        rule.onNodeWithText(str(R.string.conv_clear_title)).assertDoesNotExist()
        assertTrue(hub.calls.none { it.startsWith("send") })
        // Rewind still works for it: the server copies it with the SDK and stops its turn.
        rule.onNodeWithText(str(R.string.conv_rewind)).assertExists()
    }

    @Test fun aTerminalHypernovaDoesntHoldIsClearedThere() {
        sheet(claude(term = null).copy(startedIn = "tty"))
        rule.onNodeWithText(str(R.string.conv_clear_watched)).performScrollTo().assertExists()
    }

    @Test fun aClaudeAgentsJobClearsThroughItsJob() {
        sheet(claude(term = null).copy(startedIn = "tty", agentJob = "feedbeef"))
        rule.onNodeWithText(str(R.string.conv_clear_watched)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.conv_clear_no_terminal)).assertDoesNotExist()
        tap(str(R.string.conv_clear))
        rule.onNodeWithText(str(R.string.conv_clear_title)).assertExists()
    }

    private companion object {
        const val ID = "s-conv"
        const val NEW = "s-conv-new"
    }
}
