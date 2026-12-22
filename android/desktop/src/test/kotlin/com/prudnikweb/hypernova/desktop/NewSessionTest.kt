package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.Scaled
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** New session in the pane, through the real screen and hub. */
@OptIn(ExperimentalTestApi::class)
class NewSessionTest {
    private lateinit var d: FakeDaemon
    private val path = "/home/dev/invoices"
    private val other = "/home/dev/quillpad"

    private fun project(p: String, at: Long) = JSONObject().put("location", p).put("handle", p.substringAfterLast('/')).put("recentTime", at).put("chatCount", 1)
    private fun projects() = JSONArray().put(project(path, 2_000)).put(project(other, 1_000))
    private fun started(title: String = "New one") = JSONObject().put("chat", session("n1", state = "busy", title = title) { put("workspaceName", "invoices") })
    private fun both(enabled: Boolean = true) = JSONObject().put("present", true).put("isOn", enabled)

    private fun world(more: JSONObject.() -> Unit = {}) = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one"))) {
        put("workspaces", projects())
        put("workspacesBase", "/home/dev")
        more()
    }

    @Before fun fresh() {
        DesktopRig.reset()
        ChatDefaults.typed = ""
        platform.storage.prefs("hypernova").edit().clear().apply()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = world()
        d.ok("POST", "/api/chats", started())
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(scale: Float? = null) {
        setContent { if (scale != null) Scaled(scale) { RootScreen(shell, reduced = true) } else RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.open() {
        onNodeWithText(Ui.fresh_chat.text()).performClick()
        waitForIdle()
        until("the box") { runCatching { box().assertIsFocused() }.isSuccess }
    }

    /** The prompt: the box of the pane, and on the folder pages the first there. */
    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(PANE_TAG)) and !hasTestTag(com.prudnikweb.hypernova.desktop.ui.BOX_TAG))

    private fun ComposeUiTest.press(word: String) {
        inPane(word).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.write(text: String) {
        box().performTextInput(text)
        waitForIdle()
    }

    private fun sent(): JSONObject = d.calls("POST", "/api/chats").last().json

    private fun ComposeUiTest.pictureOfTheCard(name: String) {
        waitForIdle()
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    // ─── Starting ───

    @Test fun itOpensInThePaneOnTheLatestFolderAndStartWaitsForWords() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        inPane("~/invoices").assertExists()
        inPane(Ui.begin.text()).assertIsNotEnabled()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
        render("60-new-session")
        write("Fix the export")
        inPane(Ui.begin.text()).assertIsEnabled()
    }

    @Test fun startSendsTheFolderPromptAndModeAndTheSessionIsChosen() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("Fix the export")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        val b = sent()
        assertEquals("Fix the export", b.getString("prompt"))
        assertEquals(path, b.getString("workspacePath"))
        assertEquals("default", b.getString("askMode"))
        assertFalse("nothing asked of the model", b.has("llm"))
        assertFalse(b.has("engine"))
        until("the session") { Kernel.running?.chat("n1") != null }
        waitForIdle()
        row("New one").assertIsSelected()
        inPane("New one").assertIsDisplayed()
        box().assertDoesNotExist()
        assertEquals("", ChatDefaults.typed)
    }

    /** It goes as typed, the lines after a skill too, and the server makes them the skill's arguments. */
    @Test fun aSkillAndEveryLineAfterItGoTogether() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("/review-pr check the auth")
        box().performKeyInput { keyDown(Key.ShiftLeft); pressKey(Key.Enter); keyUp(Key.ShiftLeft) }
        waitForIdle()
        write("and the tests")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("/review-pr check the auth\nand the tests", sent().getString("prompt"))
    }

    @Test fun enterStartsItAndTwoEntersStartOne() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("Fix the export")
        box().performKeyInput { pressKey(Key.Enter); pressKey(Key.Enter) }
        until("it started") { d.count("POST", "/api/chats") >= 1 }
        waitForIdle()
        assertEquals(1, d.count("POST", "/api/chats"))
    }

    @Test fun enterInAnEmptyBoxDoesNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        box().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/chats"))
    }

    @Test fun aRefusalIsTheServersWordsAndTheWordsStay() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/chats") { FakeDaemon.refusal(400, "workspace_missing", "That folder isn't there.") }
        up()
        open()
        write("Fix the export")
        press(Ui.begin.text())
        until("the refusal") { runCatching { inPane("That folder isn't there.").assertExists() }.isSuccess }
        box().assertExists()
        inPane("Fix the export").assertExists()
    }

    @Test fun cancelKeepsTheWordsForNextTime() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("Half a thought")
        press(Ui.abort.text())
        box().assertDoesNotExist()
        assertEquals("Half a thought", ChatDefaults.typed)
        open()
        inPane("Half a thought").assertExists()
    }

    @Test fun escapePutsItAwayAndARowChosenDoesToo() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        box().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        box().assertDoesNotExist()
        open()
        row("An old one").performClick()
        waitForIdle()
        box().assertDoesNotExist()
        inPane("An old one").assertIsDisplayed()
    }

    @Test fun theArrowsMoveInTheBoxNotTheList() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("Two")
        box().performKeyInput { pressKey(Key.DirectionUp); pressKey(Key.DirectionDown) }
        waitForIdle()
        box().assertExists()
        assertEquals(null, shell.chosen(Kernel.activeId!!))
    }

    @Test fun nextTimeItOpensOnTheFolderLastUsed() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.starter_alter.text())
        inPane("quillpad").performClick()
        waitForIdle()
        write("Contents")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals(other, sent().getString("workspacePath"))
        until("the form gone") { !shell.newSession }
        waitForIdle()
        open()
        inPane("~/quillpad").assertExists()
    }

    // ─── Modes ───

    @Test fun bypassAsksToThinkTwiceThenStartsThereOnceAndIsNotKept() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        for (m in listOf(Ui.level_heading_standard, Ui.level_heading_take, Ui.level_heading_plan, Ui.level_heading_auto)) inPane(m.text()).assertExists()
        press(Ui.level_heading_bypass.text())
        onNodeWithText(Ui.caution_kicker_bypass.text().uppercase()).assertIsDisplayed()
        onNodeWithText(Ui.caution_retain.text()).assertIsFocused()
        // Keep asking: it stays as it was.
        onNodeWithText(Ui.caution_retain.text()).performClick()
        waitForIdle()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
        press(Ui.level_heading_bypass.text())
        onNodeWithText(Ui.caution_employ_bypass.text()).performClick()
        waitForIdle()
        inPane(Ui.level_heading_bypass.text()).assertIsSelected()
        inPane(Ui.level_bypass_blurb.text()).assertIsDisplayed()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("bypassPermissions", sent().getString("askMode"))
    }

    @Test fun bypassIsNotKeptOnceTheFormIsPutAway() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.level_heading_bypass.text())
        onNodeWithText(Ui.caution_employ_bypass.text()).performClick()
        waitForIdle()
        inPane(Ui.level_heading_bypass.text()).assertIsSelected()
        press(Ui.abort.text())
        waitForIdle()
        open()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
    }

    @Test fun aMemoryOfBypassNeverStartsThere() = runDesktopComposeUiTest(1200, 900) {
        platform.storage.prefs("hypernova").edit().putString("newSession.startMode", "bypassPermissions").apply()
        up()
        open()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("default", sent().getString("askMode"))
    }

    // ─── What it opens on: the agent's own setting on that server, the same value the phone's sheet opens on ───

    private fun keeps(claude: String?, codex: String?) {
        d.snapshot = world {
            put("claude", JSONObject().put("present", true).apply { if (claude != null) put("startMode", claude) })
            put("codex", both().put("linked", true).apply { if (codex != null) put("startMode", codex) })
        }
    }

    @Test fun itOpensOnTheServersValueForTheChosenAgent() = runDesktopComposeUiTest(1200, 900) {
        keeps("plan", EngineKind.WORKSPACE_WRITE)
        up()
        open()
        inPane(Ui.level_heading_plan.text()).assertIsSelected()
        press(Ui.engine_worker_codex.text())
        inPane(Ui.engine_level_can_amend.text()).assertIsSelected()
        press(Ui.anthropic_agent.text())
        inPane(Ui.level_heading_plan.text()).assertIsSelected()
        // Changed here, it's this session's only: sent as picked, and nothing goes to the server's setting.
        press(Ui.level_heading_take.text())
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("acceptEdits", sent().getString("askMode"))
        assertEquals(0, d.count("POST", "/api/claude-engine"))
    }

    @Test fun aStaleOrDangerousValueOpensOnTheSafeMode() = runDesktopComposeUiTest(1200, 900) {
        keeps("bypassPermissions", "danger-full-access")
        up()
        open()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
        press(Ui.engine_worker_codex.text())
        inPane(Ui.engine_level_look_only.text()).assertIsSelected()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals(EngineKind.READ_ONLY, sent().getString("askMode"))
    }

    /** The file changed, by a row on the phone or by hand: the server says so, and the form that's up follows. */
    @Test fun itFollowsAChangeHeardFromTheServer() = runDesktopComposeUiTest(1200, 900) {
        keeps("plan", EngineKind.READ_ONLY)
        up()
        open()
        inPane(Ui.level_heading_plan.text()).assertIsSelected()
        d.push(FakeDaemon.msg("claude.changed") { put("claude", JSONObject().put("present", true).put("startMode", "acceptEdits")) })
        waitUntil(timeoutMillis = 5_000) { Kernel.running?.claude?.startMode == "acceptEdits" }
        waitForIdle()
        inPane(Ui.level_heading_take.text()).assertIsSelected()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("acceptEdits", sent().getString("askMode"))
    }

    @Test fun anOlderServerOpensOnWhatWasHere() = runDesktopComposeUiTest(1200, 900) {
        keeps(null, null)
        up()
        open()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
        press(Ui.engine_worker_codex.text())
        inPane(Ui.engine_level_look_only.text()).assertIsSelected()
    }

    @Test fun autoAsksToThinkTwiceFirstAndKeepAskingKeepsIt() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.level_heading_auto.text())
        onNodeWithText(Ui.caution_ai_mistakes.text()).assertIsDisplayed()
        onNodeWithText(Ui.caution_retain.text()).assertIsFocused()
        pictureOfTheCard("61-think-twice")
        onNodeWithText(Ui.caution_retain.text()).performClick()
        waitForIdle()
        inPane(Ui.level_heading_standard.text()).assertIsSelected()
        press(Ui.level_heading_auto.text())
        onNodeWithText(Ui.caution_employ_auto.text()).performClick()
        waitForIdle()
        inPane(Ui.level_heading_auto.text()).assertIsSelected()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("auto", sent().getString("askMode"))
    }

    @Test fun planNeedsNoSecondThought() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.level_heading_plan.text())
        inPane(Ui.level_heading_plan.text()).assertIsSelected()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("plan", sent().getString("askMode"))
    }

    // ─── Agents ───

    @Test fun whereOnlyClaudeCodeIsThereThereIsNoChoiceOfAgent() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        inPane(Ui.engine_worker_codex.text()).assertDoesNotExist()
    }

    @Test fun codexHasOnlyItsTwoModesAndIsNamed() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("codex", both()) }
        up()
        open()
        press(Ui.engine_worker_codex.text())
        inPane(Ui.engine_level_look_only.text()).assertIsSelected()
        inPane(Ui.engine_level_can_amend.text()).assertExists()
        inPane(Ui.level_heading_auto.text()).assertDoesNotExist()
        inPane(Ui.level_heading_bypass.text()).assertDoesNotExist()
        press(Ui.engine_level_can_amend.text())
        render("62-new-session-codex")
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        val b = sent()
        assertEquals("codex", b.getString("engine"))
        assertEquals("workspace-write", b.getString("askMode"))
        assertFalse(b.has("backendRef"))
    }

    // ─── Only an agent that's set up can be picked (owner, 2026-11-10; data/AgentReady.kt) ───

    private fun signedOutCodex() = both().put("linked", true).put("identity", JSONObject().put("loggedIn", false))

    @Test fun codexNotSignedInCantBePickedAndSaysWhy() = runDesktopComposeUiTest(1200, 900) {
        platform.storage.prefs("hypernova").edit().putString("newSession.agent", EngineKind.CODEX).apply()
        d.snapshot = world { put("codex", signedOutCodex()) }
        up()
        open()
        inPane(Ui.engine_worker_codex.text()).assertIsNotEnabled()
        inPane(Ui.anthropic_agent.text()).assertIsSelected()
        inPane(DesktopStrings.getString(com.prudnikweb.hypernova.data.Str.shade_codex_logged_out, "vega")).assertExists()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertFalse("a remembered Codex fell back to Claude Code", sent().optString("engine") == "codex")
    }

    @Test fun claudeCodeSignedOutStartsOnCodex() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("codex", both().put("linked", true)).put("identity", JSONObject().put("condition", "signed_out")) }
        up()
        open()
        inPane(Ui.anthropic_agent.text()).assertIsNotEnabled()
        inPane(Ui.engine_worker_codex.text()).assertIsSelected()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("codex", sent().getString("engine"))
    }

    @Test fun withNeitherReadyItSaysSoAndStartStaysOff() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("codex", signedOutCodex()).put("identity", JSONObject().put("condition", "signed_out")) }
        up()
        open()
        inPane(Ui.ns_no_agent_ready.format("vega")).assertExists()
        write("Go")
        inPane(Ui.begin.text()).assertIsNotEnabled()
        assertEquals(0, d.count("POST", "/api/chats"))
    }

    @Test fun whereOnlyCodexIsThereItGoesToCodex() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("codex", both()).put("claude", JSONObject().put("present", false)) }
        up()
        open()
        inPane(Ui.anthropic_agent.text()).assertDoesNotExist()
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("codex", sent().getString("engine"))
        assertTrue(sent().getString("askMode") in listOf("read-only", "workspace-write"))
    }

    // ─── Folders ───

    @Test fun aNewProjectGoesByItsName() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.starter_alter.text())
        inPane(Ui.fresh_workspace.text()).performClick()
        waitForIdle()
        val field = box()
        field.performTextInput("bad name!")
        waitForIdle()
        inPane(Ui.fresh_workspace_malformed.text()).assertIsDisplayed()
        inPane(Ui.starter_employ_naming.text()).assertIsNotEnabled()
        field.performTextClearance()
        field.performTextInput("ledger")
        waitForIdle()
        press(Ui.starter_employ_naming.text())
        inPane(Ui.fresh_workspace_creates.format("~/ledger").substringBefore("~"), substring = true).assertExists()
        write("Set it up")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        val b = sent()
        assertEquals("ledger", b.getJSONObject("createWorkspace").getString("handle"))
        assertFalse(b.has("workspacePath"))
    }

    @Test fun theFolderBrowserGoesInAndUsesTheOneItsOn() = runDesktopComposeUiTest(1200, 900) {
        d.on("GET", "/api/directories") { req ->
            val inner = req.query.contains("deep") || req.query.contains("%2Fdeep")
            FakeDaemon.json(
                200,
                if (inner) JSONObject().put("location", "/home/dev/deep").put("spawnedBy", "/home/dev").put("userDir", "/home/dev").put("directories", JSONArray())
                else JSONObject().put("location", "/home/dev").put("userDir", "/home/dev").put("directories", JSONArray().put(JSONObject().put("handle", "deep").put("location", "/home/dev/deep"))),
            )
        }
        up()
        open()
        press(Ui.starter_alter.text())
        inPane(Ui.ns_browse.text()).performClick()
        waitForIdle()
        until("the folders") { runCatching { inPane("deep").assertExists() }.isSuccess }
        render("63-folder-browser")
        inPane("deep").performClick()
        until("inside it") { runCatching { inPane(Ui.ns_use_folder.format("deep")).assertExists() }.isSuccess }
        press(Ui.ns_use_folder.format("deep"))
        write("Go")
        press(Ui.begin.text())
        until("it started") { d.count("POST", "/api/chats") == 1 }
        assertEquals("/home/dev/deep", sent().getString("workspacePath"))
    }

    @Test fun theProjectsAreFoundByAFewLetters() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        press(Ui.starter_alter.text())
        render("64-project-picker")
        box().performTextInput("quil")
        waitForIdle()
        inPane("quillpad").assertExists()
        inPane("invoices").assertDoesNotExist()
    }

    // ─── When it can't ───

    @Test fun whileTheServerIsAwayStartWaitsAndSaysSo() = runDesktopComposeUiTest(1200, 900) {
        up()
        open()
        write("Words")
        d.down = true
        d.closeSocket()
        until("away", timeoutMs = 90_000) { Kernel.running?.reach?.condition != com.prudnikweb.hypernova.data.ReachState.Open }
        waitForIdle()
        inPane(Ui.begin_computer_absent.text()).assertExists()
        inPane(Ui.begin.text()).assertIsNotEnabled()
    }

    @Test fun aSubscriptionAtRestSaysWhyAndNothingStartsElsewhereUnsaid() = runDesktopComposeUiTest(1200, 900) {
        d.snapshot = world { put("identity", JSONObject().put("condition", "signed_out")) }
        up()
        open()
        inPane(Ui.fresh_chat_put_backend.format(Ui.reason_logged_out.format("vega"))).assertExists()
    }

    // ─── Sizes ───

    @Test fun narrowIsOnePaneWithAWayBack() = runDesktopComposeUiTest(600, 600) {
        up()
        open()
        row("An old one").assertDoesNotExist()
        render("65-new-session-narrow")
        press(Ui.go_previous.text())
        row("An old one").assertExists()
    }

    @Test fun theSmallestWindowStillStarts() = runDesktopComposeUiTest(520, 420) {
        up()
        open()
        write("Go")
        box().performKeyInput { pressKey(Key.Enter) }
        until("it started") { d.count("POST", "/api/chats") == 1 }
    }

    @Test fun a4kWindowAt2xHasBothPanes() = runDesktopComposeUiTest(3840, 2160) {
        up(scale = 2f)
        open()
        onNode(hasText("An old one") and hasAnyAncestor(hasTestTag(LIST_TAG))).assertIsDisplayed()
        render("66-new-session-4k")
    }
}
