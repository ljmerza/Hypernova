package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.IsolatedCalls
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * The starts that wait for a place, in the Sessions list (owner, 2026-12-20; docs/PROTOCOL.md, "The queue"), through the real screen,
 * the real hub and a [FakeDaemon] that answers as the server does (protocol/fixtures): each a quiet row saying "queued, 2nd" with an
 * action that removes it, above the sessions, working with the mouse and the keyboard, and not there for a server with no queue.
 */
@OptIn(ExperimentalTestApi::class)
class QueuedStartsTest {
    private lateinit var d: FakeDaemon
    private var waiting = JSONArray()
    private var older = false

    private fun fixture(name: String): JSONObject = JSONObject(File("../../protocol/fixtures/$name.json").readText())
    private fun start(id: String, folder: String, task: String, place: Int) =
        JSONObject().put("id", id).put("folder", folder).put("task", task).put("queuedTime", 1_800_000_000_000L).put("place", place)
    private fun answer() = JSONObject().put("queue", waiting)

    @Before fun fresh() {
        DesktopRig.reset()
        shell.settings = false
        DesktopRig.allowSlowCpu()
        older = false
        waiting = JSONArray()
            .put(start("q-first1", "/home/me/Projects/parser", "Tidy the parser", 1))
            .put(start("q-second", "/home/me/Projects/docs", "Write the install guide", 2))
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one")))
        d.on("GET", IsolatedCalls.QUEUE) { if (older) refusal(404, "not_found", "Unknown endpoint.") else json(200, answer()) }
        for (id in listOf("q-first1", "q-second")) d.on("POST", "${IsolatedCalls.QUEUE}/$id/remove") {
            val left = JSONArray()
            for (i in 0 until waiting.length()) if (waiting.getJSONObject(i).getString("id") != id) left.put(waiting.getJSONObject(i))
            waiting = JSONArray()
            for (i in 0 until left.length()) waiting.put(left.getJSONObject(i).put("place", i + 1))
            json(200, JSONObject().put("id", id).put("isRemoved", true))
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.has(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.removes() = onAllNodes(hasText("Remove") and hasClickAction())

    @Test fun eachWaitingStartIsAQuietRowWithItsPlaceAndItsFolder() = runDesktopComposeUiTest(1200, 800) {
        up()
        until("the first row") { has("Tidy the parser") }
        assertTrue(has("queued, 1st, in parser"))
        assertTrue(has("Write the install guide"))
        assertTrue(has("queued, 2nd, in docs"))
        assertEquals("a way to remove each", 2, removes().fetchSemanticsNodes().size)
        assertTrue("the sessions are still there", has("An old one"))
        assertTrue("the server was asked", d.count("GET", IsolatedCalls.QUEUE) > 0)
    }

    @Test fun removingOneAsksTheServerAndTheOneBehindMovesUp() = runDesktopComposeUiTest(1200, 800) {
        up()
        until("the rows") { removes().fetchSemanticsNodes().size == 2 }
        removes()[0].performClick()
        until("the server was asked") { d.count("POST", "${IsolatedCalls.QUEUE}/q-first1/remove") == 1 }
        until("the row to go") { !has("Tidy the parser") }
        until("the other one to move up") { has("queued, 1st, in docs") }
        assertEquals(1, removes().fetchSemanticsNodes().size)
        assertEquals("nothing else was removed", 0, d.count("POST", "${IsolatedCalls.QUEUE}/q-second/remove"))
    }

    @Test fun theKeyboardReachesRemoveToo() = runDesktopComposeUiTest(1200, 800) {
        up()
        until("the rows") { removes().fetchSemanticsNodes().size == 2 }
        removes()[1].requestFocus()
        removes()[1].performKeyInput { pressKey(Key.Enter) }
        until("the server was asked") { d.count("POST", "${IsolatedCalls.QUEUE}/q-second/remove") == 1 }
        until("the row to go") { !has("Write the install guide") }
        assertTrue(has("Tidy the parser"))
    }

    @Test fun whenTheServerRefusesTheRowStaysAndTheServersWordsAreSaid() = runDesktopComposeUiTest(1200, 800) {
        d.on("POST", "${IsolatedCalls.QUEUE}/q-first1/remove") { refusal(409, "isolated_run_starting", "It is starting just now, so it can’t be taken out. Try again in a moment.") }
        up()
        until("the rows") { removes().fetchSemanticsNodes().size == 2 }
        removes()[0].performClick()
        until("the server's words") { has("starting just now") }
        assertTrue(has("Tidy the parser"))
    }

    @Test fun aServerWithNoQueueShowsNothingAndIsNotAskedAgain() = runDesktopComposeUiTest(1200, 800) {
        older = true
        up()
        until("the server was asked") { d.count("GET", IsolatedCalls.QUEUE) > 0 }
        Thread.sleep(300)
        waitForIdle()
        val asked = d.count("GET", IsolatedCalls.QUEUE)
        assertEquals("nothing is drawn", 0, removes().fetchSemanticsNodes().size)
        assertTrue("the sessions are", has("An old one"))
        Thread.sleep(1500)
        assertEquals("it asked once and let it be", asked, d.count("GET", IsolatedCalls.QUEUE))
    }

    @Test fun aSearchPutsThemAwayAsItDoesTheCards() = runDesktopComposeUiTest(1200, 800) {
        up()
        until("the rows") { removes().fetchSemanticsNodes().size == 2 }
        onNode(hasSetTextAction()).performTextInput("old")
        waitForIdle()
        until("them gone") { removes().fetchSemanticsNodes().isEmpty() }
        assertTrue(has("An old one"))
    }

    private fun ComposeUiTest.picture(name: String) {
        up()
        until("the rows") { removes().fetchSemanticsNodes().size == 2 }
        render("queued-starts-$name")
    }

    @Test fun drawnInAWideWindow() = runDesktopComposeUiTest(1600, 900) { picture("wide") }
    @Test fun drawnInAnOrdinaryWindow() = runDesktopComposeUiTest(1200, 800) { picture("ordinary") }
    @Test fun drawnInANarrowWindow() = runDesktopComposeUiTest(600, 700) { picture("narrow") }
}
