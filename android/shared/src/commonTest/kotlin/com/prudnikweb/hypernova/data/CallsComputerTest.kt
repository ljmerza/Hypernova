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
        rig.answer("""{"browsing":{"openBeyondWorkspaces":false}}""")
        rig.calls.setBrowseOutsideProjects(true).getOrThrow()
        assertEquals(false, rig.state.browseOutsideProjects)
        rig.answer("{}")
        rig.calls.setBrowseOutsideProjects(true).getOrThrow()
        assertEquals(true, rig.state.browseOutsideProjects)
        rig.answer("""{"browsing":{"openBeyondWorkspaces":"true"}}""")
        rig.calls.setBrowseOutsideProjects(false).getOrThrow()
        assertEquals(true, rig.state.browseOutsideProjects)
    }

    @Test
    fun autoUpdateFollowsTheAnswerElseTheStoredStateTurned() = callsTest { rig ->
        val update = JSONObject("""{"automatic":false,"present":true,"condition":"resting"}""")
        rig.answer(JSONObject().put("upgrade", update).toString())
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
        val debug = JSONObject("""{"engaged":true,"endTime":1900000000000}""")
        rig.answer(JSONObject().put("tracing", debug).toString())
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
        val claude = JSONObject("""{"present":true,"release":"2.1","asJobs":true}""")
        rig.answer(JSONObject().put("claude", claude).toString())
        val got = rig.calls.setClaudeAgents(true).getOrThrow()
        assertEquals(ClaudeFacts.read(claude), got)
        assertEquals(got, rig.state.claude)
        rig.answer("{}")
        assertNull(rig.calls.setLoginContinue(true).getOrThrow())
        assertEquals(got, rig.state.claude)
        callsAssertRequest(rig.take(), "POST", "/api/claude-engine", """{"asJobs":true}""")
        callsAssertRequest(rig.take(), "POST", "/api/claude-engine", """{"loginContinue":true}""")
    }

    @Test
    fun codexEnabledGivesTheStateToTheStateAndBack() = callsTest { rig ->
        val codex = JSONObject("""{"present":true,"isOn":true,"linked":true}""")
        rig.answer(JSONObject().put("codex", codex).toString())
        val got = rig.calls.setCodexEnabled(true).getOrThrow()
        assertEquals(CodexDecode.facts(codex), got)
        assertEquals(got, rig.state.codex)
        rig.answer("{}")
        assertNull(rig.calls.setCodexEnabled(false).getOrThrow())
        assertNull(rig.state.codex)
    }

    @Test
    fun codexTurningOffFailsWithItsOwnWords() = callsTest { rig ->
        rig.refuse(500, "x", null)
        assertEquals("engine_fault_disable", callsFailure(rig.calls.setCodexEnabled(false)).message)
        rig.refuse(500, "x", null)
        assertEquals("engine_fault_enable", callsFailure(rig.calls.setCodexEnabled(true)).message)
    }

    @Test
    fun switchPreviewReadsThePreview() = callsTest { rig ->
        val answer = """{"content":"ctx","turnCount":3,"length":120,"byteCap":98304}"""
        rig.answer(answer)
        assertEquals(CodexDecode.dryRun(JSONObject(answer)), rig.calls.switchPreview("s1", "codex", "recent").getOrThrow())
    }

    @Test
    fun switchPreviewSendsCarryOverInItsNewWords() {
        val sent = listOf(
            "recent" to "latest", "all" to "whole", "none" to "nothing",
            "latest" to "latest", "whole" to "whole", "nothing" to "nothing",
        )
        for ((choice, word) in sent) {
            callsTest { rig ->
                rig.answer("""{"content":"","turnCount":0,"length":0,"byteCap":1}""")
                rig.calls.switchPreview("s1", "claude", choice).getOrThrow()
                val req = rig.take()
                val sentText = req.body.clone().readUtf8()
                callsAssertRequest(req, "POST", "/api/chats/s1/move-engine/dry-run", """{"toward":"claude","carryOver":"$word"}""")
                val body = JSONObject(sentText)
                assertFalse("$choice: no windowTokens", body.has("windowTokens"))
                assertFalse("$choice: no context", body.has("context"))
            }
        }
    }

    @Test
    fun switchAgentAppliesTheNewSessionAndGivesItsId() = callsTest { rig ->
        rig.answer("""{"chat":${CallsData.session("s7", "Codex now", ""","engine":"codex"""")}}""")
        assertEquals("s7", rig.calls.switchAgent("s1", "codex", "go", null, "high", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/move-engine", """{"toward":"codex","content":"go","depth":"high"}""")
        assertEquals("codex", rig.state.wire("s7")!!.engine)
    }

    @Test
    fun switchAgentWithoutASessionFails() = callsTest { rig ->
        rig.answer("{}")
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertFalse(e is MoveRefused)
        assertEquals("engine_fault_move", e.message)
    }

    @Test
    fun switchAgentRefusedWithACodeSaysWhereItPoints() = callsTest { rig ->
        rig.refuse(413, "window_overflow", "More than 96 KB") { put("byteCap", 98304); put("nowIn", "s3") }
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertTrue(e is MoveRefused)
        e as MoveRefused
        assertEquals("More than 96 KB", e.message)
        assertEquals("window_overflow", e.causeWord)
        assertEquals("s3", e.toward)
        assertEquals(98304, e.byteCap)
        rig.refuse(409, "moved_on", null)
        val e2 = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null)) as MoveRefused
        assertEquals("engine_fault_move", e2.message)
        assertNull(e2.toward)
        assertNull(e2.byteCap)
    }

    @Test
    fun switchAgentRefusedWithoutACodeIsTheUsualFailure() = callsTest { rig ->
        rig.refuse(500, null, "Broke")
        val e = callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null))
        assertFalse(e is MoveRefused)
        assertEquals("Broke", e.message)
        rig.refuse(401, "not_signed", null)
        assertFalse(callsFailure(rig.calls.switchAgent("s1", "codex", "go", null, null, null)) is MoveRefused)
        assertEquals(1, rig.unpaired)
    }

    // ── the account ──

    @Test
    fun checkAccountAppliesTheAccount() = callsTest { rig ->
        rig.answer("""{"identity":{"condition":"capped","cap":{"bucket":"short_window"}}}""")
        rig.calls.checkAccount().getOrThrow()
        assertEquals("capped", rig.state.account.condition)
    }

    @Test
    fun signInSendsWhereAndHowAndAppliesTheAccount() = callsTest { rig ->
        rig.answer("""{"identity":{"condition":"signed_out","signinFlow":{"condition":"queued_up","place":"handset","link":"https://login.test/x"}}}""")
        rig.calls.signIn(onMac = false, console = true, again = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/identity/signin", """{"place":"handset","signinWay":"console","anew":true}""")
        assertEquals("queued_up", rig.state.account.signinFlow?.condition)
    }

    @Test
    fun signInWhenNotNeededChecksTheAccountInstead() = callsTest { rig ->
        rig.refuse(409, "needless", "Already signed in")
        rig.answer("""{"identity":{"condition":"fine","tier":"max"}}""")
        rig.calls.signIn(onMac = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/identity/signin")
        callsAssertRequest(rig.take(), "POST", "/api/identity/verify", "{}")
        assertEquals("max", rig.state.account.tier)
    }

    @Test
    fun signInWhenNotNeededSucceedsEvenWhenTheCheckFails() = callsTest { rig ->
        rig.refuse(409, "needless", null)
        rig.refuse(500, "x", null)
        assertTrue(rig.calls.signIn(onMac = true).isSuccess)
        assertEquals(2, rig.server.requestCount)
    }

    @Test
    fun cancelSignInClearsTheLoginHere() = callsTest { rig ->
        rig.state.accountFrom(JSONObject("""{"identity":{"condition":"signed_out","signinFlow":{"condition":"queued_up"}}}"""))
        assertTrue(rig.state.account.signinFlow != null)
        rig.answer("{}")
        rig.calls.cancelSignIn().getOrThrow()
        assertNull(rig.state.account.signinFlow)
    }

    // ── agents' settings: the setting rule ──

    @Test
    fun agentSettingsReadsTheReply() = callsTest { rig ->
        val answer = """{"workers":{"claude":{"settings":[]}}}"""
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
        val answer = """{"altered":true,"loosened":true,"digest":"h2"}"""
        rig.answer(answer)
        val got = rig.calls.changeAgentSetting("codex", "list", listOf("a", "b"), "h1").getOrThrow()
        assertEquals(SettingChange.wire(JSONObject(answer)), got)
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"codex","field":"list","setTo":["a","b"],"expected":"h1"}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "n", 3, null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"n","setTo":3,"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "m", mapOf("a" to listOf(1, true), "b" to mapOf("c" to "d"), "e" to null), null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"m","setTo":{"a":[1,true],"b":{"c":"d"},"e":null},"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "o", JSONObject().put("x", JSONArray().put("y")), "h").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"o","setTo":{"x":["y"]},"expected":"h"}""")
    }

    @Test
    fun changeAgentSettingSendsJsonNullAsJsonNull() = callsTest { rig ->
        // The screens' "clear this setting": JSONObject.NULL must arrive as JSON null, never the text "null".
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "theme", JSONObject.NULL, "h1").getOrThrow()
        val req = rig.take()
        assertEquals("PUT", req.method)
        assertEquals("/api/engines/preferences", req.path)
        val text = req.body.readUtf8()
        val body = JSONObject(text)
        assertTrue("setTo present: $text", body.has("setTo"))
        assertTrue("setTo is JSON null: $text", body.isNull("setTo"))
        assertFalse("setTo is not the text \"null\": $text", body.opt("setTo") is String)
        assertEquals("h1", body.getString("expected"))
        assertTrue(text, callsSameJson(JSONObject("""{"engine":"claude","field":"theme","setTo":null,"expected":"h1"}"""), body))
        // Text, booleans and JSON arrays still go as they are.
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "s", "null", null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"s","setTo":"null","expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "b", false, null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"b","setTo":false,"expected":null}""")
        rig.answer("{}")
        rig.calls.changeAgentSetting("claude", "a", JSONArray().put(1).put(JSONObject.NULL), null).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/preferences", """{"engine":"claude","field":"a","setTo":[1,null],"expected":null}""")
    }

    @Test
    fun theSettingRuleTellsAnOlderServerByTheRoutersCode() = callsTest { rig ->
        rig.refuse(404, null, "No route")
        assertEquals("as_edit_too_old", (callsFailure(rig.calls.undoAgentSetting("claude", "h")) as AgentSettingsTooOld).message)
        rig.refuse(404, "nothing_there", "No route")
        assertTrue(callsFailure(rig.calls.changeAgentSetting("claude", "k", true, null)) is AgentSettingsTooOld)
        rig.refuse(404, "no_server", "No such server")
        val e = callsFailure(rig.calls.agentExt("GET", "/api/engines/tool-servers/one"))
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
        rig.refuse(400, "setting_wrong", "  ")
        val e2 = callsFailure(rig.calls.changeAgentSetting("claude", "k", "v", "h")) as AgentSettingRefused
        assertEquals("setting_wrong", e2.code)
        assertEquals("as_edit_err", e2.message)
    }

    @Test
    fun theSettingRuleSaysANetworkProblemInItsOwnWords() = callsTest { rig ->
        rig.goAway()
        val e = callsFailure(rig.calls.undoAgentSetting("claude", "h"))
        assertFalse(e is AgentSettingRefused)
        assertTrue(e is StationException)
        assertTrue(e.message, e.message in setOf("issue_not_live", "issue_silent"))
    }

    @Test
    fun theSettingRuleUnpairsOnA401() = callsTest { rig ->
        rig.refuse(401, null, null)
        val e = callsFailure(rig.calls.agentExt("PUT", "/api/engines/x"))
        assertFalse(e is AgentSettingRefused)
        assertEquals("issue_unenrolled", e.message)
        assertEquals(1, rig.unpaired)
    }

    @Test
    fun agentExtPicksTheCallByMethod() = callsTest { rig ->
        val answer = """{"connectors":[1,2]}"""
        repeat(4) { rig.answer(answer) }
        assertTrue(callsSameJson(JSONObject(answer), rig.calls.agentExt("GET", "/api/engines/tool-servers").getOrThrow()))
        callsAssertRequest(rig.take(), "GET", "/api/engines/tool-servers")
        rig.calls.agentExt("PUT", "/api/engines/tool-servers").getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/engines/tool-servers", "{}")
        rig.calls.agentExt("DELETE", "/api/engines/tool-servers/drop", JSONObject().put("y", JSONArray().put(1)), slow = true).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/engines/tool-servers/drop", """{"y":[1]}""")
        rig.calls.agentExt("POST", "/api/engines/tool-servers").getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/engines/tool-servers", "{}")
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
        assertEquals("fault_qa", callsFailure(rig.calls.checklist()).message)
    }

    @Test
    fun forgetFailsWithTheClassifiedFailureAndNeverUnpairs() = callsTest { rig ->
        rig.refuse(401, "not_signed", "Who?")
        val e = callsFailure(rig.calls.forget())
        assertTrue(e is CallerException)
        assertEquals(401, (e as CallerException).httpCode)
        assertEquals(0, rig.unpaired)
        rig.goAway()
        val e2 = callsFailure(rig.calls.forget())
        assertTrue((e2 as CallerException).issue in setOf(Issue.Stopped, Issue.NoRoute))
    }
}
