package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsSessionsTest {

    private fun withSession(id: String, extra: String = "", top: String = ""): String =
        """{"session":${CallsData.session(id, "Applied", extra)}$top}"""

    // ── upload ──

    @Test
    fun uploadReadsTheAttachment() = callsTest { rig ->
        val answer = """{"attachment":{"path":"/up/a.png","name":"a.png","mime":"image/png","size":3}}"""
        rig.answer(answer)
        val got = rig.calls.upload(Upload("a.png", "image/png", 3) { it.write(byteArrayOf(1, 2, 3)) }).getOrThrow()
        assertEquals(Wire.attachment(JSONObject(answer).getJSONObject("attachment")), got)
        val req = rig.take()
        assertEquals(3L, req.bodySize)
        assertEquals("image/png", req.getHeader("Content-Type"))
    }

    @Test
    fun uploadWithoutAnAttachmentFailsWithTheFallback() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_upload", callsFailure(rig.calls.upload(Upload("a", "text/plain", 0) {})).message)
        rig.answer("""{"attachment":{"name":"no path"}}""")
        assertEquals("err_upload", callsFailure(rig.calls.upload(Upload("a", "text/plain", 0) {})).message)
    }

    // ── interrupt ──

    @Test
    fun interruptPostsInTheBackground() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.interrupt("s1")
        assertEquals(0, rig.server.requestCount)
        callsWaitFor { rig.server.requestCount == 1 }
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/interrupt", "{}")
        assertTrue(rig.toasts.isEmpty())
    }

    @Test
    fun interruptFailingToastsTheWords() = callsTest { rig ->
        rig.refuse(500, "busy", null)
        rig.calls.interrupt("s1")
        callsWaitFor { rig.toasts.isNotEmpty() }
        assertEquals(listOf("err_interrupt"), rig.toasts)
    }

    @Test
    fun interruptFailingWithA401UnpairsAndToastsWithTheServersWords() = callsTest { rig ->
        rig.refuse(500, "busy", "Busy now")
        rig.calls.interrupt("s1")
        callsWaitFor { rig.toasts.isNotEmpty() }
        assertEquals(listOf("Busy now"), rig.toasts)
        rig.refuse(401, null, null)
        rig.calls.interrupt("s1")
        callsWaitFor { rig.unpaired == 1 }
    }

    // ── resume / continueAfterLimit ──

    @Test
    fun resumeClearsStoppedForAwayAndGivesTheAppliedId() = callsTest { rig ->
        assertTrue(rig.state.wire("s1")!!.stoppedForAway)
        rig.answer("{}")
        assertEquals("s1", rig.calls.resume("s1").getOrThrow())
        assertFalse(rig.state.wire("s1")!!.stoppedForAway)
        rig.answer(withSession("s5"))
        assertEquals("s5", rig.calls.resume("s1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s5")!!.title)
    }

    // ── reopen (Change 3) ──

    @Test
    fun reopenGivesTheAppliedIdAndPatchesNothingElse() = callsTest { rig ->
        assertTrue(rig.state.wire("s1")!!.stoppedForAway)
        rig.answer("{}")
        assertEquals("s1", rig.calls.reopen("s1").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/resume", "{}")
        assertTrue("reopen patches nothing", rig.state.wire("s1")!!.stoppedForAway)
        rig.answer(withSession("s5"))
        assertEquals("s5", rig.calls.reopen("s1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s5")!!.title)
        assertTrue(rig.state.wire("s1")!!.stoppedForAway)
    }

    @Test
    fun reopenRefusedWithFolderGoneFailsWithTheServersOwnWords() = callsTest { rig ->
        rig.refuse(409, "folder_gone", "The folder /p/app is gone")
        val e = callsFailure(rig.calls.reopen("s1"))
        assertTrue(e is HubException)
        assertEquals("The folder /p/app is gone", e.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun continueAfterLimitSaysWhyAndGivesTheAppliedId() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("s2", rig.calls.continueAfterLimit("s2").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s2/continue", """{"reason":"limit"}""")
        rig.answer(withSession("s6"))
        assertEquals("s6", rig.calls.continueAfterLimit("s2").getOrThrow())
    }

    // ── asides and rules ──

    @Test
    fun askAsideWithoutAnAsideFails() = callsTest { rig ->
        rig.answer("{}")
        val e = callsFailure(rig.calls.askAside("s1", "q"))
        assertTrue(e is HubException)
        assertEquals("aside_err_ask", e.message)
    }

    @Test
    fun asideReadsTheAsideAndNoneIsASuccess() = callsTest { rig ->
        val answer = """{"aside":{"id":"b1","question":"why","state":"done","askedAt":5}}"""
        rig.answer(answer)
        assertEquals(AsideWire.of(JSONObject(answer)), rig.calls.aside("s1").getOrThrow())
        rig.answer("{}")
        assertNull(rig.calls.aside("s1").getOrThrow())
    }

    @Test
    fun permissionRulesReadsTheAnswer() = callsTest { rig ->
        val answer = """{"rules":[{"rule":"Bash(ls)"}]}"""
        rig.answer(answer)
        assertEquals(PermissionRulesWire.of(JSONObject(answer)), rig.calls.permissionRules("s1").getOrThrow())
    }

    // ── mode and effort ──

    @Test
    fun setModeSaysWhetherItAppliesNextTurn() = callsTest { rig ->
        rig.answer(withSession("s1", ""","permissionMode":"bypassPermissions"""", ""","applies":"next_turn""""))
        assertTrue(rig.calls.setMode("s1", "bypassPermissions").getOrThrow())
        assertEquals("bypassPermissions", rig.state.wire("s1")!!.permissionMode)
        rig.answer("""{"applies":"now"}""")
        assertFalse(rig.calls.setMode("s1", "plan").getOrThrow())
    }

    @Test
    fun setEffortSendsConfirmOnlyWhenOnAndSaysNextTurn() = callsTest { rig ->
        rig.answer("""{"applies":"next_turn"}""")
        assertTrue(rig.calls.setEffort("s1", "max").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/effort", """{"effort":"max"}""")
        rig.answer(withSession("s1", ""","effort":"low""""))
        assertFalse(rig.calls.setEffort("s1", "low").getOrThrow())
        assertEquals("low", rig.state.wire("s1")!!.effort)
    }

    @Test
    fun setEffortsConfirmSwitchIsTheQuestionAsked() = callsTest { rig ->
        rig.refuse(409, "confirm_switch", "No, go back") { put("title", "Change effort level?"); put("warning", org.json.JSONArray().put("It restarts")) }
        val e = callsFailure(rig.calls.setEffort("s1", "low"))
        assertTrue(e is SwitchAsked)
        e as SwitchAsked
        assertEquals("Change effort level?", e.title)
        assertEquals(listOf("It restarts"), e.warning)
        assertEquals("No, go back", e.message)
    }

    @Test
    fun setEffortsOther409IsTheUsualFailure() = callsTest { rig ->
        rig.refuse(409, "busy", null)
        val e = callsFailure(rig.calls.setEffort("s1", "low"))
        assertFalse(e is SwitchAsked)
        assertEquals("err_effort", e.message)
    }

    // ── model ──

    @Test
    fun setModelSendsNullForTheDefaultAndNoFlagsWhenOff() = callsTest { rig ->
        rig.answer("{}")
        assertEquals(ModelSwitch(null, false), rig.calls.setModel("s1", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/model", """{"model":null}""")
        assertEquals("m-old", rig.state.wire("s1")!!.model)
    }

    @Test
    fun setModelFollowsTheAnswersModelAndPatchesTheChip() = callsTest { rig ->
        rig.answer("""{"model":"m-server","applies":"on_resume"}""")
        assertEquals(ModelSwitch("m-server", true), rig.calls.setModel("s1", "m-asked").getOrThrow())
        assertEquals("m-server", rig.state.wire("s1")!!.model)
        rig.answer("""{"model":"  ","applies":"next_turn"}""")
        assertEquals(ModelSwitch("m-asked", true), rig.calls.setModel("s1", "m-asked").getOrThrow())
        assertEquals("m-asked", rig.state.wire("s1")!!.model)
        rig.answer("""{"applies":"now"}""")
        assertEquals(ModelSwitch("m-3", false), rig.calls.setModel("s1", "m-3").getOrThrow())
    }

    @Test
    fun setModelAppliesTheSessionThenPatchesWhenItDiffers() = callsTest { rig ->
        rig.answer(withSession("s1", ""","model":"m-session"""", ""","model":"m-answer""""))
        rig.calls.setModel("s1", "x").getOrThrow()
        assertEquals("Applied", rig.state.wire("s1")!!.title)
        assertEquals("m-answer", rig.state.wire("s1")!!.model)
    }

    @Test
    fun setModelsConfirmPaidIsAPaidModelWithTheServersWords() = callsTest { rig ->
        rig.refuse(409, "confirm_paid", "This one costs money")
        val e = callsFailure(rig.calls.setModel("s1", "opus"))
        assertTrue(e is PaidModel)
        assertEquals("This one costs money", e.message)
        rig.refuse(409, "confirm_paid", null)
        val e2 = callsFailure(rig.calls.setModel("s1", "opus"))
        assertTrue(e2 is PaidModel)
        assertEquals("model_paid_q", e2.message)
    }

    @Test
    fun setModelsConfirmSwitchIsTheQuestionAsked() = callsTest { rig ->
        rig.refuse(409, "confirm_switch", "Go back")
        assertTrue(callsFailure(rig.calls.setModel("s1", "opus")) is SwitchAsked)
    }

    @Test
    fun setModelOnAnOlderServerTypesModelIntoTheTerminal() = callsTest { rig ->
        rig.refuse(404, "not_found", "Not found")
        assertEquals(ModelSwitch("opus", false), rig.calls.setModel("s1", "opus").getOrThrow())
        assertEquals(listOf("s1" to "/model opus"), rig.sends)
        rig.refuse(404, "not_found", "Not found")
        assertEquals(ModelSwitch(null, false), rig.calls.setModel("s1", null).getOrThrow())
        assertEquals("s1" to "/model default", rig.sends.last())
    }

    @Test
    fun setModelsTerminalFallbackFailsAsTheSendFailed() = callsTest { rig ->
        val sendFailure = HubException("send failed")
        rig.sendResult = Result.failure(sendFailure)
        rig.refuse(404, "not_found", "Not found")
        assertSame(sendFailure, callsFailure(rig.calls.setModel("s1", "opus")))
    }

    @Test
    fun setModelsOlderServerFallbackNeedsATerminalAndTheRoutersCode() = callsTest { rig ->
        rig.refuse(404, "not_found", null)
        assertEquals("err_model", callsFailure(rig.calls.setModel("s2", "opus")).message)
        rig.refuse(404, "no_session", null)
        assertEquals("err_model", callsFailure(rig.calls.setModel("s1", "opus")).message)
        assertTrue(rig.sends.isEmpty())
    }

    @Test
    fun setCodexModelsNextTurnIsOnlyNextTurn() = callsTest { rig ->
        rig.answer("""{"applies":"on_resume","model":"gpt-x"}""")
        assertEquals(ModelSwitch("gpt-x", false), rig.calls.setCodexModel("s1", "gpt", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/model", """{"model":"gpt"}""")
        assertEquals("gpt-x", rig.state.wire("s1")!!.model)
        rig.answer("""{"applies":"next_turn"}""")
        assertEquals(ModelSwitch("gpt", true), rig.calls.setCodexModel("s1", "gpt", "high").getOrThrow())
        rig.refuse(409, "confirm_paid", null)
        assertEquals("err_model", callsFailure(rig.calls.setCodexModel("s1", "gpt", null)).message)
    }

    // ── menus ──

    @Test
    fun answerMenuTellsTheChatsFirstAndEscCancels() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.answerMenu("s1", "m1", null).getOrThrow()
        assertEquals(listOf("s1"), rig.menus)
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","cancel":true}""")
        rig.answer("{}")
        rig.calls.answerMenu("s2", "m2", 0).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s2/menu", """{"menuId":"m2","choice":0,"alt":false}""")
        rig.refuse(500, "x", null)
        assertEquals("err_generic", callsFailure(rig.calls.answerMenu("s1", "m1", 1)).message)
        assertEquals(listOf("s1", "s2", "s1"), rig.menus)
    }

    @Test
    fun answerMenuFromTellsMovedAndFailedApart() = callsTest { rig ->
        rig.answer("{}")
        assertEquals(NotifySent.Ok, rig.calls.answerMenuFrom("s1", "m1", 2, null))
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","choice":2,"alt":false}""")
        rig.refuse(409, "menu_gone", "Gone")
        assertEquals(NotifySent.Moved, rig.calls.answerMenuFrom("s1", "m1", 2, 5L))
        rig.refuse(409, "other", "Other")
        assertEquals(NotifySent.Failed, rig.calls.answerMenuFrom("s1", "m1", 2, 5L))
        rig.refuse(401, null, null)
        assertEquals(NotifySent.Failed, rig.calls.answerMenuFrom("s1", "m1", 2, 5L))
        assertEquals(1, rig.unpaired)
        assertEquals(4, rig.menus.size)
        assertTrue(rig.toasts.isEmpty())
    }

    @Test
    fun menuStepSendsAStepOrAMoveOfOne() = callsTest { rig ->
        repeat(4) { rig.answer("{}") }
        rig.calls.menuStep("s1", "m1", step = 3).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","step":3}""")
        rig.calls.menuStep("s1", "m1").getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","move":1}""")
        rig.calls.menuStep("s1", "m1", move = 7).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","move":1}""")
        rig.calls.menuStep("s1", "m1", move = 0, step = 1).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s1/menu", """{"menuId":"m1","step":1}""")
        assertTrue(rig.menus.isEmpty())
    }

    // ── stop, restart, delete ──

    @Test
    fun restartSessionOnAnOlderServerSaysSoWithoutUnpairing() = callsTest { rig ->
        rig.refuse(404, "not_found", "Route not found")
        val e = callsFailure(rig.calls.restartSession("s1"))
        assertEquals("err_restart_older", e.message)
        rig.refuse(404, null, null)
        assertEquals("err_restart_older", callsFailure(rig.calls.restartSession("s1")).message)
        rig.refuse(404, "no_session", "No such session")
        assertEquals("No such session", callsFailure(rig.calls.restartSession("s1")).message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun respawnOutdatedReadsTheResults() = callsTest { rig ->
        val answer = """{"results":[{"sessionId":"s1","ok":true,"said":"fine"},{"sessionId":"s2","ok":false,"said":"no"}]}"""
        rig.answer(answer)
        assertEquals(OutdatedJobs.results(JSONObject(answer)), rig.calls.respawnOutdated(listOf("s1", "s2")).getOrThrow())
    }

    @Test
    fun deleteSessionForgetsItWhenTheAnswerCarriesNone() = callsTest { rig ->
        rig.answer("""{"ok":true}""")
        rig.calls.deleteSession("s2").getOrThrow()
        assertNull(rig.state.wire("s2"))
        assertNull(rig.state.session("s2"))
    }

    @Test
    fun deleteSessionKeepsTheSessionTheAnswerCarries() = callsTest { rig ->
        rig.answer(withSession("s2", ""","state":"ended""""))
        rig.calls.deleteSession("s2").getOrThrow()
        assertEquals("ended", rig.state.wire("s2")!!.state)
    }

    @Test
    fun deleteSessionOnAnOlderServerSaysSo() = callsTest { rig ->
        rig.refuse(400, "not_agents", "Only jobs")
        assertEquals("err_delete_older", callsFailure(rig.calls.deleteSession("s1")).message)
        assertTrue(rig.state.wire("s1") != null)
    }

    // ── start ──

    @Test
    fun startInANewProjectWithFiles() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val req = NewSessionRequest(
            projectPath = "/ignored", newProject = "  fresh ", prompt = "hi", providerId = null, model = null, permissionMode = "plan",
            files = listOf(Attachment("/up/a", "a", null, 1), Attachment("/up/b", "b", null, 2)), effort = "high",
        )
        assertEquals("s9", rig.calls.start(req).getOrThrow())
        callsAssertRequest(
            rig.take(), "POST", "/v1/sessions",
            """{"prompt":"hi","permissionMode":"plan","newProject":{"name":"fresh","git":true},"effort":"high","attachments":["/up/a","/up/b"]}""",
        )
    }

    @Test
    fun startForCodexLeavesTheProviderOut() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val req = NewSessionRequest("/p", null, "hi", "p1", "gpt", "read-only", agent = AgentKind.CODEX, effort = "low")
        rig.calls.start(req).getOrThrow()
        callsAssertRequest(
            rig.take(), "POST", "/v1/sessions",
            """{"prompt":"hi","permissionMode":"read-only","projectPath":"/p","agent":"codex","effort":"low","model":"gpt"}""",
        )
    }

    @Test
    fun startWithoutASessionInTheAnswerFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_start", callsFailure(rig.calls.start(NewSessionRequest("/p", null, "hi", null, null, "default"))).message)
        rig.answer("""{"session":{"title":"no id"}}""")
        assertEquals("err_start", callsFailure(rig.calls.start(NewSessionRequest("/p", null, "hi", null, null, "default"))).message)
    }

    // ── terminal and open ──

    @Test
    fun terminalGivesATicketOnTheRouteInUse() = callsTest { rig ->
        rig.answer("""{"url":"wss://127.0.0.1:9/term/1"}""")
        val t = rig.calls.terminal("s1").getOrThrow()
        val expected = TermTicket.of("wss://127.0.0.1:9/term/1", rig.api.route())
        assertEquals(expected.url, t.url)
        assertSame(expected.client, t.client)
    }

    @Test
    fun terminalWithoutAUrlFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_terminal", callsFailure(rig.calls.terminal("s1")).message)
    }

    @Test
    fun openOnMacGivesTheAppAndWhetherItWasOpen() = callsTest { rig ->
        rig.answer("""{"app":"iTerm","already":"true"}""")
        assertEquals("iTerm" to true, rig.calls.openOnMac("s1").getOrThrow())
        rig.answer("{}")
        assertEquals("Terminal" to false, rig.calls.openOnMac("s1").getOrThrow())
    }

    // ── provider, blocked, auto-continue, mcp ──

    @Test
    fun switchProviderGivesTheAppliedIdElseTheSessions() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("s1", rig.calls.switchProvider("s1", "p1").getOrThrow())
        rig.answer(withSession("s8"))
        assertEquals("s8", rig.calls.switchProvider("s1", "p1").getOrThrow())
    }

    @Test
    fun blockedCallsAreReadFromEachAnswer() = callsTest { rig ->
        val answer = """{"blocked":[{"id":"b1","sessionId":"s1","tool":"Bash","target":"rm","reason":"no","at":5}]}"""
        val expected = BlockedWire.list(JSONObject(answer))
        rig.answer(answer)
        assertEquals(expected, rig.calls.blocked("s1").getOrThrow())
        rig.answer(withSession("s1", top = ""","blocked":[{"id":"b1","sessionId":"s1","tool":"Bash","target":"rm","reason":"no","at":5}]"""))
        assertEquals(expected, rig.calls.retryBlocked("s1", "b1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s1")!!.title)
        rig.answer(answer)
        assertEquals(expected, rig.calls.dismissBlocked("s1", "b1").getOrThrow())
    }

    @Test
    fun autoContinueAppliesTheSession() = callsTest { rig ->
        rig.answer(withSession("s2"))
        rig.calls.autoContinue("s2", false).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/v1/sessions/s2/auto-continue", """{"on":false}""")
        assertEquals("Applied", rig.state.wire("s2")!!.title)
    }

    @Test
    fun sessionMcpOnAnOlderServerIsTooOld() = callsTest { rig ->
        rig.refuse(404, null, null)
        val e = callsFailure(rig.calls.sessionMcp("s1"))
        assertTrue(e is SessionMcpTooOld)
        assertEquals("sm_too_old", e.message)
        rig.refuse(404, "no_session", "No such session")
        val e2 = callsFailure(rig.calls.sessionMcp("s1"))
        assertFalse(e2 is SessionMcpTooOld)
        assertEquals("No such session", e2.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun sessionMcpReadsTheAnswer() = callsTest { rig ->
        val answer = """{"servers":[{"name":"x"}]}"""
        rig.answer(answer)
        assertEquals(SessionMcpReply.wire(JSONObject(answer)), rig.calls.sessionMcp("s1").getOrThrow())
    }
}
