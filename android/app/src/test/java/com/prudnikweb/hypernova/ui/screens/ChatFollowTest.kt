@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.data.Settlement
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Following the newest message on the owner's phone (owner, 2026-11-25: "if I'm at the latest stay at the latest
 * message"): a 412dp-wide phone, his 0.85 text, a 48dp navigation bar, the keyboard down and up. The chat starts at
 * its end and things arrive; the newest stays in view, and so does a new ask's answer row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class ChatFollowTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private lateinit var rootView: View

    @Before fun setUp() = resetPrefs()

    private val start: List<Post> = List(60) { Post.Reply("r$it", "Reply number $it, a line or two of what Claude said.") }

    private fun hub(): DemoStation = DemoStation(
        sessions = Samples.sessions().map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.Working) else it },
        transcripts = mapOf(Samples.ZETA to start),
    )

    private fun chat(hub: DemoStation, keyboard: Dp = 0.dp) {
        rule.setContent {
            rootView = LocalView.current
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 0.85f)) {
                    SessionScreen(
                        hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null },
                        todosOf = { Result.success(emptyList()) }, gitOf = { Result.failure<ChangeList>(IllegalStateException("none")) },
                    )
                }
            }
        }
        rule.waitForIdle()
        insets(keyboard)
        settle()
    }

    /** The keyboard, [height] of it from the window's bottom, over a 48dp navigation bar, as a real phone reports them. */
    private fun insets(height: Dp) {
        rule.runOnUiThread {
            val d = rootView.resources.displayMetrics.density
            val ime = WindowInsetsCompat.Type.ime()
            val nav = WindowInsetsCompat.Type.navigationBars()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(ime, Insets.of(0, 0, 0, (height.value * d).toInt())).setVisible(ime, height > 0.dp)
                .setInsets(nav, Insets.of(0, 0, 0, (48 * d).toInt())).setVisible(nav, true).build()
            rootView.dispatchApplyWindowInsets(insets.toWindowInsets())
        }
        rule.waitForIdle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    private fun put(hub: DemoStation, items: List<Post>) {
        rule.runOnIdle { hub.transcriptMap = hub.transcriptMap + (Samples.ZETA to items) }
        settle()
    }

    private fun bounds(text: String): DpRect = rule.onNode(hasText(text, substring = true), useUnmergedTree = true).getUnclippedBoundsInRoot()

    /** Where the chat's own room ends: the top of the bottom bar's highest part (the working panel's row, else the box). */
    private fun chatBottom(): Dp {
        val tops = mutableListOf(rule.onNode(hasSetTextAction()).getUnclippedBoundsInRoot().top)
        for (label in listOf(str(R.string.status_expand_main), str(R.string.status_fold_main))) {
            rule.onAllNodes(hasClickLabel(label)).fetchSemanticsNodes().forEach { tops += with(rule.density) { it.boundsInRoot.top.toDp() } }
        }
        return tops.min()
    }

    /** Where it starts: under the header (its Back key). */
    private fun chatTop(): Dp = rule.onNode(hasContentDescription(str(R.string.back)), useUnmergedTree = true).getUnclippedBoundsInRoot().bottom

    private fun assertWholeInView(text: String, what: String) {
        val b = bounds(text)
        val top = chatTop()
        val bottom = chatBottom()
        assertTrue("$what ends at ${b.bottom}, above the bar at $bottom", b.bottom <= bottom + 0.5.dp)
        assertTrue("$what ends at ${b.bottom}, under the header at $top", b.bottom > top)
    }

    /** The replies drawn now, first and last, to say where the chat is. */
    private fun seen(): List<String> {
        val all = rule.onAllNodes(hasText("Reply number", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .map { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }.substringBefore(",") }
        return listOfNotNull(all.firstOrNull(), all.lastOrNull())
    }

    private fun assertStillFollowing() {
        rule.onNodeWithText(str(R.string.jump_latest)).assertDoesNotExist()
    }

    private fun streamingAndToolsAndTheEnd(keyboard: Dp) {
        val hub = hub()
        chat(hub, keyboard)
        assertWholeInView("Reply number 59", "the last reply on opening")
        var items = start
        // A reply streaming in, growing past a screen.
        for (n in 1..6) {
            val words = (1..n * 12).joinToString("\n\n") { "Streamed paragraph $it of the answer." } + "\n\nTAIL-$n"
            items = start + Post.Reply("live", words, stillComing = true)
            put(hub, items)
            assertWholeInView("TAIL-$n", "the streaming reply after $n updates")
            assertStillFollowing()
        }
        // New tool rows, one by one.
        items = items.dropLast(1) + Post.Reply("live", "Done reading.", stillComing = false)
        for (n in 1..4) {
            items = items + Post.Call("t$n", "Read", "src/file$n.kt")
            put(hub, items)
            assertWholeInView("file$n.kt", "tool row $n")
        }
        // The turn ends.
        items = items + Post.Reply("fin", "All done: FINAL-WORDS") + Post.RoundEnd("res", true, 12_000, null, 3, null)
        put(hub, items)
        assertWholeInView("FINAL-WORDS", "the turn's last reply")
        assertStillFollowing()
        // A held message at the end.
        items = items + Post.Mine("held-1", "HELD-MESSAGE", delivery = Delivery.Held, heldId = "h1")
        put(hub, items)
        assertWholeInView("HELD-MESSAGE", "the held message")
        assertStillFollowing()
    }

    @Test fun streamingToolsATurnsEndAndAHeldMessageStayInViewKeyboardDown() = streamingAndToolsAndTheEnd(0.dp)

    @Test fun streamingToolsATurnsEndAndAHeldMessageStayInViewKeyboardUp() = streamingAndToolsAndTheEnd(320.dp)

    private fun inView(b: DpRect): Boolean = b.top >= chatTop() - 0.5.dp && b.bottom <= chatBottom() + 0.5.dp

    /**
     * Following at the end, [ask] arrives and the session waits on it. It is drawn ([drawnAs]); with [fromStart] its
     * first words show under the header; [buttons] is whole above the bar; and the chat is still following. Once it's
     * [answered] the turn carries on and its next reply shows.
     */
    private fun anAskArrives(keyboard: Dp, ask: Item.Permit, answered: Item.Permit, drawnAs: String, fromStart: Boolean, buttons: String?) {
        val hub = hub()
        chat(hub, keyboard)
        val before = start + Post.Reply("pre", "Let me run the tests. BEFORE-ASK")
        put(hub, before)
        assertWholeInView("BEFORE-ASK", "the reply before the ask")
        rule.runOnIdle { hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.NeedsYou) else it } }
        put(hub, before + ask)
        val drawn = rule.onAllNodes(hasText(drawnAs, substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("the ask ($drawnAs) is drawn; the chat shows instead ${seen()}", drawn.isNotEmpty())
        if (fromStart) {
            val top = bounds(drawnAs).top
            assertTrue("the ask's start ($top) shows, between ${chatTop()} and ${chatBottom()}", top >= chatTop() - 0.5.dp && top < chatBottom())
        }
        if (buttons != null) {
            val b = rule.onNodeWithText(buttons, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("its $buttons button (${b.top}..${b.bottom}) is in view, between ${chatTop()} and ${chatBottom()}", inView(b))
        }
        assertStillFollowing()
        rule.runOnIdle { hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(condition = ChatState.Working) else it } }
        put(hub, before + answered + Post.Reply("post", "Tests passed. AFTER-ASK"))
        assertWholeInView("AFTER-ASK", "the reply after the answer")
        assertStillFollowing()
    }

    /** An approval as the server builds it: its row keyed by its event (`a:<id>`), its id apart. */
    private fun tool(id: String, command: String) = Post.Permit("a:$id", "Bash", command, "", permitId = id)

    private val tallCommand = "TALL-START\n" + (1..80).joinToString("\n") { "echo line $it" }

    @Test fun aShortAllowCardLandsWholeWithItsButtonsInView() {
        val ask = tool("ap1", "npm test SHORT-COMMAND")
        anAskArrives(0.dp, ask, ask.copy(settled = Settlement.Allowed), "SHORT-COMMAND", fromStart = true, buttons = str(R.string.allow))
    }

    @Test fun aShortAllowCardLandsWholeWithItsButtonsInViewKeyboardUp() {
        val ask = tool("ap1", "npm test SHORT-COMMAND")
        anAskArrives(320.dp, ask, ask.copy(settled = Settlement.Allowed), "SHORT-COMMAND", fromStart = true, buttons = str(R.string.allow))
    }

    /** Owner, 2026-11-25: "sometimes the accept card is too big and doesn't scroll all the way down automatically". */
    @Test fun aTallAllowCardIsFollowedToItsButtons() {
        val ask = tool("ap2", tallCommand)
        anAskArrives(0.dp, ask, ask.copy(settled = Settlement.Allowed), "TALL-START", fromStart = false, buttons = str(R.string.allow))
    }

    @Test fun aTallAllowCardIsFollowedToItsButtonsKeyboardUp() {
        val ask = tool("ap2", tallCommand)
        anAskArrives(320.dp, ask, ask.copy(settled = Settlement.Allowed), "TALL-START", fromStart = false, buttons = str(R.string.allow))
    }

    @Test fun aShortPlanLandsWholeWithItsButtonsInView() {
        val ask = Post.Permit("a:ap3", "ExitPlanMode", "", "", permitId = "ap3", category = PermitKind.Plan, proposal = "SHORT-PLAN: fix the test, then run it.")
        anAskArrives(0.dp, ask, ask.copy(settled = Settlement.PlanApproved), "SHORT-PLAN", fromStart = true, buttons = str(R.string.approve_plan))
    }

    /** Owner, 2026-11-26: a plan taller than the room is followed to its buttons, as an Allow card is, not shown from its start. */
    @Test fun aTallPlanIsFollowedToItsButtons() {
        val plan = "PLAN-START\n\n" + (1..60).joinToString("\n\n") { "$it. Step $it of the plan." }
        val ask = Post.Permit("a:ap4", "ExitPlanMode", "", "", permitId = "ap4", category = PermitKind.Plan, proposal = plan)
        anAskArrives(0.dp, ask, ask.copy(settled = Settlement.PlanApproved), "PLAN-START", fromStart = false, buttons = str(R.string.approve_plan))
    }

    private val question = Post.Permit(
        "a:ap5", "AskUserQuestion", "", "", permitId = "ap5", category = PermitKind.Question,
        inquiries = listOf(Inquiry("QUESTION-START: which way?", "Way", false, (1..10).map { Inquiry.Choice("Option $it", "What option $it does.") })),
    )

    @Test fun aQuestionIsFollowedToItsButtons() {
        anAskArrives(0.dp, question, question.copy(settled = Settlement.Answered), "QUESTION-START", fromStart = false, buttons = str(R.string.send_answer))
    }

    /** With the keyboard up the question is taller than the room: it's still followed to its buttons. */
    @Test fun aQuestionIsFollowedToItsButtonsKeyboardUp() {
        anAskArrives(320.dp, question, question.copy(settled = Settlement.Answered), "QUESTION-START", fromStart = false, buttons = str(R.string.send_answer))
    }
}
