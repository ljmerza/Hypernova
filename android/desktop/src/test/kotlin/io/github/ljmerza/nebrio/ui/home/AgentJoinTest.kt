package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AgentJoin
import io.github.ljmerza.nebrio.data.FamilyRow
import io.github.ljmerza.nebrio.data.WorkerState
import io.github.ljmerza.nebrio.data.WorkerView
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.atlasConsoleLook
import kotlin.math.abs
import io.github.ljmerza.nebrio.desktop.DesktopRig
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The thin line that joins a session's isolated sessions and agents to it (ui/home/FamilyParts.kt; owner, 2026-12-20: "the line
 * too for regular sub agents"), pixel by pixel: in a column of rows 8dp apart, as the lists lay them out, a starter's line
 * down in the indent and turning into each row, going on past the last isolated session to the starter's own agents, and an
 * isolated session's agents hanging off it by a line of their own one step further in. Where the line is, and where it isn't.
 */
@OptIn(ExperimentalTestApi::class)
class AgentJoinTest {
    private val back = Color(0xFF151413)

    /** The app's fonts and words, as the app installs them before anything is drawn. */
    @BeforeTest fun boot() {
        DesktopRig.shell
    }

    private fun agent(ref: String) = WorkerView(
        ref = ref, caption = "Agent $ref", variety = "general-purpose", condition = WorkerState.InFlight, busyWith = "Read: Parser.kt",
        launchTime = 0L, closeTime = null, units = null, callCount = null, finalWords = null,
    )

    private fun card(tag: String, row: FamilyRow<String>? = null): @Composable () -> Unit = {
        val look = atlasConsoleLook()
        Box(Modifier.testTag(tag).fillMaxWidth().height(60.dp).let { if (row == null) it else it.familyJoin(row, look) })
    }

    private fun kid(goesOn: Boolean) = FamilyRow("k", under = true, goesOn = goesOn)

