package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.AgentUpdateNotice
import com.prudnikweb.hypernova.data.Credit
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendTrial
import com.prudnikweb.hypernova.data.BackendForm
import com.prudnikweb.hypernova.data.BackendLlms
import com.prudnikweb.hypernova.data.BackendRejected
import com.prudnikweb.hypernova.data.BackendStored
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.ui.settings.ProviderEditScreen
import com.prudnikweb.hypernova.ui.settings.ProvidersScreen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A hub with providers to show and edit: the screens' calls (saveProvider, checkNewProvider,
 * checkProvider, deleteProvider) land in [calls] and answer what a test sets. Everything else is
 * [DemoStation]'s.
 */
private class ProvidersHub(private val base: DemoStation = DemoStation()) : Station by base {
    var list by mutableStateOf(listOf<BackendInfo>())
    var acct by mutableStateOf(Identity(tier = "max"))
    val calls = mutableListOf<String>()
    var saveAnswer: Result<BackendStored>? = null
    var checkAnswer: Result<BackendTrial>? = null
    var deleteAnswer: Result<Unit> = Result.success(Unit)
    var saved: BackendForm? = null

    override val backends: List<BackendInfo> get() = list
    override val identity: Identity get() = acct
    var update by mutableStateOf<AgentUpdateNotice?>(null)
    override val claude: ClaudeFacts get() = ClaudeFacts(present = true, release = "2.1.314", agents = true, update = update)
    /** What `GET /v1/agents/version` answers: the Version section's view, read fresh before the confirm. */
    var version: JSONObject = JSONObject()

    override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
        calls += "$method $path ${body ?: ""}".trim()
        return when (path.substringBefore('?')) {
            "/api/engines/release" -> Result.success(version)
            "/api/engines/release/upgrade" -> Result.success(JSONObject(version.toString()).put("chore", JSONObject().put("condition", "in_flight").put("printout", org.json.JSONArray())))
            else -> Result.failure(UnsupportedOperationException())
        }
    }

    override suspend fun checkBackend(id: String): Result<BackendInfo> {
        calls += "checkProvider($id)"
        return list.firstOrNull { it.ref == id }?.let { Result.success(it) } ?: Result.failure(IllegalStateException())
    }

    override suspend fun checkNewBackend(kind: String, baseUrl: String?, apiKey: String?, id: String?): Result<BackendTrial> {
        calls += "checkNewProvider($kind, $baseUrl, $apiKey, $id)"
        return checkAnswer!!
    }

    override suspend fun saveBackend(id: String?, input: BackendForm): Result<BackendStored> {
        calls += "saveProvider($id)"
        saved = input
        return saveAnswer!!.onSuccess { s -> list = list.filter { it.ref != s.backend.ref } + s.backend }
    }

    override suspend fun deleteBackend(id: String): Result<Unit> {
        calls += "deleteProvider($id)"
        return deleteAnswer.onSuccess { list = list.filter { it.ref != id } }
    }
}

/**
 * Settings, Agents and providers, through the phone's host (ui/settings/ProvidersHost.kt) over the
 * shared pages (ui/providers): the list (the agents, then every provider; OpenRouter's balance read
 * again as it opens), and the editor: its key test, Save with the server's verdict, a refusal under
 * its field, a key left behind, removing one. What the pages do on their own is in `:desktop`'s tests.
 */
