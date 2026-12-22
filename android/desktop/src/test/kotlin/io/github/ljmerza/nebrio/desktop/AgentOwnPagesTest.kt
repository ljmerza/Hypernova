package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.render
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val NEWER = """{"engine":"claude","present":true,"release":"2.1.316","inFlight":0,"phrase":"the native installer","track":"latest","selfUpgrades":true,"latest":"2.1.320","newer":true,"canUpgrade":true,"effect":"Running sessions stay on their version."}"""
private const val CODEX_VERSION = """{"engine":"codex","present":true,"release":"0.99.1","inFlight":0}"""
private const val SKILLS = """{"engine":"claude","directory":"home","conditions":["enabled","name-only","user-invocable-only","inactive"],"directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],
 "abilities":[{"handle":"mine","about":"One of mine.","comesFrom":"user","condition":"enabled","units":5},{"handle":"hello:greet","shownName":"greet","about":"Says hello.","comesFrom":"plugin","condition":"enabled","units":4,"lockedBy":"plugin"}]}"""
private const val CODEX_SKILLS = """{"engine":"codex","directory":"home","conditions":["enabled","inactive"],"directories":[{"ref":"home","handle":"~"}],"abilities":[{"handle":"imagegen","shownName":"Image Gen","about":"Makes images.","comesFrom":"built-in","condition":"enabled"}]}"""
private const val ENV = """{"engine":"claude","directory":"home","directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],
 "documents":[{"reach":"user","place":"~/.claude/settings.json","condition":"fine","digest":"h1"}],
 "vars":[{"handle":"EDITOR","reach":"user","setTo":"vim","isHidden":false},{"handle":"DEBUG_ON","reach":"user","setTo":"1","isToggle":true}],"notShown":2}"""
private const val CODEX_ENV = """{"engine":"codex","directory":"home","directories":[],"documents":[{"reach":"user","place":"~/.codex/config.toml","condition":"fine","digest":"c1"}],"vars":[{"handle":"CODEX_ONLY","reach":"user","setTo":"yes","isHidden":false}]}"""
private const val RAW = """{"reach":"user","directories":[{"ref":"home","handle":"~"}],"place":"~/.claude/settings.json","condition":"fine","digest":"d1","content":"{\n  \"model\": \"opus\"\n}\n","maskText":"***","notShown":0}"""

/**
 * An agent's own pages in Settings on a computer: Version, Skills, Environment variables and the raw settings files, each
 * opened, read, changed, refused and left through the real Settings, over real mutual TLS against [FakeDaemon].
 */
@OptIn(ExperimentalTestApi::class)
class AgentOwnPagesTest {
    private lateinit var d: FakeDaemon
    private var codex = true
    private var claude = true

    @Before fun fresh() {
        DesktopRig.reset()
        DesktopRig.allowSlowCpu()
        shell.settings = false
        // A page left open by the test before would be what Settings opens on.
        shell.settingsPage = null
        codex = true
        claude = true
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        // A page left open by the test before would be what Settings opens on.
        shell.settingsPage = null
        d.close()
    }

    private fun serve() {
        d.on("GET", "/api/engines/release") { json(200, JSONObject(if (it.query.contains("engine=codex")) CODEX_VERSION else """{"engine":"claude","present":true,"release":"2.1.316","inFlight":0}""")) }
        d.on("POST", "/api/engines/release/look") { json(200, JSONObject(NEWER)) }
        d.on("POST", "/api/engines/release/upgrade") { json(200, JSONObject(NEWER).put("newer", false).put("canUpgrade", false).put("chore", JSONObject().put("condition", "updated").put("sentence", "Now on 2.1.320."))) }
        d.on("GET", "/api/engines/abilities") { json(200, JSONObject(if (it.query.contains("engine=codex")) CODEX_SKILLS else SKILLS)) }
        d.ok("POST", "/api/engines/abilities", JSONObject().put("success", true))
        d.on("GET", "/api/engines/env-vars") { json(200, JSONObject(if (it.query.contains("engine=codex")) CODEX_ENV else ENV)) }
        d.ok("POST", "/api/engines/env-vars", JSONObject().put("success", true))
        d.ok("POST", "/api/engines/env-vars/drop", JSONObject().put("success", true))
        d.on("GET", "/api/engines/settings-file") { json(200, JSONObject(RAW)) }
        d.ok("POST", "/api/engines/settings-file", JSONObject().put("altered", true).put("digest", "d2"))
    }

