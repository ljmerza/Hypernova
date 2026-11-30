package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.ClaudeMcp
import com.prudnikweb.hypernova.data.ClaudeSettingsSummary
import com.prudnikweb.hypernova.data.CodexSettingsSummary
import com.prudnikweb.hypernova.data.EditableSetting
import com.prudnikweb.hypernova.data.EffortRow
import com.prudnikweb.hypernova.data.EffortTable
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.data.McpName
import com.prudnikweb.hypernova.data.PluginSetting
import com.prudnikweb.hypernova.data.SettingChange
import com.prudnikweb.hypernova.data.SettingChoice
import com.prudnikweb.hypernova.data.SettingUndo
import com.prudnikweb.hypernova.data.ShownSetting
import com.prudnikweb.hypernova.ui.settings.AgentSettingsScreen
import com.prudnikweb.hypernova.ui.settings.settingWords
import com.prudnikweb.hypernova.ui.settings.valueWord
import com.prudnikweb.hypernova.ui.settings.whenWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private class SettingsHub(private val base: DemoStation = DemoStation()) : Station by base {
    var answer: Result<AgentSettingsReply> = Result.failure(StationException("nothing yet"))
    var asked = 0
    /** What a change or an undo answers. */
    var changing: Result<SettingChange> = Result.success(SettingChange(true, false, "hash-after"))
    var undoing: Result<Unit> = Result.success(Unit)
    val changes = mutableListOf<String>()
    val undos = mutableListOf<String>()
    private var version by mutableIntStateOf(0)
    override val agentSettingsVersion get() = version
    fun heard() { version++ }
    override suspend fun agentSettings(): Result<AgentSettingsReply> {
        asked++
        return answer
    }
    override suspend fun changeAgentSetting(agent: String, key: String, value: Any, expected: String?): Result<SettingChange> {
        changes += "$agent $key $value $expected"
        return changing
    }
    override suspend fun undoAgentSetting(agent: String, expected: String): Result<Unit> {
        undos += "$agent $expected"
        return undoing
    }
}

/**
 * Agents & providers › an agent's Settings (ui/settings/AgentSettings.kt): the labelled values, the
 * summaries, the line about where they come from, what each state of the file says, and changing
 * what the server lists as editable: the picker, the confirm, a refusal, an older server.
 */
