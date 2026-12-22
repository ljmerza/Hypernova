package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The agents mark and the rows under it, by kind (owner, 2026-12-20): the mark is a pill that is the click target, it says how many
 * isolated sessions and how many agents there are, a row under it says which it is, and only what's in progress is listed or
 * counted. Through the real screen, as AgentFoldRowsTest.
 */
@OptIn(ExperimentalTestApi::class)
class AgentFoldKindsTest {
    private lateinit var d: FakeDaemon

    private val main = "Release notes"
    private val live1 = "Check the links"
    private val live2 = "Fix the typos"
    private val ended = "Old isolated run"
    private val lonely = "Lonely starter"
    private val goneKid = "Gone isolated run"
    private val doneKid = "Finished isolated run"
    private val doneStarter = "Starter of finished runs"
    private val doneStarterKid = "Its finished isolated run"
    private val running = listOf("Review the parser", "Survey the callers", "Write the changelog")
    private val finished = listOf("Finished survey", "Broken survey")

    private fun isolated(by: String) = JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", by)

    private fun sessions() = listOf(
        session("s1", state = "resting", title = "Alpha release"),
        session("s2", state = "busy", title = main) { put("busyWorkerCount", 3) },
        session("s3", state = "busy", title = live1) { put("isolation", isolated("s2")) },
        session("s4", state = "busy", title = live2) { put("isolation", isolated("s2")) },
        session("s5", state = "over", title = ended) { put("isolation", isolated("s2")); put("closedBy", "computer_restart") },
        session("s6", state = "resting", title = lonely),
        session("s7", state = "over", title = goneKid) { put("isolation", isolated("s6")); put("closedBy", "computer_restart") },
        // Finished: the turn is done and it's ready for a new prompt, which is "Resting".
        session("s8", state = "resting", title = doneKid) { put("isolation", isolated("s2")) },
        session("s9", state = "resting", title = doneStarter),
        session("s10", state = "resting", title = doneStarterKid) { put("isolation", isolated("s9")) },
    )