    private fun ComposeUiTest.scene(content: @Composable () -> Unit) {
        setContent {
            Column(Modifier.testTag("col").width(400.dp).background(back), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(): PixelMap = onNodeWithTag("col").captureToImage().toPixelMap()
    private fun ComposeUiTest.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top.toInt()
    private fun ComposeUiTest.bottom(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom.toInt()
    private fun ComposeUiTest.px(dp: Int) = with(density) { dp.dp.roundToPx() }

    /** Where a row's line turns into it: 20dp down, or the middle of a shorter row. */
    private fun ComposeUiTest.turn(tag: String) = top(tag) + minOf(px(20), (bottom(tag) - top(tag)) / 2)

    private fun isLine(c: Color): Boolean {
        val line = Hue.textDim
        return abs(c.red - line.red) < 0.04f && abs(c.green - line.green) < 0.04f && abs(c.blue - line.blue) < 0.04f
    }

    private fun PixelMap.line(x: Int, y: Int) = isLine(this[x, y])

    /** Every pixel of the column at [x] from [from] to [to] (to excluded) is the line. */
    private fun PixelMap.unbroken(x: Int, from: Int, to: Int, what: String) {
        val gaps = (from until to).filterNot { line(x, it) }
        assertTrue(gaps.isEmpty(), "$what: no line at x=$x on y=${gaps.take(6)}")
    }

    private fun PixelMap.none(x: Int, from: Int, to: Int, what: String) {
        val drawn = (from until to).filter { line(x, it) }
        assertTrue(drawn.isEmpty(), "$what: a line at x=$x on y=${drawn.take(6)}")
    }

    private fun Agent(tag: String, join: AgentJoin?, indent: Int = 16): @Composable () -> Unit = {
        AgentFoldRow(agent(tag), now = 60_000L, onOpen = {}, modifier = Modifier.testTag(tag), indent = indent.dp, join = join)
    }

    // ─── A starter's own agents, after its isolated sessions ───

    @Test fun oneUnbrokenLineRunsFromTheStarterThroughItsIsolatedSessionsToItsAgents() = runComposeUiTest {
        scene {
            card("starter")()
            card("k1", kid(goesOn = true))()
            card("k2", kid(goesOn = true))()
            Agent("g1", AgentJoin(level = 0, goesOn = true))()
            Agent("g2", AgentJoin(level = 0, goesOn = false))()
        }
        val x = px(6)
        val img = shot()
        // Down the indent from just under the starter's card to where the last agent's line turns, gaps and all.
        img.unbroken(x, top("k1") - px(8), turn("g2"), "the line from the starter to its last agent")
        // And in none of the starter's own card above it, nor after the turn.
        img.none(x, top("starter"), bottom("starter"), "the starter's card")
        img.none(x, turn("g2") + px(2), bottom("g2"), "below the last agent's turn")
        // The turn into each row, as far as its card or row starts (16dp).
        for (row in listOf("k1", "k2", "g1", "g2")) {
            val y = turn(row)
            for (dx in 7..15) assertTrue(img.line(px(dx), y), "no turn into $row at x=$dx y=$y")
        }
    }

    @Test fun theLineEndsAtTheLastIsolatedSessionWhenTheStarterHasNoAgentsListed() = runComposeUiTest {
        scene {
            card("starter")()
            card("k1", kid(goesOn = true))()
            card("k2", kid(goesOn = false))()
        }
        val x = px(6)
        val img = shot()
        img.unbroken(x, top("k1") - px(8), turn("k2"), "the line from the starter to its last isolated session")
        img.none(x, turn("k2") + px(2), bottom("k2"), "below the last isolated session's turn")
    }

    // ─── An isolated session's own agents, one step further in ───

    @Test fun anIsolatedSessionsAgentsHangOffItByALineOfTheirOwnOneStepFurtherIn() = runComposeUiTest {
        scene {
            card("starter")()
            card("k1", kid(goesOn = true))()
            Agent("a1", AgentJoin(level = 1, goesOn = true, through = true), indent = 32)()
            Agent("a2", AgentJoin(level = 1, goesOn = false, through = true), indent = 32)()
            card("k2", kid(goesOn = false))()
        }
        val img = shot()
        // The starter's own line is not broken by the agents between its two isolated sessions: it passes behind them.
        img.unbroken(px(6), top("k1") - px(8), turn("k2"), "the starter's line past the agents of its first isolated session")
        // The isolated session's own line: from just under its card, in 16dp further, to its last agent's turn.
        img.unbroken(px(22), top("a1") - px(8), turn("a2"), "the isolated session's line to its agents")
        img.none(px(22), top("k1"), bottom("k1"), "its card")
        img.none(px(22), turn("a2") + px(2), bottom("a2"), "below its last agent")
        for (row in listOf("a1", "a2")) for (dx in 23..31) assertTrue(img.line(px(dx), turn(row)), "no turn into $row at x=$dx")
    }

    @Test fun theLineOfALastIsolatedSessionsAgentsIsTheirsAloneWhenNothingFollows() = runComposeUiTest {
        scene {
            card("starter")()
            card("k1", kid(goesOn = false))()
            Agent("a1", AgentJoin(level = 1, goesOn = false, through = false), indent = 32)()
        }
        val img = shot()
        img.unbroken(px(22), top("a1") - px(8), turn("a1"), "its line")
        img.none(px(6), top("a1") - px(8), bottom("a1"), "the starter's line, which ended at k1")
    }

    // ─── Drawn as before unless it's asked for ───

    @Test fun anAgentRowWithNoJoinDrawsNoLine() = runComposeUiTest {
        scene {
            card("starter")()
            Agent("g1", null)()
        }
        val img = shot()
        img.none(px(6), top("g1") - px(8), bottom("g1"), "a row with no join")
        assertFalse((0 until px(16)).any { x -> (top("g1") until bottom("g1")).any { y -> img.line(x, y) } }, "anything in the indent")
    }
}