    /** Paired, and Settings open. */
    private fun ComposeUiTest.up() {
        d.snapshot = snapshot("vega") {
            put("claude", JSONObject().put("present", claude))
            put("codex", JSONObject().put("present", codex).put("isOn", codex).put("linked", codex))
        }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        onNodeWithText(Ui.desk_settings.text()).performClick()
        waitForIdle()
    }

    private fun str(key: Str, vararg args: Any): String = if (args.isEmpty()) Kernel.platform.strings.getString(key) else Kernel.platform.strings.getString(key, *args)

    private fun ComposeUiTest.shows(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.see(text: String) = until("\"$text\" on screen") { shows(text) }

    private fun ComposeUiTest.click(node: SemanticsNodeInteraction) {
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tap(text: String) {
        see(text)
        click(onAllNodes(hasText(text)).onFirst())
    }

    /** A confirm's button: it's in a window over the page. */
    private fun ComposeUiTest.answer(text: String) {
        onAllNodes(hasText(text)).onLast().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.escape() {
        onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    private fun ComposeUiTest.back() = click(onNodeWithText(Ui.go_previous.text()))

    /**
     * The agent's page with its version on it. The version's rows arrive after the page does and push the rows below them
     * down, and a row that moves while the mouse is on it isn't clicked. An older server has no version: its words for
     * that are what arrives.
     */
    private fun ComposeUiTest.loaded() = until("the version on the page") {
        shows("2.1.316") || shows("0.99.1") || shows(str(Str.av_too_old, "vega", str(Str.engine_worker_claude)))
    }

    private fun ComposeUiTest.claudePage() {
        tap(Ui.desk_agent_claude_row.text())
        loaded()
    }

    private fun ComposeUiTest.codexPage() {
        tap(Ui.desk_agent_codex_row.text())
        loaded()
    }

    // A row of the agent's page, which may just have been come back to, so loading again.
    private fun ComposeUiTest.pageRow(text: String) {
        loaded()
        tap(text)
    }

    private fun ComposeUiTest.skills() = pageRow(str(Str.as_skills_manage))
    private fun ComposeUiTest.env() = pageRow(str(Str.env_row))
    private fun ComposeUiTest.raw() = pageRow(Ui.desk_agent_raw_row.text())

    private fun posted(path: String): JSONObject = JSONObject(d.calls("POST", path).last().body)

    private fun ComposeUiTest.posts(path: String, count: Int = 1) = until("$count POST $path") { d.count("POST", path) >= count }

    // ─── 1. The rows, the agent's page, Back ────────────────────────────────

    @Test fun eachAgentTheServerHasGetsARowAndAPageWithVersionFirst() = runDesktopComposeUiTest(1200, 800) {
        serve()
        up()
        see(Ui.desk_agent_claude_row.text())
        see(Ui.desk_agent_codex_row.text())
        claudePage()
        see(str(Str.as_title_claude))
        see("2.1.316")
        see(str(Str.as_skills_manage))
        see(str(Str.env_row))
        see(Ui.desk_agent_raw_row.text())
        see(str(Str.as_mcp_manage))
        see(str(Str.as_plugins_manage))
        back()
        see(Ui.desk_agent_claude_row.text())
        codexPage()
        see(str(Str.as_title_codex))
        see("0.99.1")
        assertFalse("2.1.316", shows("2.1.316"))
        assertFalse("Codex has no JSON files", shows(Ui.desk_agent_raw_row.text()))
        assertTrue(d.calls("GET", "/api/engines/release").last().query.contains("engine=codex"))
        escape()
        see(Ui.desk_agent_codex_row.text())
    }

    @Test fun aServerWithoutCodexHasNoCodexRow() = runDesktopComposeUiTest(900, 900) {
        codex = false
        serve()
        up()
        see(Ui.desk_agent_claude_row.text())
        assertFalse(shows(Ui.desk_agent_codex_row.text()))
    }

    @Test fun aServerWithoutClaudeCodeHasNoRowForIt() = runDesktopComposeUiTest(900, 900) {
        claude = false
        serve()
        up()
        see(Ui.desk_agent_codex_row.text())
        assertFalse(shows(Ui.desk_agent_claude_row.text()))
    }

    // ─── Version ────────────────────────────────────────────────────────────

    @Test fun versionChecksAndUpdatesOnlyAfterItsConfirm() = runDesktopComposeUiTest(1200, 800) {
        serve()
        up()
        claudePage()
        tap(str(Str.av_check))
        see("2.1.320")
        tap(str(Str.av_update, "2.1.320"))
        see(str(Str.pl_run_title, "vega"))
        answer(Ui.abort.text())
        assertEquals(0, d.count("POST", "/api/engines/release/upgrade"))
        tap(str(Str.av_update, "2.1.320"))
        see(str(Str.pl_run_action))
        answer(str(Str.pl_run_action))
        posts("/api/engines/release/upgrade")
        assertEquals("claude", posted("/api/engines/release/upgrade").getString("engine"))
        assertTrue(posted("/api/engines/release/upgrade").getBoolean("confirmRun"))
        see("Now on 2.1.320.")
    }

    @Test fun aRefusedCheckSaysTheServersWords() = runDesktopComposeUiTest(900, 900) {
        serve()
        d.on("POST", "/api/engines/release/look") { refusal(409, "busy", "An update is already running.") }
        up()
        claudePage()
        tap(str(Str.av_check))
        see("An update is already running.")
    }

    // ─── Skills ─────────────────────────────────────────────────────────────

    @Test fun skillsStandBesideTheirDetailsAndAStateIsSent() = runDesktopComposeUiTest(1600, 900) {
        serve()
        up()
        claudePage()
        skills()
        see("One of mine.")
        see(Ui.desk_skill_pick.text())
        tap("mine")
        see(str(Str.sk_name_only_body))
        val list = onAllNodes(hasText("greet")).onFirst().getBoundsInRoot()
        val detail = onNodeWithText(str(Str.sk_name_only_body)).getBoundsInRoot()
        assertTrue("beside each other", detail.left > list.right)
        tap(str(Str.sk_user_only))
        posts("/api/engines/abilities")
        assertEquals("mine", posted("/api/engines/abilities").getString("handle"))
        assertEquals("user-invocable-only", posted("/api/engines/abilities").getString("condition"))
        // The details stay where they are.
        see(str(Str.sk_name_only_body))
        // Escape goes back a step: the details, the page, the agent's page.
        escape()
        see(Ui.desk_skill_pick.text())
        escape()
        see(str(Str.as_title_claude))
        see("2.1.316")
        escape()
        see(Ui.desk_agent_claude_row.text())
    }

    @Test fun aNarrowWindowPutsASkillsDetailsInTheListsPlaceAndBackReturns() = runDesktopComposeUiTest(600, 700) {
        serve()
        up()
        claudePage()
        skills()
        tap("mine")
        see(str(Str.sk_name_only_body))
        assertFalse(shows("Says hello."))
        back()
        see("Says hello.")
        tap("greet")
        see(str(Str.sk_lock_plugin))
        assertFalse(shows(str(Str.sk_off_body)))
        escape()
        see("One of mine.")
        back()
        see("2.1.316")
    }

    @Test fun theFolderIsPickedFromABoxUnderItAndARefusalIsSaid() = runDesktopComposeUiTest(1200, 800) {
        serve()
        d.on("POST", "/api/engines/abilities") { refusal(409, "cli_failed", "Claude Code didn't change that skill.") }
        up()
        claudePage()
        skills()
        tap("mine")
        tap(str(Str.sk_off))
        see("Claude Code didn't change that skill.")
        val card = onNodeWithText(str(Str.mcp_folder)).getBoundsInRoot()
        tap(str(Str.mcp_folder))
        see("parser")
        val row = onAllNodes(hasText("parser")).onLast().fetchSemanticsNode()
        assertTrue("under the button, not in the middle of the window", row.positionInWindow.y < card.bottom.value + 200)
        escape()
        assertFalse(shows("parser"))
        see("One of mine.")
        tap(str(Str.mcp_folder))
        answer("parser")
        until("asked for the folder") { d.calls("GET", "/api/engines/abilities").any { it.query.contains("directory=f1") } }
    }

    @Test fun codexSkillsAreItsOwnWithNoFolder() = runDesktopComposeUiTest(1200, 800) {
        serve()
        up()
        codexPage()
        skills()
        see("Image Gen")
        assertFalse(shows("One of mine."))
        assertFalse(shows(str(Str.mcp_folder)))
        tap("Image Gen")
        assertFalse(shows(str(Str.sk_name_only)))
        tap(str(Str.sk_off))
        posts("/api/engines/abilities")
        assertEquals("codex", posted("/api/engines/abilities").getString("engine"))
        assertEquals("inactive", posted("/api/engines/abilities").getString("condition"))
    }

    // ─── Environment variables ──────────────────────────────────────────────

    @Test fun variablesAreListedChangedAddedAndDeletedWithTheirConfirms() = runDesktopComposeUiTest(1600, 900) {
        serve()
        d.on("POST", "/api/engines/env-vars") {
            if (JSONObject(it.body).optBoolean("confirmRun")) json(200, JSONObject().put("success", true))
            else refusal(409, "confirm_run", "DEBUG_ON would be turned off.")
        }
        up()
        claudePage()
        env()
        see("EDITOR")
        see("vim")
        see(Kernel.platform.strings.getQuantityString(Plural.as_hidden, 2, 2))
        assertTrue("the form beside the list", onNodeWithText(str(Str.env_add_hint)).getBoundsInRoot().left > onNodeWithText("EDITOR").getBoundsInRoot().right)
        click(onNodeWithContentDescription(str(Str.env_switch, "DEBUG_ON")))
        see("DEBUG_ON would be turned off.")
        answer(str(Str.env_check_action))
        posts("/api/engines/env-vars", 2)
        assertTrue(posted("/api/engines/env-vars").getBoolean("flip"))
        assertTrue(posted("/api/engines/env-vars").getBoolean("confirmRun"))
        click(onNodeWithContentDescription(str(Str.env_delete, "EDITOR")))
        see(str(Str.env_delete_title, "EDITOR"))
        answer(Ui.abort.text())
        assertEquals(0, d.count("POST", "/api/engines/env-vars/drop"))
        click(onNodeWithContentDescription(str(Str.env_delete, "EDITOR")))
        answer(str(Str.env_delete_action))
        posts("/api/engines/env-vars/drop")
        // A value's form takes the adding form's place, and Escape gives it back.
        tap("EDITOR")
        see(str(Str.env_save))
        assertFalse(shows(str(Str.env_add_hint)))
        escape()
        see(str(Str.env_add_hint))
        tap("EDITOR")
        onNode(hasSetTextAction() and hasContentDescription(str(Str.env_new_value))).performTextReplacement("nano")
        tap(str(Str.env_save))
        posts("/api/engines/env-vars", 3)
        see(str(Str.env_check_action))
        answer(str(Str.env_check_action))
        posts("/api/engines/env-vars", 4)
        assertEquals("nano", posted("/api/engines/env-vars").getString("setTo"))
        onNode(hasSetTextAction() and hasContentDescription(str(Str.env_add_name))).performTextInput("NEW_ONE")
        onNode(hasSetTextAction() and hasContentDescription(str(Str.env_add_value))).performTextInput("x")
        tap(str(Str.env_add))
        posts("/api/engines/env-vars", 5)
        see(str(Str.env_check_action))
        answer(str(Str.env_check_action))
        posts("/api/engines/env-vars", 6)
        assertEquals("NEW_ONE", posted("/api/engines/env-vars").getString("handle"))
        back()
        see("2.1.316")
    }

    @Test fun aRefusedVariableSaysWhyAndCodexKeepsItsOwn() = runDesktopComposeUiTest(600, 700) {
        serve()
        d.on("POST", "/api/engines/env-vars") { refusal(409, "changed", "The file changed meanwhile.") }
        up()
        codexPage()
        env()
        see("CODEX_ONLY")
        assertFalse(shows("EDITOR"))
        tap("CODEX_ONLY")
        see(str(Str.env_save))
        tap(str(Str.env_save))
        see("The file changed meanwhile.")
        assertEquals("codex", posted("/api/engines/env-vars").getString("engine"))
        back()
        see("0.99.1")
    }

    @Test fun aMarkSaysWhatItIsUnderThePointer() = runDesktopComposeUiTest(900, 900) {
        serve()
        up()
        claudePage()
        env()
        see("EDITOR")
        val words = str(Str.env_delete, "EDITOR")
        assertFalse(shows(words))
        onNodeWithContentDescription(words).performMouseInput { moveTo(center) }
        see(words)
    }

    // ─── The raw files ──────────────────────────────────────────────────────

    private fun ComposeUiTest.line() = onAllNodes(hasSetTextAction()).onFirst()

    private fun SemanticsNodeInteraction.config() = fetchSemanticsNode().config

    @Test fun aFileIsReadSelectedWithTheMouseAndSavedAfterItsConfirm() = runDesktopComposeUiTest(1600, 900) {
        serve()
        d.on("POST", "/api/engines/settings-file") {
            if (JSONObject(it.body).optBoolean("confirmRun")) json(200, JSONObject().put("altered", true).put("digest", "d2"))
            else refusal(409, "confirm_run", "The model would change.")
        }
        up()
        claudePage()
        raw()
        see("~/.claude/settings.json")
        see("opus")
        assertTrue("the text beside the files", line().getBoundsInRoot().left > onNodeWithText(str(Str.raw_save)).getBoundsInRoot().right)
        line().performMouseInput {
            moveTo(Offset(1f, 8f))
            press()
            moveTo(Offset(width - 1f, height - 4f))
            release()
        }
        waitForIdle()
        assertTrue("selected", line().config()[SemanticsProperties.TextSelectionRange].length > 5)
        onNodeWithText(str(Str.raw_save)).assertIsNotEnabled()
        line().performTextReplacement("{\n  \"model\": \"sonnet\"\n}\n")
        waitForIdle()
        tap(str(Str.raw_save))
        see("The model would change.")
        answer(str(Str.raw_check_action))
        posts("/api/engines/settings-file", 2)
        assertTrue(posted("/api/engines/settings-file").getString("content").contains("sonnet"))
        assertTrue(posted("/api/engines/settings-file").getBoolean("confirmRun"))
        back()
        see("2.1.316")
    }

    @Test fun leavingWithChangesAsksFirstFromBackAndFromEscape() = runDesktopComposeUiTest(600, 700) {
        serve()
        d.on("POST", "/api/engines/settings-file") { refusal(409, "changed", "The file changed meanwhile.") }
        up()
        claudePage()
        raw()
        see("opus")
        line().performTextReplacement("{}")
        waitForIdle()
        tap(str(Str.raw_save))
        see("The file changed meanwhile.")
        back()
        see(str(Str.raw_discard_title))
        answer(Ui.abort.text())
        see("~/.claude/settings.json")
        click(line())
        escape()
        see(str(Str.raw_discard_title))
        answer(str(Str.raw_discard_action))
        see("2.1.316")
    }

    // ─── 3. An older server ─────────────────────────────────────────────────

    @Test fun anOlderServerSaysWhatThePhoneSaysOnEveryPage() = runDesktopComposeUiTest(900, 900) {
        up()
        claudePage()
        see(str(Str.av_too_old, "vega", str(Str.engine_worker_claude)))
        skills()
        see(str(Str.as_edit_too_old))
        assertFalse(shows(str(Str.redo_attempt)))
        back()
        env()
        see(str(Str.as_edit_too_old))
        back()
        raw()
        see(str(Str.as_edit_too_old))
        assertFalse(shows(str(Str.redo_attempt)))
    }

    // ─── Pictures ───────────────────────────────────────────────────────────

    private fun pictures(width: Int, height: Int) = runDesktopComposeUiTest(width, height) {
        serve()
        up()
        val size = "${width}x$height"
        see(Ui.desk_agent_claude_row.text())
        runCatching { onNodeWithText(Ui.desk_agent_codex_row.text()).performScrollTo() }
        render("agentpages-settings-$size")
        claudePage()
        tap(str(Str.av_check))
        see("2.1.320")
        render("agentpages-agent-$size")
        skills()
        see("One of mine.")
        render("agentpages-skills-$size")
        tap(str(Str.mcp_folder))
        see("parser")
        render("agentpages-folder-$size")
        escape()
        tap("mine")
        render("agentpages-skill-$size")
        back()
        back()
        env()
        see("EDITOR")
        render("agentpages-env-$size")
        tap("EDITOR")
        render("agentpages-env-edit-$size")
        back()
        back()
        raw()
        see("opus")
        render("agentpages-raw-$size")
    }

    @Test fun picturesWide() = pictures(1600, 900)
    @Test fun picturesOrdinary() = pictures(1200, 800)
    @Test fun picturesNarrow() = pictures(600, 700)
}
