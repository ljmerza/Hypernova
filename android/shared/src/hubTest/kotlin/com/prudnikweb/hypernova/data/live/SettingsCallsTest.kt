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
import com.prudnikweb.hypernova.data.Identity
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
import com.prudnikweb.hypernova.data.CallerException
import com.prudnikweb.hypernova.data.Credit
import com.prudnikweb.hypernova.data.BackendTrial
import com.prudnikweb.hypernova.data.BackendForm
import com.prudnikweb.hypernova.data.BackendLlms
import com.prudnikweb.hypernova.data.BackendRejected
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
        answer("GET", "/api/engines/preferences", "rest-agent-settings")
        val r = rig.call { rig.hub.agentSettings() }.getOrThrow()
        assertEquals(1, daemon.count("GET", "/api/engines/preferences"))
        assertEquals("gpt-6.1-sol", r.of(AgentSettingsReply.CODEX).values.first().text)
        assertEquals(listOf("home-assistant"), r.of(AgentSettingsReply.CLAUDE).claude?.mcpServers)
        assertEquals(listOf("home-assistant", "github", "db-tools", "docs"), r.of(AgentSettingsReply.CLAUDE).mcp?.servers?.map { it.name })
    }

    // ─── An agent's MCP servers (docs/PROTOCOL.md, "An agent's MCP servers") ───

    @Test fun anAgentsMcpServersAreReadWithTheirNamesEncoded() {
        connect()
        answer("GET", "/api/engines/tool-servers", "rest-mcp-list")
        val l = rig.call { rig.hub.mcpList("claude") }.getOrThrow()
        assertTrue(l.servers.any { it.name == "docs" })
        answer("GET", "/api/engines/tool-servers/health", "rest-mcp-status")
        val live = rig.call { rig.hub.mcpLive("claude", "home", fresh = true) }.getOrThrow()
        assertEquals(Mcp.CONNECTED, live.servers.first().status)
        assertTrue(last("GET", "/api/engines/tool-servers/health").query!!.contains("recheck=1"))
        answer("GET", "/api/engines/tool-servers/one", "rest-mcp-server")
        val page = rig.call { rig.hub.mcpServer("claude", "plugin:a b", "plugin", "f1") }.getOrThrow()
        assertEquals("docs", page.name)
        val q = last("GET", "/api/engines/tool-servers/one").query!!
        assertTrue(q, q.contains("handle=plugin%3Aa%20b") || q.contains("handle=plugin%3Aa+b"))
    }

    // ─── One session's own connections (docs/PROTOCOL.md, "A session's MCP connections") ───

    @Test fun aSessionsOwnConnectionsAreAskedForActedOnAndReadBack() {
        connect()
        answer("GET", "/api/chats/s1/tool-servers/connected", "rest-session-mcp-live")
        val live = rig.call { rig.hub.sessionMcpLive("s1") }.getOrThrow()
        assertEquals(SessionMcp.TERMINAL, live.kind)
        assertFalse(last("GET", "/api/chats/s1/tool-servers/connected").query.orEmpty().contains("recheck"))
        rig.call { rig.hub.sessionMcpLive("s1", fresh = true) }.getOrThrow()
        assertTrue(last("GET", "/api/chats/s1/tool-servers/connected").query!!.contains("recheck=1"))
        answer("POST", "/api/chats/s1/tool-servers/connected", "rest-session-mcp-acted")
        val a = rig.call { rig.hub.sessionMcpAct("s1", SessionMcp.RECONNECT, "two words") }.getOrThrow()
        assertEquals(SessionMcp.DONE, a.outcome)
        val sent = JSONObject(last("POST", "/api/chats/s1/tool-servers/connected").body)
        assertEquals("reconnect", sent.getString("intent"))
        assertEquals("two words", sent.getString("handle"))
        answer("GET", "/api/chats/s1/tool-servers/connected/tool-list", "rest-session-mcp-tools")
        assertEquals("tool_00", rig.call { rig.hub.sessionMcpTools("s1", "two words") }.getOrThrow().first().name)
        val q = last("GET", "/api/chats/s1/tool-servers/connected/tool-list").query!!
        assertTrue(q, q.contains("handle=two%20words") || q.contains("handle=two+words"))
    }

    @Test fun aSessionsOwnConnectionsOnAnOlderServerSayItNeedsUpdatingAndARefusalKeepsItsWords() {
        connect()
        daemon.on("GET", "/api/chats/old/tool-servers/connected") { refusal(404, "nothing_there", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.sessionMcpLive("old") }.exceptionOrNull() is AgentSettingsTooOld)
        answer("POST", "/api/chats/s1/tool-servers/connected", "rest-session-mcp-refused", status = 409)
        val e = rig.call { rig.hub.sessionMcpAct("s1", SessionMcp.RECONNECT, "many") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("dialog_open", (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("showing something"))
    }

    // ─── Updating an agent (docs/PROTOCOL.md, "Updating an agent") ───

    @Test fun anAgentsVersionIsReadAndAnUpdateSendsOnlyTheAgentAndTheClaim() {
        connect()
        answer("GET", "/api/engines/release", "rest-agent-version")
        val seen = rig.call { rig.hub.agentVersion("claude") }.getOrThrow()
        assertEquals("2.1.316", seen.version)
        assertTrue(last("GET", "/api/engines/release").query.contains("engine=claude"))
        answer("POST", "/api/engines/release/look", "rest-agent-version-checked")
        assertTrue(rig.call { rig.hub.checkAgentVersion("claude") }.getOrThrow().canUpdate)
        // A check needs no confirm, and doesn't claim one.
        assertFalse(last("POST", "/api/engines/release/look").json.has("confirmRun"))
        answer("POST", "/api/engines/release/upgrade", "rest-agent-version-updated")
        assertEquals("2.1.320", rig.call { rig.hub.updateAgent("claude") }.getOrThrow().job?.to)
        val sent = last("POST", "/api/engines/release/upgrade").json
        assertEquals(setOf("engine", "confirmRun"), sent.keys().asSequence().toSet())
        assertEquals("claude", sent.getString("engine"))
        assertEquals(true, sent.getBoolean("confirmRun"))
    }

    @Test fun anUpdateRefusedKeepsItsWordsAndAnOlderServerSaysSo() {
        connect()
        answer("POST", "/api/engines/release/upgrade", "rest-agent-version-refused", status = 403)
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
        answer("GET", "/api/engines/tool-servers/one", "rest-mcp-no-server", status = 404)
        val gone = rig.call { rig.hub.mcpServer("claude", "nope", "user", null) }.exceptionOrNull()
        assertTrue(gone is AgentSettingRefused)
        daemon.on("GET", "/api/engines/tool-servers") { refusal(404, "nothing_there", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.mcpList("claude") }.exceptionOrNull() is AgentSettingsTooOld)
    }

    @Test fun aPluginsCallsGoToTheirRoutesAndAnInstallSaysItsClaim() {
        connect()
        answer("GET", "/api/engines/extensions", "rest-plugins")
        // The fixture's second plugin is Claude Code's own, marked shipped.
        assertEquals(listOf("hello@testmp" to false, "cc-plugin-privacy@builtin" to true), rig.call { rig.hub.plugins("claude", "f1") }.getOrThrow().plugins.map { it.id to it.shipped })
        assertTrue(last("GET", "/api/engines/extensions").query.contains("directory=f1"))
        answer("POST", "/api/engines/extensions/add", "rest-plugin-installed")
        rig.call { rig.hub.pluginInstall("claude", "hello@testmp", "user", null) }.getOrThrow()
        val b = JSONObject(last("POST", "/api/engines/extensions/add").body)
        assertEquals(true, b.getBoolean("confirmRun"))
        assertEquals("user", b.getString("reach"))
        answer("POST", "/api/engines/extensions/drop", "rest-plugin-installed")
        rig.call { rig.hub.pluginUninstall("claude", "hello@testmp", "user", null) }.getOrThrow()
        assertFalse(JSONObject(last("POST", "/api/engines/extensions/drop").body).has("confirmRun"))
        answer("POST", "/api/engines/extensions/upgrade", "rest-plugin-installed")
        rig.call { rig.hub.pluginUpdate("claude", "hello@testmp", "user", null) }.getOrThrow()
        assertEquals(true, JSONObject(last("POST", "/api/engines/extensions/upgrade").body).getBoolean("confirmRun"))
        answer("POST", "/api/engines/extensions/stores/refresh", "rest-plugin-installed")
        rig.call { rig.hub.marketplaceUpdate("claude", "testmp", null) }.getOrThrow()
        assertFalse(JSONObject(last("POST", "/api/engines/extensions/stores/refresh").body).has("confirmRun"))
        rig.call { rig.hub.marketplaceUpdate("codex", "testmp", null) }.getOrThrow()
        assertEquals(true, JSONObject(last("POST", "/api/engines/extensions/stores/refresh").body).getBoolean("confirmRun"))
    }

    @Test fun anOldCodexComesBackAsARefusalInItsOwnWords() {
        connect()
        answer("GET", "/api/engines/tool-servers", "rest-codex-too-old", 409)
        val e = rig.call { rig.hub.mcpList("codex") }.exceptionOrNull() as AgentSettingRefused
        assertEquals("codex_outdated", e.code)
        assertTrue(e.message!!, e.message!!.contains("0.39.0") && e.message!!.contains("0.163.0"))
    }

    @Test fun anAgentsEnvironmentGoesToItsRoutesAndAskingForTheCheckIsARefusalWithItsWords() {
        connect()
        answer("GET", "/api/engines/env-vars", "rest-env")
        val r = rig.call { rig.hub.agentEnv("claude", "f1") }.getOrThrow()
        assertTrue(r.vars.single { it.name == "SECRET" }.masked)
        assertTrue(last("GET", "/api/engines/env-vars").query.contains("directory=f1"))
        answer("POST", "/api/engines/env-vars", "rest-env-confirm", status = 403)
        val e = rig.call { rig.hub.envSet("claude", "user", null, "LD_PRELOAD", "/tmp/x.so", "h") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("confirm_run", (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("LD_PRELOAD"))
        val sent = JSONObject(last("POST", "/api/engines/env-vars").body)
        assertFalse(sent.has("confirmRun"))
        assertEquals("/tmp/x.so", sent.getString("setTo"))
        answer("POST", "/api/engines/env-vars", "rest-env-set")
        rig.call { rig.hub.envFlip("claude", "user", null, "A", null, confirmRun = true) }.getOrThrow()
        val flip = JSONObject(last("POST", "/api/engines/env-vars").body)
        assertTrue(flip.getBoolean("flip"))
        assertTrue(flip.getBoolean("confirmRun"))
        assertTrue(flip.isNull("expected"))
        answer("POST", "/api/engines/env-vars/drop", "rest-env-undone")
        rig.call { rig.hub.envRemove("claude", "local", "f1", "A", "h") }.getOrThrow()
        assertEquals("f1", JSONObject(last("POST", "/api/engines/env-vars/drop").body).getString("directory"))
        answer("POST", "/api/engines/env-vars/revert", "rest-env-undone")
        rig.call { rig.hub.envUndo("claude") }.getOrThrow()
        assertEquals(1, daemon.count("POST", "/api/engines/env-vars/revert"))
    }

    @Test fun aRuleChangeGoesToTheSettingsRouteAndSaysWhatTheServerSaid() {
        connect()
        answer("GET", "/api/engines/rule-lists", "rest-rules")
        val r = rig.call { rig.hub.agentRules("claude") }.getOrThrow()
        assertEquals("file-hash", r.hash)
        assertTrue(last("GET", "/api/engines/rule-lists").query.contains("engine=claude"))
        answer("PUT", "/api/engines/preferences", "rest-rules-changed")
        val done = rig.call { rig.hub.changeRule("claude", RuleChange.Move("grant", 2, "refuse"), "h") }.getOrThrow()
        assertTrue(done.changed)
        val sent = JSONObject(last("PUT", "/api/engines/preferences").body)
        assertEquals("h", sent.getString("expected"))
        assertEquals("shift", sent.getJSONObject("policy").getString("operation"))
        assertFalse(sent.has("userSure"))
        assertFalse(sent.has("field"))
        rig.call { rig.hub.changeRule("claude", RuleChange.Add("grant", "Bash"), null, confirmed = true, asTyped = true) }.getOrThrow()
        val again = JSONObject(last("PUT", "/api/engines/preferences").body)
        assertTrue(again.isNull("expected"))
        assertTrue(again.getBoolean("userSure"))
        assertTrue(again.getBoolean("asTyped"))
        daemon.on("PUT", "/api/engines/preferences") { refusal(403, "confirm_needed", "It lets more through.") }
        val e = rig.call { rig.hub.changeRule("claude", RuleChange.Add("grant", "Bash"), "h") }.exceptionOrNull() as AgentSettingRefused
        assertEquals(AgentRulesReply.CONFIRM_NEEDED, e.code)
        assertEquals("It lets more through.", e.message)
        answer("POST", "/api/engines/preferences/revert", "rest-rules-undone")
        rig.call { rig.hub.undoRule("claude", "h", confirmed = true) }.getOrThrow()
        assertTrue(JSONObject(last("POST", "/api/engines/preferences/revert").body).getBoolean("userSure"))
    }

    @Test fun anOlderServerHasNoRulesRouteAndSaysItNeedsUpdating() {
        connect()
        daemon.on("GET", "/api/engines/rule-lists") { refusal(404, "nothing_there", "Unknown endpoint.") }
        assertTrue(rig.call { rig.hub.agentRules("claude") }.exceptionOrNull() is AgentSettingsTooOld)
    }

    @Test fun aRawFileGoesToItsRouteWithItsHashAndAFolderOnlyWhereItCounts() {
        connect()
        answer("GET", "/api/engines/settings-file", "rest-raw")
        val f = rig.call { rig.hub.rawFile("claude", "local", "f1") }.getOrThrow()
        assertTrue(f.text!!.contains(f.placeholder))
        val q = last("GET", "/api/engines/settings-file").query
        assertTrue(q, q.contains("reach=local") && q.contains("directory=f1"))
        answer("POST", "/api/engines/settings-file", "rest-raw-saved")
        rig.call { rig.hub.rawSave("claude", "user", null, "{}", "h") }.getOrThrow()
        val sent = JSONObject(last("POST", "/api/engines/settings-file").body)
        assertEquals("{}", sent.getString("content"))
        assertEquals("h", sent.getString("expected"))
        assertFalse(sent.has("directory"))
        assertFalse(sent.has("confirmRun"))
        rig.call { rig.hub.rawSave("claude", "user", null, "{}", null, confirmRun = true) }.getOrThrow()
        val again = JSONObject(last("POST", "/api/engines/settings-file").body)
        assertTrue(again.isNull("expected"))
        assertTrue(again.getBoolean("confirmRun"))
        answer("POST", "/api/engines/settings-file", "rest-raw-stale", status = 409)
        val e = rig.call { rig.hub.rawSave("claude", "user", null, "{}", "old") }.exceptionOrNull()
        assertEquals(AgentSettingRefused.FILE_CHANGED, (e as AgentSettingRefused).code)
        answer("POST", "/api/engines/settings-file/revert", "rest-raw-undone")
        rig.call { rig.hub.rawUndo("claude") }.getOrThrow()
    }

    // ─── A session's MCP servers (docs/PROTOCOL.md, "A session's MCP servers") ───

    @Test fun aSessionsMcpServersAreReadFromTheRoute() {
        connect()
        answer("GET", "/api/chats/sess-plan/tool-servers", "rest-session-mcp")
        val r = rig.call { rig.hub.sessionMcp("sess-plan") }.getOrThrow()
        assertEquals(1, daemon.count("GET", "/api/chats/sess-plan/tool-servers"))
        assertEquals(listOf("db-tools", "docs"), r.servers.map { it.name })
        assertEquals(2, r.forAllProjects)
    }

    @Test fun aSessionsMcpServersOnAnOlderServerSayItNeedsUpdatingButAGoneSessionDoesnt() {
        connect()
        daemon.on("GET", "/api/chats/old/tool-servers") { json(404, JSONObject("""{"refusal":{"cause":"nothing_there","sentence":"Unknown endpoint."}}""")) }
        assertTrue(rig.call { rig.hub.sessionMcp("old") }.exceptionOrNull() is com.prudnikweb.hypernova.data.SessionMcpTooOld)
        daemon.on("GET", "/api/chats/gone/tool-servers") { json(404, JSONObject("""{"refusal":{"cause":"chat_missing","sentence":"That session no longer exists."}}""")) }
        val gone = rig.call { rig.hub.sessionMcp("gone") }.exceptionOrNull()
        assertFalse(gone is com.prudnikweb.hypernova.data.SessionMcpTooOld)
        assertEquals("That session no longer exists.", gone?.message)
    }

    @Test fun aFilesTroubleIsThatAgentsStateAndAnUnknownOneReadsAsUnreadable() {
        connect()
        daemon.on("GET", "/api/engines/preferences") {
            json(200, JSONObject("""{"reach":"user","claude":{"condition":"malformed","readings":[],"gist":null},"codex":{"condition":"absent","readings":[],"gist":null}}"""))
        }
        val r = rig.call { rig.hub.agentSettings() }.getOrThrow()
        assertEquals(AgentSettingsFile.MALFORMED, r.claude.state)
        assertEquals(AgentSettingsFile.MISSING, r.codex.state)
        assertNull(r.claude.claude)
        assertEquals(emptyList<ShownSetting>(), r.codex.values)
    }

    @Test fun anOlderServerWithoutTheRouteSaysItNeedsUpdating() {
        connect()
        daemon.on("GET", "/api/engines/preferences") { refusal(404, "nothing_there", "Unknown endpoint.") }
        val e = rig.call { rig.hub.agentSettings() }.exceptionOrNull()
        assertTrue(e is AgentSettingsTooOld)
        assertEquals(rig.res.getString(Str.as_too_old), e?.message)
    }

    @Test fun anotherFailureOfTheSettingsRouteIsNotCalledOld() {
        connect()
        daemon.on("GET", "/api/engines/preferences") { refusal(500, "internal", "Something went wrong.") }
        val e = rig.call { rig.hub.agentSettings() }.exceptionOrNull()
        assertNotNull(e)
        assertFalse(e is AgentSettingsTooOld)
    }

    @Test fun aChangeGoesToTheRouteWithItsValueAndHashAndATimeWithNoFileSendsNull() {
        connect()
        answer("PUT", "/api/engines/preferences", "rest-agent-settings-put")
        val r = rig.call { rig.hub.changeAgentSetting("claude", "permissions.defaultMode", "plan", "hash-1") }.getOrThrow()
        assertTrue(r.changed)
        val sent = JSONObject(last("PUT", "/api/engines/preferences").body)
        assertEquals("claude", sent.getString("engine"))
        assertEquals("permissions.defaultMode", sent.getString("field"))
        assertEquals("plan", sent.getString("setTo"))
        assertEquals("hash-1", sent.getString("expected"))

        rig.call { rig.hub.changeAgentSetting("claude", "showThinkingSummaries", false, null) }.getOrThrow()
        val second = JSONObject(last("PUT", "/api/engines/preferences").body)
        assertEquals(false, second.get("setTo"))
        assertTrue(second.isNull("expected"))
    }

    @Test fun aModelsEffortGoesToTheSameRouteAndTakingItOutSendsNull() {
        connect()
        answer("PUT", "/api/engines/preferences", "rest-agent-settings-put")
        val key = "modelSettings.claude-opus-5-5.effortLevel"
        rig.call { rig.hub.changeAgentSetting("claude", key, "low", "h") }.getOrThrow()
        assertEquals("low", JSONObject(last("PUT", "/api/engines/preferences").body).getString("setTo"))
        rig.call { rig.hub.changeAgentSetting("claude", key, com.prudnikweb.hypernova.data.SettingChoice(null, null, false, null).wire, "h") }.getOrThrow()
        assertTrue(JSONObject(last("PUT", "/api/engines/preferences").body).isNull("setTo"))
    }

    @Test fun aRefusalKeepsTheServersWordsAndItsCode() {
        connect()
        answer("PUT", "/api/engines/preferences", "rest-agent-settings-file-changed", status = 409)
        val e = rig.call { rig.hub.changeAgentSetting("claude", "autoUpdatesChannel", "stable", "old") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals(AgentSettingRefused.FILE_CHANGED, (e as AgentSettingRefused).code)
        assertTrue(e.message!!.contains("changed on the server"))
    }

    @Test fun aChangeOnAnOlderServerSaysItNeedsUpdating() {
        connect()
        daemon.on("PUT", "/api/engines/preferences") { refusal(404, "nothing_there", "Unknown endpoint.") }
        val e = rig.call { rig.hub.changeAgentSetting("claude", "autoUpdatesChannel", "stable", "h") }.exceptionOrNull()
        assertTrue(e is AgentSettingsTooOld)
        assertEquals(rig.res.getString(Str.as_edit_too_old), e?.message)
    }

    @Test fun undoGoesToItsRouteAndARefusalIsTheServersWords() {
        connect()
        answer("POST", "/api/engines/preferences/revert", "rest-agent-settings-undo")
        rig.call { rig.hub.undoAgentSetting("codex", "hash-2") }.getOrThrow()
        val sent = JSONObject(last("POST", "/api/engines/preferences/revert").body)
        assertEquals("codex", sent.getString("engine"))
        assertEquals("hash-2", sent.getString("expected"))

        answer("POST", "/api/engines/preferences/revert", "rest-agent-settings-undo-nothing", status = 409)
        val e = rig.call { rig.hub.undoAgentSetting("codex", "hash-2") }.exceptionOrNull()
        assertTrue(e is AgentSettingRefused)
        assertEquals("nothing_to_undo", (e as AgentSettingRefused).code)
    }

    @Test fun anotherPhonesChangeIsACueToReadAgain() {
        connect()
        val before = rig.hub.agentSettingsVersion
        rig.push(fixture("ws-agent-settings")) { rig.hub.agentSettingsVersion == before + 1 }
    }

    private val gateway = BackendForm(
        name = " Gateway ", category = "self_hosted", endpoint = " https://gateway.example.com/v1 ", secretKey = " gw-key-0123 ",
        llms = BackendLlms(main = "gateway-large", haiku = "gateway-small"),
    )

    // ─── Providers ───

    @Test fun aNewProviderIsPostedAndKeptWithTheCheckItsKeyGot() {
        connect()
        answer("POST", "/api/backends", "rest-provider-save")
        val saved = rig.call { rig.hub.saveBackend(null, gateway) }.getOrThrow()
        // What went: trimmed, the models by slot; never an id.
        val b = last("POST", "/api/backends").json
        assertEquals("Gateway", b.getString("handle"))
        assertEquals("self_hosted", b.getString("category"))
        assertEquals("https://gateway.example.com/v1", b.getString("endpoint"))
        assertEquals("gw-key-0123", b.getString("secretKey"))
        assertEquals(JSONObject().put("main", "gateway-large").put("haiku", "gateway-small").toString(), b.getJSONObject("llms").toString())
        assertFalse(b.has("ref"))
        // What came back: the provider (in the hub's list at once), its check, the key kept.
        assertEquals("prov-gateway", saved.backend.ref)
        assertEquals(BackendTrial("fine", "Key works. 2 models.", listOf("gateway-large", "gateway-small"), null, 1_800_000_000_000L), saved.trial)
        assertFalse(saved.secretCleared)
        assertEquals(listOf("prov-gateway"), rig.hub.backends.filter { !it.shipped }.map { it.ref })
    }

    @Test fun anEditIsAPutToItsIdAndSaysWhenTheKeyStayedBehind() {
        connect()
        answer("PUT", "/api/backends/prov-gateway", "rest-provider-edit")
        val saved = rig.call { rig.hub.saveBackend("prov-gateway", gateway.copy(endpoint = "https://other.example.com", secretKey = null)) }.getOrThrow()
        val b = last("PUT", "/api/backends/prov-gateway").json
        // No new key typed: none sent (the saved one stays, or is dropped by the server on a new host).
        assertFalse(b.has("secretKey"))
        assertEquals("https://other.example.com", b.getString("endpoint"))
        assertTrue(saved.secretCleared)
        assertFalse(saved.backend.secretStored)
        assertEquals(0, daemon.count("POST", "/api/backends"))
    }

    @Test fun aRefusedProviderKeepsTheServersCodeForItsField() {
        connect()
        answer("POST", "/api/backends", "rest-provider-refused", status = 400)
        val e = rig.call { rig.hub.saveBackend(null, gateway.copy(endpoint = "http://gateway.example.com")) }.exceptionOrNull()
        assertTrue("a ProviderRefused, not $e", e is BackendRejected)
        assertEquals("address_not_safe", (e as BackendRejected).causeWord)
        assertEquals("The key would travel unencrypted. Use the https:// address.", e.message)
        assertTrue(rig.hub.backends.none { it.ref == "prov-gateway" })
    }

    @Test fun checkWithoutSavingSendsWhatWasTypedAndReadsTheVerdict() {
        connect()
        answer("POST", "/api/backends/try", "rest-provider-check")
        val c = rig.call { rig.hub.checkNewBackend("self_hosted", " https://gateway.example.com ", "  ", "prov-gateway") }.getOrThrow()
        val b = last("POST", "/api/backends/try").json
        assertEquals("self_hosted", b.getString("category"))
        assertEquals("https://gateway.example.com", b.getString("endpoint"))
        // A blank key isn't sent: the server uses the saved one, at its own host only.
        assertFalse(b.has("secretKey"))
        assertEquals("prov-gateway", b.getString("ref"))
        assertTrue(c.success)
        assertEquals(listOf("gateway-large", "gateway-small"), c.llms)
        // Refused: its code goes under the field.
        daemon.on("POST", "/api/backends/try") { refusal(400, "missing_url", "A custom provider needs a base URL.") }
        val e = rig.call { rig.hub.checkNewBackend("self_hosted", null, "k", null) }.exceptionOrNull() as BackendRejected
        assertEquals("missing_url", e.causeWord)
        assertFalse(last("POST", "/api/backends/try").json.has("endpoint"))
    }

    @Test fun aBalanceReadNowReplacesTheProviderInTheList() {
        daemon.snapshot = snapshot { put("backends", org.json.JSONArray().put(fixture("rest-providers").getJSONArray("backends").getJSONObject(1).put("credit", JSONObject.NULL))) }
        rig.connect()
        assertNull(rig.hub.backends.single { it.ref == "prov-openrouter" }.credit)
        answer("POST", "/api/backends/prov-openrouter/try", "rest-provider-balance")
        val p = rig.call { rig.hub.checkBackend("prov-openrouter") }.getOrThrow()
        assertEquals(Credit(4.2, 0.31, 37, 50, 1_800_000_000_000L, null), p.credit)
        assertEquals(p.credit, rig.hub.backends.single { it.ref == "prov-openrouter" }.credit)
        assertEquals(1, rig.hub.backends.count { it.ref == "prov-openrouter" })
    }

    @Test fun deleteTakesItOffTheListAndAFailureSaysTheServersWords() {
        daemon.snapshot = snapshot { put("backends", fixture("rest-providers").getJSONArray("backends")) }
        rig.connect()
        assertTrue(rig.hub.backends.any { it.ref == "prov-gateway" })
        daemon.on("DELETE", "/api/backends/prov-openrouter") { refusal(404, "backend_missing", "That provider isn’t set up on this server.") }
        val e = rig.call { rig.hub.deleteBackend("prov-openrouter") }.exceptionOrNull()!!
        assertEquals("That provider isn’t set up on this server.", e.message)
        assertTrue(rig.hub.backends.any { it.ref == "prov-openrouter" })
        answer("DELETE", "/api/backends/prov-gateway", "rest-provider-delete")
        assertTrue(rig.call { rig.hub.deleteBackend("prov-gateway") }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/api/backends/prov-gateway"))
        assertTrue(rig.hub.backends.none { it.ref == "prov-gateway" })
    }

    // ─── The account ───

    @Test fun aCheckAppliesTheAccountItAnswersWith() {
        connect()
        assertTrue(rig.hub.identity.success)
        answer("POST", "/api/identity/verify", "rest-account-check")
        assertTrue(rig.call { rig.hub.checkIdentity() }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/identity/verify"))
        assertEquals(Identity.SIGNED_OUT, rig.hub.identity.condition)
        assertEquals("signed_out", rig.hub.identity.cause)
    }

    @Test fun signingInOnThePhoneThenItsPageThenTheCodeThenCancel() {
        connect()
        answer("POST", "/api/identity/signin", "rest-account-login")
        assertTrue(rig.call { rig.hub.logIn(onMac = false) }.isSuccess)
        assertEquals("handset", last("POST", "/api/identity/signin").json.getString("place"))
        // Applied from the answer, before the socket's copy.
        assertEquals(Identity.Signin("launching", null, false, null), rig.hub.identity.signinFlow)
        // The page to open, from the socket.
        val page = fixture("ws-account-sign-in")
        rig.push(page) { rig.hub.identity.signinFlow?.condition == "code_awaited" }
        assertEquals(page.getJSONObject("identity").getJSONObject("signinFlow").getString("link"), rig.hub.identity.signinFlow?.link)
        // The code as copied, trimmed.
        answer("POST", "/api/identity/signin/passcode", "rest-account-login-code")
        assertTrue(rig.call { rig.hub.sendLogInCode("  AuthCode0123#FakeState1x  ") }.isSuccess)
        assertEquals("AuthCode0123#FakeState1x", last("POST", "/api/identity/signin/passcode").json.getString("passcode"))
        // Cancel: the sign-in is off the phone at once, before the server's account arrives.
        answer("DELETE", "/api/identity/signin", "rest-account-login-cancel")
        assertTrue(rig.call { rig.hub.abandonLogIn() }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/api/identity/signin"))
        assertNull(rig.hub.identity.signinFlow)
        assertEquals(Identity.SIGNED_OUT, rig.hub.identity.condition)
    }

    @Test fun signingInSaysWhichAccountAndWhetherItsAgain() {
        connect()
        answer("POST", "/api/identity/signin", "rest-account-login")
        assertTrue(rig.call { rig.hub.logIn(onMac = false) }.isSuccess)
        last("POST", "/api/identity/signin").json.let {
            assertEquals("plan_signin", it.getString("signinWay"))
            assertFalse(it.has("anew"))
        }
        assertEquals(false, rig.hub.identity.signinFlow?.console)
        daemon.ok("POST", "/api/identity/signin", JSONObject().put("identity", fixture("rest-account-login").getJSONObject("identity").apply { getJSONObject("signinFlow").put("signinWay", "console") }))
        assertTrue(rig.call { rig.hub.logIn(onMac = false, console = true, again = true) }.isSuccess)
        last("POST", "/api/identity/signin").json.let {
            assertEquals("console", it.getString("signinWay"))
            assertTrue(it.getBoolean("anew"))
        }
        assertEquals(true, rig.hub.identity.signinFlow?.console)
    }

    @Test fun signingInOnTheServerSaysMac() {
        connect()
        daemon.ok("POST", "/api/identity/signin", JSONObject().put("identity", fixture("rest-account-login").getJSONObject("identity").apply { getJSONObject("signinFlow").put("place", "computer") }))
        assertTrue(rig.call { rig.hub.logIn(onMac = true) }.isSuccess)
        assertEquals("computer", last("POST", "/api/identity/signin").json.getString("place"))
        assertEquals(true, rig.hub.identity.signinFlow?.onComputer)
    }

    @Test fun signedInMeanwhileLooksAgainRatherThanFail() {
        connect()
        daemon.on("POST", "/api/identity/signin") { refusal(409, "needless", "Claude Code is already signed in on this server.") }
        daemon.ok("POST", "/api/identity/verify", JSONObject().put("identity", JSONObject().put("condition", "fine").put("tier", "max")))
        assertTrue(rig.call { rig.hub.logIn(onMac = false) }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/identity/verify"))
        assertEquals("max", rig.hub.identity.tier)
        assertTrue(rig.hub.identity.success)
    }

    @Test fun aCodeWithNoSignInRunningSaysTheServersWords() {
        connect()
        answer("POST", "/api/identity/signin/passcode", "rest-account-login-code-refused", status = 409)
        val e = rig.call { rig.hub.sendLogInCode("AuthCode#state") }.exceptionOrNull()!!
        assertEquals("No sign-in is running. Start it again.", e.message)
    }

    // ─── The testing checklist, Forget ───

    @Test fun theChecklistIsItsPageOnTheRouteInUse() {
        connect()
        answer("GET", "/v1/qa", "rest-qa")
        // The server names its own loopback address; the phone opens it where it reaches the server.
        assertEquals("${daemon.base}/qa?k=qa-key", rig.call { rig.hub.qaList() }.getOrThrow())
        daemon.on("GET", "/v1/qa") { json(200, JSONObject()) }
        assertTrue(rig.call { rig.hub.qaList() }.isFailure)
    }

    @Test fun forgetAsksTheServerToForgetThisPhone() {
        connect()
        daemon.ok("DELETE", "/api/phones/self", JSONObject().put("ok", true))
        assertTrue(rig.call { rig.hub.forget() }.isSuccess)
        assertEquals("Bearer tok-vega", last("DELETE", "/api/phones/self").auth)
    }

    // ─── Statistics (docs/PROTOCOL.md, "Activity") ───

    @Test fun aReportIsAskedForItsPeriodAndHandedOverAsItsJson() {
        connect()
        daemon.ok("GET", "/api/stats", JSONObject().put("period", "week").put("marker", 7))
        val got = rig.call { rig.hub.activityReport(Period.Week) } as Fetched.Report
        assertEquals(7, JSONObject(got.json).getInt("marker"))
        assertEquals("span=${com.prudnikweb.hypernova.data.activity.ReportParser.wireName(com.prudnikweb.hypernova.data.activity.Period.Week)}", last("GET", "/api/stats").query)
        assertEquals("Bearer tok-vega", last("GET", "/api/stats").auth)
        rig.call { rig.hub.activityReport(Period.Lifetime) }
        assertEquals("span=lifetime", last("GET", "/api/stats").query)
    }

    @Test fun aServerWithoutTheReportIsTooOld() {
        connect()
        daemon.on("GET", "/api/stats") { json(404, JSONObject()) }
        assertEquals(Fetched.TooOld, rig.call { rig.hub.activityReport(Period.Day) })
    }

    @Test fun aReportTheServerRefusesIsFailedInItsWords() {
        connect()
        daemon.on("GET", "/api/stats") { FakeDaemon.refusal(500, "boom", "It broke.") }
        assertEquals(Fetched.Failed("It broke."), rig.call { rig.hub.activityReport(Period.Month) })
    }

    // ─── Send later (docs/PROTOCOL.md, "Messages: waiting messages") ───

    private fun deferredItem(id: String, sessionId: String) = JSONObject()
        .put("ref", id).put("chatRef", sessionId).put("content", "hello").put("progress", "queued_up")
        .put("when", JSONObject().put("category", "resting")).put("madeTime", 1).put("updatedAt", 1)

    @Test fun aSessionsSendLaterMessagesAreAskedForByItsId() {
        connect()
        daemon.ok("GET", "/api/later", JSONObject().put("scheduled", JSONArray().put(deferredItem("d1", "s1"))))
        assertEquals("[]", rig.hub.deferredJson("s1"))
        assertTrue(rig.call { rig.hub.loadDeferred("s1") }.isSuccess)
        assertEquals("chat=s1", last("GET", "/api/later").query)
        assertEquals("Bearer tok-vega", last("GET", "/api/later").auth)
        assertTrue(rig.hub.deferredJson("s1"), rig.hub.deferredJson("s1").contains("d1"))
    }

    @Test fun aLiveUpdateReplacesWhatsKeptAndASessionItNoLongerNamesHasNone() {
        connect()
        daemon.on("GET", "/api/later") { json(200, JSONObject().put("scheduled", JSONArray().put(deferredItem("d1", "gone")))) }
        rig.call { rig.hub.loadDeferred("gone") }
        assertTrue(rig.hub.deferredJson("gone"), rig.hub.deferredJson("gone").contains("d1"))
        daemon.push(FakeDaemon.msg("later.changed") { put("scheduled", JSONArray().put(deferredItem("d2", "s1"))) })
        rig.until("the live list") { rig.hub.deferredJson("s1").contains("d2") }
        assertEquals("[]", rig.hub.deferredJson("gone"))
    }

    @Test fun everythingScheduledIsKeptWholeFromTheFeedAndTheRoute() {
        connect()
        val both = JSONArray().put(deferredItem("d1", "s1")).put(JSONObject().put("ref", "d2").put("chatRef", JSONObject.NULL).put("startChat", JSONObject().put("directory", "/p/a").put("engine", "claude")))
        daemon.ok("GET", "/api/later", JSONObject().put("scheduled", both))
        assertTrue(rig.call { rig.hub.loadScheduled() }.isSuccess)
        assertTrue("no session: everything", last("GET", "/api/later").query.isNullOrEmpty())
        assertTrue(rig.hub.scheduledJson(), rig.hub.scheduledJson().contains("d2"))
        daemon.push(FakeDaemon.msg("later.changed") { put("scheduled", JSONArray().put(JSONObject().put("ref", "d3").put("chatRef", JSONObject.NULL).put("startChat", JSONObject().put("directory", "/p/b").put("engine", "codex")))) })
        rig.until("the feed reaches it") { rig.hub.scheduledJson().contains("d3") }
        assertFalse("the live list is every one there is", rig.hub.scheduledJson().contains("d1"))
        assertEquals("[]", rig.hub.deferredJson("s1"))
    }

    @Test fun aNewSessionLaterPostsTheFormAndBypassSaysItWasConfirmed() {
        connect()
        daemon.ok("POST", "/api/later", JSONObject().put("planned", JSONObject()))
        daemon.ok("POST", "/api/workspaces", JSONObject().put("workspace", JSONObject().put("location", "/p/new")))
        val whenJson = """{"category":"cap_hit"}"""
        assertTrue(rig.call { rig.hub.addDeferredNewSession("/p/a", "codex", "read-only", "Do it.", whenJson, listOf("/a/one.png")) }.isSuccess)
        val body = last("POST", "/api/later").json
        assertEquals("Do it.", body.getString("content"))
        assertEquals("cap_hit", body.getJSONObject("schedule").getString("category"))
        assertEquals(listOf("/a/one.png"), List(body.getJSONArray("uploads").length()) { body.getJSONArray("uploads").getString(it) })
        val ns = body.getJSONObject("startChat")
        assertEquals(listOf("/p/a", "codex", "read-only"), listOf(ns.getString("directory"), ns.getString("engine"), ns.getString("askMode")))
        assertTrue(ns.isNull("heading"))
        assertFalse(body.has("confirmRun"))
        assertFalse(body.has("chatRef"))
        assertTrue(rig.call { rig.hub.addDeferredNewSession("/p/a", "claude", "bypassPermissions", "Do it.", whenJson, confirmRun = true) }.isSuccess)
        assertEquals(true, last("POST", "/api/later").json.getBoolean("confirmRun"))
        assertEquals("/p/new", rig.call { rig.hub.createProject("new") }.getOrThrow())
    }

    @Test fun whatsKeptAndChangedGoesToItsOwnRoute() {
        connect()
        for (route in listOf("POST /api/later", "PUT /api/later/d1", "DELETE /api/later/d1", "POST /api/later/d1/again", "POST /api/later/d1/deliver-now")) {
            val (method, path) = route.split(" ")
            daemon.ok(method, path, JSONObject().put("ok", true))
        }
        val whenJson = """{"category":"once","moment":123}"""
        assertTrue(rig.call { rig.hub.addDeferred("s1", "later please", whenJson) }.isSuccess)
        val posted = last("POST", "/api/later").json
        assertEquals("s1", posted.getString("chatRef"))
        assertEquals("later please", posted.getString("content"))
        assertEquals(123L, posted.getJSONObject("schedule").getLong("moment"))
        assertFalse("no files, no list", posted.has("uploads"))

        assertTrue(rig.call { rig.hub.addDeferred("s1", "", whenJson, listOf("/a/one.png", "/a/two.txt")) }.isSuccess)
        val withFiles = last("POST", "/api/later").json
        assertEquals("", withFiles.getString("content"))
        assertEquals(2, withFiles.getJSONArray("uploads").length())
        assertEquals("/a/one.png", withFiles.getJSONArray("uploads").getString(0))

        assertTrue(rig.call { rig.hub.editDeferred("d1", text = "new words") }.isSuccess)
        assertEquals("new words", last("PUT", "/api/later/d1").json.getString("content"))
        assertFalse(last("PUT", "/api/later/d1").json.has("schedule"))
        assertFalse("words alone leave the files", last("PUT", "/api/later/d1").json.has("uploads"))
        assertTrue(rig.call { rig.hub.editDeferred("d1", attachments = emptyList()) }.isSuccess)
        assertEquals("the files all removed", 0, last("PUT", "/api/later/d1").json.getJSONArray("uploads").length())
        assertFalse(last("PUT", "/api/later/d1").json.has("content"))
        assertTrue(rig.call { rig.hub.editDeferred("d1", whenJson = whenJson) }.isSuccess)
        assertEquals("once", last("PUT", "/api/later/d1").json.getJSONObject("schedule").getString("category"))
        assertFalse(last("PUT", "/api/later/d1").json.has("content"))

        assertTrue(rig.call { rig.hub.cancelDeferred("d1") }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/api/later/d1"))
        assertTrue(rig.call { rig.hub.retryDeferred("d1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/later/d1/again"))
        assertTrue(rig.call { rig.hub.sendDeferredNow("d1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/later/d1/deliver-now"))
    }

    @Test fun aServerWithoutSendLaterSaysSoWhenAskedToKeepOne() {
        connect()
        daemon.on("POST", "/api/later") { json(404, JSONObject()) }
        val e = rig.call { rig.hub.addDeferred("s1", "later", """{"category":"resting"}""") }.exceptionOrNull()
        assertTrue(e is DeferredTooOld)
        assertTrue(e!!.message.orEmpty(), e.message.orEmpty().contains("vega"))
    }

    @Test fun aMessageGoneFromItsOwnRouteIsNotAnOldServer() {
        connect()
        daemon.on("DELETE", "/api/later/d9") { FakeDaemon.refusal(404, "no_such_message", "That message has gone.") }
        val e = rig.call { rig.hub.cancelDeferred("d9") }.exceptionOrNull()
        assertFalse(e is DeferredTooOld)
        assertEquals("That message has gone.", e!!.message)
    }
}
