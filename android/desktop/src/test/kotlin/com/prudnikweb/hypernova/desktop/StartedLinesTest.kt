package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.theme.Hue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs

/**
 * The thin line from a session to its isolated sessions and then to its own agents (owner, 2026-12-20: "I see the line when you
 * do the isolated sessions but I want the line too for regular sub agents"), in the window's real list, through the real hub
 * over mutual TLS: one unbroken line from the starter, down past its isolated sessions to the last of its agents, turning into
 * each row; an isolated session's own agents hung off it by a line of their own one step further in; and the line stopping
 * at the last row it joins. The drawing's exact pixels are ui/home/AgentJoinTest's; here, that the list draws them where
 * the rows are. Pictures at three sizes in build/renders.
 */
@OptIn(ExperimentalTestApi::class)
class StartedLinesTest {
    private lateinit var d: FakeDaemon

    private val plain = "Alpha release"
    private val main = "Release notes"
    private val kid1 = "Check the links"
    private val kid2 = "Fix the typos"
    private val last = "Zeta cleanup"
    private val mainAgents = listOf("Review the parser", "Write the changelog")
    private val kidAgent = "Survey the callers"

    private fun isolated(by: String) = JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", by)

    private fun board(chat: String, vararg names: String) = JSONObject().put(
        "workers",
        JSONArray(names.mapIndexed { i, name ->
            JSONObject().put("ref", "$chat-a$i").put("chatRef", chat).put("caption", name).put("variety", "general-purpose").put("progress", "in_flight")
                .put("launchTime", System.currentTimeMillis() - 200_000L + i * 60_000L).put("recentTime", System.currentTimeMillis()).put("busyWith", "Read: Parser.kt")
        }),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = plain),
                session("s2", state = "busy", title = main) { put("busyWorkerCount", 2) },
                session("s3", state = "busy", title = kid1) { put("isolation", isolated("s2")); put("busyWorkerCount", 1) },
                session("s4", state = "busy", title = kid2) { put("isolation", isolated("s2")) },
                session("s5", state = "resting", title = last),
            ),
        )
        d.ok("GET", "/api/chats/s2/workers", board("s2", *mainAgents.toTypedArray()))
        d.ok("GET", "/api/chats/s3/workers", board("s3", kidAgent))
        for (s in listOf("s2", "s3")) d.ok("GET", "/api/chats/$s/posts", JSONObject().put("posts", JSONArray()))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 5 }
        DesktopRig.openFold("s2")
        DesktopRig.openFold("s3")
        waitForIdle()
        until("the agents") { has(kidAgent) && has(mainAgents.last()) }
    }

    private fun ComposeUiTest.has(name: String) = runCatching { agent(name).assertExists() }.isSuccess

    /** An agent's row as a whole, outside its indent: where its line is drawn. */
    private fun ComposeUiTest.agent(name: String) = onNode(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(name, substring = true))

    private fun ComposeUiTest.bounds(name: String): Rect = agent(name).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.px(dp: Int) = (dp * density.density).toInt()

    /** Where the line turns into an agent's row: 20dp down, or the row's middle where it is less. */
    private fun ComposeUiTest.turn(name: String) = bounds(name).let { it.top.toInt() + minOf(px(20), (it.height / 2).toInt()) }

    private fun line(c: Color): Boolean = Hue.textDim.let { l -> abs(c.red - l.red) < 0.05f && abs(c.green - l.green) < 0.05f && abs(c.blue - l.blue) < 0.05f }

    private fun PixelMap.unbroken(x: Int, from: Int, to: Int, what: String) {
        val gaps = (from until to).filterNot { line(this[x, it]) }
        assertTrue("$what: no line at x=$x on y=${gaps.take(8)} (of $from..$to)", gaps.isEmpty())
    }

    private fun PixelMap.none(x: Int, from: Int, to: Int, what: String) {
        val drawn = (from until to).filter { line(this[x, it]) }
        assertTrue("$what: a line at x=$x on y=${drawn.take(8)}", drawn.isEmpty())
    }

    @Test fun oneLineRunsFromTheStarterPastItsIsolatedSessionsToItsLastAgentAndEndsThere() = runDesktopComposeUiTest(1200, 800) {
        up()
        // A starter's own agents are one step in (16dp): the starter's column is 16dp left of them, and its line 6dp in.
        val outer = bounds(mainAgents.first()).left.toInt() - px(16)
        val x = outer + px(6)
        val img = top().captureToImage().toPixelMap()
        val firstKid = row(kid1).fetchSemanticsNode().boundsInRoot.top.toInt()
        val lastTurn = turn(mainAgents.last())
        img.unbroken(x, firstKid, lastTurn, "from the first isolated session to the starter's last agent")
        img.none(x, lastTurn + px(2), bounds(mainAgents.last()).bottom.toInt(), "past the last agent's turn")
        for (name in mainAgents) for (dx in 7..15) assertTrue("no turn into $name at x+$dx", line(img[outer + px(dx), turn(name)]))
        render("agentlines-1200x800")
    }

    @Test fun anIsolatedSessionsAgentHangsOffItByALineOfItsOwnOneStepFurtherIn() = runDesktopComposeUiTest(1200, 800) {
        up()
        val outer = bounds(mainAgents.first()).left.toInt() - px(16)
        val img = top().captureToImage().toPixelMap()
        // Its agent is 32dp in; its line is 16dp past the starter's, 22dp in.
        assertTrue("the agent is one step further in than the starter's", bounds(kidAgent).left.toInt() - outer == px(32))
        img.unbroken(outer + px(22), bounds(kidAgent).top.toInt() - px(8), turn(kidAgent), "the isolated session's line to its agent")
        for (dx in 23..31) assertTrue("no turn into its agent at x+$dx", line(img[outer + px(dx), turn(kidAgent)]))
        // The starter's line passes behind it: the next isolated session comes after.
        img.unbroken(outer + px(6), bounds(kidAgent).top.toInt() - px(8), bounds(kidAgent).bottom.toInt(), "the starter's line behind the isolated session's agent")
    }

    @Test fun aWideWindow() = runDesktopComposeUiTest(1600, 900) {
        up()
        render("agentlines-1600x900")
    }

    @Test fun aNarrowWindow() = runDesktopComposeUiTest(600, 700) {
        up()
        render("agentlines-600x700")
    }
}
