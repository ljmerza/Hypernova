package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsComputerTest {

    // ── the computer's switches ──

    @Test
    fun browseOutsideProjectsFollowsTheAnswerElseTheAsk() = callsTest { rig ->
        rig.answer("""{"files":{"browseOutsideProjects":false}}""")
        rig.calls.setBrowseOutsideProjects(true).getOrThrow()
        assertEquals(false, rig.state.browseOutsideProjects)
        rig.answer("{}")
        rig.calls.setBrowseOutsideProjects(true).getOrThrow()
        assertEquals(true, rig.state.browseOutsideProjects)
        rig.answer("""{"files":{"browseOutsideProjects":"true"}}""")
        rig.calls.setBrowseOutsideProjects(false).getOrThrow()
        assertEquals(true, rig.state.browseOutsideProjects)
    }

    @Test
    fun autoUpdateFollowsTheAnswerElseTheStoredStateTurned() = callsTest { rig ->
        val update = JSONObject("""{"auto":false,"available":true,"state":"idle"}""")
        rig.answer(JSONObject().put("update", update).toString())
        rig.calls.setAutoUpdate(false).getOrThrow()
        assertEquals(ServerUpdate.parse(update), rig.state.serverUpdate)
        rig.answer("{}")
        rig.calls.setAutoUpdate(true).getOrThrow()
        assertEquals(ServerUpdate.parse(update)!!.copy(auto = true), rig.state.serverUpdate)
    }

    @Test
    fun autoUpdateWithNothingKnownStaysUnknown() = callsTest { rig ->
        rig.state.updateChanged(null)
        rig.answer("{}")
        rig.calls.setAutoUpdate(true).getOrThrow()
        assertNull(rig.state.serverUpdate)
    }

    @Test
    fun serverDebugFollowsTheAnswerElseTheStoredStateTurned() = callsTest { rig ->
        val debug = JSONObject("""{"on":true,"until":1900000000000}""")
        rig.answer(JSONObject().put("debug", debug).toString())
        rig.calls.setServerDebug(true).getOrThrow()
        assertEquals(ServerDebug.parse(debug), rig.state.serverDebug)
        rig.answer("{}")
        rig.calls.setServerDebug(false).getOrThrow()
        assertEquals(ServerDebug.parse(debug)!!.copy(on = false), rig.state.serverDebug)
        rig.state.debugChanged(null)
        rig.answer("{}")
        rig.calls.setServerDebug(true).getOrThrow()
        assertNull(rig.state.serverDebug)
    }

    // ── Claude Code and Codex ──

    @Test
    fun claudeSwitchesApplyTheClaudeStateTheAnswerCarries() = callsTest { rig ->
        val claude = JSONObject("""{"available":true,"version":"2.1","agents":true}""")
        rig.answer(JSONObject().put("claude", claude).toString())
        val got = rig.calls.setClaudeAgents(true).getOrThrow()
        assertEquals(ClaudeState.parse(claude), got)
        assertEquals(got, rig.state.claude)
        rig.answer("{}")
        assertNull(rig.calls.setLoginContinue(true).getOrThrow())
        assertEquals(got, rig.state.claude)
        callsAssertRequest(rig.take(), "POST", "/v1/claude", """{"agents":true}""")
        callsAssertRequest(rig.take(), "POST", "/v1/claude", """{"loginContinue":true}""")
    }

    @Test
    fun codexEnabledGivesTheStateToTheStateAndBack() = callsTest { rig ->
        val codex = JSONObject("""{"available":true,"enabled":true,"connected":true}""")
        rig.answer(JSONObject().put("codex", codex).toString())
        val got = rig.calls.setCodexEnabled(true).getOrThrow()
        assertEquals(CodexWire.state(codex), got)
        assertEquals(got, rig.state.codex)
        rig.answer("{}")
        assertNull(rig.calls.setCodexEnabled(false).getOrThrow())
        assertNull(rig.state.codex)
    }

    @Test
    fun codexTurningOffFailsWithItsOwnWords() = callsTest { rig ->
        rig.refuse(500, "x", null)
        assertEquals("cx_err_turn_off", callsFailure(rig.calls.setCodexEnabled(false)).message)
        rig.refuse(500, "x", null)
        assertEquals("cx_err_turn_on", callsFailure(rig.calls.setCodexEnabled(true)).message)
    }

    @Test
    fun switchPreviewReadsThePreview() = callsTest { rig ->
        val answer = """{"text":"ctx","messages":3,"bytes":120,"maxBytes":98304}"""
        rig.answer(answer)
        assertEquals(CodexWire.preview(JSONObject(answer)), rig.calls.switchPreview("s1", "codex", "recent").getOrThrow())
    }

    @Test
    fun switchAgentAppliesTheNewSessionAndGivesItsId() = callsTest { rig ->
        rig.answer("""{"session":${CallsData.session("s7", "Codex now", ""","agent":"codex"""")}}""")
        assertEquals("s7", rig.calls.switchAgent("s1", "codex", "go", null, "high", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/switch", """{"to":"codex","text":"go","effort":"high"}""")
        assertEquals("codex", rig.state.wire("s7")!!.agent)
    }

    @Test
    fun switchAgentWithoutASessionFails() = callsTest { rig ->
        rig.answer("{}")
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertFalse(e is SwitchRefused)
        assertEquals("cx_err_switch", e.message)
    }

    @Test
    fun switchAgentRefusedWithACodeSaysWhereItPoints() = callsTest { rig ->
        rig.refuse(413, "context_too_large", "More than 96 KB") { put("maxBytes", 98304); put("to", "s3") }
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertTrue(e is SwitchRefused)
        e as SwitchRefused
        assertEquals("More than 96 KB", e.message)
        assertEquals("context_too_large", e.code)
        assertEquals("s3", e.to)
        assertEquals(98304, e.maxBytes)
        rig.refuse(409, "switched", null)
        val e2 = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null)) as SwitchRefused
        assertEquals("cx_err_switch", e2.message)
        assertNull(e2.to)
        assertNull(e2.maxBytes)
    }

    @Test
    fun switchAgentRefusedWithoutACodeIsTheUsualFailure() = callsTest { rig ->
        rig.refuse(500, null, "Broke")
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertFalse(e is SwitchRefused)
        assertEquals("Broke", e.message)
        rig.refuse(401, "unauthorized", null)
        assertFalse(callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null)) is SwitchRefused)
        assertEquals(1, rig.unpaired)
    }

    // ── the account ──

    @Test
    fun checkAccountAppliesTheAccount() = callsTest { rig ->
        rig.answer("""{"account":{"state":"limited","limit":{"window":"five_hour"}}}""")
        rig.calls.checkAccount().getOrThrow()
        assertEquals("limited", rig.state.account.state)
    }

    @Test
    fun signInSendsWhereAndHowAndAppliesTheAccount() = callsTest { rig ->
        rig.answer("""{"account":{"state":"logged_out","login":{"state":"waiting","where":"phone","url":"https://login.test/x"}}}""")
        rig.calls.signIn(onMac = false, console = true, again = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/account/login", """{"where":"phone","method":"console","again":true}""")
        assertEquals("waiting", rig.state.account.login?.state)
    }

    @Test
    fun signInWhenNotNeededChecksTheAccountInstead() = callsTest { rig ->
        rig.refuse(409, "not_needed", "Already signed in")
        rig.answer("""{"account":{"state":"ok","plan":"max"}}""")
        rig.calls.signIn(onMac = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/account/login")
        callsAssertRequest(rig.take(), "POST", "/v1/account/check", "{}")
        assertEquals("max", rig.state.account.plan)
    }

    @Test
    fun signInWhenNotNeededSucceedsEvenWhenTheCheckFails() = callsTest { rig ->
        rig.refuse(409, "not_needed", null)
        rig.refuse(500, "x", null)
        assertTrue(rig.calls.signIn(onMac = true).isSuccess)
        assertEquals(2, rig.server.requestCount)
    }

    @Test
    fun cancelSignInClearsTheLoginHere() = callsTest { rig ->
        rig.state.accountFrom(JSONObject("""{"account":{"state":"logged_out","login":{"state":"waiting"}}}"""))
        assertTrue(rig.state.account.login != null)
        rig.answer("{}")
        rig.calls.cancelSignIn().getOrThrow()
        assertNull(rig.state.account.login)
    }

    // ── agents' settings: the setting rule ──

    @Test
    fun agentSettingsReadsTheReply() = callsTest { rig ->
        val answer = """{"agents":{"claude":{"settings":[]}}}"""
        rig.answer(answer)
        assertEquals(AgentSettingsReply.wire(JSONObject(answer)), rig.calls.agentSettings().getOrThrow())
    }

    @Test
    fun agentSettingsOnAnOlderServerIsTooOld() = callsTest { rig ->
        rig.refuse(404, "whatever", "Nope")
        val e = callsFailure(rig.calls.agentSettings())
        assertTrue(e is AgentSettingsTooOld)
        assertEquals("as_too_old", e.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun changeAgentSettingSendsTheValueAsJsonAndReadsTheChange() = callsTest { rig ->
        val answer = """{"changed":true,"loosened":true,"hash":"h2"}"""
        rig.answer(answer)
        val got = rig.calls.changeAgentSetting("codex", "list", listOf("a", "b"), "h1").getOrThrow()
        assertEquals(SettingChange.wire(JSONObject(answer)), got)
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"codex","key":"list","value":["a","b"],"expected":"h1"}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "n", 3, null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"n","value":3,"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "m", mapOf("a" to listOf(1, true), "b" to mapOf("c" to "d"), "e" to null), null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"m","value":{"a":[1,true],"b":{"c":"d"},"e":null},"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "o", JSONObject().put("x", JSONArray().put("y")), "h").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"o","value":{"x":["y"]},"expected":"h"}""")
    }

    @Test
    fun changeAgentSettingSendsJsonNullAsJsonNull() = callsTest { rig ->
        // The screens' "clear this setting": JSONObject.NULL must arrive as JSON null, never the text "null".
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "theme", JSONObject.NULL, "h1").getOrThrow()
        val req = rig.take()
        assertEquals("PUT", req.method)
        assertEquals("/v1/agents/settings", req.path)
        val text = req.body.readUtf8()
        val body = JSONObject(text)
        assertTrue("value present: $text", body.has("value"))
        assertTrue("value is JSON null: $text", body.isNull("value"))
        assertFalse("value is not the text \"null\": $text", body.opt("value") is String)
        assertEquals("h1", body.getString("expected"))
        assertTrue(text, callsSameJson(JSONObject("""{"agent":"claude","key":"theme","value":null,"expected":"h1"}"""), body))
        // Text, booleans and JSON arrays still go as they are.
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "s", "null", null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"s","value":"null","expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "b", false, null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"b","value":false,"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "a", JSONArray().put(1).put(JSONObject.NULL), null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/settings", """{"agent":"claude","key":"a","value":[1,null],"expected":null}""")
    }

    @Test
    fun theSettingRuleTellsAnOlderServerByTheRoutersCode() = callsTest { rig ->
        rig.refuse(404, null, "No route")
        assertEquals("as_edit_too_old", (callsFailure(rig.calls.undoAgentSetting("claude", "h")) as AgentSettingsTooOld).message)
        rig.refuse(404, "not_found", "No route")
        assertTrue(callsFailure(rig.calls.changeAgentSetting("claude", "k", true, null)) is AgentSettingsTooOld)
        rig.refuse(404, "no_server", "No such server")
        val e = callsFailure(rig.calls.agentExt("GET", "/v1/agents/mcp/x"))
        assertTrue(e is AgentSettingRefused)
        assertEquals("no_server", (e as AgentSettingRefused).code)
        assertEquals("No such server", e.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun theSettingRuleGivesTheRefusalsCodeAndWords() = callsTest { rig ->
        rig.refuse(409, "stale", "Changed on the server")
        val e = callsFailure(rig.calls.changeAgentSetting("claude", "k", "v", "h")) as AgentSettingRefused
        assertEquals("stale", e.code)
        assertEquals("Changed on the server", e.message)
        rig.refuse(400, "bad_value", "  ")
        val e2 = callsFailure(rig.calls.changeAgentSetting("claude", "k", "v", "h")) as AgentSettingRefused
        assertEquals("bad_value", e2.code)
        assertEquals("as_edit_err", e2.message)
    }

    @Test
    fun theSettingRuleSaysANetworkProblemInItsOwnWords() = callsTest { rig ->
        rig.goAway()
        val e = callsFailure(rig.calls.undoAgentSetting("claude", "h"))
        assertFalse(e is AgentSettingRefused)
        assertTrue(e is HubException)
        assertTrue(e.message, e.message in setOf("problem_not_running", "problem_unreachable"))
    }

    @Test
    fun theSettingRuleUnpairsOnA401() = callsTest { rig ->
        rig.refuse(401, null, null)
        val e = callsFailure(rig.calls.agentExt("PUT", "/v1/agents/x"))
        assertFalse(e is AgentSettingRefused)
        assertEquals("problem_unpaired", e.message)
        assertEquals(1, rig.unpaired)
    }

    @Test
    fun agentExtPicksTheCallByMethod() = callsTest { rig ->
        val answer = """{"servers":[1,2]}"""
        repeat(4) { rig.answer(answer) }
        assertTrue(callsSameJson(JSONObject(answer), rig.calls.agentExt("GET", "/v1/agents/mcp").getOrThrow()))
        callsAssertRequest(rig.take(), "GET", "/v1/agents/mcp")
        rig.calls.agentExt("PUT", "/v1/agents/mcp/x").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/v1/agents/mcp/x", "{}")
        rig.calls.agentExt("DELETE", "/v1/agents/mcp/x", JSONObject().put("y", JSONArray().put(1)), slow = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/agents/mcp/x", """{"y":[1]}""")
        rig.calls.agentExt("POST", "/v1/agents/mcp").getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/agents/mcp", "{}")
    }

    // ── the checklist and leaving ──

    @Test
    fun checklistOpensOnTheRouteInUse() = callsTest { rig ->
        rig.answer("""{"url":"http://192.168.1.9:47321/qa?k=qa-key"}""")
        assertEquals("${rig.base}/qa?k=qa-key", rig.calls.checklist().getOrThrow())
        rig.answer("""{"url":"/qa?k=2"}""")
        assertEquals("${rig.base}/qa?k=2", rig.calls.checklist().getOrThrow())
    }

    @Test
    fun checklistWithoutAUrlFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_checklist", callsFailure(rig.calls.checklist()).message)
    }

    @Test
    fun forgetFailsWithTheClassifiedFailureAndNeverUnpairs() = callsTest { rig ->
        rig.refuse(401, "unauthorized", "Who?")
        val e = callsFailure(rig.calls.forget())
        assertTrue(e is ApiException)
        assertEquals(401, (e as ApiException).status)
        assertEquals(0, rig.unpaired)
        rig.goAway()
        val e2 = callsFailure(rig.calls.forget())
        assertTrue((e2 as ApiException).problem in setOf(Problem.NotRunning, Problem.Unreachable))
    }
}
