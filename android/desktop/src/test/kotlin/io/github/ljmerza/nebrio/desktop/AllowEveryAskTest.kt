package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.approval
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.inPane
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.PANE_TAG
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Allow on every tool ask, the owner's choice of 2026-12-18 (the phone's since 2026-11-18, "Alerts always offer Allow"):
 * a command too long to show, a masked one, an edit, an MCP tool and a terminal's dialog all have Deny and Allow, and what's
 * cut can be opened in place ("Show all", "Fold away", the phone's words) and shut again. Through the real screen, the real
 * hub and real mutual TLS against [FakeDaemon]. Always and "Allow … for this session" stay beside the whole command only.
 */
@OptIn(ExperimentalTestApi::class)
class AllowEveryAskTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private val secret = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789"

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("atlas", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    /** A command of [n] characters (a little under, without a trailing space) made of short words. */
    private fun command(n: Int, start: String = "echo "): String = (start + (1..400).joinToString(" ") { "w$it" }).take(n).trimEnd()

    private fun only(ask: JSONObject, more: JSONObject.() -> Unit = {}) {
        d.snapshot = snapshot("atlas", sessions = listOf(session("s1", state = "your_turn", title = name) { put("workspaceName", "invoices"); more() }), approvals = listOf(ask))
    }

    private fun bash(text: String, more: JSONObject.() -> Unit = {}) =
        approval("a1", "s1", summary = "Bash: ${text.take(80)}") { put("function", "Bash").put("toolArgs", JSONObject().put("command", text)); more() }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun lastAnswer() = d.calls("POST", "/api/permits/a1").last()

    private fun foldAway() = DesktopStrings.getString(Str.query_display_less)

    /** The control that opens what's cut: the phone's "Show all 7 lines". */
    private fun ComposeUiTest.showAll() = onNode(hasText("Show all", substring = true) and hasAnyAncestor(hasTestTag(PANE_TAG)))

    private fun ComposeUiTest.allowAnswers() {
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane(Ui.refuse.text()).assertIsDisplayed()
        onNodeWithText(Ui.let.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", lastAnswer().json.getString("verdict"))
        until("the hub to have it") { Kernel.running?.approval("s1") == null }
    }

    // 1. A command over 400 characters.

    @Test fun aLongCommandHasAllowAndShowAllOpensItAndFoldAwayShutsIt() = runDesktopComposeUiTest(1200, 800) {
        val long = command(600)
        assertTrue(long.length in 590..600)
        only(bash(long))
        d.ok("POST", "/api/permits/a1")
        up()
        // Cut: not all of it on the card, Allow beside what there is, and the way to the rest.
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane("$ $long").assertDoesNotExist()
        showAll().assertIsDisplayed()
        // Opened in place: every word of it, and the way back.
        showAll().performClick()
        waitForIdle()
        inPane("$ $long").assertIsDisplayed()
        inPane(foldAway()).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Show all", substring = true).fetchSemanticsNodes().size)
        inPane(Ui.let.text()).assertIsDisplayed()
        // Shut again.
        inPane(foldAway()).performClick()
        waitForIdle()
        inPane("$ $long").assertDoesNotExist()
        showAll().assertIsDisplayed()
        // Allow answers the server as Allow beside a short command does.
        allowAnswers()
    }

    @Test fun showAllCountsTheLinesOfTheWholeNotOfWhatIsShown() = runDesktopComposeUiTest(1200, 800) {
        only(bash(command(600)))
        up()
        val said = showAll().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }
        val n = said.filter { it.isDigit() }.toInt()
        // Three lines show, 600 characters take more than four of them at this width (it showed "4 lines" when it counted what was shown).
        assertTrue(said, n >= 5)
    }

    @Test fun showAllIsReachedAndPressedWithTheKeyboard() = runDesktopComposeUiTest(1200, 800) {
        val long = command(600)
        only(bash(long))
        up()
        showAll().requestFocus()
        showAll().assertIsFocused()
        showAll().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        inPane("$ $long").assertIsDisplayed()
        inPane(foldAway()).requestFocus()
        inPane(foldAway()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        inPane("$ $long").assertDoesNotExist()
    }

    @Test fun aVeryLongCommandScrollsInsideTheCardAndKeepsItsButtonsInView() = runDesktopComposeUiTest(1200, 800) {
        val huge = command(20_000)
        only(bash(huge))
        up()
        showAll().performClick()
        waitForIdle()
        inPane(Ui.refuse.text()).assertIsDisplayed()
        inPane(Ui.let.text()).assertIsDisplayed()
        val card = inPane(Ui.let.text()).getBoundsInRoot()
        assertTrue("the buttons are in the window: ${card.bottom}", card.bottom <= 800.dp)
    }

    // 2. A token in it.

    @Test fun aCommandWithATokenHasAllowAndShowsNoSecretOpenOrShut() = runDesktopComposeUiTest(1200, 800) {
        val padded = "curl -H 'Authorization: Bearer $secret' https://example.org/" + command(700, start = "x ")
        only(bash(padded))
        d.ok("POST", "/api/permits/a1")
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        onNodeWithText(secret, substring = true).assertDoesNotExist()
        showAll().performClick()
        waitForIdle()
        // Opened, it's the whole of it, with the token hidden as the phone hides it.
        onNodeWithText(secret, substring = true).assertDoesNotExist()
        onNodeWithText("sk-ant", substring = true).assertDoesNotExist()
        inPane("•••", substring = true).assertIsDisplayed()
        inPane(command(700, start = "x "), substring = true).assertIsDisplayed()
        allowAnswers()
    }

    @Test fun aShortMaskedCommandHasAllowToo() = runDesktopComposeUiTest(1200, 800) {
        only(bash("curl -H 'Authorization: Bearer $secret' https://x"))
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        onNodeWithText(secret, substring = true).assertDoesNotExist()
        assertEquals("one in the row and one in the pane", 2, onAllNodesWithText("•••", substring = true).fetchSemanticsNodes().size)
    }

    // 3. An edit.

    @Test fun anEditHasAllowShowsTheFileAndWhatChanges() = runDesktopComposeUiTest(1200, 800) {
        only(
            approval("a1", "s1", summary = "Edit: /p/retry.kt") {
                put("function", "Edit").put("toolArgs", JSONObject().put("file_path", "/p/retry.kt").put("old_string", "val retries = 3").put("new_string", "val retries = 5"))
            },
        )
        d.ok("POST", "/api/permits/a1")
        up()
        inPane("/p/retry.kt", substring = true).assertIsDisplayed()
        inPane("val retries = 3").assertIsDisplayed()
        inPane("val retries = 5").assertIsDisplayed()
        allowAnswers()
    }

    @Test fun aLongEditIsCutAndShowAllOpensEveryLine() = runDesktopComposeUiTest(1200, 800) {
        val lines = (1..40).joinToString("\n") { "line $it of the new file" }
        only(
            approval("a1", "s1", summary = "Write: /p/new.txt") {
                put("function", "Write").put("toolArgs", JSONObject().put("file_path", "/p/new.txt").put("content", lines))
            },
        )
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane("line 1 of the new file").assertIsDisplayed()
        inPane("line 40 of the new file").assertDoesNotExist()
        showAll().assertIsDisplayed()
        showAll().performClick()
        waitForIdle()
        inPane("line 40 of the new file").assertExists()
        // However long, the way back is in view.
        inPane(foldAway()).assertIsDisplayed()
        inPane(foldAway()).performClick()
        waitForIdle()
        inPane("line 40 of the new file").assertDoesNotExist()
    }

    // 4. An MCP tool.

    @Test fun anMcpToolHasAllow() = runDesktopComposeUiTest(1200, 800) {
        only(
            approval("a1", "s1", summary = "mcp__github__create_issue: {\"title\":\"Crash on start\"}") {
                put("function", "mcp__github__create_issue").put("toolArgs", JSONObject().put("title", "Crash on start"))
            },
        )
        d.ok("POST", "/api/permits/a1")
        up()
        inPane("{\"title\":\"Crash on start\"}", substring = true).assertIsDisplayed()
        allowAnswers()
    }

    // 5. Always and "for this session" stay beside the whole command.

    @Test fun aShortWholeCommandStillOffersAlwaysAndForThisSessionAndNoShowAll() = runDesktopComposeUiTest(1200, 800) {
        only(
            approval("a1", "s1", summary = "WebFetch: https://docs.example.org/guide") {
                put("function", "WebFetch").put("toolArgs", JSONObject().put("url", "https://docs.example.org/guide"))
                put("canRemember", true).put("alwaysRules", JSONArray(listOf("WebFetch(domain:docs.example.org)"))).put("alwaysScope", "project").put("canForChat", true)
            },
        )
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane(Ui.forever.text()).assertIsDisplayed()
        inPane(DesktopStrings.getString(Str.let_chat, DesktopStrings.getString(Str.chat_action_fetch))).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Show all", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun aCutCommandHasNoAlwaysAndNoForThisSessionThoughTheServerOffersThem() = runDesktopComposeUiTest(1200, 800) {
        only(
            approval("a1", "s1", summary = "WebFetch: …") {
                put("function", "WebFetch").put("toolArgs", JSONObject().put("url", "https://docs.example.org/" + "a".repeat(600)))
                put("canRemember", true).put("alwaysRules", JSONArray(listOf("WebFetch(domain:docs.example.org)"))).put("alwaysScope", "project").put("canForChat", true)
            },
        )
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane(Ui.refuse.text()).assertIsDisplayed()
        onNodeWithText(Ui.forever.text()).assertDoesNotExist()
        onNodeWithText(DesktopStrings.getString(Str.let_chat, DesktopStrings.getString(Str.chat_action_fetch))).assertDoesNotExist()
    }

    // 6. A terminal's own dialog.

    private fun dialogSession(command: String) {
        d.snapshot = snapshot(
            "atlas",
            sessions = listOf(
                session("s1", state = "your_turn", title = name) {
                    put("workspaceName", "invoices")
                    put("tty", JSONObject().put("ref", "t1").put("computerCols", 100).put("handsetCols", 40))
                    put(
                        "dialog",
                        JSONObject().put("ref", "m1").put("heading", "Bash command").put("mainText", JSONArray(listOf("Do you want to proceed?")))
                            .put("alternatives", JSONArray().put(JSONObject().put("caption", "Yes")).put(JSONObject().put("caption", "No")))
                            .put("permission", JSONObject().put("function", "Bash command").put("invocation", command).put("inquiry", "Do you want to proceed?")),
                    )
                },
            ),
        )
    }

    @Test fun aTerminalsDialogWithALongCommandHasAllowAndShowAll() = runDesktopComposeUiTest(1200, 800) {
        val long = command(600)
        dialogSession(long)
        d.ok("POST", "/api/chats/s1/dialog")
        up()
        inPane(Ui.let.text()).assertIsDisplayed()
        inPane("$ $long").assertDoesNotExist()
        showAll().performClick()
        waitForIdle()
        inPane("$ $long").assertIsDisplayed()
        onNodeWithText(Ui.let.text()).performClick()
        until("the answer") { d.requests.any { it.method == "POST" && it.bare.endsWith("/dialog") } }
        val sent = d.requests.last { it.method == "POST" && it.bare.endsWith("/dialog") }
        assertEquals("m1", sent.json.getString("dialogRef"))
        assertEquals("its Yes", 0, sent.json.getInt("selection"))
    }

    // For looking at: the long command shut and open, in a wide window, an ordinary one and a narrow one.

    private fun ComposeUiTest.pictures(shot: String) {
        val long = command(600)
        only(bash(long))
        up()
        render("$shot-shut")
        showAll().performClick()
        waitForIdle()
        render("$shot-open")
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { pictures("allow-every-ask-1600x900") }

    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { pictures("allow-every-ask-1200x800") }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) {
        val long = command(600)
        only(bash(long))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        choose(name)
        waitForIdle()
        render("allow-every-ask-600x700-shut")
        showAll().performClick()
        waitForIdle()
        render("allow-every-ask-600x700-open")
    }

    @Test fun picturesOfAnEdit() = runDesktopComposeUiTest(1200, 800) {
        val lines = (1..40).joinToString("\n") { "line $it of the new file" }
        only(approval("a1", "s1", summary = "Write: /p/new.txt") { put("function", "Write").put("toolArgs", JSONObject().put("file_path", "/p/new.txt").put("content", lines)) })
        up()
        render("allow-every-ask-edit-shut")
        showAll().performClick()
        waitForIdle()
        render("allow-every-ask-edit-open")
    }
}
