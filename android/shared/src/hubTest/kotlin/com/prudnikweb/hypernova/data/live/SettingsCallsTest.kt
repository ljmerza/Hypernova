package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.AgentRulesReply
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.RuleChange
import com.prudnikweb.hypernova.data.agentEnv
import com.prudnikweb.hypernova.data.agentRules
import com.prudnikweb.hypernova.data.changeRule
import com.prudnikweb.hypernova.data.undoRule
import com.prudnikweb.hypernova.data.envFlip
import com.prudnikweb.hypernova.data.envRemove
import com.prudnikweb.hypernova.data.envSet
import com.prudnikweb.hypernova.data.envUndo
import com.prudnikweb.hypernova.data.mcpList
import com.prudnikweb.hypernova.data.SessionMcp
import com.prudnikweb.hypernova.data.sessionMcpAct
import com.prudnikweb.hypernova.data.sessionMcpLive
import com.prudnikweb.hypernova.data.sessionMcpTools
import com.prudnikweb.hypernova.data.rawFile
import com.prudnikweb.hypernova.data.rawSave
import com.prudnikweb.hypernova.data.rawUndo
import com.prudnikweb.hypernova.data.plugins
import com.prudnikweb.hypernova.data.marketplaceUpdate
import com.prudnikweb.hypernova.data.pluginInstall
import com.prudnikweb.hypernova.data.pluginUpdate
import com.prudnikweb.hypernova.data.pluginUninstall
import com.prudnikweb.hypernova.data.mcpLive
import com.prudnikweb.hypernova.data.mcpServer
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.DeferredTooOld
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Period
import org.json.JSONArray
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.agentVersion
import com.prudnikweb.hypernova.data.checkAgentVersion
import com.prudnikweb.hypernova.data.updateAgent
import com.prudnikweb.hypernova.data.ShownSetting
import com.prudnikweb.hypernova.data.ApiException
import com.prudnikweb.hypernova.data.Balance
import com.prudnikweb.hypernova.data.ProviderCheck
import com.prudnikweb.hypernova.data.ProviderInput
import com.prudnikweb.hypernova.data.ProviderModels
import com.prudnikweb.hypernova.data.ProviderRefused
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What Settings asks of the daemon through the real hub (docs/PROTOCOL.md, "Providers", "Account",
 * "Statistics"): the providers' routes, the account's check and sign-in, the testing checklist,
 * Forget and Statistics. The daemon answers with the contract's own fixtures (protocol/fixtures),
 * so what's asserted here is what the real daemon sends.
 */