@RunWith(RobolectricTestRunner::class)
class ProvidersScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ProvidersHub()
    private val edits = mutableListOf<String>()
    private val agents = mutableListOf<String>()
    private var back = 0
    private var focus: androidx.compose.ui.focus.FocusManager? = null

    private val builtIn = BackendInfo("anthropic", "Claude (your subscription)", "anthropic", null, secretStored = false, llms = BackendLlms(), shipped = true)
    private val openRouter = BackendInfo(
        "prov-openrouter", "OpenRouter", "openrouter", "https://openrouter.ai/api", secretStored = true,
        llms = BackendLlms(main = "anthropic/claude-sonnet-5"), shipped = false, credit = Credit(4.2, 0.31, 37, 50, 1L, null),
    )
    private val gateway = BackendInfo(
        "prov-gateway", "Gateway", "self_hosted", "https://gateway.example.com", secretStored = true,
        llms = BackendLlms(main = "gateway-large", haiku = "gateway-small"), shipped = false,
        standing = BackendStatus(BackendStatus.KEY_REFUSED, "Gateway refused the key.", null),
    )

    @Before fun setUp() {
        resetPrefs()
        hub.list = listOf(builtIn, openRouter, gateway)
    }

    private fun list() {
        rule.setContent { Harness(spy) { ProvidersScreen(hub, onBack = { back++ }, onEdit = { id, kind -> edits += "$id/$kind" }, onAgentSettings = { agents += it }) } }
        rule.waitForIdle()
    }

    private fun editor(id: String?, kind: String) {
        rule.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            Harness(spy) { ProviderEditScreen(hub, id, kind, onBack = { back++ }) }
        }
        rule.waitForIdle()
    }

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasContentDescription(label))

    private fun click(text: String) {
        rule.onNodeWithText(text).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1500dp")
    @Test fun theListShowsTheAgentsThenEachProviderAndReadsOpenRoutersBalanceAgain() {
        list()
        // Only OpenRouter has a balance to read; the built-in one and a custom endpoint don't.
        assertEquals(listOf("checkProvider(prov-openrouter)"), hub.calls)
        rule.onNodeWithText("Gateway refused the key.").assertExists()
        rule.onNodeWithText(BackendWords.providersIntro).assertExists()
        rule.snap("providers_list")
        // Codex isn't installed here, so only Claude Code has the row.
        assertEquals(1, rule.onAllNodesWithText(BackendWords.agentSettings).fetchSemanticsNodes().size)
        // The built-in one opens nothing; the others their editor; Connect opens a new one of its kind.
        click("Claude (your subscription)")
        assertTrue(edits.isEmpty())
        click("Gateway")
        click(BackendWords.connectOpenRouter)
        click(BackendWords.connectAnotherService)
        assertEquals(listOf("prov-gateway/self_hosted", "null/openrouter", "null/self_hosted"), edits)
    }

    @Test fun theAgentsLinkToTheirAccountPagesAndTheirSettings() {
        val both = object : Station by hub {
            override val codex get() = com.prudnikweb.hypernova.data.CodexFacts(present = true, isOn = true, linked = true, release = "0.164.0")
        }
        rule.setContent { Harness(spy) { ProvidersScreen(both, onBack = {}, onEdit = { _, _ -> }, onAgentSettings = { agents += it }) } }
        rule.waitForIdle()
        val app = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
        click(BackendWords.claudeWeb)
        assertEquals("https://claude.ai/settings/usage", app.nextStartedActivity.dataString)
        click(BackendWords.codexWeb)
        assertEquals("https://chatgpt.com/#settings", app.nextStartedActivity.dataString)
        click(BackendWords.claudeSettingsDescription)
        click(BackendWords.codexSettingsDescription)
        assertEquals(listOf("claude", "codex"), agents)
    }

    private fun versionView(canUpdate: Boolean = true, updating: Boolean = false) = JSONObject()
        .put("engine", "claude").put("present", true).put("release", "2.1.316").put("inFlight", 1)
        .put("phrase", "the native installer").put("latest", "2.1.320").put("newer", true).put("canUpgrade", canUpdate)
        .put("effect", "Sessions already running stay on the version they started with.")
        .apply { if (updating) put("chore", JSONObject().put("condition", "in_flight").put("printout", org.json.JSONArray())) }

    @Config(qualifiers = "+h1500dp")
    @Test fun anUpdateTheServerFoundShowsWithTheVersionSectionsConfirmAndUpdate() {
        hub.update = AgentUpdateNotice("2.1.320", canUpdate = true)
        hub.version = versionView()
        list()
        rule.onNodeWithText(BackendWords.versionAvailable("2.1.320")).assertExists()
        rule.snap("providers_update")
        hub.calls.clear()
        click(BackendWords.updateTo("2.1.320"))
        // Read fresh first (only --version on the server), then the same confirm as Settings › Version; nothing sent yet.
        assertEquals(listOf("GET /api/engines/release?engine=claude"), hub.calls)
        val ask = spy.confirms.single()
        assertEquals(str(R.string.pl_run_title, hub.computer.name), ask.heading)
        assertTrue(ask.risky)
        assertTrue(ask.mainText, ask.mainText.contains("from 2.1.316 to 2.1.320, using the native installer"))
        assertTrue(ask.mainText, ask.mainText.contains(context.resources.getQuantityString(R.plurals.av_confirm_running, 1, 1)))
        assertTrue(ask.mainText, ask.mainText.contains("Sessions already running stay"))
        ask.onYes()
        rule.waitForIdle()
        val sent = hub.calls.last()
        assertTrue(sent, sent.startsWith("POST /api/engines/release/upgrade"))
        assertEquals(setOf("engine", "confirmRun"), JSONObject(sent.substringAfter(' ').substringAfter(' ')).keys().asSequence().toSet())
        assertTrue(spy.toasts.toString(), spy.toasts.contains(str(R.string.av_updating)))
    }

    @Test fun anUpdateNotConfirmedSendsNothing() {
        hub.update = AgentUpdateNotice("2.1.320", canUpdate = true)
        hub.version = versionView()
        list()
        click(BackendWords.updateTo("2.1.320"))
        spy.confirms.single()
        assertFalse(hub.calls.any { it.startsWith("POST /api/engines/release") })
    }

    @Test fun whenTheFreshLookCantUpdateFromHereTheVersionSectionSaysWhy() {
        hub.update = AgentUpdateNotice("2.1.320", canUpdate = true)
        hub.version = versionView(canUpdate = false)
        list()
        click(BackendWords.updateTo("2.1.320"))
        assertTrue(spy.confirms.isEmpty())
        assertEquals(listOf("claude"), agents)
    }

    @Test fun whileItUpdatesTheServerSaysSoAndThereIsNoButton() {
        hub.update = AgentUpdateNotice("2.1.320", canUpdate = true, updating = true)
        list()
        rule.onNodeWithText(BackendWords.updatingTo("2.1.320")).assertExists()
        rule.onNodeWithText(BackendWords.updateTo("2.1.320")).assertDoesNotExist()
        hub.update = null
        rule.waitForIdle()
        rule.onNodeWithText(BackendWords.versionAvailable("2.1.320")).assertDoesNotExist()
    }

    @Test fun withoutClaudeCodeThereAreNoProvidersToAdd() {
        val noClaude = object : Station by hub {
            override val claude: ClaudeFacts get() = ClaudeFacts(present = false, release = null)
        }
        rule.setContent { Harness(spy) { ProvidersScreen(noClaude, onBack = {}, onEdit = { id, kind -> edits += "$id/$kind" }) } }
        rule.waitForIdle()
        rule.onNodeWithText(BackendWords.withoutClaudeCode(hub.computer.name)).assertExists()
        rule.onNodeWithText(BackendWords.connectOpenRouter).assertDoesNotExist()
        rule.onNodeWithText("Gateway").assertDoesNotExist()
    }

    @Config(qualifiers = "+h1400dp")
    @Test fun aNewCustomProviderIsTestedThenSavedWithTheServersVerdict() {
        hub.checkAnswer = Result.success(BackendTrial("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, 1L))
        editor(null, "self_hosted")
        // Nothing typed: Save says what's missing and asks nothing.
        click(BackendWords.save)
        rule.onNodeWithText(BackendWords.nameMissing).assertExists()
        assertTrue(hub.calls.isEmpty())
        field(BackendWords.nameLabel).performTextReplacement("Local gateway")
        field(BackendWords.addressLabel).performTextReplacement("https://gw.example.com")
        field(BackendWords.keyLabel).performTextReplacement("gw-key-0123")
        rule.waitForIdle()
        click(BackendWords.testKey)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("checkNewProvider(self_hosted, https://gw.example.com, gw-key-0123, null)"), hub.calls)
        rule.onNodeWithText("Key works. 2 models.").assertExists()
        // The key typed never shows.
        rule.onNode(hasText("gw-key", substring = true)).assertDoesNotExist()
        // No cursor in the picture: it blinks.
        rule.runOnIdle { focus!!.clearFocus() }
        rule.snap("provider_edit_checked")
        val made = gateway.copy(ref = "prov-new", name = "Local gateway", standing = null)
        hub.saveAnswer = Result.success(BackendStored(made, BackendTrial("fine", "Key works. 2 models.", null, null, 1L), secretCleared = false))
        click(BackendWords.save)
        rule.waitUntil(3_000) { back == 1 }
        assertEquals("saveProvider(null)", hub.calls.last())
        assertEquals(BackendForm("Local gateway", "self_hosted", "https://gw.example.com", "gw-key-0123", BackendLlms("", "", "", "")), hub.saved)
        assertEquals(listOf(BackendWords.doneNote("Key works. 2 models.")), spy.toasts)
    }

    @Test fun aRefusalGoesUnderItsFieldAndTheEditorStays() {
        hub.saveAnswer = Result.failure(BackendRejected("insecure_url", "The key would travel unencrypted. Use the https:// address."))
        editor("prov-gateway", "self_hosted")
        // The saved key is never shown; the field keeps it unless a new one is typed.
        field(BackendWords.keyLabel).assertExists()
        rule.onNode(hasText("gw-key", substring = true)).assertDoesNotExist()
        field(BackendWords.addressLabel).performTextReplacement("http://gateway.example.com")
        click(BackendWords.save)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        assertEquals(listOf("saveProvider(prov-gateway)"), hub.calls)
        rule.onNodeWithText("The key would travel unencrypted. Use the https:// address.").assertExists()
        assertEquals(0, back)
        // No new key typed: none sent.
        assertEquals(null, hub.saved?.secretKey)
    }

    @Test fun aKeyLeftBehindByANewHostKeepsTheEditorOpenAndSaysSo() {
        hub.saveAnswer = Result.success(BackendStored(gateway.copy(endpoint = "https://other.example.com", secretStored = false, standing = null), null, secretCleared = true))
        editor("prov-gateway", "self_hosted")
        field(BackendWords.addressLabel).performTextReplacement("https://other.example.com")
        click(BackendWords.save)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.onNodeWithText(BackendWords.removedKey).assertExists()
        assertEquals(0, back)
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun deleteAsksFirstThenGoesBack() {
        editor("prov-gateway", "self_hosted")
        click(BackendWords.deleteProvider)
        rule.onNodeWithText(BackendWords.removeQuestion("Gateway")).assertExists()
        assertTrue(hub.calls.isEmpty())
        click(BackendWords.remove)
        rule.waitUntil(3_000) { back == 1 }
        assertEquals(listOf("deleteProvider(prov-gateway)"), hub.calls)
        assertEquals(listOf(BackendWords.removed), spy.toasts)
        assertTrue(hub.list.none { it.ref == "prov-gateway" })
    }

    @Test fun aDeleteTheServerRefusesSaysWhyAndStays() {
        hub.deleteAnswer = Result.failure(com.prudnikweb.hypernova.data.StationException("That provider isn’t set up on this server."))
        editor("prov-gateway", "self_hosted")
        click(BackendWords.deleteProvider)
        click(BackendWords.remove)
        rule.waitUntil(3_000) { hub.calls.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("That provider isn’t set up on this server.").assertExists()
        assertEquals(0, back)
    }
}
