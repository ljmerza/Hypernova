package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.HomeFolds
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeFoldPref
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.theme.TextSize
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Claude Code's fourth group on Home, Ready for review (owner, 2026-11-27: "claude agents view has 4 sections while we
 * only have 3"; DECISIONS, "Claude Code 2.1.332: Ready for review on Home"). A `claude agents` job whose pull requests
 * want the owner carries `reviewPrCount`; Home shows it first, in Claude Code's order, with the count as Claude Code
 * says it ("6 PRs"). At the owner's width (378dp) and his small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1500dp")
class HomeReviewGroupTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    private fun home(hub: Station, everywhere: Everywhere? = null, servers: ServerChoice? = null) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, TextSize.SMALL)) {
                    HomeScreen(
                        hub, project = null, onClearProject = {}, onOpen = { spy.opened += "session:$it" }, onNewSession = {},
                        settings = {}, servers = servers, everywhere = everywhere,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun said(label: Int, n: Int) = str(label).let { str(R.string.group_said, it, context.resources.getQuantityString(R.plurals.sessions_count, n, n)) }
    private fun heading(label: Int, n: Int) = hasContentDescription(said(label, n))
    private fun prs(n: Int) = context.resources.getQuantityString(R.plurals.review_prs, n, n)

    /** Two `claude agents` jobs ready for review (one still running, one stopped) beside the samples' other cards. */
    private fun withReview() = Samples.sessions() + listOf(
        Samples.session("s-review", "Sort the widgets", ChatState.Resting, 6, activity = "Opened two pull requests")
            .copy(agentJob = "j-review", agentRunning = true, reviewPrs = 6, effort = "high"),
        Samples.session("s-review1", "Bump the parser", ChatState.Resting, 45, project = "parser", activity = "CI failed on lint")
            .copy(agentJob = "j-review1", agentRunning = false, reviewPrs = 1),
    )

    @Test fun aJobFromTheServerWithPullRequestsIsReadyForReviewFirst() {
        // Through the real hub, from a FakeDaemon over mutual TLS: the session as the server sends it.
        val d = FakeDaemon("z2").also(daemons::add)
        d.snapshot = snapshot(
            "z2",
            sessions = listOf(
                session("s-ask", state = "your_turn", title = "Answer me"),
                session("s-busy", state = "busy", title = "Busy one"),
                session("s-done", state = "resting", title = "Quiet one"),
                session("s-review", state = "resting", title = "Sort the widgets") {
                    put("runsAsJob", "review01").put("engineBusy", false).put("reviewPrCount", 6)
                },
            ),
        )
        Kernel.enrolled(Enrolment(d.base, "tok-z2", "z2", "m-z2", "dev-z2"))
        until("linked") { Kernel.allHubs.isNotEmpty() && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
        val hub = Kernel.allHubs.single()
        assertEquals(6, hub.chat("s-review")!!.reviewPrs)
        assertEquals(0, hub.chat("s-done")!!.reviewPrs)
        home(hub)
        val ready = rule.topOfSaid(said(R.string.group_review, 1))
        val needs = rule.topOfSaid(said(R.string.group_needs, 1))
        val working = rule.topOfSaid(said(R.string.group_working, 1))
        val done = rule.topOfSaid(said(R.string.group_done, 1))
        assertTrue("Ready for review, Needs input, Working, Completed", ready < needs && needs < working && working < done)
        assertTrue(ready < rule.topOf("Sort the widgets") && rule.topOf("Sort the widgets") < needs)
        assertTrue("the quiet one stays Completed", rule.topOf("Quiet one") > done)
        rule.onNode(hasText("Sort the widgets")).assertExists()
        rule.onNode(hasText(prs(6), substring = true), useUnmergedTree = true).assertExists()

        // The count goes (the job is no longer ready for review): back to Completed, the group gone.
        d.push(FakeDaemon.msg("chat.changed") { put("chat", session("s-review", state = "resting", title = "Sort the widgets") { put("runsAsJob", "review01").put("engineBusy", false) }) })
        until("the count gone") { hub.chat("s-review")?.reviewPrs == 0 }
        rule.waitForIdle()
        rule.onNode(heading(R.string.group_review, 1)).assertDoesNotExist()
        assertTrue(rule.topOf("Sort the widgets") > rule.topOfSaid(said(R.string.group_done, 2)))
    }

    @Test fun oneServerAtTheSmallTextSize() {
        home(DemoStation(sessions = withReview()))
        val ready = rule.topOfSaid(said(R.string.group_review, 2))
        assertTrue(ready < rule.topOfSaid(said(R.string.group_needs, 2)))
        // A to Z within it, as in the others.
        assertTrue(rule.topOf("Bump the parser") < rule.topOf("Sort the widgets"))
        rule.onNode(hasText(prs(6), substring = true), useUnmergedTree = true).assertExists()
        rule.onNode(hasText(prs(1), substring = true), useUnmergedTree = true).assertExists()
        // TalkBack hears the count on the card.
        rule.onNode(hasContentDescription(context.resources.getQuantityString(R.plurals.review_prs_said, 6, 6), substring = true)).assertExists()
        rule.snap("home_review_group")
    }

    @Test fun itFoldsAsTheOthersDo() {
        home(DemoStation(sessions = withReview()))
        val open = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.group_open))
        val folded = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.group_folded))
        rule.onNode(heading(R.string.group_review, 2)).assert(open).performClick()
        rule.waitForIdle()
        rule.onNodeWithTextGone("Sort the widgets")
        rule.onNode(heading(R.string.group_review, 2)).assert(folded)
        rule.onNode(hasText("Fix the build")).assertExists()
        HomeFoldPref.forgetKept()
        assertEquals(setOf(HomeGroup.ReadyForReview.key), HomeFoldPref.folded(context, HomeFolds.ONE))
    }

    @Test fun allServersAtTheSmallTextSize() {
        val z2 = DemoStation(sessions = withReview())
        val shed = DemoStation(
            sessions = listOf(
                Samples.session("s-shed", "Rotate the backups", ChatState.Resting, 12, project = "backup")
                    .copy(agentJob = "j-shed", agentRunning = false, reviewPrs = 3),
                Samples.session("s-shed-done", "Prune old images", ChatState.Resting, 90, project = "backup").copy(stage = ChatStage.Over),
            ),
            approvals = emptyMap(),
        )
        val e = Everywhere(
            servers = listOf(
                ServerStatus("z2", "z2", ReachState.Open, needsYou = 2, active = true) to z2,
                ServerStatus("shed", "shed", ReachState.Open, needsYou = 0, active = false) to shed,
            ),
            pickedName = "z2", onOpen = { server, id -> spy.opened += "$server:$id" }, onNewSession = {},
        )
        home(z2, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        val ready = rule.topOfSaid(said(R.string.group_review, 3))
        assertTrue(ready < rule.topOfSaid(said(R.string.group_needs, 2)))
        assertTrue(rule.topOf("Rotate the backups") < rule.topOfSaid(said(R.string.group_needs, 2)))
        rule.onNode(hasText(prs(3), substring = true), useUnmergedTree = true).assertExists()
        rule.snap("home_review_group_all_servers")
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithTextGone(text: String) =
        onNode(hasText(text)).assertDoesNotExist()
}
