package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.AgentFolds
import io.github.ljmerza.nebrio.data.AgentFoldState
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.row
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.top
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.LIST_TAG
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The agents mark on a session's row (ui/home/AgentsMark.kt) with a pointer: a row with agents is as tall as one with the
 * same words and none, the mark is still a 48dp target (a click that is within it but past its drawing toggles the agents and
 * doesn't choose the row; on the desktop the target is the 32dp pill, so these clicks are 15dp off its centre, just inside its edge, and AgentFoldKindsTest
 * has the pill's own edge), and a click elsewhere on the row chooses it. Through the real screen, as AgentFoldRowsTest.
 */
@OptIn(ExperimentalTestApi::class)
class AgentsMarkHeightTest {
    private lateinit var d: FakeDaemon

    private val withAgents = "Notes with"
    private val without = "Notes alone"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        // The same state and the same words, to the letter's count; only the first has an agent running.
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "busy", title = withAgents) { put("busyWorkerCount", 1) },
                session("s2", state = "busy", title = without),
            ),
        )
        d.ok("GET", "/api/chats/s1/workers", JSONObject().put("workers", JSONArray()))
        d.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray()))
        shut()
    }

    @After fun tearDown() {
        shut()
        DesktopRig.reset()
        d.close()
    }

    private fun shut() {
        val server = Kernel.activeId ?: return
        val kept = AgentFoldState.keptIn(Kernel.platform.storage, server)
        for (id in AgentFolds.open(kept, server)) AgentFolds.toggle(kept, server, id)
        AgentFoldState.of(Kernel.platform.storage, server).reload()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        shut()
        waitForIdle()
    }

    private fun ComposeUiTest.mark(said: String) = onNode(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(said))
    private fun ComposeUiTest.markBounds() = mark("1 agent, show").fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.bounds(name: String) = row(name).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.clickAt(at: Offset) {
        top().performMouseInput { click(at) }
        waitForIdle()
    }

    private fun Rect.has(o: Offset) = o.x in left..right && o.y in top..bottom

    private fun ComposeUiTest.markIs(said: String) = runCatching { mark(said).assertExists() }.isSuccess

    // ── 4: the same on the desktop ──

    @Test fun aRowWithAgentsIsAsTallAsOneWithoutThem() = runDesktopComposeUiTest(1200, 800) {
        up()
        mark("1 agent, show").assertExists()
        assertEquals(bounds(without).height, bounds(withAgents).height, density.density)
    }

    @Test fun itIsStillAFingerSizedTarget() = runDesktopComposeUiTest(1200, 800) {
        up()
        val t = mark("1 agent, show").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("touch bounds $t", t.height >= 48f * density.density - 1f && t.width >= 48f * density.density - 1f)
    }

    // ── 2: the click within the target but past the drawing ──

    @Test fun aClickAboveTheGlyphInsideTheTargetTogglesAndDoesNotChooseTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        val m = markBounds()
        val at = Offset(m.center.x, m.center.y - 15f * density.density)
        assertTrue("on the row", bounds(withAgents).has(at))
        clickAt(at)
        assertTrue("open", markIs("1 agent, hide"))
        assertEquals("not chosen", "", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
    }

    @Test fun aClickBelowTheGlyphInsideTheTargetTogglesAndDoesNotChooseTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        val m = markBounds()
        val at = Offset(m.center.x, m.center.y + 15f * density.density)
        assertTrue("on the row", bounds(withAgents).has(at))
        clickAt(at)
        assertTrue("open", markIs("1 agent, hide"))
        assertEquals("not chosen", "", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
    }

    @Test fun aClickBeforeTheGlyphInsideTheTargetTogglesAndDoesNotChooseTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        val m = markBounds()
        // The mark ends the row, so beside it is the start side.
        val at = Offset(m.center.x - 22f * density.density, m.center.y)
        assertTrue("on the row", bounds(withAgents).has(at))
        clickAt(at)
        assertTrue("open", markIs("1 agent, hide"))
        assertEquals("not chosen", "", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
    }

    @Test fun aClickOnTheGlyphItselfTogglesIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        clickAt(markBounds().center)
        assertTrue("open", markIs("1 agent, hide"))
        assertEquals("", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
    }

    @Test fun aClickJustOutsideTheTargetChoosesTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        val m = markBounds()
        val at = Offset(m.center.x, m.center.y - 30f * density.density)
        assertTrue("on the row", bounds(withAgents).has(at))
        clickAt(at)
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        assertTrue("still shut", markIs("1 agent, show"))
    }

    @Test fun aClickElsewhereOnTheRowChoosesIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        val b = bounds(withAgents)
        clickAt(Offset(b.left + 60f * density.density, b.center.y))
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
        assertTrue("still shut", markIs("1 agent, show"))
    }

    // ── Pictures: the two rows beside each other, three sizes ──

    private fun ComposeUiTest.picture(name: String) {
        up()
        render("agents-mark-height-$name-shut")
        clickAt(markBounds().center)
        render("agents-mark-height-$name-open")
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { picture("1600x900") }

    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { picture("1200x800") }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) { picture("600x700") }
}