@RunWith(RobolectricTestRunner::class)
class AgentSettingsScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = SettingsHub()

    private fun set(key: String, text: String) = ShownSetting(key, ShownSetting.SET, text, null)
    private fun set(key: String, on: Boolean) = ShownSetting(key, ShownSetting.SET, null, on)
    private fun unset(key: String) = ShownSetting(key, ShownSetting.UNSET, null, null)
    private fun odd(key: String) = ShownSetting(key, ShownSetting.UNRECOGNISED, null, null)

    private val claude = AgentSettingsFile(
        AgentSettingsFile.OK,
        listOf(
            set("effortLevel", "xhigh"),
            set("permissions.defaultMode", "acceptEdits"),
            set("showThinkingSummaries", true),
            unset("autoDreamEnabled"),
            set("includeCoAuthoredBy", false),
            odd("autoUpdatesChannel"),
            unset("inputNeededNotifEnabled"),
            unset("agentPushNotifEnabled"),
        ),
        ClaudeSettingsSummary(
            allow = 12, ask = 1, deny = 3,
            plugins = listOf(PluginSetting("formatter", true), PluginSetting("linter", false)),
            mcpServers = listOf("home-assistant"),
            hookEvents = listOf("Stop", "PreToolUse"),
            hidden = 5,
            hiddenHooks = 1,
        ),
        null,
        hash = "hash-claude",
        editable = listOf(
            EditableSetting(
                "permissions.defaultMode",
                listOf(
                    SettingChoice("plan", null, false, null),
                    SettingChoice("default", null, false, null),
                    SettingChoice("dontAsk", null, false, null),
                    SettingChoice("acceptEdits", null, false, null),
                    SettingChoice("auto", null, true, null),
                ),
            ),
            EditableSetting("showThinkingSummaries", listOf(SettingChoice(null, true, false, null), SettingChoice(null, false, false, null))),
            EditableSetting("autoUpdatesChannel", listOf(SettingChoice("latest", null, false, null), SettingChoice("stable", null, false, null))),
        ),
        mcp = ClaudeMcp(
            AgentSettingsFile.OK,
            listOf(
                McpName("home-assistant", "user", null),
                McpName("github", "user", null),
                McpName("db-tools", "local", "parser"),
                McpName("docs", "project", "parser"),
                McpName("search", "project", "app"),
            ),
            hidden = 2,
            foldersNotRead = 0,
        ),
    )
    private val codex = AgentSettingsFile(
        AgentSettingsFile.OK,
        listOf(
            set("model", "gpt-6.1-sol"),
            set("model_reasoning_effort", "high"),
            odd("approval_policy"),
            set("sandbox_mode", "workspace-write"),
            unset("web_search"),
            set("personality", "none"),
        ),
        null,
        CodexSettingsSummary(projects = 7, mcpServers = listOf("fetch-server"), hidden = 2),
        hash = "hash-codex",
        editable = listOf(
            EditableSetting("model_reasoning_effort", listOf("low", "high").map { SettingChoice(it, null, false, null) }),
            EditableSetting("approval_policy", listOf(SettingChoice("on-request", null, true, null))),
            EditableSetting("sandbox_mode", listOf(SettingChoice("read-only", null, false, null), SettingChoice("workspace-write", null, false, null))),
            EditableSetting("web_search", listOf("disabled", "cached", "indexed", "live").map { SettingChoice(it, null, false, null) }),
        ),
    )
    private fun file(state: String) = AgentSettingsFile(state, emptyList(), null, null)

    @Before fun setUp() = resetPrefs()

    private fun open(agent: String, back: () -> Unit = {}) {
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, agent, onBack = back) } }
        rule.waitForIdle()
    }

    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()

    @Config(qualifiers = "+h1800dp")
    @Test fun permissionRulesUnderAlsoInTheFileHasItsCountsAndOpensThem() {
        hub.answer = Result.success(AgentSettingsReply(claude, file(AgentSettingsFile.MISSING)))
        var opened = 0
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, AgentSettingsReply.CLAUDE, onBack = {}, onRules = { opened++ }) } }
        rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.as_rules), substring = false)).fetchSemanticsNodes().let { assertEquals("one row, not two", 1, it.size) }
        seen(str(R.string.as_rules_value, "12", "1", "3"))
        rule.onNodeWithText(str(R.string.as_rules)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexsRowSaysItHasNoSuchListsAndOpensTheScreenThatSaysWhatItHas() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), codex))
        var opened = 0
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, AgentSettingsReply.CODEX, onBack = {}, onRules = { opened++ }) } }
        rule.waitForIdle()
        seen(str(R.string.pr_row_codex))
        rule.onNodeWithText(str(R.string.as_rules)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun withNoFileTheRulesStillOpenSinceAddingOneIsHowTheFileGetsMade() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), file(AgentSettingsFile.MISSING)))
        var opened = 0
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, AgentSettingsReply.CLAUDE, onBack = {}, onRules = { opened++ }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.as_rules)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun claudeCodesValuesInWordsThenItsSummaries() {
        hub.answer = Result.success(AgentSettingsReply(claude, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        assertEquals(1, hub.asked)
        rule.onNodeWithText(str(R.string.as_title_claude)).assertExists()
        // Where they come from, that they can't be changed here, and that a project can override them.
        seen(str(R.string.as_intro_claude, hub.computer.name))
        seen(str(R.string.as_k_effort))
        seen(str(R.string.as_v_xhigh))
        seen(str(R.string.mode_title_accept))
        seen(str(R.string.as_k_input))
        // Not set and unrecognised are each said.
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.as_not_set), substring = true)).fetchSemanticsNodes().let { assertEquals(3, it.size) }
        seen(str(R.string.as_unrecognised))
        // What no row above manages stays: the rules' counts and the hook events, with only what's held back of those.
        seen(str(R.string.as_summary))
        seen(str(R.string.as_rules_value, "12", "1", "3"))
        seen(str(R.string.as_hooks))
        seen("PreToolUse")
        seen(quantity(R.plurals.as_hidden, 1))
        // What a row above manages isn't listed again, though the server still sends it for an older app.
        for (name in listOf("formatter", "linter", "home-assistant", "github", "db-tools", "parser", "search")) rule.onNodeWithText(name, substring = true).assertDoesNotExist()
        for (more in 2..7) rule.onNodeWithText(quantity(R.plurals.as_hidden, more)).assertDoesNotExist()
        seen(str(R.string.as_mcp_manage))
        seen(str(R.string.as_plugins_manage))
        // A server that sends no default model: no card for it, rather than a guess.
        rule.onNodeWithText(str(R.string.as_dm_title)).assertDoesNotExist()
        rule.snap("agent_settings_claude")
    }

    @Config(qualifiers = "+h2200dp")
    @Test fun codexValuesAndSummaries() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), codex))
        open(AgentSettingsReply.CODEX)
        rule.onNodeWithText(str(R.string.as_title_codex)).assertExists()
        seen(str(R.string.as_intro_codex, hub.computer.name))
        // A model's id as it is.
        seen("gpt-6.1-sol")
        seen(str(R.string.as_v_workspace_write))
        seen(str(R.string.as_projects))
        seen("7")
        // MCP servers have their row above, and Hidden only counted their names.
        rule.onNodeWithText("fetch-server", substring = true).assertDoesNotExist()
        rule.onNodeWithText(quantity(R.plurals.as_hidden, 2)).assertDoesNotExist()
        seen(str(R.string.as_mcp_manage))
        rule.snap("agent_settings_codex")
    }

    @Test fun accountDetailsComeFirstEvenWhenTheFileCant() {
        val hub = object : Station by DemoStation() {
            override val identity get() = com.prudnikweb.hypernova.data.Identity(tier = "max")
            override suspend fun agentSettings() = Result.failure<com.prudnikweb.hypernova.data.AgentSettingsReply>(IllegalStateException("nope"))
        }
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, com.prudnikweb.hypernova.data.AgentSettingsReply.CLAUDE, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.as_account)).assertExists()
        rule.onNodeWithText(com.prudnikweb.hypernova.data.providers.BackendWords.claudeAccountWords(com.prudnikweb.hypernova.data.providers.ClaudeAccountState.Fine, "max", "").text).assertExists()
    }

    // ─── One starting mode: the agent's own (docs/DECISIONS.md, "One starting mode, the agent's own") ───

    /** There's no second row: the file's says what it does everywhere, and what New session makes of a value it won't open on. */
    @Config(qualifiers = "+h1800dp")
    @Test fun oneStartingModeRowSaysItsForNewSessionsEverywhere() {
        claudeOpen()
        rule.onNodeWithText("New sessions start in", substring = true).assertDoesNotExist()
        rule.onNode(hasText("NEW SESSIONS")).assertDoesNotExist()
        val words = str(R.string.as_k_mode_body)
        seen(words)
        for (place in listOf("in a terminal", "in this app", "on the desktop client", "New session opens on Ask")) assert(place in words) { place }
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexsSandboxRowSaysTheSameAndApprovalsStayFilesOnly() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), codex))
        open(AgentSettingsReply.CODEX)
        rule.onNode(hasText("NEW SESSIONS")).assertDoesNotExist()
        val words = str(R.string.as_when_new_threads_everywhere)
        seen(words)
        for (place in listOf("in a terminal", "in this app", "on the desktop client", "New session opens on Read only")) assert(place in words) { place }
        assertEquals(R.string.as_when_new_threads_everywhere, whenWords("sandbox_mode"))
        assertEquals("a thread from this app still always asks on-request", R.string.as_when_new_threads_unchosen, whenWords("approval_policy"))
    }

    /** Can edit on the row loosens a thread's sandbox: it goes through the same check as Auto on Claude Code's, and only then saves. */
    @Config(qualifiers = "+h1800dp")
    @Test fun codexsSandboxLooseningAsksFirstAndOnlyThenSaves() {
        val readOnly = codex.copy(
            values = codex.values.map { if (it.key == "sandbox_mode") set("sandbox_mode", "read-only") else it },
            editable = listOf(EditableSetting("sandbox_mode", listOf(SettingChoice("read-only", null, false, null), SettingChoice("workspace-write", null, true, null)))),
        )
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), readOnly))
        open(AgentSettingsReply.CODEX)
        row(R.string.as_k_sandbox)
        choice(R.string.as_v_workspace_write).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), hub.changes)
        assertEquals(str(R.string.as_loosen_title, hub.computer.name), spy.confirms.single().heading)
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertEquals(listOf("codex sandbox_mode workspace-write hash-codex"), hub.changes)
    }

    @Test fun codexAccountSaysItsPlanAndUsage() {
        val hub = object : Station by DemoStation() {
            override val codex get() = com.prudnikweb.hypernova.data.CodexFacts(
                present = true, isOn = true, linked = true,
                identity = com.prudnikweb.hypernova.data.CodexIdentity(loggedIn = true, variety = "chatgpt", tier = "plus"),
                allowance = com.prudnikweb.hypernova.data.CodexAllowance(null, com.prudnikweb.hypernova.data.Bucket(37.0, 0L), false, null),
            )
            override suspend fun agentSettings() = Result.failure<com.prudnikweb.hypernova.data.AgentSettingsReply>(IllegalStateException("nope"))
        }
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, com.prudnikweb.hypernova.data.AgentSettingsReply.CODEX, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.as_account_week)).assertExists()
        rule.onNodeWithText("37%").assertExists()
        rule.onNodeWithText(str(R.string.as_account_five)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun eachStateOfTheFileIsSaidForItsAgent() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MALFORMED), file(AgentSettingsFile.UNREADABLE)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_malformed_claude, hub.computer.name))
        rule.onNodeWithText(str(R.string.as_values)).assertDoesNotExist()
    }

    @Test fun codexUnreadable() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.OK), file(AgentSettingsFile.UNREADABLE)))
        open(AgentSettingsReply.CODEX)
        seen(str(R.string.as_unreadable_codex, hub.computer.name))
    }

    @Test fun aMissingFileIsTheDefaultsAndNoTrouble() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CODEX)
        seen(str(R.string.as_missing_codex, hub.computer.name))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anOlderServerSaysItNeedsUpdatingWithNoTryAgain() {
        hub.answer = Result.failure(AgentSettingsTooOld(str(R.string.as_too_old)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_too_old))
        rule.onNodeWithText(str(R.string.try_again)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anotherFailureCanBeTriedAgain() {
        hub.answer = Result.failure(StationException("No network."))
        open(AgentSettingsReply.CLAUDE)
        seen("No network.")
        hub.answer = Result.success(AgentSettingsReply(claude, codex))
        rule.onNodeWithText(str(R.string.try_again)).performClick()
        rule.waitForIdle()
        assertEquals(2, hub.asked)
        seen(str(R.string.as_k_effort))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aKeyWithoutWordsKeepsItsRawNameAndAValueItsOwnText() {
        val newer = AgentSettingsFile(AgentSettingsFile.OK, listOf(set("someNewKey", "brand-new"), set("effortLevel", "brand-new-level")), claude.claude, null)
        hub.answer = Result.success(AgentSettingsReply(newer, codex))
        open(AgentSettingsReply.CLAUDE)
        seen("someNewKey")
        rule.onNodeWithText("brand-new").performScrollTo().assertExists()
        seen("brand-new-level")
    }

    private fun quantity(id: Int, n: Int) = org.robolectric.RuntimeEnvironment.getApplication().resources.getQuantityString(id, n, n)

    /** With no settings file, MCP servers still have their row: the names aren't repeated in a card of their own. */
    @Config(qualifiers = "+h1500dp")
    @Test fun noSettingsFileStillOffersTheMcpRowAndListsNoNames() {
        val missing = AgentSettingsFile(AgentSettingsFile.MISSING, emptyList(), null, null, mcp = claude.mcp)
        var mcp = 0
        hub.answer = Result.success(AgentSettingsReply(missing, codex))
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, AgentSettingsReply.CLAUDE, onBack = {}, onMcp = { mcp++ }) } }
        rule.waitForIdle()
        seen(str(R.string.as_missing_claude, hub.computer.name))
        for (name in listOf("home-assistant", "parser", "docs")) rule.onNodeWithText(name, substring = true).assertDoesNotExist()
        rule.onNodeWithText(quantity(R.plurals.as_hidden, 2)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.as_mcp_manage)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, mcp)
    }

    /** An older server sends no hook-only count: nothing's said, rather than a total counting names that aren't listed here. */
    @Config(qualifiers = "+h1800dp")
    @Test fun anOlderServersTotalOfHeldBackNamesIsntSaidHere() {
        hub.answer = Result.success(AgentSettingsReply(claude.copy(claude = claude.claude!!.copy(hidden = 3, hiddenHooks = 0)), codex))
        open(AgentSettingsReply.CLAUDE)
        seen("PreToolUse")
        rule.onNodeWithText(quantity(R.plurals.as_hidden, 3)).assertDoesNotExist()
    }

    @Test fun everyShownKeyHasItsWords() {
        for (k in claude.values.map { it.key } + codex.values.map { it.key }) assertNotNull(k, settingWords(k))
        assertNull(settingWords("env"))
        assertEquals(R.string.mode_title_default, valueWord("permissions.defaultMode", "manual"))
        assertNull(valueWord("model", "gpt-6.1-sol"))
    }

    // ─── Changing them (docs/DECISIONS.md, "The agents' settings, edited") ───

    private fun claudeOpen() {
        hub.answer = Result.success(AgentSettingsReply(claude, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
    }
    private fun row(label: Int) = rule.onNodeWithText(str(label), substring = true).performScrollTo().performClick().also { rule.waitForIdle() }
    /** A choice in the open picker: its row, not a line that happens to say the same. */
    private fun choice(label: Int) = rule.onNode(hasText(str(label)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    @Config(qualifiers = "+h1500dp")
    @Test fun anEditableRowOpensItsPickerWithTheCurrentValueTickedAndWhyEachIsThere() {
        claudeOpen()
        row(R.string.as_k_mode)
        choice(R.string.mode_title_accept).assertIsSelected()
        choice(R.string.mode_title_plan).assertIsNotSelected()
        // A line on what each does, and when it applies.
        rule.onNodeWithText(str(R.string.as_l_auto), substring = true).assertExists()
        rule.onAllNodes(hasText(str(R.string.as_when_new_sessions))).fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
        // What the server didn't offer isn't there.
        rule.onNode(hasText(str(R.string.mode_title_bypass))).assertDoesNotExist()
        rule.onAllNodes(isRoot()).onLast().snap("agent_settings_picker")
        // Tapping the one it already is only closes it.
        choice(R.string.mode_title_accept).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), hub.changes)
        choice(R.string.mode_title_plan).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aViewOnlyRowHasNothingToOpen() {
        claudeOpen()
        rule.onNodeWithText(str(R.string.as_k_effort)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertDoesNotExist()
        assertEquals(emptyList<String>(), hub.changes)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun tighteningAsksNothingSavesAgainstTheHashReadAndReadsAgain() {
        claudeOpen()
        assertEquals(1, hub.asked)
        row(R.string.as_k_mode)
        choice(R.string.mode_title_plan).performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude permissions.defaultMode plan hash-claude"), hub.changes)
        assertEquals(0, spy.confirms.size)
        assertEquals(listOf(str(R.string.as_saved, hub.computer.name)), spy.toasts)
        assertEquals(2, hub.asked)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aBooleanGoesAsABoolean() {
        claudeOpen()
        row(R.string.as_k_thinking)
        choice(R.string.as_off).performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude showThinkingSummaries false hash-claude"), hub.changes)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun looseningAsksSayingWhatItAllowsAndOnlyThenSaves() {
        claudeOpen()
        row(R.string.as_k_mode)
        choice(R.string.mode_title_auto).performClick()
        rule.waitForIdle()
        // Nothing yet: the confirm says what it allows.
        assertEquals(emptyList<String>(), hub.changes)
        val ask = spy.confirms.single()
        assertEquals(str(R.string.as_loosen_title, hub.computer.name), ask.heading)
        assertEquals(str(R.string.as_loosen_body, str(R.string.mode_title_auto), str(R.string.as_l_auto)), ask.mainText)
        ask.onYes()
        rule.waitForIdle()
        assertEquals(listOf("claude permissions.defaultMode auto hash-claude"), hub.changes)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aConfirmNotPressedSavesNothing() {
        claudeOpen()
        row(R.string.as_k_mode)
        choice(R.string.mode_title_auto).performClick()
        rule.waitForIdle()
        spy.confirms.single()
        assertEquals(emptyList<String>(), hub.changes)
        assertEquals(emptyList<String>(), spy.toasts)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aPermissiveValueInTheFileShowsAndCanOnlyBeMovedOff() {
        val bypass = claude.copy(
            values = claude.values.map { if (it.key == "permissions.defaultMode") set(it.key, "bypassPermissions") else it },
            editable = listOf(EditableSetting("permissions.defaultMode", listOf(SettingChoice("plan", null, false, null), SettingChoice("auto", null, false, null)))),
        )
        hub.answer = Result.success(AgentSettingsReply(bypass, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.mode_title_bypass))
        row(R.string.as_k_mode)
        rule.onNodeWithText(str(R.string.as_now_off_list, str(R.string.mode_title_bypass))).assertExists()
        // Moving off it is tightening, so nothing asks.
        choice(R.string.mode_title_auto).performClick()
        rule.waitForIdle()
        assertEquals(0, spy.confirms.size)
        assertEquals(listOf("claude permissions.defaultMode auto hash-claude"), hub.changes)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aFileThatChangedSaysSoInTheServersWordsAndReadsAgain() {
        val words = "That file changed on the server since this was read. Nothing was written."
        hub.changing = Result.failure(AgentSettingRefused(AgentSettingRefused.FILE_CHANGED, words))
        claudeOpen()
        row(R.string.as_k_mode)
        choice(R.string.mode_title_plan).performClick()
        rule.waitForIdle()
        seen(words)
        assertEquals(2, hub.asked)
        assertEquals(emptyList<String>(), spy.toasts)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun anOlderServerKeepsItsRowsViewOnlyAndSaysItNeedsUpdating() {
        hub.changing = Result.failure(AgentSettingsTooOld(str(R.string.as_edit_too_old)))
        claudeOpen()
        row(R.string.as_k_mode)
        choice(R.string.mode_title_plan).performClick()
        rule.waitForIdle()
        seen(str(R.string.as_edit_too_old))
        seen(str(R.string.as_intro_claude_view, hub.computer.name))
        // The row no longer opens anything.
        rule.onNodeWithText(str(R.string.as_k_mode), substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertDoesNotExist()
        assertEquals(1, hub.changes.size)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aServerWithNothingEditableSaysItCantBeChangedAndNoRowOpens() {
        hub.answer = Result.success(AgentSettingsReply(claude.copy(hash = null, editable = emptyList()), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_intro_claude_view, hub.computer.name))
        rule.onNodeWithText(str(R.string.as_k_mode), substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aLinkedFileSaysWhyItCantBeChanged() {
        hub.answer = Result.success(AgentSettingsReply(claude.copy(editable = emptyList(), whyNot = AgentSettingsFile.LINK), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_why_link, hub.computer.name))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun undoIsARowThatPutsTheLastChangeBack() {
        val after = claude.copy(undo = SettingUndo("permissions.defaultMode", "plan", null, false))
        hub.answer = Result.success(AgentSettingsReply(after, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_undo_to, str(R.string.as_k_mode), str(R.string.mode_title_plan)))
        rule.onNodeWithText(str(R.string.as_undo_row)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude hash-claude"), hub.undos)
        assertEquals(0, spy.confirms.size)
        assertEquals(listOf(str(R.string.as_undone, hub.computer.name)), spy.toasts)
        assertEquals(2, hub.asked)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anUndoThatLoosensAsksLikeAnyOtherAndItsFailureIsTheServersWords() {
        val after = claude.copy(undo = SettingUndo("permissions.defaultMode", "auto", null, true))
        hub.answer = Result.success(AgentSettingsReply(after, file(AgentSettingsFile.MISSING)))
        hub.undoing = Result.failure(AgentSettingRefused(AgentSettingRefused.FILE_CHANGED, "That file changed."))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText(str(R.string.as_undo_row)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), hub.undos)
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertEquals(listOf("claude hash-claude"), hub.undos)
        seen("That file changed.")
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aFileNotThereYetOffersWhatCanBeSetByMakingIt() {
        val missing = AgentSettingsFile(AgentSettingsFile.MISSING, emptyList(), null, null, editable = claude.editable)
        hub.answer = Result.success(AgentSettingsReply(missing, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_missing_claude, hub.computer.name))
        row(R.string.as_k_channel)
        choice(R.string.as_v_stable).performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude autoUpdatesChannel stable null"), hub.changes)
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun aMissingFileKeepsItsStateAndWhatCanBeSet() {
        val missing = AgentSettingsFile(AgentSettingsFile.MISSING, emptyList(), null, null, editable = claude.editable, mcp = claude.mcp)
        hub.answer = Result.success(AgentSettingsReply(missing, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_missing_claude, hub.computer.name))
        seen(str(R.string.as_k_mode))
        rule.onNodeWithText(str(R.string.as_summary)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun codexSaysItAppliesToNewThreadsAndModelStaysViewOnlyWithoutAList() {
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), codex))
        open(AgentSettingsReply.CODEX)
        // Its default model is the card at the top, only shown with no list of Codex's.
        rule.onNodeWithText("gpt-6.1-sol").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertDoesNotExist()
        row(R.string.as_k_sandbox)
        choice(R.string.as_v_workspace_write).assertIsSelected()
        rule.onAllNodes(hasText(str(R.string.as_when_new_threads_unchosen))).fetchSemanticsNodes().let { assert(it.isNotEmpty()) }
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun anotherPhonesChangeIsReadAgainWithNoLoadingFlash() {
        claudeOpen()
        assertEquals(1, hub.asked)
        hub.answer = Result.success(AgentSettingsReply(claude.copy(values = claude.values.map { if (it.key == "effortLevel") set(it.key, "low") else it }), file(AgentSettingsFile.MISSING)))
        hub.heard()
        rule.waitForIdle()
        assertEquals(2, hub.asked)
        seen(str(R.string.as_v_low))
    }

    @Test fun whenEachKeyAppliesIsSaidForEveryEditableKeyAndNoOther() {
        assertEquals(R.string.as_when_new_sessions, whenWords("permissions.defaultMode"))
        assertEquals(R.string.as_when_maybe_new_session, whenWords("showThinkingSummaries"))
        assertEquals(R.string.as_when_next_update, whenWords("autoUpdatesChannel"))
        for (k in listOf("model", "model_reasoning_effort", "web_search")) assertEquals(k, R.string.as_when_new_threads, whenWords(k))
        // A thread from this app names its own approvals, so the file reaches only those that do not.
        assertEquals(R.string.as_when_new_threads_unchosen, whenWords("approval_policy"))
        // And its own sandbox, which a form opens on from the file.
        assertEquals(R.string.as_when_new_threads_everywhere, whenWords("sandbox_mode"))
        for (k in listOf("effortLevel", "includeCoAuthoredBy", "autoDreamEnabled", "inputNeededNotifEnabled", "agentPushNotifEnabled", "personality")) assertNull(k, whenWords(k))
    }

    // ─── A default model for each agent (docs/DECISIONS.md, "A default model for each agent") ───

    private val claudeModels = EditableSetting(
        "model",
        listOf(
            SettingChoice(null, null, false, null),
            SettingChoice("opus", null, false, "Opus 5.5"),
            SettingChoice("sonnet", null, false, "Sonnet 5.5"),
            SettingChoice("claude-opus-4-1", null, false, "Opus 4.1"),
        ),
    )
    private fun withModel(value: ShownSetting, undo: SettingUndo? = null) = claude.copy(values = claude.values + value, editable = listOf(claudeModels) + claude.editable, undo = undo)

    @Config(qualifiers = "+h2600dp")
    /** Owner, 2026-11-14: "move model selector down to settings section above effort level and make description shorter". */
    @Test fun claudesDefaultModelIsTheFirstSettingByItsNameWithAShortLine() {
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "opus")), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText(str(R.string.as_dm_title)).assertExists()
        // Its name, the short line and when it applies, as one row.
        rule.onNode(hasText("Opus 5.5") and hasText(str(R.string.as_dm_claude_short)) and hasText(str(R.string.as_when_new_sessions))).assertExists()
        // In the Settings list, under its heading and below the account, not in a box of its own at the top.
        val row = rule.onNodeWithText("Opus 5.5").fetchSemanticsNode().boundsInRoot.top
        assert(row > rule.onNodeWithText(str(R.string.as_account)).fetchSemanticsNode().boundsInRoot.top)
        assert(row > rule.onNodeWithText(str(R.string.as_values)).fetchSemanticsNode().boundsInRoot.top)
        rule.onNodeWithText(str(R.string.as_k_model)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.as_dm_claude_body)).assertDoesNotExist()
        rule.snap("agent_settings_default_model")
    }

    @Config(qualifiers = "+h2600dp")
    @Test fun claudesModelPickerOffersItsOwnListAndItsDefaultAndSavesTheValue() {
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "opus")), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText("Opus 5.5").performClick()
        rule.waitForIdle()
        choiceText("Opus 5.5").assertIsSelected()
        choiceText(str(R.string.as_dm_claude_default)).assertIsNotSelected()
        rule.onNodeWithText(str(R.string.as_dm_claude_clear)).assertExists()
        // What's saved under each name.
        rule.onNodeWithText("claude-opus-4-1").assertExists()
        rule.onAllNodes(isRoot()).onLast().snap("agent_settings_default_model_picker")
        choiceText("Sonnet 5.5").performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude model sonnet hash-claude"), hub.changes)
        assertEquals(0, spy.confirms.size)
        rule.onNodeWithText("Opus 5.5").performClick()
        rule.waitForIdle()
        choiceText(str(R.string.as_dm_claude_default)).performClick()
        rule.waitForIdle()
        assertEquals("claude model null hash-claude", hub.changes.last())
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun notSetIsTheAgentsOwnDefaultAndAModelOffTheListIsShownAsSaved() {
        hub.answer = Result.success(AgentSettingsReply(withModel(unset("model")), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText(str(R.string.as_dm_claude_default)).performClick()
        rule.waitForIdle()
        choiceText(str(R.string.as_dm_claude_default)).assertIsSelected()
        // Tapping the one it already is only closes it.
        choiceText(str(R.string.as_dm_claude_default)).performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), hub.changes)
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "claude-opus-4-0")), file(AgentSettingsFile.MISSING)))
        hub.heard()
        rule.waitForIdle()
        rule.onNodeWithText("claude-opus-4-0").assertExists()
    }

    /** A /model in any session saves the same key, and no message says so: a tap reads the file again, and the picker ticks what's there now. */
    @Config(qualifiers = "+h2600dp")
    @Test fun aTapReadsTheFileAgainSoASwitchInASessionIsWhatsTicked() {
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "opus")), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        assertEquals(1, hub.asked)
        // Meanwhile a session's /model sonnet saved it.
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "sonnet")).copy(hash = "hash-after-switch"), file(AgentSettingsFile.MISSING)))
        rule.onNodeWithText("Opus 5.5").performClick()
        rule.waitForIdle()
        assertEquals(2, hub.asked)
        choiceText("Sonnet 5.5").assertIsSelected()
        choiceText("Opus 5.5").performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude model opus hash-after-switch"), hub.changes)
    }

    @Config(qualifiers = "+h2600dp")
    @Test fun codexsDefaultModelIsTheSameRowWithItsOwnWords() {
        val models = EditableSetting("model", listOf(SettingChoice(null, null, false, null), SettingChoice("gpt-6.1-sol", null, false, "GPT 6.1 Sol")))
        hub.answer = Result.success(AgentSettingsReply(file(AgentSettingsFile.MISSING), codex.copy(editable = listOf(models) + codex.editable)))
        open(AgentSettingsReply.CODEX)
        rule.onNode(hasText("GPT 6.1 Sol") and hasText(str(R.string.as_dm_codex_short)) and hasText(str(R.string.as_when_new_threads))).assertExists()
        rule.onNodeWithText("GPT 6.1 Sol").performClick()
        rule.waitForIdle()
        choiceText(str(R.string.as_dm_codex_default)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("codex model null hash-codex"), hub.changes)
    }

    @Config(qualifiers = "+h2600dp")
    @Test fun undoOfADefaultModelSaysItInTheseWords() {
        hub.answer = Result.success(AgentSettingsReply(withModel(set("model", "sonnet"), SettingUndo("model", null, null, false)), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        seen(str(R.string.as_undo_to, str(R.string.as_dm_title), str(R.string.as_dm_claude_default)))
    }

    @Config(qualifiers = "+h2600dp")
    @Test fun aMissingFileHasTheCardNotSetAndARefusalStaysUnderIt() {
        val missing = AgentSettingsFile(AgentSettingsFile.MISSING, emptyList(), null, null, editable = listOf(claudeModels))
        hub.answer = Result.success(AgentSettingsReply(missing, file(AgentSettingsFile.MISSING)))
        hub.changing = Result.failure(AgentSettingRefused("file_read_only", "That file is read-only on the server. Nothing was written."))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText(str(R.string.as_dm_claude_default)).performClick()
        rule.waitForIdle()
        choiceText("Opus 5.5").performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude model opus null"), hub.changes)
        rule.onNodeWithText("That file is read-only on the server. Nothing was written.").assertExists()
    }

    private fun choiceText(text: String) = rule.onNode(hasText(text) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    // ─── Effort per model (docs/DECISIONS.md, "Effort per model") ───

    private val effortKey = "modelSettings.claude-opus-5-5.effortLevel"
    private fun withEffort(undo: SettingUndo? = null) = claude.copy(
        undo = undo,
        effort = EffortTable(
            listOf(
                EffortRow("claude-opus-5-5", "Opus 5.5", set(effortKey, "high"), true),
                EffortRow("claude-sonnet-5-5", "Sonnet 5.5", ShownSetting("modelSettings.claude-sonnet-5-5.effortLevel", ShownSetting.UNSET, null, null), true),
                EffortRow("claude-odd", "claude-odd", ShownSetting("modelSettings.claude-odd.effortLevel", ShownSetting.UNRECOGNISED, null, null), false),
            ),
            listOf("low", "medium", "high", "xhigh").map { SettingChoice(it, null, false, null) } + SettingChoice(null, null, false, null),
        ),
    )

    @Config(qualifiers = "+h1800dp")
    @Test fun eachModelsEffortIsARowThatChangesItsOwnKey() {
        hub.answer = Result.success(AgentSettingsReply(withEffort(), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        // The kit's heading, in the words as given (its note under Effort for older models says them too).
        rule.onNodeWithText(str(R.string.as_effort)).performScrollTo().assertExists()
        seen("Opus 5.5")
        rule.onNodeWithText("Sonnet 5.5").performScrollTo().assertExists()
        seen(str(R.string.as_effort_default))
        rule.onNodeWithText("Opus 5.5").performScrollTo().performClick()
        rule.waitForIdle()
        seen(str(R.string.as_effort_of, "Opus 5.5"))
        rule.onNodeWithText(str(R.string.as_v_low)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("claude $effortKey low hash-claude"), hub.changes)
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anEffortCanBeTakenOutWhichSendsNull() {
        hub.answer = Result.success(AgentSettingsReply(withEffort(), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText("Opus 5.5").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText(str(R.string.as_effort_default))).onLast().performClick()
        rule.waitForIdle()
        assertEquals(1, hub.changes.size)
        assert(hub.changes.single().startsWith("claude $effortKey null")) { hub.changes.single() }
    }

    @Config(qualifiers = "+h2200dp")
    @Test fun aModelOutsideTheFilesShapeIsOnlyShownAndUndoNamesTheModel() {
        hub.answer = Result.success(AgentSettingsReply(withEffort(SettingUndo(effortKey, "low", null, false)), file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText("claude-odd").performScrollTo().performClick()
        rule.waitForIdle()
        assert(hub.changes.isEmpty())
        seen(str(R.string.as_undo_row))
        seen("claude-opus-5-5")
    }

    @Test fun anOlderServerWithoutEffortRowsShowsNoSection() {
        hub.answer = Result.success(AgentSettingsReply(claude, file(AgentSettingsFile.MISSING)))
        open(AgentSettingsReply.CLAUDE)
        rule.onNodeWithText(str(R.string.as_effort)).assertDoesNotExist()
    }

    @Test fun theEffortKeyHasWordsForItsLevelsAndWhenItApplies() {
        assertEquals(R.string.as_v_xhigh, valueWord(effortKey, "xhigh"))
        assertEquals(R.string.as_when_effort, whenWords(effortKey))
    }

    // ─── The switch to JSON (docs/DECISIONS.md, "JSON mode") ───

    @Test fun claudeCodeHasTheSwitchToJsonAndCodexDoesnt() {
        hub.answer = Result.success(AgentSettingsReply(claude, file(AgentSettingsFile.MISSING)))
        var json = 0
        var showing by androidx.compose.runtime.mutableStateOf(AgentSettingsReply.CLAUDE)
        rule.setContent { Harness(spy) { AgentSettingsScreen(hub, showing, onBack = {}, onJson = { json++ }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.raw_mode_json)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, json)
        showing = AgentSettingsReply.CODEX
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.raw_mode_json)).assertDoesNotExist()
    }
}
