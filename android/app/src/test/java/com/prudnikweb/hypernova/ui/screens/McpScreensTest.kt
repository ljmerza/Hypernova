package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.settings.McpEditScreen
import com.prudnikweb.hypernova.ui.settings.McpServerScreen
import com.prudnikweb.hypernova.ui.settings.McpServersScreen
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

/** Answers by path, from JSON as the server sends it. Keeps every call. */
internal class ExtHub(private val base: DemoStation = DemoStation()) : Station by base {
    val answers = linkedMapOf<String, Result<JSONObject>>()
    val calls = mutableListOf<Triple<String, String, JSONObject?>>()
    /** Answers before [answers] when it has one: a reply that depends on what was sent. */
    var handler: ((String, String, JSONObject?) -> Result<JSONObject>?)? = null
    override suspend fun agentExt(method: String, path: String, body: JSONObject?, slow: Boolean): Result<JSONObject> {
        calls += Triple(method, path, body)
        handler?.invoke(method, path, body)?.let { return it }
        return answers.entries.firstOrNull { (k, _) -> "$method $path".startsWith(k) }?.value ?: Result.failure(AgentSettingRefused("no_answer", "no answer for $method $path"))
    }
    fun on(prefix: String, json: String) { answers[prefix] = Result.success(JSONObject(json)) }
    fun fails(prefix: String, e: Throwable) { answers[prefix] = Result.failure(e) }
}

internal const val MCP_LIST = """{"engine":"claude","condition":"fine","directories":[{"ref":"home","handle":"~"},{"ref":"f1","handle":"parser"}],"notShown":1,"foldersNotRead":0,"connectors":[
 {"handle":"github","reach":"user","connectVia":"stdio","gist":"npx"},
 {"handle":"odd-one","reach":"config_file","connectVia":"stdio","gist":"uvx"},
 {"handle":"db-tools","reach":"local","directory":"f1","workspace":"parser","connectVia":"stdio","gist":"uvx"},
 {"handle":"docs","reach":"project","directory":"f1","workspace":"parser","connectVia":"http","gist":"docs.example.com","permit":"awaiting"}]}"""
internal const val MCP_LIVE = """{"engine":"claude","directory":"home","connectors":[
 {"handle":"github","standing":"linked","comesFrom":"user","serverName":"github-mcp","release":"2.1.0","functions":[{"handle":"create_issue","destructive":true},{"handle":"list_issues","sideEffectFree":true}]},
 {"handle":"plugin:context7:context7","standing":"needs-auth","comesFrom":"plugin","functions":[],"connectInfo":{"connectVia":"http","link":"https://mcp.example.com/mcp?key=•••","envNames":[],"headerNames":[],"notShown":0}},
 {"handle":"broken","standing":"broke","comesFrom":"user","trouble":"spawn ENOENT","functions":[]}]}"""
internal const val MCP_TOOLS = """{"engine":"claude","handle":"github","serverName":"github-mcp","guidance":"Use it for issues.","moreTools":0,
 "functions":[{"handle":"create_issue","about":"Opens an issue.","annotations":{"heading":"Create issue","destructive":true,"idempotent":false},"inputs":[{"handle":"title","variety":"string","mandatory":true,"about":"What to call it"},{"handle":"labels","variety":"array of string","mandatory":false,"fallback":"[]","choices":["bug","idea"]}],"schema":"{\"type\":\"object\"}"},{"handle":"list_issues","annotations":{"sideEffectFree":true},"inputs":[]}],
 "drafts":[{"handle":"triage","about":"Sorts issues.","arguments":["repo"]}],"resources":[{"handle":"readme","uri":"gh://readme"}]}"""
internal const val MCP_PAGE = """{"engine":"claude","handle":"github","reach":"user","place":"~/.claude.json","connectVia":"stdio","launcher":"npx","arguments":["-y","@acme/mcp","--token","•••"],"envNames":["GITHUB_TOKEN"],"headerNames":[],"notShown":0,"digest":"h1","editable":true}"""

