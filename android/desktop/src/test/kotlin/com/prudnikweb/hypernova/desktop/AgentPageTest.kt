package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.openFold
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.AGENT_TAG
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SHEET_TAG
import com.prudnikweb.hypernova.desktop.ui.Side
import com.prudnikweb.hypernova.desktop.ui.SheetAt
import com.prudnikweb.hypernova.desktop.ui.SidePane
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * An agent's own page in the side pane (ui/session/AgentParts.kt's parts, the phone's), through the real screen over [FakeDaemon] on
 * real mutual TLS: the three ways it opens, its words, an ask answered inside it, the fetching that stops while the window is
 * minimised, and how it closes. Pictures of it in desktop/build/renders as `agent-page-*`: a wide window, an ordinary one and a narrow one.
 */
@OptIn(ExperimentalTestApi::class)
class AgentPageTest {
    private lateinit var d: FakeDaemon
    private val shell get() = DesktopRig.shell
    private fun word(key: Str) = DesktopStrings.getString(key)

    private val mine = "Release notes"
    private val other = "Alpha release"
    private val first = "Review the parser"
    private val second = "Survey the callers"
    private val task = "Read lexer.ts and list its error messages."
    private val secondTask = "Count who calls the lexer."

    private fun events(task: String, said: String, file: String) = JSONObject().put(
        "posts",
        JSONArray()
            .put(JSONObject().put("ref", "u1").put("category", "user").put("stamp", 1_800_000_000_000L).put("content", task))
            .put(JSONObject().put("ref", "t:m1").put("category", "assistant").put("stamp", 1_800_000_000_000L).put("content", said).put("stillComing", false))
            .put(
                JSONObject().put("ref", "tu1").put("category", "call").put("stamp", 1_800_000_000_000L).put("callRef", "tu1").put("handle", "Read")
                    .put("gist", file).put("toolArgs", JSONObject().put("file_path", "/home/dev/app/$file")).put("progress", "finished")
                    .put("location", "/home/dev/app/$file"),
            ),
    ).put("pageMark", "m").put("whole", true)