    private fun worker(i: Int, name: String, progress: String) = JSONObject().put("ref", "a0$i").put("chatRef", "s2").put("caption", name)
        .put("variety", "general-purpose").put("progress", progress).put("launchTime", System.currentTimeMillis() - 90_000L - i * 60_000L)
        .put("recentTime", System.currentTimeMillis()).apply {
            if (progress == "in_flight") put("busyWith", "Read: Parser.kt") else put("closeTime", System.currentTimeMillis() - 5_000L)
        }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions())
        d.ok(
            "GET", "/api/chats/s2/workers",
            JSONObject().put(
                "workers",
                JSONArray(
                    running.mapIndexed { i, n -> worker(i, n, "in_flight") } +
                        listOf(worker(7, finished[0], "finished"), worker(8, finished[1], "broke")),
                ),
            ),
        )
        d.ok("GET", "/api/chats/s2/posts", JSONObject().put("posts", JSONArray()))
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
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 10 }
        shut()
        waitForIdle()
    }

    private val showing = "2 isolated sessions, 3 agents, show"
    private val hiding = "2 isolated sessions, 3 agents, hide"

    private fun ComposeUiTest.mark(said: String) = onNode(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasContentDescription(said))
    private fun ComposeUiTest.marks() = onAllNodes(
        hasAnyAncestor(hasTestTag(LIST_TAG)) and (hasContentDescription(", show", substring = true) or hasContentDescription(", hide", substring = true)),
    )
    private fun ComposeUiTest.has(name: String) = runCatching { row(name).assertExists() }.isSuccess
    private fun ComposeUiTest.open() {
        mark(showing).performClick()
        waitForIdle()
        until("its agents") { has(running.first()) }
    }
    private fun ComposeUiTest.inList(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring) and hasAnyAncestor(hasTestTag(LIST_TAG))).fetchSemanticsNodes().size

    // ── 2: the mark and the rows name their kinds ──

    @Test fun theMarkSaysHowManyIsolatedSessionsAndHowManyAgentsAndTheEndedOneIsNotOneOfThem() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertEquals("one mark on the list", 1, marks().fetchSemanticsNodes().size)
        mark(showing).assertExists()
    }

    @Test fun theMarkDrawsBothCountsEachByItsOwn() = runDesktopComposeUiTest(1200, 800) {
        up()
        val drawn = mark(showing).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.toString() }
        assertEquals("the two counts, isolated first", listOf("2", "3"), drawn)
    }

    @Test fun anAgentsRowHasNoTagButAnIsolatedSessionsRowSaysIsolated() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        // The owner (2026-12-20): "no need for the sub-agent chip, I know it is from the indent".
        assertEquals("no tag drawn on an agent's row", 0, inList("sub-agent"))
        // The isolated rows' own tag, as a session's row has it anywhere: the two going on, not the ended one.
        assertEquals("a tag on each isolated session's row", 2, inList("isolated"))
    }

    @Test fun aReaderHearsWhichKindAnAgentsRowIs() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        onNode(hasContentDescription(running.first(), substring = true) and hasContentDescription("sub-agent", substring = true) and hasAnyAncestor(hasTestTag(LIST_TAG))).assertExists()
    }

    // ── 3: only what's in progress ──

    @Test fun aFinishedAgentIsNeitherListedNorCounted() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        for (n in finished) assertFalse(n, has(n))
        for (n in running) assertTrue(n, has(n))
        // Three, not five.
        mark(hiding).assertExists()
    }

    @Test fun anIsolatedSessionThatEndedIsNeitherListedNorCounted() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        assertTrue(has(live1))
        assertTrue(has(live2))
        assertFalse(has(ended))
        mark(hiding).assertExists()
    }

    @Test fun anIsolatedSessionWhoseTurnFinishedIsNeitherListedNorCounted() = runDesktopComposeUiTest(1200, 800) {
        up()
        open()
        assertTrue(has(live1))
        assertTrue(has(live2))
        assertFalse(has(doneKid))
        // Two going on, not the finished one.
        mark(hiding).assertExists()
    }

    @Test fun aStarterWhoseIsolatedSessionsAllFinishedHasNoMarkAndListsNone() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertTrue(has(doneStarter))
        assertEquals("only the first session has a mark", 1, marks().fetchSemanticsNodes().size)
        open()
        assertFalse(has(doneStarterKid))
    }

    @Test fun aSessionWhoseOnlyIsolatedSessionEndedHasNoMark() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertTrue(has(lonely))
        assertEquals("only the first session has a mark", 1, marks().fetchSemanticsNodes().size)
        open()
        assertFalse(has(goneKid))
    }

    // ── 1: the mark is a pill, and the pill is the target ──

    private fun ComposeUiTest.pill() = mark(showing).fetchSemanticsNode().boundsInRoot

    @Test fun thePillIsAtLeast48dpWideAnd32dpTall() = runDesktopComposeUiTest(1200, 800) {
        up()
        val p = pill()
        assertTrue("wide enough: ${p.width / density.density}dp", p.width >= 48f * density.density - 1f)
        assertTrue("tall enough: ${p.height / density.density}dp", p.height >= 32f * density.density - 1f)
    }

    @Test fun theMarkIsAPillNotABar() = runDesktopComposeUiTest(1200, 800) {
        up()
        assertTrue(pill().height < 56f * density.density)
    }

    private fun ComposeUiTest.clickAt(at: Offset) {
        top().performMouseInput { click(at) }
        waitForIdle()
    }

    @Test fun aClickOnThePillsEdgeTogglesAndDoesNotChooseTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        val p = pill()
        clickAt(Offset(p.left + 1f * density.density, p.center.y))
        assertTrue("open", runCatching { mark(hiding).assertExists() }.isSuccess)
        assertEquals("not chosen", "", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
        val q = mark(hiding).fetchSemanticsNode().boundsInRoot
        clickAt(Offset(q.center.x, q.top + 1f * density.density))
        assertTrue("shut again", runCatching { mark(showing).assertExists() }.isSuccess)
        assertEquals("not chosen", "", shell.chosen(Kernel.activeId.orEmpty()).orEmpty())
    }

    @Test fun thePillIsDrawnWithAnOutlineAndAFillSoItReadsAsAControl() = runDesktopComposeUiTest(1200, 800) {
        up()
        val image = mark(showing).captureToImage()
        val px = image.pixels()
        fun at(x: Int, y: Int) = px[y * image.width + x]
        val mid = image.height / 2
        // The outline is on the pill's own edge; a few dp in is its fill. With nothing drawn they are one colour, the row's.
        assertNotEquals("no outline on the pill's edge", at(0, mid), at((4f * density.density).toInt(), mid))
    }

    @Test fun thePillShowsItIsAControlWhenThePointerIsOverIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        val p = pill()
        val dp = density.density
        // The pointer on the row beside the pill is the baseline: the row's own hover is in both pictures.
        top().performMouseInput { moveTo(Offset(p.left - 40f * dp, p.center.y)) }
        waitForIdle()
        val beside = mark(showing).captureToImage().pixels()
        top().performMouseInput { moveTo(p.center) }
        waitForIdle()
        val over = mark(showing).captureToImage().pixels()
        assertNotEquals("the pill looks the same with the pointer over it", beside.toList(), over.toList())
    }

    // ── Pictures: a row open with both kinds, three sizes ──

    private fun ComposeUiTest.pictures(name: String) {
        up()
        render("agent-kinds-$name-shut")
        open()
        render("agent-kinds-$name-open")
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { pictures("1600x900") }

    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { pictures("1200x800") }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) { pictures("600x700") }

    private fun ImageBitmap.pixels(): IntArray = IntArray(width * height).also { readPixels(it) }
}