/** Agents & providers › an agent's settings › MCP servers (ui/settings/McpScreens.kt). */
@RunWith(RobolectricTestRunner::class)
class McpScreensTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = ExtHub()
    private val opened = mutableListOf<String>()

    @Before fun setUp() = resetPrefs()

    private fun list() {
        rule.setContent { Harness(spy) { McpServersScreen(hub, "claude", onBack = {}, onOpen = { n, s, f -> opened += "$n $s $f" }) } }
        rule.waitForIdle()
    }

    private fun page(name: String = "github", scope: String = "user", folder: String? = "home") {
        rule.setContent { Harness(spy) { McpServerScreen(hub, "claude", name, scope, folder, onBack = {}) } }
        rule.waitForIdle()
    }

    private fun seen(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()

    @Config(qualifiers = "+h1800dp")
    @Test fun theListGroupsByWhereItsDefinedAndSaysHowEachIsDoing() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        list()
        seen("github")
        seen(str(R.string.mcp_s_connected))
        seen("db-tools")
        seen("docs")
        seen(str(R.string.mcp_s_waiting))
        seen("plugin:context7:context7")
        seen(str(R.string.mcp_s_needs_auth))
        rule.snap("mcp_list")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aTapOpensThatServerWithItsScopeAndFolder() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        list()
        rule.onNodeWithText("docs").performScrollTo().performClick()
        rule.onNodeWithText("plugin:context7:context7").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("docs project f1", "plugin:context7:context7 plugin home"), opened)
    }

    @Test fun theListStandsWithoutItsStatusAndSaysWhy() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.fails("GET /api/engines/tool-servers/health", AgentSettingRefused("agent_kit_absent", "Claude Code’s SDK isn’t installed."))
        list()
        seen("Claude Code’s SDK isn’t installed.")
        seen("github")
        rule.onAllNodes(androidx.compose.ui.test.hasText(str(R.string.mcp_s_unknown), substring = true)).onFirst().performScrollTo().assertExists()
    }

    @Test fun anOlderServerSaysSoWithoutAnOfferToTryAgain() {
        hub.fails("GET /api/engines/tool-servers", AgentSettingsTooOld("This server needs updating."))
        list()
        seen("This server needs updating.")
        rule.onNodeWithText(str(R.string.redo_attempt)).assertDoesNotExist()
    }

    @Test fun aChosenFolderAsksForThatFoldersStatus() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        list()
        rule.onNodeWithText(str(R.string.mcp_folder)).performClick()
        rule.waitForIdle()
        // The sheet's row (the list behind it names the folder too).
        rule.onNode(hasText("parser") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.any { it.second.contains("/health") && it.second.contains("directory=f1") })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aServersPageSaysWhereHowItsStatusAndItsTools() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        page()
        seen(str(R.string.mcp_scope_user_body))
        seen("~/.claude.json")
        seen("npx")
        seen("--token")
        seen("•••")
        seen("GITHUB_TOKEN")
        seen(str(R.string.mcp_values_stay))
        seen("github-mcp 2.1.0")
        seen("create_issue")
        rule.snap("mcp_server")
    }

    @Config(qualifiers = "+h2000dp")
    @Test fun aToolOpensToWhatItsForItsHintsAndItsParameters() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        hub.on("GET /api/engines/tool-servers/tool-list", MCP_TOOLS)
        page()
        seen("Opens an issue.")
        seen("Use it for issues.")
        seen("triage (repo)")
        seen("gh://readme")
        rule.onNodeWithText("create_issue").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onLast().snap("mcp_tool")
        rule.onNodeWithText("Create issue").assertExists()
        rule.onNodeWithText(str(R.string.mcp_h_destructive)).assertExists()
        rule.onNodeWithText("What to call it").assertExists()
        rule.onNodeWithText("string · " + str(R.string.mcp_param_required)).assertExists()
        rule.onNodeWithText(str(R.string.mcp_param_default, "[]")).assertExists()
        rule.onNodeWithText("bug · idea").assertExists()
        rule.onNodeWithText(str(R.string.mcp_schema_show)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("""{"type":"object"}""").assertExists()
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun aServerThatCantBeAskedShowsTheNamesItHasAndSaysWhy() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        hub.on("GET /api/engines/tool-servers/tool-list", """{"engine":"claude","handle":"github","whyNot":"permit","functions":[],"drafts":[],"resources":[]}""")
        page()
        seen("create_issue")
        seen(str(R.string.mcp_why_approval))
    }

    @Test fun aFailedServersPageSaysItsError() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE.replace("\"github\"", "\"broken\""))
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        page("broken")
        seen(str(R.string.mcp_s_failed))
        seen("spawn ENOENT")
    }

    // ─── Adding and managing ───

    private fun form(name: String? = null, scope: String? = null, folder: String? = null, back: () -> Unit = {}) {
        rule.setContent { Harness(spy) { McpEditScreen(hub, "claude", name, scope, folder, onBack = back) } }
        rule.waitForIdle()
    }
    private fun type(label: String, text: String) = rule.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf(label))).performScrollTo().performTextInput(text)
    private fun tap(text: String) { rule.onNodeWithText(text).performScrollTo().performClick(); rule.waitForIdle() }
    private fun sent(method: String, path: String) = hub.calls.last { it.first == method && it.second.startsWith(path) }.third!!

    @Config(qualifiers = "+h1800dp")
    @Test fun addingAStdioServerShowsItsWholeCommandOnAConfirm() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("POST /api/engines/tool-servers", """{"success":true}""")
        var left = false
        form(back = { left = true })
        type(str(R.string.mcp_f_name), "tiny")
        type(str(R.string.mcp_command), "npx")
        type(str(R.string.mcp_args), "-y\n@acme/mcp")
        tap(str(R.string.mcp_pair_add))
        type(str(R.string.mcp_pair_name), "API_TOKEN")
        type(str(R.string.mcp_pair_value), "the-secret")
        rule.onRoot().snap("mcp_add")
        tap(str(R.string.mcp_f_save))
        // Nothing yet: the confirm first, with the exact command.
        assertTrue(hub.calls.none { it.first == "POST" })
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("npx -y @acme/mcp"))
        assertTrue(ask.risky)
        ask.onYes()
        rule.waitForIdle()
        val body = sent("POST", "/api/engines/tool-servers")
        assertEquals(true, body.getBoolean("confirmRun"))
        assertEquals("user", body.getString("reach"))
        assertEquals("the-secret", body.getJSONArray("variables").getJSONObject(0).getString("setTo"))
        assertEquals("@acme/mcp", body.getJSONArray("arguments").getString(1))
        assertTrue(left)
    }

    @Test fun aConfirmNotPressedSendsNothing() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        form()
        type(str(R.string.mcp_f_name), "tiny")
        type(str(R.string.mcp_command), "npx")
        tap(str(R.string.mcp_f_save))
        spy.confirms.single()
        assertTrue(hub.calls.none { it.first == "POST" })
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun anHttpServerNeedsNoConfirmAndAProjectOneNamesItsFolder() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("POST /api/engines/tool-servers", """{"success":true}""")
        form()
        type(str(R.string.mcp_f_name), "web")
        tap(str(R.string.mcp_f_project))
        tap("parser")
        tap("HTTP")
        type(str(R.string.mcp_url), "https://mcp.example.com/mcp")
        tap(str(R.string.mcp_f_save))
        assertEquals(0, spy.confirms.size)
        val body = sent("POST", "/api/engines/tool-servers")
        assertEquals("project", body.getString("reach"))
        assertEquals("f1", body.getString("directory"))
        assertEquals("http", body.getString("connectVia"))
        assertFalse(body.has("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun editingShowsNamesAndMasksAndSendsThemBackAsTheyAreWithoutAConfirm() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("PUT /api/engines/tool-servers", """{"success":true}""")
        form("github", "user", "home")
        seen("GITHUB_TOKEN")
        seen(str(R.string.mcp_value_kept))
        tap(str(R.string.mcp_f_save))
        assertEquals(0, spy.confirms.size)
        val body = sent("PUT", "/api/engines/tool-servers")
        assertEquals("h1", body.getString("expected"))
        val pair = body.getJSONArray("variables").getJSONObject(0)
        assertEquals("GITHUB_TOKEN", pair.getString("handle"))
        assertTrue(pair.getBoolean("retain"))
        assertFalse(pair.has("setTo"))
        assertEquals("•••", body.getJSONArray("arguments").getString(3))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun changingWhatRunsConfirmsAndAFailureStaysOnTheForm() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST)
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.fails("PUT /api/engines/tool-servers", AgentSettingRefused("file_changed", "That server changed on the server."))
        var left = false
        form("github", "user", "home", back = { left = true })
        type(str(R.string.mcp_command), "x")
        tap(str(R.string.mcp_f_save))
        spy.confirms.single().onYes()
        rule.waitForIdle()
        seen("That server changed on the server.")
        assertFalse(left)
    }

    private fun livePage(status: String, extra: String = "") {
        hub.on("GET /api/engines/tool-servers/health", """{"directory":"f1","connectors":[{"handle":"docs","standing":"$status","comesFrom":"project","functions":[]}]}""")
        hub.on("GET /api/engines/tool-servers/tool-list", """{"handle":"docs","whyNot":"permit","functions":[],"drafts":[],"resources":[]}""")
        hub.on("GET /api/engines/tool-servers/one", """{"engine":"claude","handle":"docs","reach":"project","directory":"f1","workspace":"parser","place":"parser/.mcp.json","connectVia":"stdio","launcher":"uvx","arguments":["docs-mcp"],"envNames":[],"headerNames":[],"notShown":0,"digest":"h2","editable":true$extra}""")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun approvingAProjectsServerShowsWhatItRunsOnAConfirm() {
        livePage("queued_up", ""","permit":"awaiting"""")
        hub.on("POST /api/engines/tool-servers/trust", """{"success":true,"permit":"approved"}""")
        page("docs", "project", "f1")
        tap(str(R.string.mcp_approve))
        val ask = spy.confirms.single()
        assertTrue(ask.mainText, ask.mainText.contains("uvx docs-mcp"))
        ask.onYes()
        rule.waitForIdle()
        val b = sent("POST", "/api/engines/tool-servers/trust")
        assertTrue(b.getBoolean("approved"))
        assertTrue(b.getBoolean("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun turningOneDownAsksNothing() {
        livePage("queued_up", ""","permit":"awaiting"""")
        hub.on("POST /api/engines/tool-servers/trust", """{"success":true}""")
        page("docs", "project", "f1")
        tap(str(R.string.mcp_reject))
        assertEquals(0, spy.confirms.size)
        assertFalse(sent("POST", "/api/engines/tool-servers/trust").getBoolean("approved"))
        assertFalse(sent("POST", "/api/engines/tool-servers/trust").has("confirmRun"))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun turningOffTurningOnAndReconnectingNeedNoConfirm() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        hub.on("GET /api/engines/tool-servers/tool-list", MCP_TOOLS)
        hub.on("POST /api/engines/tool-servers/switch-on-off", """{"success":true}""")
        hub.on("POST /api/engines/tool-servers/relink", """{"success":true,"connector":null}""")
        page()
        tap(str(R.string.mcp_reconnect))
        assertEquals("github", sent("POST", "/api/engines/tool-servers/relink").getString("handle"))
        tap(str(R.string.mcp_disable))
        assertFalse(sent("POST", "/api/engines/tool-servers/switch-on-off").getBoolean("isOn"))
        assertEquals("home", sent("POST", "/api/engines/tool-servers/switch-on-off").getString("directory"))
        assertEquals(0, spy.confirms.size)
        assertTrue(spy.toasts.contains(str(R.string.mcp_turned_off)))
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun removingConfirmsThenSendsItsVersionAndARefusalIsSaid() {
        hub.on("GET /api/engines/tool-servers/one", MCP_PAGE)
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        hub.on("GET /api/engines/tool-servers/tool-list", MCP_TOOLS)
        hub.fails("POST /api/engines/tool-servers/drop", AgentSettingRefused("file_changed", "It changed."))
        page()
        tap(str(R.string.mcp_remove))
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertEquals("h1", sent("POST", "/api/engines/tool-servers/drop").getString("expected"))
        seen("It changed.")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun signingInOpensThePageAndThePastedAddressFinishesIt() {
        hub.on("GET /api/engines/tool-servers/one", """{"engine":"claude","handle":"web","reach":"user","place":"~/.claude.json","connectVia":"http","link":"https://x.example/m","envNames":[],"headerNames":[],"notShown":0,"digest":"h3","editable":true}""")
        hub.on("GET /api/engines/tool-servers/health", """{"directory":"home","connectors":[{"handle":"web","standing":"needs-auth","comesFrom":"user","functions":[]}]}""")
        hub.on("GET /api/engines/tool-servers/tool-list", """{"handle":"web","whyNot":"needs_auth","functions":[],"drafts":[],"resources":[]}""")
        hub.on("POST /api/engines/tool-servers/signin/complete", """{"success":true}""")
        hub.on("POST /api/engines/tool-servers/signin", """{"success":true,"finished":false,"signinFlow":"L1","link":"https://auth.example/authorize"}""")
        page("web")
        seen(str(R.string.mcp_why_auth))
        tap(str(R.string.mcp_sign_in))
        rule.onNodeWithText(str(R.string.mcp_login_open)).performClick()
        rule.waitForIdle()
        val opened = org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals("https://auth.example/authorize", opened?.dataString)
        type(str(R.string.mcp_login_address), "http://localhost:1234/callback?code=c")
        rule.onNodeWithText(str(R.string.mcp_login_finish)).performClick()
        rule.waitForIdle()
        val b = sent("POST", "/api/engines/tool-servers/signin/complete")
        assertEquals("L1", b.getString("signinFlow"))
        assertEquals("http://localhost:1234/callback?code=c", b.getString("ip"))
        assertTrue(spy.toasts.contains(str(R.string.mcp_signed_in)))
    }

    @Test fun addIsOfferedAndUndoSaysWhatItDoesAskingForTheCheckWhenItRunsSomething() {
        hub.on("GET /api/engines/tool-servers?", MCP_LIST.replaceFirst("{", """{"undo":{"operation":"drop","handle":"github","reach":"user","directory":null,"needsCheck":true,"launcher":"npx -y @acme/mcp"},"""))
        hub.on("GET /api/engines/tool-servers/health", MCP_LIVE)
        hub.on("POST /api/engines/tool-servers/revert", """{"success":true}""")
        list()
        seen(str(R.string.mcp_add))
        seen(str(R.string.mcp_undo_remove, "github"))
        rule.onNodeWithText(str(R.string.mcp_undo_remove, "github"), substring = true).performClick()
        rule.waitForIdle()
        assertTrue(spy.confirms.single().mainText.contains("npx -y @acme/mcp"))
        spy.confirms.single().onYes()
        rule.waitForIdle()
        assertTrue(sent("POST", "/api/engines/tool-servers/revert").getBoolean("confirmRun"))
    }

    // ─── Codex: one list, one scope ───

    private val codexList = """{"engine":"codex","condition":"fine","directories":[{"ref":"home","handle":"~"}],"notShown":0,"foldersNotRead":0,"scopes":["user"],"undo":null,
      "connectors":[{"handle":"fetch","reach":"user","connectVia":"http","gist":"mcp.example.com","isOn":true}]}"""
    private val codexPage = """{"engine":"codex","handle":"fetch","reach":"user","place":"~/.codex/config.toml","connectVia":"http","link":"https://mcp.example.com/m","envNames":[],"headerNames":["X-Key"],"notShown":0,"bearerEnv":"MY_TOKEN","toolsOff":["wipe"],"startupTimeout":20,"isOn":true,"authStatus":"not_logged_in","digest":"h9","editable":true}"""

    @Test fun anOldCodexIsSaidInPlainWordsWithBothVersions() {
        hub.fails("GET /api/engines/tool-servers?", AgentSettingRefused("codex_outdated", "The Codex on the server is version 0.39.0. This needs 0.163.0 or newer, so update Codex there and try again."))
        rule.setContent { Harness(spy) { McpServersScreen(hub, "codex", onBack = {}, onOpen = { _, _, _ -> }) } }
        rule.waitForIdle()
        seen("version 0.39.0")
        seen("0.163.0 or newer")
        seen(str(R.string.redo_attempt))
    }

    @Test fun codexHasNoFolderToPick() {
        hub.on("GET /api/engines/tool-servers?", codexList)
        hub.on("GET /api/engines/tool-servers/health", """{"directory":"home","connectors":[{"handle":"fetch","standing":"linked","comesFrom":"user","functions":[]}]}""")
        rule.setContent { Harness(spy) { McpServersScreen(hub, "codex", onBack = {}, onOpen = { n, s, f -> opened += "$n $s $f" }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.mcp_folder)).assertDoesNotExist()
        seen("fetch")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexsPageSaysItsBearerVariableAndToolListsAndOffersItsSignIn() {
        hub.on("GET /api/engines/tool-servers/one", codexPage)
        hub.on("GET /api/engines/tool-servers/health", """{"directory":"home","connectors":[{"handle":"fetch","standing":"needs-auth","comesFrom":"user","functions":[]}]}""")
        hub.on("GET /api/engines/tool-servers/tool-list", """{"handle":"fetch","whyNot":"needs_auth","functions":[],"drafts":[],"resources":[]}""")
        rule.setContent { Harness(spy) { McpServerScreen(hub, "codex", "fetch", "user", "home", onBack = {}) } }
        rule.waitForIdle()
        seen("~/.codex/config.toml")
        seen("MY_TOKEN")
        seen("wipe")
        seen("20 s")
        seen(str(R.string.mcp_sign_in))
        seen(str(R.string.mcp_actions_note_codex))
        rule.onRoot().snap("mcp_server_codex")
    }

    @Config(qualifiers = "+h1800dp")
    @Test fun codexsFormHasNoScopeAndNoSseAndSendsItsBearerVariable() {
        hub.on("GET /api/engines/tool-servers?", codexList)
        hub.on("POST /api/engines/tool-servers", """{"success":true}""")
        rule.setContent { Harness(spy) { McpEditScreen(hub, "codex", null, null, null, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.mcp_f_project)).assertDoesNotExist()
        rule.onNodeWithText("SSE").assertDoesNotExist()
        type(str(R.string.mcp_f_name), "web")
        tap("HTTP")
        type(str(R.string.mcp_url), "https://x.example/m")
        type(str(R.string.mcp_bearer), "MY_TOKEN")
        rule.onNodeWithText(str(R.string.mcp_f_oauth)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.mcp_f_client_secret)).assertDoesNotExist()
        tap(str(R.string.mcp_f_save))
        val b = sent("POST", "/api/engines/tool-servers")
        assertEquals("codex", b.getString("engine"))
        assertEquals("user", b.getString("reach"))
        assertEquals("MY_TOKEN", b.getString("bearerEnv"))
        assertFalse(b.has("oauth"))
    }
}
