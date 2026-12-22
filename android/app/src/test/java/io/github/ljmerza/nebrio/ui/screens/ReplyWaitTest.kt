@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.ljmerza.nebrio.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.ljmerza.nebrio.ui.session.REPLY_TAG
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.PermitKind
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.data.ChatStage
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.data.ChatSpend
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.ui.fx.AtlasBackground
import io.github.ljmerza.nebrio.ui.fx.AtlasChart
import io.github.ljmerza.nebrio.ui.home.StartScreen
import io.github.ljmerza.nebrio.ui.session.ChatScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A session waiting on a reply in words (owner, 2026-11-11, option 1): the chat's working panel says
 * "Waiting for your reply" with Claude's question,
 * two lines folded and whole opened, and Home's card shows the question under its ASK tag. An approval keeps
 * "Waiting for you". At the owner's width (about 378dp) and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class ReplyWaitTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        // The mic's first tip shows once per install: off, so the pictures don't depend on which test ran first.
        io.github.ljmerza.nebrio.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    private companion object {
        const val ID = "s-reply"
        const val QUESTION = "Do you want it installed as 0.28.119 once it's tested, or held for the next batch, with the heading change and the two fixes that came in this morning, so the phone gets them all at once?"
        const val LAST = "The group heading is one of the sealed Console pieces, so the change is going through its writer now.\n\n0.28.118 still installs first. $QUESTION"
        const val SMALL = 0.85f
        const val FIXED_TIME = 1_794_000_000_000L
    }

    private val usage = ChatSpend(
        llm = "claude-opus-5-5", modelCaption = "Opus 5.5", windowUsed = 84_000, windowSize = 200_000, windowPercent = 42, windowExact = true,
        promptUnits = 12_000, replyUnits = 3_400, cacheHits = 60_000, cacheFills = 8_000, workerUnits = 0, dollars = null, preciseCost = false,
    )

    private fun waiting() = Samples.session(ID, "Ship the heading", ChatState.YourTurn, 0, activity = QUESTION)
        .copy(stage = ChatStage.YourTurn, question = "install it now or hold it?", questionText = QUESTION, agentJob = "job00001")

    private fun chat(hub: DemoStation) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    ChatScreen(hub, ID, onBack = {}, usageOf = { _, _ -> usage })
                }
            }
        }
        rule.waitForIdle()
    }

    private val said = "${str(R.string.status_wait_reply)}: $QUESTION"

    @Test fun thePanelSaysWaitingForYourReplyWithTheQuestionTwoLinesFoldedAndWholeOpened() {
        chat(DemoStation(sessions = listOf(waiting()), transcripts = mapOf(ID to listOf(Post.Mine("u1", "Move the count to the right"), Post.Reply("a1", LAST)))))
        rule.onNodeWithText(str(R.string.status_wait_reply)).assertExists()
        rule.onAllNodesWithText(str(R.string.progress_stay_you)).assertCountEquals(0)
        // TalkBack hears the state and the question as one.
        rule.onNode(hasContentDescription(said, substring = true)).assertExists()
        // Folded: the question, cut at two lines (it's longer).
        val folded = rule.onNodeWithTag(REPLY_TAG, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.height
        rule.snap("chat_reply_panel")
        rule.onNode(hasClickLabel(str(R.string.status_expand_question))).performClick()
        rule.waitForIdle()
        val opened = rule.onNodeWithTag(REPLY_TAG, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.height
        assert(opened > folded) { "whole when opened: $folded px folded, $opened px opened" }
        rule.onNode(hasClickLabel(str(R.string.status_fold_question))).assertExists()
        rule.snap("chat_reply_panel_open")
    }

    @Test fun anApprovalKeepsWaitingForYouAndItsCard() {
        val ask = Post.Permit("ap", "Bash", "git push origin main", "", category = PermitKind.Call, permitId = "ap1")
        chat(DemoStation(sessions = listOf(waiting()), transcripts = mapOf(ID to listOf(Post.Reply("a1", LAST), ask))))
        rule.onAllNodesWithText(str(R.string.status_wait_reply)).assertCountEquals(0)
        rule.onAllNodesWithText(QUESTION, substring = true, useUnmergedTree = true).fetchSemanticsNodes().let { nodes ->
            // Only Claude's message in the chat says it; the panel doesn't.
            assert(nodes.size <= 1) { "${nodes.size} places show the question" }
        }
    }

    @Test fun anOlderServerKeepsWaitingForYou() {
        chat(DemoStation(sessions = listOf(waiting().copy(questionText = null)), transcripts = mapOf(ID to listOf(Post.Reply("a1", "Shall I?")))))
        rule.onAllNodesWithText(str(R.string.status_wait_reply)).assertCountEquals(0)
    }

    /** Home's card: the ASK tag, and the question on its activity line, two lines at most. */
    @Test fun homesCardShowsTheQuestion() {
        val sessions = listOf(waiting(), Samples.session("s-other", "Fix the build", ChatState.YourTurn, 1, activity = "Bash: npm test").copy(stage = ChatStage.YourTurn))
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    Box(Modifier.fillMaxSize()) {
                        AtlasBackground(0.2f, Modifier.fillMaxSize(), chart = AtlasChart(), clock = { FIXED_TIME })
                        StartScreen(DemoStation(sessions = sessions), project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(QUESTION, substring = true, useUnmergedTree = true).assertExists()
        rule.snap("home_reply_card")
    }
}
