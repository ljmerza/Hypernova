package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.prudnikweb.hypernova.desktop.ui.ChatDrafts
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.ACTIONS_TAG
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * The phone's session menu over the window (ui/home/SessionMenuState.kt), by the mouse on a row, by the name over the open
 * session and by the keyboard, through the real screen and hub.
 */
@OptIn(ExperimentalTestApi::class)
class SessionMenuTest {
    private lateinit var d: FakeDaemon
    private fun word(key: Str) = DesktopStrings.getString(key)

    private val held = "Table of contents in PDFs"
    private val working = "Stream invoice exports"
    private val job = "Nightly dependency check"
    private val codex = "Lint the parser"
    private val ended = "Long finished"
    private val endedCodex = "An old Codex one"

    private fun sessions() = listOf(
        session("s1", state = "resting", title = held) { put("workspaceName", "quillpad").put("llm", "claude-opus-5-5").put("tty", JSONObject().put("ref", "t1")) },
        session("s2", state = "busy", title = working) { put("workspaceName", "invoices") },
        session("s3", state = "busy", title = job) { put("workspaceName", "invoices").put("runsAsJob", "job-3").put("engineBusy", true) },
        session("s4", state = "busy", title = codex) { put("engine", "codex") },
        session("s6", state = "over", title = ended),
        session("s7", state = "over", title = endedCodex) { put("engine", "codex") },
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions()) { put("backends", JSONArray().put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "subscription").put("shipped", true))) }
        DesktopRig.main { ChatDrafts.set("s1", "") }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 6 }
        waitForIdle()
    }

    /** The other mouse button on a row of the list. */
    private fun ComposeUiTest.menuOn(name: String) {
        row(name).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    /** A key where the focus is, in the window or in what's over it. */
    private fun ComposeUiTest.key(k: Key, shift: Boolean = false) {
        onAllNodes(isRoot()).onLast().performKeyInput { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(k) } else pressKey(k) }
        waitForIdle()
    }

    /** A row of the menu that's open on [name], never the pane's button of the same word. */
    private fun ComposeUiTest.item(name: String, key: Str): SemanticsNodeInteraction =
        onNode(hasText(word(key)) and hasClickAction() and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, name)))

    private fun ComposeUiTest.pick(name: String, key: Str) {
        item(name, key).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.noMenu() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).assertCountEquals(0)

    private fun ComposeUiTest.nameBox() = onNode(hasSetTextAction() and hasContentDescription(word(Str.session_name)))

    private fun ComposeUiTest.toHistory() {
        onNodeWithText(Ui.past.text()).performClick()
        waitForIdle()
    }

    // ─── The mouse on a row ───

    @Test fun theOtherButtonOpensItOnThatRowAndChoosesNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(working)
        menuOn(held)
        for (key in listOf(Str.session_rename, Str.session_menu_mode, Str.llm, Str.effort, Str.as_mcp, Str.session_restart_full, Str.session_remove)) item(held, key).assertExists()
        // No End session: it's no job.
        item(held, Str.session_stop).assertDoesNotExist()
        picture("54-session-menu")
        row(working).assertIsSelected()
        inPane(working).assertExists()
        key(Key.Escape)
        noMenu()
        row(working).assertIsSelected()
    }

    @Test fun whatIsntOfferedIsntThere() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuOn(working)
        item(working, Str.session_rename).assertExists()
        item(working, Str.session_stop).assertDoesNotExist()
        item(working, Str.session_remove).assertDoesNotExist()
        item(working, Str.session_restart_full).assertDoesNotExist()
        key(Key.Escape)
        menuOn(codex)
        item(codex, Str.session_rename).assertExists()
        item(codex, Str.session_remove).assertExists()
        item(codex, Str.session_stop).assertDoesNotExist()
        item(codex, Str.as_mcp).assertDoesNotExist()
        item(codex, Str.effort).assertDoesNotExist()
    }

    /** A screen reader is told of it, as on the phone. */
    @Test fun aRowSaysItHasAMenu() = runDesktopComposeUiTest(1200, 900) {
        up()
        assertTrue(row(held).fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
    }

    // ─── The name over the open session ───

    @Test fun aClickOnTheNameOpensIt() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(held)
        inPane(held).performClick()
        waitForIdle()
        item(held, Str.session_rename).assertIsDisplayed()
        item(held, Str.as_mcp).assertExists()
    }

    // ─── The keyboard ───

    @Test fun theMenuKeyOpensItForTheRowAndTheArrowsGoOnAfter() = runDesktopComposeUiTest(1200, 900) {
        up()
        key(Key.DirectionDown)
        val first = listOf(held, working, job, codex).single { n -> runCatching { row(n).assertIsSelected() }.isSuccess }
        key(Key.Menu)
        // Ready for the keyboard: its first row has the focus.
        item(first, Str.session_rename).assertIsFocused()
        key(Key.Escape)
        noMenu()
        row(first).assertIsSelected()
        key(Key.DirectionDown)
        val next = listOf(held, working, job, codex).single { n -> runCatching { row(n).assertIsSelected() }.isSuccess }
        assertTrue("the list still has the keys", next != first)
        key(Key.F10, shift = true)
        item(next, Str.session_rename).assertIsFocused()
    }

    @Test fun fromTheBoxItGivesTheFocusBackToTheBox() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(held)
        val box = onNode(hasTestTag(BOX_TAG) and hasSetTextAction())
        box.performClick()
        box.performTextInput("half a thought")
        key(Key.Menu)
        item(held, Str.session_rename).assertExists()
        key(Key.Escape)
        noMenu()
        box.assertIsFocused()
        box.assertTextContains("half a thought")
    }

    /** One pane at a time: the arrows move a mark, and the menu is for what's marked. */
    @Test fun inANarrowWindowTheKeyIsForTheMarkedRow() = runDesktopComposeUiTest(600, 700) {
        d.snapshot = snapshot("vega", sessions = sessions().take(1) + sessions().takeLast(5))
        up()
        key(Key.Menu)
        noMenu()
        repeat(4) { key(Key.DirectionDown) }
        key(Key.Menu)
        item(held, Str.session_rename).assertExists()
        key(Key.Escape)
        // Still the list, with nothing opened.
        row(held).assertExists()
    }

    @Test fun theKeyboardAloneRenames() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s1/retitle", JSONObject().put("chat", session("s1", state = "resting", title = "$held, twice")))
        up()
        choose(held)
        key(Key.Menu)
        key(Key.Enter)
        nameBox().assertIsFocused()
        nameBox().performTextInput(", twice")
        key(Key.Enter)
        until("the rename") { Kernel.running?.chat("s1")?.name == "$held, twice" }
        assertEquals("$held, twice", d.calls("POST", "/api/chats/s1/retitle").last().json.getString("handle"))
        waitForIdle()
        noMenu()
    }

    // ─── What it does ───

    @Test fun renameFromARowRenamesThatOne() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s1/retitle", JSONObject().put("chat", session("s1", state = "resting", title = "Contents")))
        up()
        choose(working)
        menuOn(held)
        pick(held, Str.session_rename)
        nameBox().performTextClearance()
        nameBox().performTextInput("Contents")
        onNodeWithText(word(Str.store)).performClick()
        until("the rename") { d.count("POST", "/api/chats/s1/retitle") == 1 }
        until("the new name") { Kernel.running?.chat("s1")?.name == "Contents" }
        waitForIdle()
        noMenu()
        row("Contents").assertExists()
        row(working).assertIsSelected()
    }

    @Test fun restartAtRestGoesAtOnceAndSaysSo() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s1/reboot", JSONObject().put("chat", sessions().first()))
        up()
        menuOn(held)
        pick(held, Str.session_restart_full)
        until("the restart") { d.count("POST", "/api/chats/s1/reboot") == 1 }
        until("it says so") { shell.toast == DesktopStrings.getString(Str.session_restarting, held) }
    }

    @Test fun restartAtWorkAsksFirst() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s3/relaunch", JSONObject().put("chat", sessions()[2]))
        up()
        menuOn(job)
        pick(job, Str.session_restart_full)
        onNodeWithText(DesktopStrings.getString(Str.session_restart_q, job)).assertIsDisplayed()
        onNodeWithText(word(Str.session_restart_body_work)).assertIsDisplayed()
        assertEquals(0, d.count("POST", "/api/chats/s3/relaunch"))
        onNode(hasText(word(Str.session_restart)) and hasClickAction()).performClick()
        until("the restart") { d.count("POST", "/api/chats/s3/relaunch") == 1 }
    }

    @Test fun endGoesAtOnceAndARefusalIsTheServersWords() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats/s3/end") { FakeDaemon.refusal(409, "nope", "It won't stop.") }
        up()
        menuOn(job)
        pick(job, Str.session_stop)
        until("the end") { d.count("POST", "/api/chats/s3/end") == 1 }
        until("the refusal") { shell.toast == "It won't stop." }
        waitForIdle()
        noMenu()
    }

    @Test fun removeAsksFirstAndAStrayEnterRemovesNothing() = runDesktopComposeUiTest(1200, 900) {
        d.ok("DELETE", "/api/chats/s1", JSONObject().put("chat", session("s1", state = "over", title = held)))
        up()
        menuOn(held)
        pick(held, Str.session_remove)
        onNodeWithText(DesktopStrings.getString(Str.session_delete_q, held)).assertIsDisplayed()
        onNodeWithText(word(Str.session_delete_body_terminal)).assertIsDisplayed()
        onNodeWithText(word(Str.abort)).assertIsFocused()
        key(Key.Enter)
        noMenu()
        assertEquals(0, d.count("DELETE", "/api/chats/s1"))
        menuOn(held)
        pick(held, Str.session_remove)
        onNodeWithText(word(Str.session_remove_short)).performClick()
        until("the remove") { d.count("DELETE", "/api/chats/s1") == 1 }
    }

    @Test fun modeGoesToTheServer() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/chats/s1/ask-mode", JSONObject().put("chat", sessions().first().put("askMode", "plan")))
        up()
        menuOn(held)
        pick(held, Str.session_menu_mode)
        onNodeWithText(word(Str.level_plan)).performClick()
        until("the mode") { d.count("POST", "/api/chats/s1/ask-mode") == 1 }
        assertEquals("plan", d.calls("POST", "/api/chats/s1/ask-mode").last().json.getString("askMode"))
    }

    /** The open session's pane has a model picker of its own: only the menu's shows what Claude Code asks before it switches. */
    @Test fun itsModelSwitchAsksOnce() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats/s1/llm") { r ->
            if (JSONObject(r.body).optBoolean("okToSwitch")) FakeDaemon.json(200, JSONObject().put("chat", sessions().first()).put("applies", "now"))
            else FakeDaemon.refusal(409, "confirm_switch", "Claude Code asked") { put("heading", "Switch model?").put("caution", JSONArray().put("It's cached.")) }
        }
        up()
        choose(held)
        inPane(held).performClick()
        waitForIdle()
        pick(held, Str.llm)
        until("the models") { onAllNodes(hasText("Sonnet", substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasText("Sonnet", substring = true) and hasClickAction()).onFirst().performClick()
        until("the question") { onAllNodesWithText("Switch model?").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onAllNodesWithText("Switch model?").assertCountEquals(1)
        onNodeWithText(word(Str.model_switch_ok)).performClick()
        until("the switch") { d.count("POST", "/api/chats/s1/llm") == 2 }
        until("it gone") { onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().isEmpty() }
    }

    // ─── Off the link ───

    /** As on the phone: only reconnecting it's still there, offline it isn't, from a row, the name, the keys or the pane's buttons. */
    @Test fun offlineThereIsNoneAndAnOpenOneGoes() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(held)
        menuOn(held)
        item(held, Str.session_rename).assertExists()
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
        noMenu()
        menuOn(held)
        noMenu()
        inPane(held).performClick()
        key(Key.Menu)
        noMenu()
        onNode(hasTestTag(ACTIONS_TAG)).assertDoesNotExist()
    }

    // ─── History ───

    /** Rename would resume it: not from its row, its name or the keys. The rest of what the menu offers is there. */
    @Test fun inHistoryItHasNoRename() = runDesktopComposeUiTest(1200, 900) {
        up()
        toHistory()
        menuOn(ended)
        item(ended, Str.as_mcp).assertExists()
        item(ended, Str.session_rename).assertDoesNotExist()
        item(ended, Str.session_remove).assertDoesNotExist()
        item(ended, Str.session_menu_mode).assertIsNotEnabled()
        key(Key.Escape)
        choose(ended)
        inPane(ended).performClick()
        waitForIdle()
        item(ended, Str.as_mcp).assertExists()
        item(ended, Str.session_rename).assertDoesNotExist()
        key(Key.Escape)
        key(Key.Menu)
        item(ended, Str.session_rename).assertDoesNotExist()
        item(ended, Str.as_mcp).assertExists()
        assertEquals(0, d.count("POST", "/api/chats/s6/retitle"))
    }

    @Test fun inHistoryWithNothingOfferedThereIsNoMenu() = runDesktopComposeUiTest(1200, 900) {
        up()
        toHistory()
        menuOn(endedCodex)
        noMenu()
        choose(endedCodex)
        inPane(endedCodex).performClick()
        key(Key.Menu)
        noMenu()
    }

    /** The window and what's over it, as a person sees them, in build/renders for someone to look at. */
    private fun ComposeUiTest.picture(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val out = roots.onFirst().captureToImage().toAwtImage().let { under ->
            BufferedImage(under.width, under.height, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(under, 0, 0, null) }
        }
        val over = roots.onLast()
        val at = over.fetchSemanticsNode().positionInRoot.takeIf { it.isValid() } ?: Offset.Zero
        out.createGraphics().drawImage(over.captureToImage().toAwtImage(), at.x.toInt(), at.y.toInt(), null)
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(out, "png", File(dir, "$name.png"))
    }
}
