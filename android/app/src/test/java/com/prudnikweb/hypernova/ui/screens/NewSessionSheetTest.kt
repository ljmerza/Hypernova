package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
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
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.ClaudeState
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.NewSessionMemory
import com.prudnikweb.hypernova.data.NewSessionRequest
import com.prudnikweb.hypernova.ui.home.NewSessionSheet
import com.prudnikweb.hypernova.data.storage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * The New session sheet (ui/home/NewSessionSheet.kt): its chips (folder, model, effort, mode), each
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
        NewSessionMemory.draft = ""
    }

    private fun sheet(hub: Hub, project: String? = null) {
        rule.setContent { Harness(spy) { NewSessionSheet(hub, initialProject = project, onStarted = { started += it }) } }
        rule.waitForIdle()
    }

    /** The chip on screen whose sentence has [said] (ChipRow keeps the variants it didn't place in the tree). */
    private fun chip(said: String) = rule.onNode(hasContentDescription(said, substring = true) and isPlaced())

    @Test fun chipsSayTheirChoices() {
        sheet(FakeHub(), project = "/home/owner/projects/hypernova")
        chip(str(R.string.ns_project_said, "hypernova", "~/projects")).assertExists()
        chip(str(R.string.ns_mode_said, "").trimEnd('.')).assertExists()
        chip(str(R.string.ns_effort_said, str(R.string.effort_default))).assertExists()
        chip("Model:").assertExists()
        // Start waits for words.
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitForIdle()
        assertTrue(started.isEmpty())
        rule.snap("new_session_sheet")
    }

    @Test fun eachChipOpensItsPickerAndStartSendsThePicks() {
        val hub = FakeHub()
        sheet(hub, project = "/home/owner/projects/hypernova")
        // The folder: another project.
        chip("Project:").performClick()
        rule.waitForIdle()
        rule.snap("new_session_folder_picker")
        rule.onAllNodes(hasText("infra") or hasContentDescription("infra", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        chip(str(R.string.ns_project_said, "infra", "~/projects")).assertExists()
        // The mode: Plan.
        chip(str(R.string.ns_mode_said, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        rule.snap("new_session_mode_picker")
        rule.onNode(saidStartsWith(str(R.string.mode_title_plan) + ".")).performClick()
        rule.waitForIdle()
        // The effort: High.
        chip(str(R.string.ns_effort_said, str(R.string.effort_default))).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.cx_effort_high) + ".")).performClick()
        rule.waitForIdle()
        chip(str(R.string.ns_effort_said, str(R.string.cx_effort_high))).assertExists()
        // The model picker opens on the subscription's models.
        chip("Model:").performClick()
        rule.waitForIdle()
        rule.snap("new_session_model_picker")
        rule.onAllNodes(hasText("Sonnet", substring = true) or hasContentDescription("Sonnet", substring = true)).onFirst().performClick()
        rule.waitForIdle()
        chip("Sonnet").assertExists()

        rule.onNode(hasSetTextAction()).performTextInput("Check the pods")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitForIdle()
        assertEquals(1, hub.calls.size)
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/infra, Check the pods, "))
        assertTrue(call, call.contains("sonnet", ignoreCase = true))
        assertTrue(call, call.endsWith(", plan, high)"))
        assertEquals(listOf("new-session"), started)
    }

    // ─── Default names the default the owner set (owner-approved 2026-11-09) ───

    /** A server whose Claude Code has [set] as its default, and whose Codex default is [codexDefault]; it counts fresh asks. */
    private class DefaultsHub(set: com.prudnikweb.hypernova.data.SetDefault?, codexDefault: String = "gpt-mini") : Hub by FakeHub() {
        val asked = mutableListOf<String>()
        val requests = mutableListOf<NewSessionRequest>()
        private val lists = listOf(com.prudnikweb.hypernova.data.ModelList("anthropic", "claude", com.prudnikweb.hypernova.data.ModelCatalog.CLAUDE, setDefault = set))
        private val codexList = listOf(
            com.prudnikweb.hypernova.data.CodexModel("gpt-test", "GPT Test", null, listOf("low"), "low", isDefault = codexDefault == "gpt-test"),
            com.prudnikweb.hypernova.data.CodexModel("gpt-mini", "GPT Mini", null, listOf("low"), "low", isDefault = codexDefault == "gpt-mini"),
        )
        override val claude get() = ClaudeState(true, "2.1.321")
        override val codex get() = CodexState(available = true, enabled = true, connected = true)
        override suspend fun models(fresh: Boolean): Result<List<com.prudnikweb.hypernova.data.ModelList>> { asked += "models($fresh)"; return Result.success(lists) }
        override suspend fun codexModels(fresh: Boolean): Result<List<com.prudnikweb.hypernova.data.CodexModel>> { asked += "codexModels($fresh)"; return Result.success(codexList) }
        override suspend fun start(req: NewSessionRequest): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    @Test fun defaultNamesTheModelTheOwnerSetAndStillSendsNoModel() {
        val hub = DefaultsHub(com.prudnikweb.hypernova.data.SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5"))
        sheet(hub, project = "/home/owner/projects/hypernova")
        // Read afresh as the sheet opens: a /model in a session changes it with no word to the phone.
        assertTrue(hub.asked.toString(), "models(true)" in hub.asked && "codexModels(true)" in hub.asked)
        chip(str(R.string.ns_model_said, "Sonnet 5.5")).assertExists()
        chip("Model:").performClick()
        rule.waitForIdle()
        // The Default row says it runs Sonnet 5.5, not Claude Code's own Opus.
        rule.onNode(hasContentDescription("Default", substring = true) and hasContentDescription("Sonnet 5.5", substring = true)).assertExists()
        rule.snap("new_session_model_picker_set_default")
        rule.onNode(hasContentDescription("Default", substring = true) and hasContentDescription("Sonnet 5.5", substring = true)).performClick()
        rule.waitForIdle()
        val req = send(hub)
        assertEquals("what's sent is unchanged: no model, so Claude Code's own setting", null, req.model)
    }

    @Test fun withNoDefaultSetDefaultIsClaudeCodesOwnAsBefore() {
        sheet(DefaultsHub(null), project = "/home/owner/projects/hypernova")
        chip(str(R.string.ns_model_said, "Opus 5.5")).assertExists()
    }

    @Test fun codexsDefaultIsTheOneItsListMarksAskedAfresh() {
        val hub = DefaultsHub(null, codexDefault = "gpt-test")
        sheet(hub, project = "/home/owner/projects/hypernova")
        agent(R.string.cx_agent_codex)
        // Its chip says the model with its effort.
        chip("GPT Test").assertExists()
        assertTrue(hub.asked.toString(), "codexModels(true)" in hub.asked)
        assertEquals(null, send(hub).model)
    }

    private fun send(hub: DefaultsHub): NewSessionRequest {
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        return hub.requests.last()
    }

    // ─── What it opens on: the agent's own setting on that server, per agent ───

    private class ServerHub(claude: String?, codex: String?) : Hub by FakeHub() {
        var claudeMode by mutableStateOf(claude)
        var codexMode by mutableStateOf(codex)
        val requests = mutableListOf<NewSessionRequest>()
        override val claude get() = ClaudeState(true, "2.1.318", startMode = claudeMode)
        override val codex get() = CodexState(available = true, enabled = true, connected = true, startMode = codexMode)
        override suspend fun codexModels(fresh: Boolean) = Result.success(emptyList<com.prudnikweb.hypernova.data.CodexModel>())
        override suspend fun start(req: NewSessionRequest): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    private fun modeChip(@androidx.annotation.StringRes label: Int) = chip(str(R.string.ns_mode_said, str(label)))
    private fun agent(@androidx.annotation.StringRes label: Int) {
        rule.onNodeWithText(str(label)).performClick()
        rule.waitForIdle()
    }
    private fun send(hub: ServerHub): NewSessionRequest {
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        return hub.requests.last()
    }

    @Test fun itOpensOnTheServersValueForTheChosenAgentAndFollowsAChange() {
        val hub = ServerHub("plan", AgentKind.CAN_EDIT)
        sheet(hub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.mode_label_plan).assertExists()
        agent(R.string.cx_agent_codex)
        modeChip(R.string.cx_mode_label_can_edit).assertExists()
        agent(R.string.cx_agent_claude)
        modeChip(R.string.mode_label_plan).assertExists()
        // The server's value changes while it's up, or its snapshot arrives late.
        hub.claudeMode = "auto"
        rule.waitForIdle()
        modeChip(R.string.mode_label_auto).assertExists()
        assertEquals("auto", send(hub).permissionMode)
    }

    /** With All servers the sheet is for the server picked (App.kt), so two servers open apart; a pick, Bypass above all, stays on its own. */
    @Test fun twoServersDifferAndAPickStaysWithItsServerAndChangesNothingKept() {
        val z2 = ServerHub("auto", AgentKind.READ_ONLY)
        val shed = ServerHub("acceptEdits", AgentKind.CAN_EDIT)
        var on by mutableStateOf(z2)
        rule.setContent { Harness(spy) { NewSessionSheet(on, initialProject = "/home/owner/projects/hypernova", onStarted = { started += it }) } }
        rule.waitForIdle()
        modeChip(R.string.mode_label_auto).assertExists()
        // Changed in the sheet: this session's only.
        chip(str(R.string.ns_mode_said, "").trimEnd('.')).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.mode_title_plan) + ".")).performClick()
        rule.waitForIdle()
        modeChip(R.string.mode_label_plan).assertExists()
        assertEquals("auto", z2.claudeMode)
        on = shed
        rule.waitForIdle()
        modeChip(R.string.mode_label_accept).assertExists()
        agent(R.string.cx_agent_codex)
        modeChip(R.string.cx_mode_label_can_edit).assertExists()
        assertEquals(AgentKind.CAN_EDIT, send(shed).permissionMode)
    }

    /** Neither a stale value nor another agent's reaches the sheet, so neither reaches the server. */
    @Test fun bypassIsChosenWithItsThinkTwiceCardAndNothingElse() {
        sheet(FakeHub())
        modeChip(R.string.mode_label_default).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.mode_title_bypass) + ".")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.think_keep)).performClick()
        rule.waitForIdle()
        rule.onNode(saidStartsWith(str(R.string.mode_title_bypass) + ".")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.think_use_bypass)).performClick()
        rule.waitForIdle()
        modeChip(R.string.mode_label_bypass).assertExists()
        assertTrue(spy.confirms.isEmpty())
    }

    @Test fun withNoCaseToShowBypassIsntChosen() {
        val cache = com.prudnikweb.hypernova.ui.components.Incidents::class.java.getDeclaredField("cache").apply { isAccessible = true }
        cache.set(null, emptyList<com.prudnikweb.hypernova.ui.components.Incident>())
        try {
            sheet(FakeHub())
            modeChip(R.string.mode_label_default).performClick()
            rule.waitForIdle()
            rule.onNode(saidStartsWith(str(R.string.mode_title_bypass) + ".")).performClick()
            rule.waitForIdle()
            rule.onNode(saidStartsWith(str(R.string.mode_title_bypass) + ".")).assertExists()
            modeChip(R.string.mode_label_bypass).assertDoesNotExist()
        } finally {
            cache.set(null, null)
        }
    }

    @Test fun aStaleOrDangerousValueOpensOnTheSafeMode() {
        val claudeHub = ServerHub("bypassPermissions", "danger-full-access")
        sheet(claudeHub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.mode_label_default).assertExists()
        agent(R.string.cx_agent_codex)
        modeChip(R.string.cx_mode_label_read_only).assertExists()
        assertEquals(AgentKind.READ_ONLY, send(claudeHub).permissionMode)
    }

    /** The daemon falls back already (start-modes.ts): this is an older server's value, or a mistake, and it's the sheet's own check. */
    @Test fun everyValueThatIsntAModeOpensOnTheSafeOne() {
        for (m in listOf("dontAsk", "somethingNew", "workspace-write", "")) assertEquals(m, "default", com.prudnikweb.hypernova.data.NewSessionMemory.startsIn(AgentKind.CLAUDE, ServerHub(m, null), com.prudnikweb.hypernova.data.NewSessionMemory.load(context.storage)))
        for (m in listOf("never", "somethingNew", "plan", "")) assertEquals(m, AgentKind.READ_ONLY, com.prudnikweb.hypernova.data.NewSessionMemory.startsIn(AgentKind.CODEX, ServerHub(null, m), com.prudnikweb.hypernova.data.NewSessionMemory.load(context.storage)))
    }

    /** A server older than v0.27.0 says nothing: Ask, and Codex's last mode here. */
    @Test fun anOlderServerOpensOnAskAndCodexOnItsLastMode() {
        context.storage.prefs("hypernova").edit().putString("newSession.codex.mode", AgentKind.CAN_EDIT).apply()
        val hub = ServerHub(null, null)
        sheet(hub, project = "/home/owner/projects/hypernova")
        modeChip(R.string.mode_label_default).assertExists()
        agent(R.string.cx_agent_codex)
        modeChip(R.string.cx_mode_label_can_edit).assertExists()
    }

    /** A value left from v0.27.0 isn't what the sheet opens on, even if it's never been forgotten yet. */
    @Test fun anOldSettingLeftBehindIsntWhatItOpensOn() {
        context.storage.prefs("hypernova").edit().putString("newSession.startMode", "auto").putString("newSession.startModeOwed", "any").apply()
        sheet(ServerHub("plan", null), project = "/home/owner/projects/hypernova")
        modeChip(R.string.mode_label_plan).assertExists()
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
     * words went with the closing sheet. An empty box keeps Start off, which is why only a skill shows it.
     */
    @Config(sdk = [35])
    @Test fun startWhileDictatingTakesTheWordsWithTheSkill() {
        micHere()
        val hub = FakeHub()
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNode(hasSetTextAction()).performTextInput("/code-review ")
        rule.onNode(hasContentDescription(com.prudnikweb.hypernova.ui.voice.TalkWords.SPEAK)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val rec = Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        rec.triggerOnReadyForSpeech(Bundle())
        rec.triggerOnPartialResults(said("look at the auth changes"))
        rule.waitForIdle()

        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.isEmpty())
        rec.triggerOnResults(said("look at the auth changes and ignore the tests. Also check the migrations."))
        rule.waitForIdle()

        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, /code-review look at the auth changes and ignore the tests. Also check the migrations., "))
        assertEquals(listOf("new-session"), started)
    }

    /** Typed words go as they are, every line, with Start as ever. */
    @Test fun startSendsASkillWithEveryLineAfterIt() {
        val hub = FakeHub()
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNode(hasSetTextAction()).performTextInput("/code-review look at the auth changes.\n\nAlso check the migrations.")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitForIdle()
        val call = hub.calls.single()
        assertTrue(call, call.startsWith("start(/home/owner/projects/hypernova, /code-review look at the auth changes.\n\nAlso check the migrations., "))
    }

    // ─── Waiting for it to start: the chat opens only for someone still waiting ───

    private class SlowStart : Hub by FakeHub() {
        val answer = kotlinx.coroutines.CompletableDeferred<Result<String>>()
        var asked by mutableStateOf(false)
        override suspend fun start(req: NewSessionRequest): Result<String> {
            asked = true
            return answer.await()
        }
    }

    private fun startSlowly(hub: SlowStart, shown: () -> Boolean) {
        rule.setContent { Harness(spy) { if (shown()) NewSessionSheet(hub, initialProject = "/home/owner/projects/hypernova", onStarted = { started += it }) } }
        rule.onNode(hasSetTextAction()).performTextInput("Go")
        rule.onNodeWithText(str(R.string.start)).performClick()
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
        override val account: com.prudnikweb.hypernova.data.Account = com.prudnikweb.hypernova.data.Account.Ok,
        override val codex: CodexState? = CodexState(available = true, enabled = true, connected = true, account = com.prudnikweb.hypernova.data.CodexAccount(true, "chatgpt", "plus")),
        override val providers: List<com.prudnikweb.hypernova.data.Provider> = Samples.providers(),
    ) : Hub by FakeHub() {
        val requests = mutableListOf<NewSessionRequest>()
        override val claude get() = ClaudeState(true, "2.1.330")
        override suspend fun codexModels(fresh: Boolean) = Result.success(emptyList<com.prudnikweb.hypernova.data.CodexModel>())
        override suspend fun start(req: NewSessionRequest): Result<String> {
            requests += req
            return Result.success("new-session")
        }
    }

    private fun signedOutCodex() = CodexState(available = true, enabled = true, connected = true, account = com.prudnikweb.hypernova.data.CodexAccount(false, null, null))
    private val signedOut = com.prudnikweb.hypernova.data.Account(state = com.prudnikweb.hypernova.data.Account.LOGGED_OUT)
    /** The subscription alone: nothing else could run Claude Code. */
    private fun subscriptionOnly() = Samples.providers().filter { it.builtIn }
    private fun segment(@androidx.annotation.StringRes label: Int) = rule.onNode(hasText(str(label)) and androidx.compose.ui.test.hasClickAction())
    private fun remember(agent: String) = context.storage.prefs("hypernova").edit().putString("newSession.agent", agent).apply()

    @Test fun codexNotSignedInIsDimmedSaysWhyAndARememberedCodexFallsBackToClaudeCode() {
        remember(AgentKind.CODEX)
        val hub = AgentsHub(codex = signedOutCodex())
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.cx_agent_codex).assertIsNotEnabled()
        segment(R.string.cx_agent_claude).assertIsEnabled().assertIsSelected()
        rule.onNodeWithText(str(R.string.notif_codex_signed_out, "z2")).assertExists()
        rule.onNodeWithText(str(R.string.ns_no_agent_ready, "z2")).assertDoesNotExist()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        assertEquals(AgentKind.CLAUDE, hub.requests.single().agent)
    }

    @Test fun claudeCodeSignedOutWithNothingElseToRunItStartsOnCodex() {
        val hub = AgentsHub(account = signedOut, providers = subscriptionOnly())
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.cx_agent_claude).assertIsNotEnabled()
        segment(R.string.cx_agent_codex).assertIsSelected()
        rule.onNodeWithText(str(R.string.why_signed_out, "z2")).assertExists()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.start)).performClick()
        rule.waitUntil(3_000) { hub.requests.isNotEmpty() }
        assertEquals(AgentKind.CODEX, hub.requests.single().agent)
    }

    @Test fun claudeCodeSignedOutIsStillSetUpWhereAnotherProviderCanRunIt() {
        val openRouter = com.prudnikweb.hypernova.data.Provider("or", "OpenRouter", "openrouter", null, hasKey = true, models = com.prudnikweb.hypernova.data.ProviderModels(), builtIn = false)
        val hub = AgentsHub(account = signedOut, providers = Samples.providers() + openRouter)
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.cx_agent_claude).assertIsEnabled().assertIsSelected()
        segment(R.string.cx_agent_codex).assertIsEnabled()
    }

    @Test fun anOldCodexIsDimmedInTheServersWords() {
        val why = "Hypernova needs Codex 0.163.0 or later (this one is 0.150.0)."
        val hub = AgentsHub(codex = CodexState(available = false, enabled = false, connected = false, problem = why))
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.cx_agent_codex).assertIsNotEnabled()
        rule.onNodeWithText(why).assertExists()
    }

    @Test fun codexOffForHypernovaCanStillBePicked() {
        val hub = AgentsHub(codex = CodexState(available = true, enabled = false, connected = false))
        sheet(hub, project = "/home/owner/projects/hypernova")
        segment(R.string.cx_agent_codex).assertIsEnabled()
        agent(R.string.cx_agent_codex)
        segment(R.string.cx_agent_codex).assertIsSelected()
    }

    @Test fun withNeitherReadyItSaysSoAndStartStaysOff() {
        val hub = AgentsHub(account = signedOut, codex = signedOutCodex(), providers = subscriptionOnly())
        sheet(hub, project = "/home/owner/projects/hypernova")
        rule.onNodeWithText(str(R.string.ns_no_agent_ready, "z2")).assertExists()
        rule.onNodeWithText(str(R.string.notif_codex_signed_out, "z2")).assertExists()
        rule.onNode(hasSetTextAction()).performTextReplacement("Go")
        rule.onNodeWithText(str(R.string.start)).assertIsNotEnabled().performClick()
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
        rule.waitUntil(3_000) { NewSessionMemory.draft.isEmpty() }
        rule.waitForIdle()
        assertTrue(started.toString(), started.isEmpty())
    }
}
