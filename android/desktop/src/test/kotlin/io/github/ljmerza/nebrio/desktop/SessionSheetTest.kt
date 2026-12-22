package io.github.ljmerza.nebrio.desktop

import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.ui.components.IsMenuBox
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.SHEET_TAG
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The session sheet, the phone's own content, through the real screen over [FakeDaemon] on real mutual TLS: beside the chat in a wide window, over it in a narrow
 * one. Bypass is chosen each time, behind its think-twice card.
 */
@OptIn(ExperimentalTestApi::class)
class SessionSheetTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") }))
        d.ok("GET", "/api/chats/s1/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.openSheet() {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tab(key: Str) {
        onNodeWithText(word(key)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.inSheet(text: String) = onNode(hasText(text) and hasAnyAncestor(hasTestTag(SHEET_TAG)))

    @Test fun aWideWindowHasItBesideTheChatAndItsTabsWork() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openSheet()
        inSheet(word(Str.session_sheet_tab_overview)).assertIsDisplayed()
        inSheet("Context: 84k of 200k tokens, 42% full").assertIsDisplayed()
        tab(Str.session_sheet_title)
        inSheet(word(Str.session_sheet_id)).performScrollTo().assertIsDisplayed()
        // Both can be read: the chat's still here.
        onNodeWithText(word(Str.request_cue), substring = true).assertExists()
    }

    @Test fun aNarrowWindowHasItOverTheChatWithTheSameContent() = runDesktopComposeUiTest(900, 800) {
        up()
        openSheet()
        onNode(hasTestTag(SHEET_TAG)).assertDoesNotExist()
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertIsDisplayed()
        onNodeWithText(word(Str.thread_dismiss)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertDoesNotExist()
    }

    @Test fun theAppsMessageShowsOnACardOverTheWindowAndAClickPutsItAway() = runDesktopComposeUiTest(900, 800) {
        val words = "The terminal didn’t answer. Try again in a moment."
        val onTheCard = hasText(words) and SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        up()
        openSheet()
        shell.say(words)
        until("it's on the card") { runCatching { onNode(onTheCard).assertIsDisplayed() }.isSuccess }
        onNode(onTheCard).performClick()
        waitForIdle()
        onNode(onTheCard).assertDoesNotExist()
        assertEquals(null, shell.toast)
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertIsDisplayed()
    }

    /** The model's line in the sheet opens its picker as a box where the mouse was, not over the middle of the window; the pick goes to the server. */
    @Test fun theModelIsPickedInABoxWhereItWasPressed() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("llm", "claude-opus") })) {
            put("backends", JSONArray().put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "subscription").put("shipped", true)))
        }
        d.ok("GET", "/api/llms", JSONObject().put("backends", JSONArray().put(JSONObject().put("backendRef", "anthropic").put("comesFrom", "server").put("llms", JSONArray()
            .put(JSONObject().put("handle", "Default").put("llm", "claude-opus"))
            .put(JSONObject().put("handle", "Sonnet 5.6").put("setTo", "sonnet").put("llm", "claude-sonnet-5-6").put("about", "Most efficient"))))))
        d.ok("POST", "/api/chats/s1/llm", JSONObject().put("llm", "claude-sonnet-5-6").put("takesEffect", "immediately").put("chat", session("s1", state = "resting", title = name) { put("llm", "claude-sonnet-5-6") }))
        up()
        openSheet()
        val line = onNode(hasContentDescription(DesktopStrings.getString(Str.facts_llm_spoken, io.github.ljmerza.nebrio.data.LlmNames.short("claude-opus"))) and hasClickAction() and hasAnyAncestor(hasTestTag(SHEET_TAG)))
        line.performScrollTo()
        val pressed = line.fetchSemanticsNode().boundsInWindow.center
        line.performMouseInput { click(center) }
        waitForIdle()
        val box = onNode(SemanticsMatcher.keyIsDefined(IsMenuBox))
        until("the box") { runCatching { box.assertIsDisplayed() }.isSuccess }
        val at = box.fetchSemanticsNode().boundsInWindow
        assertTrue("a corner of it at the press: $at, $pressed", minOf(kotlin.math.abs(at.left - pressed.x), kotlin.math.abs(at.right - pressed.x)) < 12f && minOf(kotlin.math.abs(at.top - pressed.y), kotlin.math.abs(at.bottom - pressed.y)) < 12f)
        until("the models") { runCatching { onNode(hasText("Sonnet 5.6", substring = true) and hasAnyAncestor(SemanticsMatcher.keyIsDefined(IsMenuBox))).assertIsDisplayed() }.isSuccess }
        render("model-box-1700x1100")
        onNode(hasText("Sonnet 5.6", substring = true) and hasClickAction() and hasAnyAncestor(SemanticsMatcher.keyIsDefined(IsMenuBox))).performClick()
        until("it's asked") { d.count("POST", "/api/chats/s1/llm") == 1 }
        assertEquals("sonnet", d.calls("POST", "/api/chats/s1/llm").single().json.getString("llm"))
        until("the box is gone") { onAllNodes(SemanticsMatcher.keyIsDefined(IsMenuBox)).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun closeAndEscapePutItAway() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openSheet()
        inSheet(word(Str.thread_dismiss)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertDoesNotExist()
        openSheet()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText(word(Str.session_sheet_tab_overview)).assertDoesNotExist()
        // The session's still chosen: Escape only put the sheet away.
        assertEquals("s1", shell.chosen(Kernel.activeId.orEmpty()))
    }

    @Test fun bypassIsOfferedBehindItsThinkTwice() = runDesktopComposeUiTest(1700, 1100) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name) { put("workspaceName", "invoices").put("workFolder", "/home/me/invoices").put("canSkipAsking", true) }))
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        inSheet(word(Str.level_bypass)).assertIsDisplayed()
    }

    @Test fun aRefusedModeChangeSaysWhyInTheSheet() = runDesktopComposeUiTest(1700, 1100) {
        val words = "The terminal didn’t answer. Try again in a moment."
        d.on("POST", "/api/chats/s1/ask-mode") { FakeDaemon.refusal(409, "tty_occupied", words) }
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        inSheet(word(Str.level_plan)).performClick()
        until("it says why") { runCatching { inSheet(words).assertIsDisplayed() }.isSuccess }
    }

    @Test fun aModeChangeGoesToTheServer() = runDesktopComposeUiTest(1700, 1100) {
        d.ok("POST", "/api/chats/s1/ask-mode", JSONObject())
        up()
        openSheet()
        tab(Str.session_sheet_permissions)
        inSheet(word(Str.level_plan)).performClick()
        until("the mode") { d.count("POST", "/api/chats/s1/ask-mode") == 1 }
    }

    @Test fun anAgentsRowSaysItsOnThePhone() = runDesktopComposeUiTest(1700, 1100) {
        d.ok(
            "GET", "/api/chats/s1/workers",
            JSONObject().put("workers", JSONArray()).put("pipelines", JSONArray()),
        )
        up()
        openSheet()
        tab(Str.session_sheet_agents)
        inSheet(word(Str.session_sheet_no_agents)).assertIsDisplayed()
    }

    @Test fun theMcpTabAsksTheServerAndSaysItsAnswer() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openSheet()
        tab(Str.session_sheet_tab_mcp)
        until("the ask") { d.count("GET", "/api/chats/s1/tool-servers/connected") > 0 }
    }

    // Claude Code 2.1.329's "Server message", as the server sends it, under the status of the server that refused; none for one without.
    @Test fun theMcpTabShowsARefusedServersMessageUnderItsStatus() = runDesktopComposeUiTest(1700, 1100) {
        val said = "Access denied for this client: ask your administrator to add it"
        fun row(name: String, more: JSONObject.() -> Unit = {}) = JSONObject().put("handle", name).put("standing", "needs-auth").put("comesFrom", "local").put("toolCount", JSONObject.NULL)
            .put("actions", JSONArray().put("reconnect").put("disable")).put("signIn", true).apply(more)
        d.ok("GET", "/api/chats/s1/tool-servers/connected", JSONObject().put("engine", "claude").put("category", "tty").put("fromRunning", true).put("directory", "f1")
            .put("connections", JSONArray().put(row("gate403") { put("serverMessage", said) }).put(row("plain"))))
        up()
        openSheet()
        tab(Str.session_sheet_tab_mcp)
        until("the message") { runCatching { inSheet(said).assertIsDisplayed() }.isSuccess }
        inSheet("plain").assertIsDisplayed()
        assertEquals(1, onAllNodes(hasText(word(Str.smt_server_message)) and hasAnyAncestor(hasTestTag(SHEET_TAG)), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