@RunWith(RigRunner::class)
class SettingsCallsTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    /** A contract fixture (protocol/fixtures/[name].json, on the test classpath). */
    private fun fixture(name: String): JSONObject =
        JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    private fun answer(method: String, path: String, name: String, status: Int = 200) = daemon.on(method, path) { json(status, fixture(name)) }

    private fun connect() {
        daemon.snapshot = snapshot()
        rig.connect()
    }

    private fun last(method: String, path: String): FakeDaemon.Req = daemon.calls(method, path).last()

    // ─── The agents' settings (docs/PROTOCOL.md, "Agent settings") ───

    @Test fun agentSettingsAreReadFromTheRouteAndParsedPerAgent() {
        connect()
        answer("GET", "/v1/agents/settings", "rest-agent-settings")
        val r = rig.call { rig.hub.agentSettings() }.getOrThrow()
        assertEquals(1, daemon.count("GET", "/v1/agents/settings"))
        assertEquals("gpt-6.1-sol", r.of(AgentSettingsReply.CODEX).values.first().text)
        assertEquals(listOf("home-assistant"), r.of(AgentSettingsReply.CLAUDE).claude?.mcpServers)
        assertEquals(listOf("home-assistant", "github", "db-tools", "docs"), r.of(AgentSettingsReply.CLAUDE).mcp?.servers?.map { it.name })
    }

    // ─── An agent's MCP servers (docs/PROTOCOL.md, "An agent's MCP servers") ───

    @Test fun anAgentsMcpServersAreReadWithTheirNamesEncoded() {
        connect()
        answer("GET", "/v1/agents/mcp", "rest-mcp-list")
        val l = rig.call { rig.hub.mcpList("claude") }.getOrThrow()
        assertTrue(l.servers.any { it.name == "docs" })
        answer("GET", "/v1/agents/mcp/status", "rest-mcp-status")
        val live = rig.call { rig.hub.mcpLive("claude", "home", fresh = true) }.getOrThrow()
        assertEquals(Mcp.CONNECTED, live.servers.first().status)
        assertTrue(last("GET", "/v1/agents/mcp/status").query!!.contains("fresh=1"))
        answer("GET", "/v1/agents/mcp/server", "rest-mcp-server")
        val page = rig.call { rig.hub.mcpServer("claude", "plugin:a b", "plugin", "f1") }.getOrThrow()
        assertEquals("docs", page.name)
        val q = last("GET", "/v1/agents/mcp/server").query!!
        assertTrue(q, q.contains("name=plugin%3Aa%20b") || q.contains("name=plugin%3Aa+b"))
    }

    // ─── One session's own connections (docs/PROTOCOL.md, "A session's MCP connections") ───

    @Test fun aSessionsOwnConnectionsAreAskedForActedOnAndReadBack() {
        connect()
        answer("GET", "/v1/sessions/s1/mcp/live", "rest-session-mcp-live")
        val live = rig.call { rig.hub.sessionMcpLive("s1") }.getOrThrow()
        assertEquals(SessionMcp.TERMINAL, live.kind)
        assertFalse(last("GET", "/v1/sessions/s1/mcp/live").query.orEmpty().contains("fresh"))
        rig.call { rig.hub.sessionMcpLive("s1", fresh = true) }.getOrThrow()
        assertTrue(last("GET", "/v1/sessions/s1/mcp/live").query!!.contains("fresh=1"))
        answer("POST", "/v1/sessions/s1/mcp/live", "rest-session-mcp-acted")
        val a = rig.call { rig.hub.sessionMcpAct("s1", SessionMcp.RECONNECT, "two words") }.getOrThrow()
        assertEquals(SessionMcp.DONE, a.outcome)
        val sent = JSONObject(last("POST", "/v1/sessions/s1/mcp/live").body)
        assertEquals("reconnect", sent.getString("action"))
        assertEquals("two words", sent.getString("name"))
        answer("GET", "/v1/sessions/s1/mcp/live/tools", "rest-session-mcp-tools")
        assertEquals("tool_00", rig.call { rig.hub.sessionMcpTools("s1", "two words") }.getOrThrow().first().name)
        val q = last("GET", "/v1/sessions/s1/mcp/live/tools").query!!
        assertTrue(q, q.contains("name=two%20words") || q.contains("name=two+words"))
    }

    @Test fun aSessionsOwnConnectionsOnAnOlderServerSayItNeedsUpdatingAndARefusalKeepsItsWords() {
        connect()
        daemon.on("GET", "/v1/sessions/old/mcp/live") { refusal(404, "not_found", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.sessionMcpLive("old") }.exceptionOrNull() is AgentSettingsTooOld)
        answer("POST", "/v1/sessions/s1/mcp/live", "rest-session-mcp-refused", status = 409)
        val e = rig.call { rig.hub.sessionMcpAct("s1", SessionMcp.RECONNECT, "many") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("waiting", (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("showing something"))
    }

    // ─── Updating an agent (docs/PROTOCOL.md, "Updating an agent") ───

    @Test fun anAgentsVersionIsReadAndAnUpdateSendsOnlyTheAgentAndTheClaim() {
        connect()
        answer("GET", "/v1/agents/version", "rest-agent-version")
        val seen = rig.call { rig.hub.agentVersion("claude") }.getOrThrow()
        assertEquals("2.1.316", seen.version)
        assertTrue(last("GET", "/v1/agents/version").query.contains("agent=claude"))
        answer("POST", "/v1/agents/version/check", "rest-agent-version-checked")
        assertTrue(rig.call { rig.hub.checkAgentVersion("claude") }.getOrThrow().canUpdate)
        // A check needs no confirm, and doesn't claim one.
        assertFalse(last("POST", "/v1/agents/version/check").json.has("confirmRun"))
        answer("POST", "/v1/agents/version/update", "rest-agent-version-updated")
        assertEquals("2.1.320", rig.call { rig.hub.updateAgent("claude") }.getOrThrow().job?.to)
        val sent = last("POST", "/v1/agents/version/update").json
        assertEquals(setOf("agent", "confirmRun"), sent.keys().asSequence().toSet())
        assertEquals("claude", sent.getString("agent"))
        assertEquals(true, sent.getBoolean("confirmRun"))
    }

    @Test fun anUpdateRefusedKeepsItsWordsAndAnOlderServerSaysSo() {
        connect()
        answer("POST", "/v1/agents/version/update", "rest-agent-version-refused", status = 403)
        val refused = rig.call { rig.hub.updateAgent("codex") }.exceptionOrNull()
        assertTrue(refused is AgentSettingRefused)
        assertEquals("confirm_run", (refused as AgentSettingRefused).code)
        assertTrue(refused.message!!, refused.message!!.contains("Confirm it first"))
        // A server from before this has no such route.
        assertTrue(rig.call { rig.hub.agentVersion("codex") }.exceptionOrNull() is AgentSettingsTooOld)
        assertTrue(rig.call { rig.hub.checkAgentVersion("codex") }.exceptionOrNull() is AgentSettingsTooOld)
    }

    @Test fun aRefusedMcpCallKeepsItsWordsAndAnOlderServerSaysSo() {
        connect()
        answer("GET", "/v1/agents/mcp/server", "rest-mcp-no-server", status = 404)
        val gone = rig.call { rig.hub.mcpServer("claude", "nope", "user", null) }.exceptionOrNull()
        assertTrue(gone is AgentSettingRefused)
        daemon.on("GET", "/v1/agents/mcp") { refusal(404, "not_found", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.mcpList("claude") }.exceptionOrNull() is AgentSettingsTooOld)
    }

    @Test fun aPluginsCallsGoToTheirRoutesAndAnInstallSaysItsClaim() {
        connect()
        answer("GET", "/v1/agents/plugins", "rest-plugins")
        assertEquals("hello@testmp", rig.call { rig.hub.plugins("claude", "f1") }.getOrThrow().plugins.single().id)
        assertTrue(last("GET", "/v1/agents/plugins").query.contains("folder=f1"))
        answer("POST", "/v1/agents/plugins/install", "rest-plugin-installed")
        rig.call { rig.hub.pluginInstall("claude", "hello@testmp", "user", null) }.getOrThrow()
        val b = JSONObject(last("POST", "/v1/agents/plugins/install").body)
        assertEquals(true, b.getBoolean("confirmRun"))
        assertEquals("user", b.getString("scope"))
        answer("POST", "/v1/agents/plugins/uninstall", "rest-plugin-installed")
        rig.call { rig.hub.pluginUninstall("claude", "hello@testmp", "user", null) }.getOrThrow()
        assertFalse(JSONObject(last("POST", "/v1/agents/plugins/uninstall").body).has("confirmRun"))
        answer("POST", "/v1/agents/plugins/update", "rest-plugin-installed")
        rig.call { rig.hub.pluginUpdate("claude", "hello@testmp", "user", null) }.getOrThrow()
        assertEquals(true, JSONObject(last("POST", "/v1/agents/plugins/update").body).getBoolean("confirmRun"))
        answer("POST", "/v1/agents/plugins/marketplaces/update", "rest-plugin-installed")
        rig.call { rig.hub.marketplaceUpdate("claude", "testmp", null) }.getOrThrow()
        assertFalse(JSONObject(last("POST", "/v1/agents/plugins/marketplaces/update").body).has("confirmRun"))
        rig.call { rig.hub.marketplaceUpdate("codex", "testmp", null) }.getOrThrow()
        assertEquals(true, JSONObject(last("POST", "/v1/agents/plugins/marketplaces/update").body).getBoolean("confirmRun"))
    }

    @Test fun anOldCodexComesBackAsARefusalInItsOwnWords() {
        connect()
        answer("GET", "/v1/agents/mcp", "rest-codex-too-old", 409)
        val e = rig.call { rig.hub.mcpList("codex") }.exceptionOrNull() as AgentSettingRefused
        assertEquals("codex_too_old", e.code)
        assertTrue(e.message!!, e.message!!.contains("0.39.0") && e.message!!.contains("0.163.0"))
    }

    @Test fun anAgentsEnvironmentGoesToItsRoutesAndAskingForTheCheckIsARefusalWithItsWords() {
        connect()
        answer("GET", "/v1/agents/env", "rest-env")
        val r = rig.call { rig.hub.agentEnv("claude", "f1") }.getOrThrow()
        assertTrue(r.vars.single { it.name == "SECRET" }.masked)
        assertTrue(last("GET", "/v1/agents/env").query.contains("folder=f1"))
        answer("POST", "/v1/agents/env", "rest-env-confirm", status = 403)
        val e = rig.call { rig.hub.envSet("claude", "user", null, "LD_PRELOAD", "/tmp/x.so", "h") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("confirm_run", (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("LD_PRELOAD"))
        val sent = JSONObject(last("POST", "/v1/agents/env").body)
        assertFalse(sent.has("confirmRun"))
        assertEquals("/tmp/x.so", sent.getString("value"))
        answer("POST", "/v1/agents/env", "rest-env-set")
        rig.call { rig.hub.envFlip("claude", "user", null, "A", null, confirmRun = true) }.getOrThrow()
        val flip = JSONObject(last("POST", "/v1/agents/env").body)
        assertTrue(flip.getBoolean("flip"))
        assertTrue(flip.getBoolean("confirmRun"))
        assertTrue(flip.isNull("expected"))
        answer("POST", "/v1/agents/env/remove", "rest-env-undone")
        rig.call { rig.hub.envRemove("claude", "local", "f1", "A", "h") }.getOrThrow()
        assertEquals("f1", JSONObject(last("POST", "/v1/agents/env/remove").body).getString("folder"))
        answer("POST", "/v1/agents/env/undo", "rest-env-undone")
        rig.call { rig.hub.envUndo("claude") }.getOrThrow()
        assertEquals(1, daemon.count("POST", "/v1/agents/env/undo"))
    }

    @Test fun aRuleChangeGoesToTheSettingsRouteAndSaysWhatTheServerSaid() {
        connect()
        answer("GET", "/v1/agents/rules", "rest-rules")
        val r = rig.call { rig.hub.agentRules("claude") }.getOrThrow()
        assertEquals("file-hash", r.hash)
        assertTrue(last("GET", "/v1/agents/rules").query.contains("agent=claude"))
        answer("PUT", "/v1/agents/settings", "rest-rules-changed")
        val done = rig.call { rig.hub.changeRule("claude", RuleChange.Move("allow", 2, "deny"), "h") }.getOrThrow()
        assertTrue(done.changed)
        val sent = JSONObject(last("PUT", "/v1/agents/settings").body)
        assertEquals("h", sent.getString("expected"))
        assertEquals("move", sent.getJSONObject("rule").getString("op"))
        assertFalse(sent.has("confirmed"))
        assertFalse(sent.has("key"))
        rig.call { rig.hub.changeRule("claude", RuleChange.Add("allow", "Bash"), null, confirmed = true, asTyped = true) }.getOrThrow()
        val again = JSONObject(last("PUT", "/v1/agents/settings").body)
        assertTrue(again.isNull("expected"))
        assertTrue(again.getBoolean("confirmed"))
        assertTrue(again.getBoolean("asTyped"))
        daemon.on("PUT", "/v1/agents/settings") { refusal(403, "confirm_needed", "It lets more through.") }
        val e = rig.call { rig.hub.changeRule("claude", RuleChange.Add("allow", "Bash"), "h") }.exceptionOrNull() as AgentSettingRefused
        assertEquals(AgentRulesReply.CONFIRM_NEEDED, e.code)
        assertEquals("It lets more through.", e.message)
        answer("POST", "/v1/agents/settings/undo", "rest-rules-undone")
        rig.call { rig.hub.undoRule("claude", "h", confirmed = true) }.getOrThrow()
        assertTrue(JSONObject(last("POST", "/v1/agents/settings/undo").body).getBoolean("confirmed"))
    }

    @Test fun anOlderServerHasNoRulesRouteAndSaysItNeedsUpdating() {
        connect()
        daemon.on("GET", "/v1/agents/rules") { refusal(404, "not_found", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.agentRules("claude") }.exceptionOrNull() is AgentSettingsTooOld)
    }

    @Test fun aRawFileGoesToItsRouteWithItsHashAndAFolderOnlyWhereItCounts() {
        connect()
        answer("GET", "/v1/agents/raw", "rest-raw")
        val f = rig.call { rig.hub.rawFile("claude", "local", "f1") }.getOrThrow()
        assertTrue(f.text!!.contains(f.placeholder))
        val q = last("GET", "/v1/agents/raw").query
        assertTrue(q, q.contains("scope=local") && q.contains("folder=f1"))
        answer("POST", "/v1/agents/raw", "rest-raw-saved")
        rig.call { rig.hub.rawSave("claude", "user", null, "{}", "h") }.getOrThrow()
        val sent = JSONObject(last("POST", "/v1/agents/raw").body)
        assertEquals("{}", sent.getString("text"))
        assertEquals("h", sent.getString("expected"))
        assertFalse(sent.has("folder"))
        assertFalse(sent.has("confirmRun"))
        rig.call { rig.hub.rawSave("claude", "user", null, "{}", null, confirmRun = true) }.getOrThrow()
        val again = JSONObject(last("POST", "/v1/agents/raw").body)
        assertTrue(again.isNull("expected"))
        assertTrue(again.getBoolean("confirmRun"))
        answer("POST", "/v1/agents/raw", "rest-raw-stale", status = 409)
        val e = rig.call { rig.hub.rawSave("claude", "user", null, "{}", "old") }.exceptionOrNull()
        assertEquals(AgentSettingRefused.FILE_CHANGED, (e as AgentSettingRefused).code)
        answer("POST", "/v1/agents/raw/undo", "rest-raw-undone")
        rig.call { rig.hub.rawUndo("claude") }.getOrThrow()
    }

    // ─── A session's MCP servers (docs/PROTOCOL.md, "A session's MCP servers") ───

    @Test fun aSessionsMcpServersAreReadFromTheRoute() {
        connect()
        answer("GET", "/v1/sessions/sess-plan/mcp", "rest-session-mcp")
        val r = rig.call { rig.hub.sessionMcp("sess-plan") }.getOrThrow()
        assertEquals(1, daemon.count("GET", "/v1/sessions/sess-plan/mcp"))
        assertEquals(listOf("db-tools", "docs"), r.servers.map { it.name })
        assertEquals(2, r.forAllProjects)
    }

    @Test fun aSessionsMcpServersOnAnOlderServerSayItNeedsUpdatingButAGoneSessionDoesnt() {
        connect()
        daemon.on("GET", "/v1/sessions/old/mcp") { json(404, JSONObject("""{"error":{"code":"not_found","message":"Unknown endpoint."}}""")) }
        assertTrue(rig.call { rig.hub.sessionMcp("old") }.exceptionOrNull() is com.prudnikweb.hypernova.data.SessionMcpTooOld)
        daemon.on("GET", "/v1/sessions/gone/mcp") { json(404, JSONObject("""{"error":{"code":"no_session","message":"That session no longer exists."}}""")) }
        val gone = rig.call { rig.hub.sessionMcp("gone") }.exceptionOrNull()
        assertFalse(gone is com.prudnikweb.hypernova.data.SessionMcpTooOld)
        assertEquals("That session no longer exists.", gone?.message)
    }

    @Test fun aFilesTroubleIsThatAgentsStateAndAnUnknownOneReadsAsUnreadable() {
        connect()
        daemon.on("GET", "/v1/agents/settings") {
            json(200, JSONObject("""{"scope":"user","claude":{"state":"malformed","values":[],"summary":null},"codex":{"state":"missing","values":[],"summary":null}}"""))
        }
        val r = rig.call { rig.hub.agentSettings() }.getOrThrow()
        assertEquals(AgentSettingsFile.MALFORMED, r.claude.state)
        assertEquals(AgentSettingsFile.MISSING, r.codex.state)
        assertNull(r.claude.claude)
        assertEquals(emptyList<ShownSetting>(), r.codex.values)
    }

    @Test fun anOlderServerWithoutTheRouteSaysItNeedsUpdating() {
        connect()
        daemon.on("GET", "/v1/agents/settings") { refusal(404, "not_found", "Unknown endpoint.") }
        val e = rig.call { rig.hub.agentSettings() }.exceptionOrNull()
        assertTrue(e is AgentSettingsTooOld)
        assertEquals(rig.res.getString(Str.as_too_old), e?.message)
    }

    @Test fun anotherFailureOfTheSettingsRouteIsNotCalledOld() {
        connect()
        daemon.on("GET", "/v1/agents/settings") { refusal(500, "internal", "Something went wrong.") }
        val e = rig.call { rig.hub.agentSettings() }.exceptionOrNull()
        assertNotNull(e)
        assertFalse(e is AgentSettingsTooOld)
    }

    @Test fun aChangeGoesToTheRouteWithItsValueAndHashAndATimeWithNoFileSendsNull() {
        connect()
        answer("PUT", "/v1/agents/settings", "rest-agent-settings-put")
        val r = rig.call { rig.hub.changeAgentSetting("claude", "permissions.defaultMode", "plan", "hash-1") }.getOrThrow()
        assertTrue(r.changed)
        val sent = JSONObject(last("PUT", "/v1/agents/settings").body)
        assertEquals("claude", sent.getString("agent"))
        assertEquals("permissions.defaultMode", sent.getString("key"))
        assertEquals("plan", sent.getString("value"))
        assertEquals("hash-1", sent.getString("expected"))

        rig.call { rig.hub.changeAgentSetting("claude", "showThinkingSummaries", false, null) }.getOrThrow()
        val second = JSONObject(last("PUT", "/v1/agents/settings").body)
        assertEquals(false, second.get("value"))
        assertTrue(second.isNull("expected"))
    }

    @Test fun aModelsEffortGoesToTheSameRouteAndTakingItOutSendsNull() {
        connect()
        answer("PUT", "/v1/agents/settings", "rest-agent-settings-put")
        val key = "modelSettings.claude-opus-5-5.effortLevel"
        rig.call { rig.hub.changeAgentSetting("claude", key, "low", "h") }.getOrThrow()
        assertEquals("low", JSONObject(last("PUT", "/v1/agents/settings").body).getString("value"))
        rig.call { rig.hub.changeAgentSetting("claude", key, com.prudnikweb.hypernova.data.SettingChoice(null, null, false, null).wire, "h") }.getOrThrow()
        assertTrue(JSONObject(last("PUT", "/v1/agents/settings").body).isNull("value"))
    }

    @Test fun aRefusalKeepsTheServersWordsAndItsCode() {
        connect()
        answer("PUT", "/v1/agents/settings", "rest-agent-settings-file-changed", status = 409)
        val e = rig.call { rig.hub.changeAgentSetting("claude", "autoUpdatesChannel", "stable", "old") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals(AgentSettingRefused.FILE_CHANGED, (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("changed on the server"))
    }

    @Test fun aChangeOnAnOlderServerSaysItNeedsUpdating() {
        connect()
        daemon.on("PUT", "/v1/agents/settings") { refusal(404, "not_found", "Unknown endpoint.") }
        val e = rig.call { rig.hub.changeAgentSetting("claude", "autoUpdatesChannel", "stable", "h") }.exceptionOrNull()
        assertTrue(e is AgentSettingsTooOld)
        assertEquals(rig.res.getString(Str.as_edit_too_old), e?.message)
    }

    @Test fun undoGoesToItsRouteAndARefusalIsTheServersWords() {
        connect()
        answer("POST", "/v1/agents/settings/undo", "rest-agent-settings-undo")
        rig.call { rig.hub.undoAgentSetting("codex", "hash-2") }.getOrThrow()
        val sent = JSONObject(last("POST", "/v1/agents/settings/undo").body)
        assertEquals("codex", sent.getString("agent"))
        assertEquals("hash-2", sent.getString("expected"))

        answer("POST", "/v1/agents/settings/undo", "rest-agent-settings-undo-nothing", status = 409)
        val e = rig.call { rig.hub.undoAgentSetting("codex", "hash-2") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("nothing_to_undo", (e as AgentSettingRefused).code)
    }

    @Test fun anotherPhonesChangeIsACueToReadAgain() {
        connect()
        val before = rig.hub.agentSettingsVersion
        rig.push(fixture("ws-agent-settings")) { rig.hub.agentSettingsVersion == before + 1 }
    }

    private val gateway = ProviderInput(
        name = " Gateway ", kind = "custom", baseUrl = " https://gateway.example.com/v1 ", apiKey = " gw-key-0123 ",
        models = ProviderModels(default = "gateway-large", haiku = "gateway-small"),
    )

    // ─── Providers ───

    @Test fun aNewProviderIsPostedAndKeptWithTheCheckItsKeyGot() {
        connect()
        answer("POST", "/v1/providers", "rest-provider-save")
        val saved = rig.call { rig.hub.saveProvider(null, gateway) }.getOrThrow()
        // What went: trimmed, the models by slot; never an id.
        val b = last("POST", "/v1/providers").json
        assertEquals("Gateway", b.getString("name"))
        assertEquals("custom", b.getString("kind"))
        assertEquals("https://gateway.example.com/v1", b.getString("baseUrl"))
        assertEquals("gw-key-0123", b.getString("apiKey"))
        assertEquals(JSONObject().put("default", "gateway-large").put("haiku", "gateway-small").toString(), b.getJSONObject("models").toString())
        assertFalse(b.has("id"))
        // What came back: the provider (in the hub's list at once), its check, the key kept.
        assertEquals("prov-gateway", saved.provider.id)
        assertEquals(ProviderCheck("ok", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, 1_800_000_000_000L), saved.check)
        assertFalse(saved.keyDropped)
        assertEquals(listOf("prov-gateway"), rig.hub.providers.filter { !it.builtIn }.map { it.id })
    }

    @Test fun anEditIsAPutToItsIdAndSaysWhenTheKeyStayedBehind() {
        connect()
        answer("PUT", "/v1/providers/prov-gateway", "rest-provider-edit")
        val saved = rig.call { rig.hub.saveProvider("prov-gateway", gateway.copy(baseUrl = "https://other.example.com", apiKey = null)) }.getOrThrow()
        val b = last("PUT", "/v1/providers/prov-gateway").json
        // No new key typed: none sent (the saved one stays, or is dropped by the server on a new host).
        assertFalse(b.has("apiKey"))
        assertEquals("https://other.example.com", b.getString("baseUrl"))
        assertTrue(saved.keyDropped)
        assertFalse(saved.provider.hasKey)
        assertEquals(0, daemon.count("POST", "/v1/providers"))
    }

    @Test fun aRefusedProviderKeepsTheServersCodeForItsField() {
        connect()
        answer("POST", "/v1/providers", "rest-provider-refused", status = 400)
        val e = rig.call { rig.hub.saveProvider(null, gateway.copy(baseUrl = "http://gateway.example.com")) }.exceptionOrNull()
        assertTrue("a ProviderRefused, not $e", e is ProviderRefused)
        assertEquals("insecure_url", (e as ProviderRefused).code)
        assertEquals("The key would travel unencrypted. Use the https:// address.", e.message)
        assertTrue(rig.hub.providers.none { it.id == "prov-gateway" })
    }

    @Test fun checkWithoutSavingSendsWhatWasTypedAndReadsTheVerdict() {
        connect()
        answer("POST", "/v1/providers/check", "rest-provider-check")
        val c = rig.call { rig.hub.checkNewProvider("custom", " https://gateway.example.com ", "  ", "prov-gateway") }.getOrThrow()
        val b = last("POST", "/v1/providers/check").json
        assertEquals("custom", b.getString("kind"))
        assertEquals("https://gateway.example.com", b.getString("baseUrl"))
        // A blank key isn't sent: the server uses the saved one, at its own host only.
        assertFalse(b.has("apiKey"))
        assertEquals("prov-gateway", b.getString("id"))
        assertTrue(c.ok)
        assertEquals(listOf("gateway-large", "gateway-small"), c.models)
        // Refused: its code goes under the field.
        daemon.on("POST", "/v1/providers/check") { refusal(400, "missing_url", "A custom provider needs a base URL.") }
        val e = rig.call { rig.hub.checkNewProvider("custom", null, "k", null) }.exceptionOrNull() as ProviderRefused
        assertEquals("missing_url", e.code)
        assertFalse(last("POST", "/v1/providers/check").json.has("baseUrl"))
    }

    @Test fun aBalanceReadNowReplacesTheProviderInTheList() {
        daemon.snapshot = snapshot { put("providers", org.json.JSONArray().put(fixture("rest-providers").getJSONArray("providers").getJSONObject(1).put("balance", JSONObject.NULL))) }
        rig.connect()
        assertNull(rig.hub.providers.single { it.id == "prov-openrouter" }.balance)
        answer("POST", "/v1/providers/prov-openrouter/check", "rest-provider-balance")
        val p = rig.call { rig.hub.checkProvider("prov-openrouter") }.getOrThrow()
        assertEquals(Balance(4.2, 0.31, 37, 50, 1_800_000_000_000L, null), p.balance)
        assertEquals(p.balance, rig.hub.providers.single { it.id == "prov-openrouter" }.balance)
        assertEquals(1, rig.hub.providers.count { it.id == "prov-openrouter" })
    }

    @Test fun deleteTakesItOffTheListAndAFailureSaysTheServersWords() {
        daemon.snapshot = snapshot { put("providers", fixture("rest-providers").getJSONArray("providers")) }
        rig.connect()
        assertTrue(rig.hub.providers.any { it.id == "prov-gateway" })
        daemon.on("DELETE", "/v1/providers/prov-openrouter") { refusal(404, "no_provider", "That provider isn’t set up on this server.") }
        val e = rig.call { rig.hub.deleteProvider("prov-openrouter") }.exceptionOrNull()!!
        assertEquals("That provider isn’t set up on this server.", e.message)
        assertTrue(rig.hub.providers.any { it.id == "prov-openrouter" })
        answer("DELETE", "/v1/providers/prov-gateway", "rest-provider-delete")
        assertTrue(rig.call { rig.hub.deleteProvider("prov-gateway") }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/v1/providers/prov-gateway"))
        assertTrue(rig.hub.providers.none { it.id == "prov-gateway" })
    }

    // ─── The account ───

    @Test fun aCheckAppliesTheAccountItAnswersWith() {
        connect()
        assertTrue(rig.hub.account.ok)
        answer("POST", "/v1/account/check", "rest-account-check")
        assertTrue(rig.call { rig.hub.checkAccount() }.isSuccess)
        assertEquals(1, daemon.count("POST", "/v1/account/check"))
        assertEquals(Account.LOGGED_OUT, rig.hub.account.state)
        assertEquals("not_logged_in", rig.hub.account.reason)
    }

    @Test fun signingInOnThePhoneThenItsPageThenTheCodeThenCancel() {
        connect()
        answer("POST", "/v1/account/login", "rest-account-login")
        assertTrue(rig.call { rig.hub.signIn(onMac = false) }.isSuccess)
        assertEquals("phone", last("POST", "/v1/account/login").json.getString("where"))
        // Applied from the answer, before the socket's copy.
        assertEquals(Account.Login("starting", null, false, null), rig.hub.account.login)
        // The page to open, from the socket.
        val page = fixture("ws-account-sign-in")
        rig.push(page) { rig.hub.account.login?.state == "waiting_code" }
        assertEquals(page.getJSONObject("account").getJSONObject("login").getString("url"), rig.hub.account.login?.url)
        // The code as copied, trimmed.
        answer("POST", "/v1/account/login/code", "rest-account-login-code")
        assertTrue(rig.call { rig.hub.sendSignInCode("  AuthCode0123#FakeState1x  ") }.isSuccess)
        assertEquals("AuthCode0123#FakeState1x", last("POST", "/v1/account/login/code").json.getString("code"))
        // Cancel: the sign-in is off the phone at once, before the server's account arrives.
        answer("DELETE", "/v1/account/login", "rest-account-login-cancel")
        assertTrue(rig.call { rig.hub.cancelSignIn() }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/v1/account/login"))
        assertNull(rig.hub.account.login)
        assertEquals(Account.LOGGED_OUT, rig.hub.account.state)
    }

    @Test fun signingInSaysWhichAccountAndWhetherItsAgain() {
        connect()
        answer("POST", "/v1/account/login", "rest-account-login")
        assertTrue(rig.call { rig.hub.signIn(onMac = false) }.isSuccess)
        last("POST", "/v1/account/login").json.let {
            assertEquals("subscription", it.getString("method"))
            assertFalse(it.has("again"))
        }
        assertEquals(false, rig.hub.account.login?.console)
        daemon.ok("POST", "/v1/account/login", JSONObject().put("account", fixture("rest-account-login").getJSONObject("account").apply { getJSONObject("login").put("method", "console") }))
        assertTrue(rig.call { rig.hub.signIn(onMac = false, console = true, again = true) }.isSuccess)
        last("POST", "/v1/account/login").json.let {
            assertEquals("console", it.getString("method"))
            assertTrue(it.getBoolean("again"))
        }
        assertEquals(true, rig.hub.account.login?.console)
    }

    @Test fun signingInOnTheServerSaysMac() {
        connect()
        daemon.ok("POST", "/v1/account/login", JSONObject().put("account", fixture("rest-account-login").getJSONObject("account").apply { getJSONObject("login").put("where", "mac") }))
        assertTrue(rig.call { rig.hub.signIn(onMac = true) }.isSuccess)
        assertEquals("mac", last("POST", "/v1/account/login").json.getString("where"))
        assertEquals(true, rig.hub.account.login?.onMac)
    }

    @Test fun signedInMeanwhileLooksAgainRatherThanFail() {
        connect()
        daemon.on("POST", "/v1/account/login") { refusal(409, "not_needed", "Claude Code is already signed in on this server.") }
        daemon.ok("POST", "/v1/account/check", JSONObject().put("account", JSONObject().put("state", "ok").put("plan", "max")))
        assertTrue(rig.call { rig.hub.signIn(onMac = false) }.isSuccess)
        assertEquals(1, daemon.count("POST", "/v1/account/check"))
        assertEquals("max", rig.hub.account.plan)
        assertTrue(rig.hub.account.ok)
    }

    @Test fun aCodeWithNoSignInRunningSaysTheServersWords() {
        connect()
        answer("POST", "/v1/account/login/code", "rest-account-login-code-refused", status = 409)
        val e = rig.call { rig.hub.sendSignInCode("AuthCode#state") }.exceptionOrNull()!!
        assertEquals("No sign-in is running. Start it again.", e.message)
    }

    // ─── The testing checklist, Forget ───

    @Test fun theChecklistIsItsPageOnTheRouteInUse() {
        connect()
        answer("GET", "/v1/qa", "rest-qa")
        // The server names its own loopback address; the phone opens it where it reaches the server.
        assertEquals("${daemon.base}/qa?k=qa-key", rig.call { rig.hub.checklist() }.getOrThrow())
        daemon.on("GET", "/v1/qa") { json(200, JSONObject()) }
        assertTrue(rig.call { rig.hub.checklist() }.isFailure)
    }

    @Test fun forgetAsksTheServerToForgetThisPhone() {
        connect()
        daemon.ok("DELETE", "/v1/devices/me", JSONObject().put("ok", true))
        assertTrue(rig.call { rig.hub.forget() }.isSuccess)
        assertEquals("Bearer tok-z2", last("DELETE", "/v1/devices/me").auth)
    }

    // ─── Statistics (docs/PROTOCOL.md, "Activity") ───

    @Test fun aReportIsAskedForItsPeriodAndHandedOverAsItsJson() {
        connect()
        daemon.ok("GET", "/v2/activity", JSONObject().put("period", "week").put("marker", 7))
        val got = rig.call { rig.hub.activityReport(Period.Week) } as Fetched.Report
        assertEquals(7, JSONObject(got.json).getInt("marker"))
        assertEquals("period=week", last("GET", "/v2/activity").query)
        assertEquals("Bearer tok-z2", last("GET", "/v2/activity").auth)
        rig.call { rig.hub.activityReport(Period.Lifetime) }
        assertEquals("period=lifetime", last("GET", "/v2/activity").query)
    }

    @Test fun aServerWithoutTheReportIsTooOld() {
        connect()
        daemon.on("GET", "/v2/activity") { json(404, JSONObject()) }
        assertEquals(Fetched.TooOld, rig.call { rig.hub.activityReport(Period.Day) })
    }

    @Test fun aReportTheServerRefusesIsFailedInItsWords() {
        connect()
        daemon.on("GET", "/v2/activity") { FakeDaemon.refusal(500, "boom", "It broke.") }
        assertEquals(Fetched.Failed("It broke."), rig.call { rig.hub.activityReport(Period.Month) })
    }

    // ─── Send later (docs/PROTOCOL.md, "Messages: waiting messages") ───

    private fun deferredItem(id: String, sessionId: String) = JSONObject()
        .put("id", id).put("sessionId", sessionId).put("text", "hello").put("status", "waiting")
        .put("when", JSONObject().put("kind", "idle")).put("createdAt", 1).put("updatedAt", 1)

    @Test fun aSessionsSendLaterMessagesAreAskedForByItsId() {
        connect()
        daemon.ok("GET", "/v2/deferred", JSONObject().put("items", JSONArray().put(deferredItem("d1", "s1"))))
        assertEquals("[]", rig.hub.deferredJson("s1"))
        assertTrue(rig.call { rig.hub.loadDeferred("s1") }.isSuccess)
        assertEquals("session=s1", last("GET", "/v2/deferred").query)
        assertEquals("Bearer tok-z2", last("GET", "/v2/deferred").auth)
        assertTrue(rig.hub.deferredJson("s1"), rig.hub.deferredJson("s1").contains("d1"))
    }

    @Test fun aLiveUpdateReplacesWhatsKeptAndASessionItNoLongerNamesHasNone() {
        connect()
        daemon.on("GET", "/v2/deferred") { json(200, JSONObject().put("items", JSONArray().put(deferredItem("d1", "gone")))) }
        rig.call { rig.hub.loadDeferred("gone") }
        assertTrue(rig.hub.deferredJson("gone"), rig.hub.deferredJson("gone").contains("d1"))
        daemon.push(FakeDaemon.msg("deferred") { put("items", JSONArray().put(deferredItem("d2", "s1"))) })
        rig.until("the live list") { rig.hub.deferredJson("s1").contains("d2") }
        assertEquals("[]", rig.hub.deferredJson("gone"))
    }

    @Test fun everythingScheduledIsKeptWholeFromTheFeedAndTheRoute() {
        connect()
        val both = JSONArray().put(deferredItem("d1", "s1")).put(JSONObject().put("id", "d2").put("sessionId", JSONObject.NULL).put("newSession", JSONObject().put("folder", "/p/a").put("agent", "claude")))
        daemon.ok("GET", "/v2/deferred", JSONObject().put("items", both))
        assertTrue(rig.call { rig.hub.loadScheduled() }.isSuccess)
        assertTrue("no session: everything", last("GET", "/v2/deferred").query.isNullOrEmpty())
        assertTrue(rig.hub.scheduledJson(), rig.hub.scheduledJson().contains("d2"))
        daemon.push(FakeDaemon.msg("deferred") { put("items", JSONArray().put(JSONObject().put("id", "d3").put("sessionId", JSONObject.NULL).put("newSession", JSONObject().put("folder", "/p/b").put("agent", "codex")))) })
        rig.until("the feed reaches it") { rig.hub.scheduledJson().contains("d3") }
        assertFalse("the live list is every one there is", rig.hub.scheduledJson().contains("d1"))
        assertEquals("[]", rig.hub.deferredJson("s1"))
    }

    @Test fun aNewSessionLaterPostsTheFormAndBypassSaysItWasConfirmed() {
        connect()
        daemon.ok("POST", "/v2/deferred", JSONObject().put("item", JSONObject()))
        daemon.ok("POST", "/v1/projects", JSONObject().put("project", JSONObject().put("path", "/p/new")))
        val whenJson = """{"kind":"limit"}"""
        assertTrue(rig.call { rig.hub.addDeferredNewSession("/p/a", "codex", "read-only", "Do it.", whenJson, listOf("/a/one.png")) }.isSuccess)
        val body = last("POST", "/v2/deferred").json
        assertEquals("Do it.", body.getString("text"))
        assertEquals("limit", body.getJSONObject("when").getString("kind"))
        assertEquals(listOf("/a/one.png"), List(body.getJSONArray("attachments").length()) { body.getJSONArray("attachments").getString(it) })
        val ns = body.getJSONObject("newSession")
        assertEquals(listOf("/p/a", "codex", "read-only"), listOf(ns.getString("folder"), ns.getString("agent"), ns.getString("permissionMode")))
        assertTrue(ns.isNull("title"))
        assertFalse(body.has("confirmRun"))
        assertFalse(body.has("sessionId"))
        assertTrue(rig.call { rig.hub.addDeferredNewSession("/p/a", "claude", "bypassPermissions", "Do it.", whenJson, confirmRun = true) }.isSuccess)
        assertEquals(true, last("POST", "/v2/deferred").json.getBoolean("confirmRun"))
        assertEquals("/p/new", rig.call { rig.hub.createProject("new") }.getOrThrow())
    }

    @Test fun whatsKeptAndChangedGoesToItsOwnRoute() {
        connect()
        for (route in listOf("POST /v2/deferred", "PUT /v2/deferred/d1", "DELETE /v2/deferred/d1", "POST /v2/deferred/d1/retry", "POST /v2/deferred/d1/send-now")) {
            val (method, path) = route.split(" ")
            daemon.ok(method, path, JSONObject().put("ok", true))
        }
        val whenJson = """{"kind":"at","at":123}"""
        assertTrue(rig.call { rig.hub.addDeferred("s1", "later please", whenJson) }.isSuccess)
        val posted = last("POST", "/v2/deferred").json
        assertEquals("s1", posted.getString("sessionId"))
        assertEquals("later please", posted.getString("text"))
        assertEquals(123L, posted.getJSONObject("when").getLong("at"))
        assertFalse("no files, no list", posted.has("attachments"))

        assertTrue(rig.call { rig.hub.addDeferred("s1", "", whenJson, listOf("/a/one.png", "/a/two.txt")) }.isSuccess)
        val withFiles = last("POST", "/v2/deferred").json
        assertEquals("", withFiles.getString("text"))
        assertEquals(2, withFiles.getJSONArray("attachments").length())
        assertEquals("/a/one.png", withFiles.getJSONArray("attachments").getString(0))

        assertTrue(rig.call { rig.hub.editDeferred("d1", text = "new words") }.isSuccess)
        assertEquals("new words", last("PUT", "/v2/deferred/d1").json.getString("text"))
        assertFalse(last("PUT", "/v2/deferred/d1").json.has("when"))
        assertFalse("words alone leave the files", last("PUT", "/v2/deferred/d1").json.has("attachments"))
        assertTrue(rig.call { rig.hub.editDeferred("d1", attachments = emptyList()) }.isSuccess)
        assertEquals("the files all removed", 0, last("PUT", "/v2/deferred/d1").json.getJSONArray("attachments").length())
        assertFalse(last("PUT", "/v2/deferred/d1").json.has("text"))
        assertTrue(rig.call { rig.hub.editDeferred("d1", whenJson = whenJson) }.isSuccess)
        assertEquals("at", last("PUT", "/v2/deferred/d1").json.getJSONObject("when").getString("kind"))
        assertFalse(last("PUT", "/v2/deferred/d1").json.has("text"))

        assertTrue(rig.call { rig.hub.cancelDeferred("d1") }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/v2/deferred/d1"))
        assertTrue(rig.call { rig.hub.retryDeferred("d1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/v2/deferred/d1/retry"))
        assertTrue(rig.call { rig.hub.sendDeferredNow("d1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/v2/deferred/d1/send-now"))
    }

    @Test fun aServerWithoutSendLaterSaysSoWhenAskedToKeepOne() {
        connect()
        daemon.on("POST", "/v2/deferred") { json(404, JSONObject()) }
        val e = rig.call { rig.hub.addDeferred("s1", "later", """{"kind":"idle"}""") }.exceptionOrNull()
        assertTrue(e is DeferredTooOld)
        assertTrue(e!!.message.orEmpty(), e.message.orEmpty().contains("z2"))
    }

    @Test fun aMessageGoneFromItsOwnRouteIsNotAnOldServer() {
        connect()
        daemon.on("DELETE", "/v2/deferred/d9") { FakeDaemon.refusal(404, "no_such_message", "That message has gone.") }
        val e = rig.call { rig.hub.cancelDeferred("d9") }.exceptionOrNull()
        assertFalse(e is DeferredTooOld)
        assertEquals("That message has gone.", e!!.message)
    }
}
