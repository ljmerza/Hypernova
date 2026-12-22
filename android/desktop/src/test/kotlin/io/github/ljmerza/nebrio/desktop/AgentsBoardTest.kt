package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.msg
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.main
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.top
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.AGENT_TAG
import io.github.ljmerza.nebrio.desktop.ui.BOARD_TAG
import io.github.ljmerza.nebrio.desktop.ui.PANE_TAG
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.Side
import io.github.ljmerza.nebrio.desktop.ui.SidePane
import io.github.ljmerza.nebrio.ui.session.TopBarChoice
import io.github.ljmerza.nebrio.ui.session.TopBarItem
import io.github.ljmerza.nebrio.ui.session.TopBarPref
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A session's agents board in the side pane (the phone's Agents tab of the session sheet, drawn by the same part), through the real
 * screen over [FakeDaemon] on real mutual TLS: how it opens, what's on it, that it follows the server, the pointer and the keys.
 * Pictures of it in desktop/build/renders as `agents-board-*`.
 */
@OptIn(ExperimentalTestApi::class)
class AgentsBoardTest {
    private lateinit var d: FakeDaemon
    private val shell get() = DesktopRig.shell
    private fun word(key: Str) = DesktopStrings.getString(key)

    private val mine = "Release notes"
    private val quiet = "Alpha release"
    private val started = "Check the links"
    private val first = "Review the parser"
    private val second = "Survey the callers"

    private fun worker(ref: String, caption: String, doing: String, progress: String = "in_flight") =
        JSONObject().put("ref", ref).put("chatRef", "s2").put("caption", caption).put("variety", "Explore").put("progress", progress)
            .put("launchTime", System.currentTimeMillis() - if (ref == "a00") 90_000L else 60_000L).put("recentTime", System.currentTimeMillis())
            .put("busyWith", doing).apply { if (progress != "in_flight") put("closeTime", System.currentTimeMillis()) }

