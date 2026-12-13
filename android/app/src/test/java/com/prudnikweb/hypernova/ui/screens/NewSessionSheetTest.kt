package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.Folder
import com.prudnikweb.hypernova.data.Folders
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatOrder
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import com.prudnikweb.hypernova.data.storage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * The New session sheet (ui/home/NewChatSheet.kt): its chips (folder, model, effort, mode), each
 * opening its picker, and Start sending what they say. Its server picker in "All servers" is Home's
 * (HomeScreenTest.allServersNewSessionAsksWhichComputer).
 */
@RunWith(RobolectricTestRunner::class)
class NewSessionSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val started = mutableListOf<String>()

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
        ChatDefaults.typedIn = null
    }

    private fun sheet(hub: Station, project: String? = null) {
        rule.setContent { Harness(spy) { NewChatSheet(hub, initialProject = project, onStarted = { started += it }) } }
        rule.waitForIdle()
    }

    /** The chip on screen whose sentence has [said] (ChipRow keeps the variants it didn't place in the tree). */
    private fun chip(said: String) = rule.onNode(hasContentDescription(said, substring = true) and isPlaced())

    @Test fun chipsSayTheirChoices() {
        sheet(DemoStation(), project = "/home/owner/projects/hypernova")
        chip(str(R.string.starter_workspace_spoken, "hypernova", "~/projects")).assertExists()
        chip(str(R.string.starter_level_spoken, "").trimEnd('.')).assertExists()
        chip(str(R.string.ns_effort_said, str(R.string.effort_default))).assertExists()
        chip(str(R.string.starter_llm_spoken, "").trimEnd('.')).assertExists()
        // Start waits for words.
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
        assertTrue(started.isEmpty())
        rule.snap("new_session_sheet")
    }

    @Test fun eachChipOpensItsPickerAndStartSendsThePicks() {
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        // The folder: another project.
        chip(str(R.string.starter_workspace_spoken, "\u0000", "").substringBefore("\u0000")).performClick()
        rule.waitForIdle()
        rule.snap("new_session_folder_picker")
        rule.onAllNodes(hasText("infra") or hasContentDescription("infra", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.ns_use_folder, "infra")).performClick()
        rule.waitForIdle()
        chip(str(R.string.starter_workspace_spoken, "infra", "~/projects")).assertExists()
        // The mode: Plan.
        chip(str(R.string.starter_level_spoken, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        rule.snap("new_session_mode_picker")
        rule.onNode(saidStartsWith(str(R.string.level_heading_plan) + ".")).performClick()
        rule.waitForIdle()
        // The effort: High.
        chip(str(R.string.ns_effort_said, str(R.string.effort_default))).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.engine_reasoning_high) + ".")).performClick()
        rule.waitForIdle()
        chip(str(R.string.ns_effort_said, str(R.string.engine_reasoning_high))).assertExists()
        // The model picker opens on the subscription's models.
        chip(str(R.string.starter_llm_spoken, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        rule.snap("new_session_model_picker")
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        chip("Sonnet").assertExists()

        rule.onNode(hasSetTextAction()).performTextInput("Check the pods")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.size)
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/infra, Check the pods, "))
        assertTrue(call, call.contains("sonnet", ignoreCase = true))
        assertTrue(call, call.endsWith(", plan, high)"))
        assertEquals(listOf("new-session"), started)
    }

    // ─── A project opens its folder, and only Choose picks (owner, 2026-12-13: "I don't want it to close automatically") ───

    /** A server with folders in infra and in hypernova; [lists] false: it can't list any. */
    private class TreeHub(private val lists: Boolean = true, val spy: DemoStation = DemoStation()) : Station by spy {
        private val tree = mapOf(
            "/home/owner/projects" to listOf("hypernova", "infra", "notes"),
            "/home/owner/projects/infra" to listOf("charts", "terraform"),
            "/home/owner/projects/infra/charts" to listOf("grafana"),
        )

        override suspend fun folders(path: String?, hidden: Boolean): Result<Folders> {
            if (!lists) return Result.failure(StationException("can't list it"))
            val full = (path ?: "~").replaceFirst("~", "/home/owner")
            return Result.success(Folders(full, full.substringBeforeLast('/').ifEmpty { null }, "/home/owner", tree[full].orEmpty().map { Folder(it, "$full/$it") }))
        }
    }

    private fun openFolderPicker(hub: Station) {
        sheet(hub, project = "/home/owner/projects/hypernova")
        chip(str(R.string.starter_workspace_spoken, "\u0000", "").substringBefore("\u0000")).performClick()
        rule.waitForIdle()
    }

    private fun tapRow(said: String) {
        rule.onAllNodes(saidStartsWith(said) and hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun pickerTitle() = rule.onAllNodes(hasText(str(R.string.workspace)))

    private fun choose(name: String) = rule.onNodeWithText(str(R.string.ns_use_folder, name))

    @Test fun aRecentProjectOpensItsFolderAndAFolderInsideItCanBeChosen() {
        val hub = TreeHub()
        openFolderPicker(hub)
        tapRow("infra, ")
        // Still open, on infra's own folders.
        rule.onNodeWithText(str(R.string.ns_folder_title)).assertExists()
        choose("infra").assertIsEnabled()
        rule.snap("new_session_folder_inside")
        tapRow(str(R.string.documents_line_folder, "charts"))
        choose("charts").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText(str(R.string.ns_folder_title))).assertCountEquals(0)
        chip(str(R.string.starter_workspace_spoken, "charts", "~/projects/infra")).assertExists()
        rule.onNode(hasSetTextAction()).performTextInput("Check the pods")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
        val call = hub.spy.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/infra/charts, Check the pods, "))
    }

    @Test fun aProjectFoundByItsNameOpensItsFolderToo() {
        openFolderPicker(TreeHub())
        rule.onNode(hasSetTextAction() and hasContentDescription(str(R.string.starter_find_workspaces), substring = true)).performTextInput("infra")
        rule.waitForIdle()
        tapRow("infra, ")
        rule.onNodeWithText(str(R.string.ns_folder_title)).assertExists()
        choose("infra").performClick()
        rule.waitForIdle()
        chip(str(R.string.starter_workspace_spoken, "infra", "~/projects")).assertExists()
    }

    @Test fun backInAFolderReturnsToTheProjectsAndOnlyThenCloses() {
        openFolderPicker(TreeHub())
        tapRow("infra, ")
        pickerTitle().assertCountEquals(0)
        pressBack()
        pickerTitle().assertCountEquals(1)
        pressBack()
        pickerTitle().assertCountEquals(0)
        chip(str(R.string.starter_workspace_spoken, "hypernova", "~/projects")).assertExists()
    }

    private fun pressBack() {
        (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
    }

    @Test fun aProjectWhoseFolderCantBeListedCanStillBeChosen() {
        openFolderPicker(TreeHub(lists = false))
        tapRow("infra, ")
        rule.onNodeWithText("can't list it").assertExists()
        choose("infra").performClick()
        rule.waitForIdle()
        chip(str(R.string.starter_workspace_spoken, "infra", "~/projects")).assertExists()
    }

    // ─── A folder just picked is among the Latest, started in or not (owner, 2026-12-13) ───

    @Test fun aFolderPickedThroughTheBrowserIsFirstOfTheLatestNextTime() {
        openFolderPicker(TreeHub())
        tapRow("infra, ")
        tapRow(str(R.string.documents_line_folder, "charts"))
        choose("charts").performClick()
        rule.waitForIdle()
        chip(str(R.string.starter_workspace_spoken, "\u0000", "").substringBefore("\u0000")).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith("charts, ~/projects/infra/charts") and hasClickAction()).assertIsSelected()
        rule.snap("new_session_folder_picked_latest")
        val latest = rule.onAllNodes(hasContentDescription(", ~/projects/", substring = true) and hasClickAction()).fetchSemanticsNodes()
        assertTrue(latest.first().config[SemanticsProperties.ContentDescription].toString(), latest.first().config[SemanticsProperties.ContentDescription].single().startsWith("charts, "))
    }

    // ─── The box waits for a tap (owner, 2026-12-07: "don't automatically open the keyboard and don't auto focus the input") ───

    private fun box() = rule.onNode(hasSetTextAction())

    private fun keyboardUp(): Boolean = shadowOf(context.getSystemService(InputMethodManager::class.java)).isSoftInputVisible

    @Test fun theBoxTakesNoFocusAndNoKeyboardAsTheSheetOpensAndATapGivesItBoth() {
        sheet(DemoStation(), project = "/home/owner/projects/hypernova")
        // Well past the sheet's arrival.
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        box().assertIsNotFocused()
        assertFalse("the keyboard stays down", keyboardUp())
        box().performClick()
        rule.waitForIdle()
        box().assertIsFocused()
        assertTrue("a tap opens the keyboard", keyboardUp())
    }

    @Test fun afterAPickerTheBoxGetsTheFocusAndKeyboardBackOnlyIfItHadThem() {
        sheet(DemoStation(), project = "/home/owner/projects/hypernova")
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        // Not focused as the picker opened: still not after it closes.
        modeChip(R.string.level_caption_standard).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.level_heading_plan) + ".")).performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        box().assertIsNotFocused()
        assertFalse("the keyboard stays down", keyboardUp())
        // Focused as the picker opened: both come back after it closes.
        box().performClick()
        rule.waitForIdle()
        box().assertIsFocused()
        modeChip(R.string.level_caption_plan).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.level_heading_standard) + ".")).performClick()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        box().assertIsFocused()
        assertTrue("the keyboard is back", keyboardUp())
    }

    // ─── Default names the default the owner set (owner-approved 2026-11-09) ───

    /** A server whose Claude Code has [set] as its default, and whose Codex default is [codexDefault]; it counts fresh asks. */
    private class DefaultsHub(set: com.prudnikweb.hypernova.data.SetDefault?, codexDefault: String = "gpt-mini") : Station by DemoStation() {
        val asked = mutableListOf<String>()
        val requests = mutableListOf<ChatOrder>()
        private val lists = listOf(com.prudnikweb.hypernova.data.LlmList("anthropic", "claude", com.prudnikweb.hypernova.data.LlmCatalog.STOCK, setDefault = set))
        private val codexList = listOf(
            com.prudnikweb.hypernova.data.CodexLlm("gpt-test", "GPT Test", null, listOf("low"), "low", isUsual = codexDefault == "gpt-test"),
            com.prudnikweb.hypernova.data.CodexLlm("gpt-mini", "GPT Mini", null, listOf("low"), "low", isUsual = codexDefault == "gpt-mini"),
        )
        override val claude get() = ClaudeFacts(true, "2.1.321")
        override val codex get() = CodexFacts(present = true, isOn = true, linked = true)
        override suspend fun llms(fresh: Boolean): Result<List<com.prudnikweb.hypernova.data.LlmList>> { asked += "models($fresh)"; return Result.success(lists) }
        override suspend fun codexLlms(fresh: Boolean): Result<List<com.prudnikweb.hypernova.data.CodexLlm>> { asked += "codexModels($fresh)"; return Result.success(codexList) }
        override suspend fun begin(req: ChatOrder): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    @Test fun defaultNamesTheModelTheOwnerSetAndStillSendsNoModel() {
        val hub = DefaultsHub(com.prudnikweb.hypernova.data.SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5"))
        sheet(hub, project = "/home/owner/projects/hypernova")
        // Read afresh as the sheet opens: a /model in a session changes it with no word to the phone.
        assertTrue(hub.asked.toString(), "models(true)" in hub.asked && "codexModels(true)" in hub.asked)
        chip(str(R.string.starter_llm_spoken, "Sonnet 5.5")).assertExists()
        chip(str(R.string.starter_llm_spoken, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        // The Default row says it runs Sonnet 5.5, not Claude Code's own Opus.
        rule.onNode(hasContentDescription("Default", substring = true) and hasContentDescription("Sonnet 5.5", substring = true)).assertExists()
        rule.snap("new_session_model_picker_set_default")
        rule.onNode(hasContentDescription("Default", substring = true) and hasContentDescription("Sonnet 5.5", substring = true)).performClick()
        rule.waitForIdle()
        val req = send(hub)
        assertEquals("what's sent is unchanged: no model, so Claude Code's own setting", null, req.llm)
    }

    @Test fun withNoDefaultSetDefaultIsClaudeCodesOwnAsBefore() {
        sheet(DefaultsHub(null), project = "/home/owner/projects/hypernova")
        chip(str(R.string.starter_llm_spoken, "Opus 5.5")).assertExists()
    }

    @Test fun codexsDefaultIsTheOneItsListMarksAskedAfresh() {
        val hub = DefaultsHub(null, codexDefault = "gpt-test")
        sheet(hub, project = "/home/owner/projects/hypernova")
        agent(R.string.engine_worker_codex)
        // Its chip says the model with its effort.
        chip("GPT Test").assertExists()
        assertTrue(hub.asked.toString(), "codexModels(true)" in hub.asked)
        assertEquals(null, send(hub).llm)
    }

    private fun send(hub: DefaultsHub): ChatOrder {
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        return hub.requests.last()
    }

    // ─── What it opens on: the agent's own setting on that server, per agent ───

    private class ServerHub(claude: String?, codex: String?) : Station by DemoStation() {
        var claudeMode by mutableStateOf(claude)
        var codexMode by mutableStateOf(codex)
        val requests = mutableListOf<ChatOrder>()
        override val claude get() = ClaudeFacts(true, "2.1.318", startMode = claudeMode)
        override val codex get() = CodexFacts(present = true, isOn = true, linked = true, startMode = codexMode)
        override suspend fun codexLlms(fresh: Boolean) = Result.success(emptyList<com.prudnikweb.hypernova.data.CodexLlm>())
        override suspend fun begin(req: ChatOrder): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    private fun modeChip(@androidx.annotation.StringRes label: Int) = chip(str(R.string.starter_level_spoken, str(label)))
    private fun agent(@androidx.annotation.StringRes label: Int) {
        rule.onNodeWithText(str(label)).performClick()
        rule.waitForIdle()
    }
    private fun send(hub: ServerHub): ChatOrder {
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        return hub.requests.last()
    }

    @Test fun itOpensOnTheServersValueForTheChosenAgentAndFollowsAChange() {
        val hub = ServerHub("plan", EngineKind.WORKSPACE_WRITE)
        sheet(hub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.level_caption_plan).assertExists()
        agent(R.string.engine_worker_codex)
        modeChip(R.string.engine_level_caption_can_amend).assertExists()
        agent(R.string.engine_worker_claude)
        modeChip(R.string.level_caption_plan).assertExists()
        // The server's value changes while it's up, or its snapshot arrives late.
        hub.claudeMode = "auto"
        rule.waitForIdle()
        modeChip(R.string.level_caption_auto).assertExists()
        assertEquals("auto", send(hub).askMode)
    }

    /** With All servers the sheet is for the server picked (RootScreen.kt), so two servers open apart; a pick, Bypass above all, stays on its own. */
    @Test fun twoServersDifferAndAPickStaysWithItsServerAndChangesNothingKept() {
        val vega = ServerHub("auto", EngineKind.READ_ONLY)
        val pico = ServerHub("acceptEdits", EngineKind.WORKSPACE_WRITE)
        var on by mutableStateOf(vega)
        rule.setContent { Harness(spy) { NewChatSheet(on, initialProject = "/home/owner/projects/hypernova", onStarted = { started += it }) } }
        rule.waitForIdle()
        modeChip(R.string.level_caption_auto).assertExists()
        // Changed in the sheet: this session's only.
        chip(str(R.string.starter_level_spoken, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.level_heading_plan) + ".")).performClick()
        rule.waitForIdle()
        modeChip(R.string.level_caption_plan).assertExists()
        assertEquals("auto", vega.claudeMode)
        on = pico
        rule.waitForIdle()
        modeChip(R.string.level_caption_take).assertExists()
        agent(R.string.engine_worker_codex)
        modeChip(R.string.engine_level_caption_can_amend).assertExists()
        assertEquals(EngineKind.WORKSPACE_WRITE, send(pico).askMode)
    }

    /** Neither a stale value nor another agent's reaches the sheet, so neither reaches the server. */
    @Test fun bypassIsChosenWithItsThinkTwiceCardAndNothingElse() {
        sheet(DemoStation())
        modeChip(R.string.level_caption_standard).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.level_heading_bypass) + ".")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.caution_retain)).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.level_heading_bypass) + ".")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.caution_employ_bypass)).performClick()
        rule.waitForIdle()
        modeChip(R.string.level_caption_bypass).assertExists()
        assertTrue(spy.confirms.isEmpty())
    }

    @Test fun withNoCaseToShowBypassIsntChosen() {
        com.prudnikweb.hypernova.ui.components.Faults.loaded = emptyList()
        try {
            sheet(DemoStation())
            modeChip(R.string.level_caption_standard).performClick()
            rule.waitForIdle()
            rule.onNode(saidStartsWith(str(R.string.level_heading_bypass) + ".")).performClick()
            rule.waitForIdle()
            rule.onNode(saidStartsWith(str(R.string.level_heading_bypass) + ".")).assertExists()
            modeChip(R.string.level_caption_bypass).assertDoesNotExist()
        } finally {
            com.prudnikweb.hypernova.ui.components.Faults.loaded = null
        }
    }

    @Test fun aStaleOrDangerousValueOpensOnTheSafeMode() {
        val claudeHub = ServerHub("bypassPermissions", "danger-full-access")
        sheet(claudeHub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.level_caption_standard).assertExists()
        agent(R.string.engine_worker_codex)
        modeChip(R.string.engine_level_caption_look_only).assertExists()
        assertEquals(EngineKind.READ_ONLY, send(claudeHub).askMode)
    }

    /** The daemon falls back already (start-modes.ts): this is an older server's value, or a mistake, and it's the sheet's own check. */
    @Test fun everyValueThatIsntAModeOpensOnTheSafeOne() {
        for (m in listOf("dontAsk", "somethingNew", "workspace-write", "")) assertEquals(m, "default", com.prudnikweb.hypernova.data.ChatDefaults.startsIn(EngineKind.CLAUDE, ServerHub(m, null), com.prudnikweb.hypernova.data.ChatDefaults.recall(context.storage)))
        for (m in listOf("never", "somethingNew", "plan", "")) assertEquals(m, EngineKind.READ_ONLY, com.prudnikweb.hypernova.data.ChatDefaults.startsIn(EngineKind.CODEX, ServerHub(null, m), com.prudnikweb.hypernova.data.ChatDefaults.recall(context.storage)))
    }

    /** A server older than v0.27.0 says nothing: Ask, and Codex's last mode here. */
    @Test fun anOlderServerOpensOnAskAndCodexOnItsLastMode() {
        context.storage.prefs("hypernova").edit().putString("newSession.codex.mode", EngineKind.WORKSPACE_WRITE).apply()
        val hub = ServerHub(null, null)
        sheet(hub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.level_caption_standard).assertExists()
        agent(R.string.engine_worker_codex)
        modeChip(R.string.engine_level_caption_can_amend).assertExists()
    }

    /** A value left from v0.27.0 isn't what the sheet opens on, even if it's never been forgotten yet. */
    @Test fun anOldSettingLeftBehindIsntWhatItOpensOn() {
        context.storage.prefs("hypernova").edit().putString("newSession.startMode", "auto").putString("newSession.startModeOwed", "any").apply()
        sheet(ServerHub("plan", null), project = "/home/owner/projects/hypernova")
        modeChip(R.string.level_caption_plan).assertExists()
    }

    /** Android 35, as PhoneDictationTest: the phone has a recognizer, and the mic may be used. */
    private fun micHere() {
        val app = context as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(RecognitionService.SERVICE_INTERFACE),
            ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = "recognizer"; name = "Recognizer" } },
        )
    }

    private fun said(words: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words)) }

    /**
     * A skill picked, the rest dictated, and Start while the mic still listens (owner, 2026-11-02: "it only
     * picked up the skill"): the box counted alone, so the session started on "/code-review" and the
     * words went with the closing sheet. (Start is also lit with an empty box while the mic is on: the tests below.)
     */
    @Config(sdk = [35])
    @Test fun startWhileDictatingTakesTheWordsWithTheSkill() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNode(hasSetTextAction()).performTextInput("/code-review ")
        rule.onNode(hasContentDescription(com.prudnikweb.hypernova.ui.voice.TalkWords.SPEAK)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val rec = Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        rec.triggerOnReadyForSpeech(Bundle())
        rec.triggerOnPartialResults(said("look at the auth changes"))
        rule.waitForIdle()

        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.isEmpty())
        rec.triggerOnResults(said("look at the auth changes and ignore the tests. Also check the migrations."))
        rule.waitForIdle()

        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, /code-review look at the auth changes and ignore the tests. Also check the migrations., "))
        assertEquals(listOf("new-session"), started)
    }

    // ─── Start while the microphone is on (owner, 2026-12-06): Start stops it, keeps the words and starts ───

    private fun micKey() = rule.onNode(hasContentDescription(com.prudnikweb.hypernova.ui.voice.TalkWords.SPEAK))
    private fun startKey() = rule.onNodeWithText(str(R.string.begin))
    private fun latestRecognizer(): ShadowSpeechRecognizer = Shadow.extract(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    /** Hands-free: a tap on the microphone's key leaves it listening with the finger lifted. */
    private fun handsFree(): ShadowSpeechRecognizer {
        micKey().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val rec = latestRecognizer()
        rec.triggerOnReadyForSpeech(Bundle())
        rule.waitForIdle()
        return rec
    }

    /** Held: a finger stays down on the microphone's key. */
    private fun held(): ShadowSpeechRecognizer {
        micKey().performTouchInput { down(center) }
        rule.waitForIdle()
        val rec = latestRecognizer()
        rec.triggerOnReadyForSpeech(Bundle())
        rule.waitForIdle()
        return rec
    }

    @Config(sdk = [35])
    @Test fun handsFreeWithAnEmptyBoxStartIsOnAndATapStartsWithTheWords() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        val rec = handsFree()
        rec.triggerOnPartialResults(said("fix the login page"))
        rule.waitForIdle()
        startKey().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.isEmpty())
        rec.triggerOnResults(said("fix the login page and its tests"))
        rule.waitForIdle()
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, fix the login page and its tests, "))
        assertEquals(listOf("new-session"), started)
    }

    @Config(sdk = [35])
    @Test fun heldWithAnEmptyBoxStartIsOnAndATapEndsTheMicAndStarts() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        val rec = held()
        rec.triggerOnPartialResults(said("tidy the imports"))
        rule.waitForIdle()
        startKey().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.isEmpty())
        rec.triggerOnResults(said("tidy the imports everywhere"))
        rule.waitForIdle()
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, tidy the imports everywhere, "))
        // The finger leaving the key afterwards starts nothing new.
        micKey().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, hub.calls.size)
    }

    @Config(sdk = [35])
    @Test fun nothingHeardStartsNothingAndStartIsNoLongerBusy() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        val rec = handsFree()
        startKey().assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.booting)).assertExists()
        rec.triggerOnResults(said(""))
        rule.waitForIdle()
        assertTrue(hub.calls.toString(), hub.calls.isEmpty())
        assertTrue(started.isEmpty())
        rule.onNodeWithText(str(R.string.booting)).assertDoesNotExist()
        startKey().assertIsNotEnabled()
        rule.onNodeWithText(com.prudnikweb.hypernova.ui.voice.TalkWords.HEARD_NOTHING).assertExists()
    }

    @Config(sdk = [35])
    @Test fun enterWhileTheMicIsOpenStartsWithTheWords() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        // The box has the keyboard (it stays open, under the panel, while the mic listens).
        rule.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        val rec = handsFree()
        rec.triggerOnPartialResults(said("bump the version"))
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.isEmpty())
        rec.triggerOnResults(said("bump the version"))
        rule.waitForIdle()
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, bump the version, "))
    }

    @Config(sdk = [35])
    @Test fun holdingStartWhileTheMicIsOpenOpensStartLaterWithTheWords() {
        micHere()
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        val rec = held()
        rec.triggerOnPartialResults(said("run the nightly checks"))
        rule.waitForIdle()
        startKey().assertIsEnabled().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNodeWithText(com.prudnikweb.hypernova.data.later.LaterWords.startLater()).assertDoesNotExist()
        rec.triggerOnResults(said("run the nightly checks"))
        rule.waitForIdle()
        rule.onNodeWithText(com.prudnikweb.hypernova.data.later.LaterWords.startLater()).assertExists()
        assertTrue(hub.calls.toString(), hub.calls.isEmpty())
        rule.onNode(hasSetTextAction()).assertTextEquals("run the nightly checks")
    }

    /** Typed words go as they are, every line, with Start as ever. */
    @Test fun startSendsASkillWithEveryLineAfterIt() {
        val hub = DemoStation()
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNode(hasSetTextAction()).performTextInput("/code-review look at the auth changes.\n\nAlso check the migrations.")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitForIdle()
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, /code-review look at the auth changes.\n\nAlso check the migrations., "))
    }

    // ─── Waiting for it to start: the chat opens only for someone still waiting ───

    private class SlowStart : Station by DemoStation() {
        val answer = kotlinx.coroutines.CompletableDeferred<Result<String>>()
        var asked by mutableStateOf(false)
        override suspend fun begin(req: ChatOrder): Result<String> {
            asked = true
            return answer.await()
        }
    }

    private fun startSlowly(hub: SlowStart, shown: () -> Boolean) {
        rule.setContent { Harness(spy) { if (shown()) NewChatSheet(hub, initialProject = "/home/owner/projects/hypernova", onStarted = { started += it }) } }
        rule.onNode(hasSetTextAction()).performTextInput("Go")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.asked }
    }

    @Test fun stayingOnTheSheetOpensTheChatOnceItStarts() {
        val hub = SlowStart()
        startSlowly(hub) { true }
        hub.answer.complete(Result.success("new-session"))
        rule.waitUntil(3_000) { started.isNotEmpty() }
        assertEquals(listOf("new-session"), started)
    }

    // ─── Only an agent that's set up can be picked (owner, 2026-11-10; data/AgentReady.kt) ───

    /** A server with both agents installed: Claude Code's account is [account], Codex is [codex]. */
    private class AgentsHub(
        override val identity: com.prudnikweb.hypernova.data.Identity = com.prudnikweb.hypernova.data.Identity.Fine,
        override val codex: CodexFacts? = CodexFacts(present = true, isOn = true, linked = true, identity = com.prudnikweb.hypernova.data.CodexIdentity(true, "chatgpt", "plus")),
        override val backends: List<com.prudnikweb.hypernova.data.BackendInfo> = Samples.providers(),
    ) : Station by DemoStation() {
        val requests = mutableListOf<ChatOrder>()
        override val claude get() = ClaudeFacts(true, "2.1.330")
        override suspend fun codexLlms(fresh: Boolean) = Result.success(emptyList<com.prudnikweb.hypernova.data.CodexLlm>())
        override suspend fun begin(req: ChatOrder): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    private fun signedOutCodex() = CodexFacts(present = true, isOn = true, linked = true, identity = com.prudnikweb.hypernova.data.CodexIdentity(false, null, null))
    private val signedOut = com.prudnikweb.hypernova.data.Identity(condition = com.prudnikweb.hypernova.data.Identity.SIGNED_OUT)
    /** The subscription alone: nothing else could run Claude Code. */
    private fun subscriptionOnly() = Samples.providers().filter { it.shipped }
    private fun segment(@androidx.annotation.StringRes label: Int) = rule.onNode(hasText(str(label)) and androidx.compose.ui.test.hasClickAction())
    private fun remember(agent: String) = context.storage.prefs("hypernova").edit().putString("newSession.agent", agent).apply()

    @Test fun codexNotSignedInIsDimmedSaysWhyAndARememberedCodexFallsBackToClaudeCode() {
        remember(EngineKind.CODEX)
        val hub = AgentsHub(codex = signedOutCodex())
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.engine_worker_codex).assertIsNotEnabled()
        segment(R.string.engine_worker_claude).assertIsEnabled().assertIsSelected()
        rule.onNodeWithText(str(R.string.shade_codex_logged_out, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.ns_no_agent_ready, "vega")).assertDoesNotExist()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        assertEquals(EngineKind.CLAUDE, hub.requests.single().engine)
    }

    @Test fun claudeCodeSignedOutWithNothingElseToRunItStartsOnCodex() {
        val hub = AgentsHub(identity = signedOut, backends = subscriptionOnly())
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.engine_worker_claude).assertIsNotEnabled()
        segment(R.string.engine_worker_codex).assertIsSelected()
        rule.onNodeWithText(str(R.string.reason_logged_out, "vega")).assertExists()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.begin)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        assertEquals(EngineKind.CODEX, hub.requests.single().engine)
    }

    @Test fun claudeCodeSignedOutIsStillSetUpWhereAnotherProviderCanRunIt() {
        val openRouter = com.prudnikweb.hypernova.data.BackendInfo("or", "OpenRouter", "openrouter", null, secretStored = true, llms = com.prudnikweb.hypernova.data.BackendLlms(), shipped = false)
        val hub = AgentsHub(identity = signedOut, backends = Samples.providers() + openRouter)
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.engine_worker_claude).assertIsEnabled().assertIsSelected()
        segment(R.string.engine_worker_codex).assertIsEnabled()
    }

    @Test fun anOldCodexIsDimmedInTheServersWords() {
        val why = "Hypernova needs Codex 0.163.0 or later (this one is 0.150.0)."
        val hub = AgentsHub(codex = CodexFacts(present = false, isOn = false, linked = false, issue = why))
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.engine_worker_codex).assertIsNotEnabled()
        rule.onNodeWithText(why).assertExists()
    }

    @Test fun codexOffForHypernovaCanStillBePicked() {
        val hub = AgentsHub(codex = CodexFacts(present = true, isOn = false, linked = false))
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.engine_worker_codex).assertIsEnabled()
        agent(R.string.engine_worker_codex)
        segment(R.string.engine_worker_codex).assertIsSelected()
    }

    @Test fun withNeitherReadyItSaysSoAndStartStaysOff() {
        val hub = AgentsHub(identity = signedOut, codex = signedOutCodex(), backends = subscriptionOnly())
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNodeWithText(str(R.string.ns_no_agent_ready, "vega")).assertExists()
        rule.onNodeWithText(str(R.string.shade_codex_logged_out, "vega")).assertExists()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.begin)).assertIsNotEnabled().performClick()
        rule.waitForIdle()
        assertTrue(hub.requests.isEmpty())
        rule.snap("new_session_no_agent_ready")
    }

    @Test fun closingTheSheetWhileItStartsLeavesYouWhereYouAre() {
        val hub = SlowStart()
        var shown by mutableStateOf(true)
        startSlowly(hub) { shown }
        shown = false
        rule.waitForIdle()
        hub.answer.complete(Result.success("new-session"))
        rule.waitUntil(3_000) { ChatDefaults.typed.isEmpty() }
        rule.waitForIdle()
        assertTrue(started.toString(), started.isEmpty())
    }
}