    /** [secondRuns]: the second agent still runs, as the list only has agents in progress (2026-12-20); else it finished. */
    private fun board(secondRuns: Boolean = false) = JSONObject().put(
        "workers",
        JSONArray()
            .put(
                JSONObject().put("ref", "a00").put("chatRef", "s2").put("caption", first).put("variety", "Explore").put("progress", "in_flight")
                    .put("launchTime", System.currentTimeMillis() - 90_000L).put("recentTime", System.currentTimeMillis()).put("busyWith", "Read: lexer.ts")
                    .put("units", 20_100).put("callCount", 3),
            )
            .put(
                JSONObject().put("ref", "a01").put("chatRef", "s2").put("caption", second).put("variety", "general-purpose")
                    .put("progress", if (secondRuns) "in_flight" else "finished")
                    .put("launchTime", System.currentTimeMillis() - 400_000L).put("recentTime", System.currentTimeMillis() - 100_000L)
                    .apply { if (!secondRuns) put("closeTime", System.currentTimeMillis() - 100_000L) },
            ),
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = other),
                session("s2", state = "busy", title = mine) { put("busyWorkerCount", 1).put("workFolder", "/home/dev/app").put("workspaceName", "app") },
            ),
        )
        d.ok("GET", "/api/chats/s2/workers", board())
        d.ok("GET", "/api/chats/s2/posts", JSONObject().put("posts", JSONArray()))
        d.ok("GET", "/api/chats/s2/workers/a00/posts", events(task, "Opening lexer.ts first.", "lexer.ts"))
        d.ok("GET", "/api/chats/s2/workers/a01/posts", events(secondTask, "Searching for callers.", "callers.ts"))
        main { SidePane.close() }
    }

    @After fun tearDown() {
        main { SidePane.close() }
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(window: WindowState? = null) {
        setContent { CompositionLocalProvider(LocalWindowState provides window) { RootScreen(shell, reduced = true) } }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
    }

    private fun clicksAs(label: String) = SemanticsMatcher("clicks as $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

    private fun ComposeUiTest.inPage(text: String): SemanticsNodeInteraction = onNode(hasText(text) and hasAnyAncestor(hasTestTag(AGENT_TAG)))

    private fun ComposeUiTest.pageIsOpen() = runCatching { onNode(hasTestTag(AGENT_TAG)).assertExists() }.isSuccess

    private fun ComposeUiTest.openFromTheChatsCard() {
        choose(mine)
        until("the agent's card in the chat") { runCatching { onNode(clicksAs(word(Str.worker_view)) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertExists() }.isSuccess }
        onNode(clicksAs(word(Str.worker_view)) and hasAnyAncestor(hasTestTag(PANE_TAG))).performClick()
        until("the page") { pageIsOpen() }
    }

    private fun shownNow(): Side? = SidePane.shown.value

    // ── The three ways it opens ──────────────────────────────────────────────────────────────────

    @Test fun anAgentRowInTheSheetsAgentsTabOpensItsPage() = runDesktopComposeUiTest(1600, 900) {
        up()
        choose(mine)
        main { SidePane.openSheet(SheetAt.Agents) }
        val row = clicksAs(word(Str.session_sheet_open_agent)) and hasAnyAncestor(hasTestTag(SHEET_TAG))
        // The tab lists the agents at work: the one that is running.
        until("the tab's row") { runCatching { onAllNodes(row).assertCountEquals(1) }.isSuccess }
        onNode(row).performClick()
        until("the page") { pageIsOpen() }
        assertEquals(Side.Agent("s2", "a00"), shownNow())
        // In the sheet's place: the pane holds one thing.
        onNode(hasTestTag(SHEET_TAG)).assertDoesNotExist()
        inPage(first).assertIsDisplayed()
    }

    @Test fun aCardInTheChatOpensItsPage() = runDesktopComposeUiTest(1600, 900) {
        up()
        openFromTheChatsCard()
        assertEquals(Side.Agent("s2", "a00"), shownNow())
        inPage(first).assertIsDisplayed()
        // The chat is still beside it, both can be read.
        onNode(clicksAs(word(Str.worker_view)) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertIsDisplayed()
    }

    @Test fun anAgentsRowInTheListOpensItsSessionAndItsPage() = runDesktopComposeUiTest(1600, 900) {
        d.ok("GET", "/api/chats/s2/workers", board(secondRuns = true))
        up()
        openFold("s2")
        until("the agents under the row") { runCatching { onNode(hasText(second) and hasAnyAncestor(hasTestTag(LIST_TAG))).assertExists() }.isSuccess }
        onNode(hasText(second) and hasAnyAncestor(hasTestTag(LIST_TAG))).performClick()
        until("the page") { pageIsOpen() }
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
        // The row that was clicked, not the first.
        assertEquals(Side.Agent("s2", "a01"), shownNow())
        onNode(hasTestTag(SHEET_TAG)).assertDoesNotExist()
        inPage(second).assertIsDisplayed()
        inPage(secondTask).assertIsDisplayed()
    }

    @Test fun anAgentsRowInTheListOpensItsPageWhenTheSessionIsAlreadyOpen() = runDesktopComposeUiTest(1600, 900) {
        up()
        choose(mine)
        openFold("s2")
        until("the agents under the row") { runCatching { onNode(hasText(first) and hasAnyAncestor(hasTestTag(LIST_TAG))).assertExists() }.isSuccess }
        onNode(hasText(first) and hasAnyAncestor(hasTestTag(LIST_TAG))).performClick()
        until("the page") { pageIsOpen() }
        assertEquals(Side.Agent("s2", "a00"), shownNow())
    }

    // ── What it says ─────────────────────────────────────────────────────────────────────────────

    @Test fun itsWordsAreThePhonesParts() = runDesktopComposeUiTest(1600, 900) {
        up()
        openFromTheChatsCard()
        // The heading: the agent's name; the byline: its kind and the session; the strip: its state, how long, what it used; then the task and the transcript.
        until("the transcript") { runCatching { inPage(task).assertExists() }.isSuccess }
        inPage(first).assertIsDisplayed()
        // The byline is heard as one line, as on the phone.
        val kind = DesktopStrings.getString(Str.worker_sort, "Explore")
        onNode(hasContentDescription(DesktopStrings.getString(Str.worker_byline_spoken, kind, mine)) and hasAnyAncestor(hasTestTag(AGENT_TAG))).assertIsDisplayed()
        inPage(word(Str.condition_active)).assertIsDisplayed()
        inPage(word(Str.worker_task)).assertIsDisplayed()
        inPage("Opening lexer.ts first.").assertIsDisplayed()
        // Wide enough to read, a pane and not a strip.
        val width = onNode(hasTestTag(AGENT_TAG)).getBoundsInRoot().let { it.right - it.left }
        assertTrue("$width wide", width >= 400.dp)
    }

    // ── An ask inside it ─────────────────────────────────────────────────────────────────────────

    @Test fun anAskInItsTranscriptAnswersAsThePhonesDoes() = runDesktopComposeUiTest(1600, 900) {
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = other),
                session("s2", state = "busy", title = mine) { put("busyWorkerCount", 1).put("workFolder", "/home/dev/app").put("workspaceName", "app") },
            ),
            approvals = listOf(
                approval("q1", "s2", summary = "Bash: npm test") {
                    put("function", "Bash").put("workerRef", "a00").put("workerCaption", first).put("toolArgs", JSONObject().put("command", "npm test"))
                },
            ),
        )
        d.ok("POST", "/api/permits/q1")
        up()
        openFromTheChatsCard()
        until("the ask in the page") { runCatching { onNode(hasText(word(Str.let)) and hasAnyAncestor(hasTestTag(AGENT_TAG))).assertExists() }.isSuccess }
        render("agent-page-ask")
        onNode(hasText(word(Str.let)) and hasAnyAncestor(hasTestTag(AGENT_TAG))).performClick()
        until("the answer") { d.count("POST", "/api/permits/q1") == 1 }
        val req = d.calls("POST", "/api/permits/q1").last()
        assertEquals("grant", req.json.getString("verdict"))
        assertTrue("on the listener", req.overLan)
    }

    // ── The fetching ─────────────────────────────────────────────────────────────────────────────

    @Test fun fetchingStopsWhileTheWindowIsMinimisedAndGoesOnWhenItComesBack() = runDesktopComposeUiTest(1600, 900) {
        val window = WindowState()
        up(window)
        openFromTheChatsCard()
        val path = "/api/chats/s2/workers/a00/posts"
        // It runs, so it's asked for again and again.
        until("a second ask") { mainClock.advanceTimeBy(500); d.count("GET", path) >= 2 }

        main { window.isMinimized = true }
        waitForIdle()
        mainClock.advanceTimeBy(2_000)
        Thread.sleep(400)
        val whenItWentAway = d.count("GET", path)
        mainClock.advanceTimeBy(8_000)
        Thread.sleep(400)
        assertEquals("nothing asked while it's away", whenItWentAway, d.count("GET", path))

        main { window.isMinimized = false }
        waitForIdle()
        until("asked again") { mainClock.advanceTimeBy(500); d.count("GET", path) > whenItWentAway }
    }

    // ── Closing ──────────────────────────────────────────────────────────────────────────────────

    @Test fun closeReturnsToTheChat() = runDesktopComposeUiTest(1600, 900) {
        up()
        openFromTheChatsCard()
        onNode(hasText(word(Str.thread_dismiss)) and hasAnyAncestor(hasTestTag(AGENT_TAG))).performClick()
        waitForIdle()
        onNode(hasTestTag(AGENT_TAG)).assertDoesNotExist()
        assertNull(shownNow())
        onNode(clicksAs(word(Str.worker_view)) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertIsDisplayed()
    }

    @Test fun escapeClosesIt() = runDesktopComposeUiTest(1600, 900) {
        up()
        openFromTheChatsCard()
        top().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNode(hasTestTag(AGENT_TAG)).assertDoesNotExist()
        assertNull(shownNow())
    }

    @Test fun inANarrowWindowItTakesTheChatsPlaceAndBackReturnsToTheChat() = runDesktopComposeUiTest(600, 700) {
        up()
        openFromTheChatsCard()
        inPage(first).assertIsDisplayed()
        onNode(hasText(Ui.go_previous.text()) and hasAnyAncestor(hasTestTag(AGENT_TAG))).performClick()
        waitForIdle()
        onNode(hasTestTag(AGENT_TAG)).assertDoesNotExist()
        onNode(clicksAs(word(Str.worker_view)) and hasAnyAncestor(hasTestTag(PANE_TAG))).assertIsDisplayed()
    }

    @Test fun anotherSessionPutsItAway() = runDesktopComposeUiTest(1600, 900) {
        up()
        openFromTheChatsCard()
        choose(other)
        onNode(hasTestTag(AGENT_TAG)).assertDoesNotExist()
    }

    // ── Pictures ─────────────────────────────────────────────────────────────────────────────────

    @Test fun drawnInAWideAnOrdinaryAndANarrowWindow() {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                up()
                openFromTheChatsCard()
                until("the transcript") { runCatching { inPage(task).assertExists() }.isSuccess }
                val file = render("agent-page-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }
}