    private fun child(state: String) = session("s3", state = state, title = started) {
        put("workspaceName", "pages").put("busyWith", "Bash: npm run links")
        put("isolation", JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", "s2"))
    }

    @Before fun fresh() {
        DesktopRig.reset()
        main {
            shell
            TopBarPref.set(TopBarChoice.DEFAULT)
        }
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = quiet),
                session("s2", state = "busy", title = mine) { put("busyWorkerCount", 2).put("workFolder", "/home/dev/app").put("workspaceName", "app") },
                child("busy"),
            ),
        )
        d.ok("GET", "/api/chats/s2/workers", JSONObject().put("workers", JSONArray().put(worker("a00", first, "Read: lexer.ts")).put(worker("a01", second, "Grep: lexer"))))
        for (id in listOf("s1", "s2", "s3")) d.ok("GET", "/api/chats/$id/posts", JSONObject().put("posts", JSONArray()))
        for (a in listOf("a00", "a01")) d.ok("GET", "/api/chats/s2/workers/$a/posts", JSONObject().put("posts", JSONArray()).put("pageMark", "m").put("whole", true))
        main { SidePane.close() }
    }

    @After fun tearDown() {
        main {
            SidePane.close()
            TopBarPref.set(TopBarChoice.DEFAULT)
        }
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 3 }
        waitForIdle()
    }

    private fun clicksAs(label: String) = SemanticsMatcher("clicks as $label") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

    private val count get() = clicksAs(word(Str.top_bar_agents_open)) and hasAnyAncestor(hasTestTag(PANE_TAG))
    private fun ComposeUiTest.onBoard(text: String): SemanticsNodeInteraction = onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(BOARD_TAG)))
    private fun ComposeUiTest.has(text: String) = runCatching { onBoard(text).assertExists() }.isSuccess
    private fun ComposeUiTest.boardIsOpen() = runCatching { onNode(hasTestTag(BOARD_TAG)).assertExists() }.isSuccess

    private fun ComposeUiTest.openBoard() {
        choose(mine)
        fromTheCount()
    }

    private fun ComposeUiTest.fromTheCount() {
        until("the count") { runCatching { onNode(count).assertExists() }.isSuccess }
        // It's a line of the facts at the start of the chat: in a short window that's a scroll up.
        // While the chat is still loading it moves, and a line that moves under the mouse isn't clicked: again then.
        until("the board") {
            if (!boardIsOpen()) runCatching { onNode(count).performScrollTo().performClick() }
            waitForIdle()
            boardIsOpen()
        }
        until("the board with all three") { boardIsOpen() && has(first) && has(second) && has(started) }
    }

    private fun ComposeUiTest.key(k: Key) {
        top().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun ComposeUiTest.menuItem() =
        onNode(hasText(word(Str.session_rename)) and hasClickAction() and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, started)))

    /** The row of the board that holds [text]. */
    private fun ComposeUiTest.boardRow(text: String) = onNode(hasText(text, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and hasAnyAncestor(hasTestTag(BOARD_TAG)))

    @Test fun theCountOpensTheBoardWithBothAgentsAndTheIsolatedSession() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        assertEquals(Side.Board, SidePane.shown.value)
        // Who, what each is doing, and its state.
        onBoard("Read: lexer.ts").assertIsDisplayed()
        onBoard("Grep: lexer").assertIsDisplayed()
        onBoard("npm run links").assertIsDisplayed()
        onBoard(word(Str.condition_active)).assertIsDisplayed()
        // Beside the chat, which is still there to be read.
        onNode(count).assertIsDisplayed()
        val width = onNode(hasTestTag(BOARD_TAG)).getBoundsInRoot().let { it.right - it.left }
        assertTrue("$width wide", width >= 320.dp)
    }

    @Test fun theTopBarsCountOpensItToo() = runDesktopComposeUiTest(1600, 900) {
        main { TopBarPref.set(TopBarChoice.DEFAULT.set(TopBarItem.AGENTS, true)) }
        d.ok("GET", "/api/chats/s2/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("percentUsed", 20).put("precise", true))))
        up()
        choose(mine)
        val bar = SemanticsMatcher("offers the agents") { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == word(Str.top_bar_agents_open) } == true }
        until("the bar") { runCatching { onNode(bar).assertExists() }.isSuccess }
        val action = onNode(bar).fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == word(Str.top_bar_agents_open) }
        main { action.action() }
        waitForIdle()
        assertEquals(Side.Board, SidePane.shown.value)
    }

    @Test fun itFollowsTheServerAsAgentsAndSessionsFinish() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        // An agent that finishes leaves the list of those at work, as on the phone.
        d.push(msg("worker.changed") { put("worker", worker("a01", second, "Grep: lexer", "finished")) })
        until("the finished agent gone") { !has(second) && has(first) }
        // The isolated session stays, and its row says where it stands now.
        d.push(msg("chat.changed") { put("chat", child("over")) })
        until("its row says it ended") { has(word(Str.condition_concluded)) && !has("npm run links") }
        onBoard(started).assertIsDisplayed()
    }

    @Test fun aClickOnAnAgentOpensItsPage() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        boardRow(second).performClick()
        waitForIdle()
        assertEquals(Side.Agent("s2", "a01"), SidePane.shown.value)
        onNode(hasText(second) and hasAnyAncestor(hasTestTag(AGENT_TAG))).assertIsDisplayed()
    }

    @Test fun aClickOnAnIsolatedSessionOpensIt() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        boardRow(started).performClick()
        until("the session") { shell.chosen(Kernel.activeId.orEmpty()) == "s3" }
        waitForIdle()
        onNode(hasTestTag(BOARD_TAG)).assertDoesNotExist()
    }

    @Test fun theArrowsWalkTheRowsAndEnterOpensTheOneTheyAreOn() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        // The board has the keys from the start, on its first row.
        boardRow(first).assertIsFocused()
        key(Key.DirectionDown)
        boardRow(second).assertIsFocused()
        key(Key.DirectionDown)
        boardRow(started).assertIsFocused()
        key(Key.DirectionDown)
        boardRow(started).assertIsFocused()
        key(Key.DirectionUp)
        boardRow(second).assertIsFocused()
        // The list's own row hasn't moved.
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
        key(Key.Enter)
        until("the page") { SidePane.shown.value == Side.Agent("s2", "a01") }
        // And Escape shuts that page, though the row that had the keys is gone.
        key(Key.Escape)
        assertNull(SidePane.shown.value)
    }

    /** The row the keys are on can finish and leave under them: they stay on the board, not the list beside. */
    @Test fun theKeysStayOnTheBoardWhenTheirRowLeaves() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        key(Key.DirectionDown)
        boardRow(second).assertIsFocused()
        d.push(msg("worker.changed") { put("worker", worker("a01", second, "Grep: lexer", "finished")) })
        until("the finished agent gone") { !has(second) }
        waitForIdle()
        boardRow(first).assertIsFocused()
        key(Key.DirectionDown)
        boardRow(started).assertIsFocused()
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun enterOnTheIsolatedSessionOpensIt() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.Enter)
        until("the session") { shell.chosen(Kernel.activeId.orEmpty()) == "s3" }
    }

    @Test fun escapeShutsIt() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        key(Key.Escape)
        onNode(hasTestTag(BOARD_TAG)).assertDoesNotExist()
        assertNull(SidePane.shown.value)
        assertEquals("s2", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun theOtherMouseButtonOnAnIsolatedSessionHasItsMenu() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        boardRow(started).performMouseInput { rightClick() }
        until("the menu") { runCatching { menuItem().assertExists() }.isSuccess }
        // And the menu key, on the row the keys are on.
        key(Key.Escape)
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        key(Key.Menu)
        until("the menu again") { runCatching { menuItem().assertExists() }.isSuccess }
    }

    @Test fun inANarrowWindowItTakesTheChatsPlace() = runDesktopComposeUiTest(600, 700) {
        up()
        openBoard()
        // The chat is gone from under it, the count with it.
        onNode(count).assertDoesNotExist()
        onNode(hasText(Ui.go_previous.text()) and hasAnyAncestor(hasTestTag(BOARD_TAG))).performClick()
        waitForIdle()
        onNode(hasTestTag(BOARD_TAG)).assertDoesNotExist()
        onNode(count).performScrollTo().assertIsDisplayed()
    }

    @Test fun anotherSessionPutsItAway() = runDesktopComposeUiTest(1600, 900) {
        up()
        openBoard()
        choose(quiet)
        onNode(hasTestTag(BOARD_TAG)).assertDoesNotExist()
    }

    @Test fun aSessionWithNoneHasNoEntry() = runDesktopComposeUiTest(1600, 900) {
        up()
        choose(quiet)
        onNode(count).assertDoesNotExist()
    }

    @Test fun drawnInAWideAnOrdinaryAndANarrowWindow() {
        for ((w, h, label) in listOf(Triple(1600, 900, "wide"), Triple(1200, 800, "ordinary"), Triple(600, 700, "narrow"))) {
            // The session the last window chose stays chosen: in the narrow one that would hide the list.
            main { shell.choose(Kernel.activeId.orEmpty(), null) }
            DesktopRig.reset()
            runDesktopComposeUiTest(w, h) {
                up()
                choose(mine)
                until("the count") { runCatching { onNode(count).assertExists() }.isSuccess }
                onNode(count).performScrollTo()
                render("agents-board-entry-$label")
                fromTheCount()
                val file = render("agents-board-$label")
                assertTrue("$file", file.exists() && file.length() > 0)
            }
        }
    }
}
