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
        """{"chat":${CallsData.session(id, "Applied", extra)}$top}"""

    // ── protocol 2 (Change 4) ──

    @Test
    fun answersAndRefusalsInTheOldWireNamesAreNoLongerRead() = callsTest { rig ->
        // The session under the old key `session`, the old `applies` and `model`: none of them is read.
        rig.answer("""{"session":${CallsData.session("s1", "Old names")},"applies":"next_turn","model":"m-old-name"}""")
        assertEquals(LlmChange("m-asked", false), rig.calls.setModel("s1", "m-asked").getOrThrow())
        assertEquals("One", rig.state.wire("s1")!!.heading)
        assertEquals("m-asked", rig.state.wire("s1")!!.llm)
        // The old word under the new key no longer matches.
        rig.answer("""{"takesEffect":"next_turn"}""")
        assertFalse(rig.calls.setMode("s1", "plan").getOrThrow())
        // A refusal in the old envelope: neither its code nor its message is read.
        rig.answer("""{"error":{"code":"confirm_paid","message":"Costs money"}}""", 409)
        val e = callsFailure(rig.calls.setModel("s1", "opus"))
        assertFalse(e is PaidLlm)
        assertEquals("fault_llm", e.message)
        // The old code in the new envelope isn't the paid-model question either.
        rig.refuse(409, "confirm_paid", "Costs money")
        assertFalse(callsFailure(rig.calls.setModel("s1", "opus")) is PaidLlm)
        // A send-later list under the old `items`: no list.
        rig.answer("""{"items":[]}""")
        assertEquals("fault_general", callsFailure(rig.calls.loadScheduled()).message)
    }

    // ── upload ──

    @Test
    fun uploadReadsTheAttachment() = callsTest { rig ->
        val answer = """{"upload":{"location":"/up/a.png","handle":"a.png","mediaType":"image/png","byteCount":3}}"""
        rig.answer(answer)
        val got = rig.calls.upload(Transfer("a.png", "image/png", 3) { it.write(byteArrayOf(1, 2, 3)) }).getOrThrow()
        assertEquals(Decode.enclosure(JSONObject(answer).getJSONObject("upload")), got)
        val req = rig.take()
        assertEquals(3L, req.bodySize)
        assertEquals("image/png", req.getHeader("Content-Type"))
    }

    @Test
    fun uploadWithoutAnAttachmentFailsWithTheFallback() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("fault_transfer", callsFailure(rig.calls.upload(Transfer("a", "text/plain", 0) {})).message)
        rig.answer("""{"upload":{"handle":"no path"}}""")
        assertEquals("fault_transfer", callsFailure(rig.calls.upload(Transfer("a", "text/plain", 0) {})).message)
    }

    // ── interrupt ──

    @Test
    fun interruptPostsInTheBackground() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.interrupt("s1")
        assertEquals(0, rig.server.requestCount)
        callsWaitFor { rig.server.requestCount == 1 }
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/halt", "{}")
        assertTrue(rig.toasts.isEmpty())
    }

    @Test
    fun interruptFailingToastsTheWords() = callsTest { rig ->
        rig.refuse(500, "occupied", null)
        rig.calls.interrupt("s1")
        callsWaitFor { rig.toasts.isNotEmpty() }
        assertEquals(listOf("fault_cut"), rig.toasts)
    }

    @Test
    fun interruptFailingWithA401UnpairsAndToastsWithTheServersWords() = callsTest { rig ->
        rig.refuse(500, "occupied", "Busy now")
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
        assertTrue(rig.state.wire("s1")!!.pausedAway)
        rig.answer("{}")
        assertEquals("s1", rig.calls.resume("s1").getOrThrow())
        assertFalse(rig.state.wire("s1")!!.pausedAway)
        rig.answer(withSession("s5"))
        assertEquals("s5", rig.calls.resume("s1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s5")!!.heading)
    }

    // ── reopen (Change 3) ──

    @Test
    fun reopenGivesTheAppliedIdAndPatchesNothingElse() = callsTest { rig ->
        assertTrue(rig.state.wire("s1")!!.pausedAway)
        rig.answer("{}")
        assertEquals("s1", rig.calls.reopen("s1").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/pick-up", "{}")
        assertTrue("reopen patches nothing", rig.state.wire("s1")!!.pausedAway)
        rig.answer(withSession("s5"))
        assertEquals("s5", rig.calls.reopen("s1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s5")!!.heading)
        assertTrue(rig.state.wire("s1")!!.pausedAway)
    }

    @Test
    fun reopenRefusedWithFolderGoneFailsWithTheServersOwnWords() = callsTest { rig ->
        rig.refuse(409, "folder_gone", "The folder /p/app is gone")
        val e = callsFailure(rig.calls.reopen("s1"))
        assertTrue(e is StationException)
        assertEquals("The folder /p/app is gone", e.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun continueAfterLimitSaysWhyAndGivesTheAppliedId() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("s2", rig.calls.continueAfterLimit("s2").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s2/proceed", """{"cause":"cap_hit"}""")
        rig.answer(withSession("s6"))
        assertEquals("s6", rig.calls.continueAfterLimit("s2").getOrThrow())
    }

    // ── asides and rules ──

    @Test
    fun askAsideWithoutAnAsideFails() = callsTest { rig ->
        rig.answer("{}")
        val e = callsFailure(rig.calls.askAside("s1", "q"))
        assertTrue(e is StationException)
        assertEquals("aside_err_ask", e.message)
    }

    @Test
    fun asideReadsTheAsideAndNoneIsASuccess() = callsTest { rig ->
        val answer = """{"aside":{"ref":"b1","inquiry":"why","condition":"replied","posedTime":5}}"""
        rig.answer(answer)
        assertEquals(AsideWire.of(JSONObject(answer)), rig.calls.aside("s1").getOrThrow())
        rig.answer("{}")
        assertNull(rig.calls.aside("s1").getOrThrow())
    }

    @Test
    fun permissionRulesReadsTheAnswer() = callsTest { rig ->
        val answer = """{"policies":[{"policy":"Bash(ls)"}]}"""
        rig.answer(answer)
        assertEquals(PermissionRulesWire.of(JSONObject(answer)), rig.calls.permissionRules("s1").getOrThrow())
    }

    // ── mode and effort ──

    @Test
    fun setModeSaysWhetherItAppliesNextTurn() = callsTest { rig ->
        rig.answer(withSession("s1", ""","askMode":"bypassPermissions"""", ""","takesEffect":"following_round""""))
        assertTrue(rig.calls.setMode("s1", "bypassPermissions").getOrThrow())
        assertEquals("bypassPermissions", rig.state.wire("s1")!!.askMode)
        rig.answer("""{"takesEffect":"immediately"}""")
        assertFalse(rig.calls.setMode("s1", "plan").getOrThrow())
    }

    @Test
    fun setEffortSendsConfirmOnlyWhenOnAndSaysNextTurn() = callsTest { rig ->
        rig.answer("""{"takesEffect":"following_round"}""")
        assertTrue(rig.calls.setEffort("s1", "max").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/depth", """{"depth":"max"}""")
        rig.answer(withSession("s1", ""","depth":"low""""))
        assertFalse(rig.calls.setEffort("s1", "low").getOrThrow())
        assertEquals("low", rig.state.wire("s1")!!.effort)
    }

    @Test
    fun setEffortsConfirmSwitchIsTheQuestionAsked() = callsTest { rig ->
        rig.refuse(409, "confirm_switch", "No, go back") { put("heading", "Change effort level?"); put("caution", org.json.JSONArray().put("It restarts")) }
        val e = callsFailure(rig.calls.setEffort("s1", "low"))
        assertTrue(e is SwitchAsked)
        e as SwitchAsked
        assertEquals("Change effort level?", e.title)
        assertEquals(listOf("It restarts"), e.warning)
        assertEquals("No, go back", e.message)
    }

    @Test
    fun setEffortConfirmedSendsOkToSwitch() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.setEffort("s1", "low", confirmSwitch = true).getOrThrow()
        val req = rig.take()
        val sentText = req.body.clone().readUtf8()
        callsAssertRequest(req, "POST", "/api/chats/s1/depth", """{"depth":"low","okToSwitch":true}""")
        assertFalse(org.json.JSONObject(sentText).has("confirmSwitch"))
    }

    @Test
    fun setModelConfirmedSendsOkToSwitch() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.setModel("s1", "opus", confirmSwitch = true).getOrThrow()
        val req = rig.take()
        val sentText = req.body.clone().readUtf8()
        callsAssertRequest(req, "POST", "/api/chats/s1/llm", """{"llm":"opus","okToSwitch":true}""")
        assertFalse(org.json.JSONObject(sentText).has("confirmSwitch"))
    }

    @Test
    fun setEffortsOther409IsTheUsualFailure()= callsTest { rig ->
        rig.refuse(409, "occupied", null)
        val e = callsFailure(rig.calls.setEffort("s1", "low"))
        assertFalse(e is SwitchAsked)
        assertEquals("err_effort", e.message)
    }

    // ── model ──

    @Test
    fun setModelSendsNullForTheDefaultAndNoFlagsWhenOff() = callsTest { rig ->
        rig.answer("{}")
        assertEquals(LlmChange(null, false), rig.calls.setModel("s1", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/llm", """{"llm":null}""")
        assertEquals("m-old", rig.state.wire("s1")!!.llm)
    }

    @Test
    fun setModelFollowsTheAnswersModelAndPatchesTheChip() = callsTest { rig ->
        rig.answer("""{"llm":"m-server","takesEffect":"on_resume"}""")
        assertEquals(LlmChange("m-server", true), rig.calls.setModel("s1", "m-asked").getOrThrow())
        assertEquals("m-server", rig.state.wire("s1")!!.llm)
        rig.answer("""{"llm":"  ","takesEffect":"following_round"}""")
        assertEquals(LlmChange("m-asked", true), rig.calls.setModel("s1", "m-asked").getOrThrow())
        assertEquals("m-asked", rig.state.wire("s1")!!.llm)
        rig.answer("""{"takesEffect":"immediately"}""")
        assertEquals(LlmChange("m-3", false), rig.calls.setModel("s1", "m-3").getOrThrow())
    }

    @Test
    fun setModelAppliesTheSessionThenPatchesWhenItDiffers() = callsTest { rig ->
        rig.answer(withSession("s1", ""","llm":"m-session"""", ""","llm":"m-answer""""))
        rig.calls.setModel("s1", "x").getOrThrow()
        assertEquals("Applied", rig.state.wire("s1")!!.heading)
        assertEquals("m-answer", rig.state.wire("s1")!!.llm)
    }

    @Test
    fun setModelsConfirmPaidIsAPaidModelWithTheServersWords() = callsTest { rig ->
        rig.refuse(409, "paid_needs_ok", "This one costs money")
        val e = callsFailure(rig.calls.setModel("s1", "opus"))
        assertTrue(e is PaidLlm)
        assertEquals("This one costs money", e.message)
        rig.refuse(409, "paid_needs_ok", null)
        val e2 = callsFailure(rig.calls.setModel("s1", "opus"))
        assertTrue(e2 is PaidLlm)
        assertEquals("llm_billed_q", e2.message)
    }

    @Test
    fun setModelsConfirmSwitchIsTheQuestionAsked() = callsTest { rig ->
        rig.refuse(409, "confirm_switch", "Go back")
        assertTrue(callsFailure(rig.calls.setModel("s1", "opus")) is SwitchAsked)
    }

    @Test
    fun setModelOnAnOlderServerTypesModelIntoTheTerminal() = callsTest { rig ->
        rig.refuse(404, "nothing_there", "Not found")
        assertEquals(LlmChange("opus", false), rig.calls.setModel("s1", "opus").getOrThrow())
        assertEquals(listOf("s1" to "/model opus"), rig.sends)
        rig.refuse(404, "nothing_there", "Not found")
        assertEquals(LlmChange(null, false), rig.calls.setModel("s1", null).getOrThrow())
        assertEquals("s1" to "/model default", rig.sends.last())
    }

    @Test
    fun setModelsTerminalFallbackFailsAsTheSendFailed() = callsTest { rig ->
        val sendFailure = StationException("send failed")
        rig.sendResult = Result.failure(sendFailure)
        rig.refuse(404, "nothing_there", "Not found")
        assertSame(sendFailure, callsFailure(rig.calls.setModel("s1", "opus")))
    }

    @Test
    fun setModelsOlderServerFallbackNeedsATerminalAndTheRoutersCode() = callsTest { rig ->
        rig.refuse(404, "nothing_there", null)
        assertEquals("fault_llm", callsFailure(rig.calls.setModel("s2", "opus")).message)
        rig.refuse(404, "chat_missing", null)
        assertEquals("fault_llm", callsFailure(rig.calls.setModel("s1", "opus")).message)
        assertTrue(rig.sends.isEmpty())
    }

    @Test
    fun setCodexModelsNextTurnIsOnlyNextTurn() = callsTest { rig ->
        rig.answer("""{"takesEffect":"on_resume","llm":"gpt-x"}""")
        assertEquals(LlmChange("gpt-x", false), rig.calls.setCodexModel("s1", "gpt", null).getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/llm", """{"llm":"gpt"}""")
        assertEquals("gpt-x", rig.state.wire("s1")!!.llm)
        rig.answer("""{"takesEffect":"following_round"}""")
        assertEquals(LlmChange("gpt", true), rig.calls.setCodexModel("s1", "gpt", "high").getOrThrow())
        rig.refuse(409, "paid_needs_ok", null)
        assertEquals("fault_llm", callsFailure(rig.calls.setCodexModel("s1", "gpt", null)).message)
    }

    // ── menus ──

    @Test
    fun answerMenuTellsTheChatsFirstAndEscCancels() = callsTest { rig ->
        rig.answer("{}")
        rig.calls.answerMenu("s1", "m1", null).getOrThrow()
        assertEquals(listOf("s1"), rig.menus)
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","backOut":true}""")
        rig.answer("{}")
        rig.calls.answerMenu("s2", "m2", 0).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/chats/s2/dialog", """{"dialogRef":"m2","selection":0,"alternate":false}""")
        rig.refuse(500, "x", null)
        assertEquals("fault_general", callsFailure(rig.calls.answerMenu("s1", "m1", 1)).message)
        assertEquals(listOf("s1", "s2", "s1"), rig.menus)
    }

    @Test
    fun answerMenuFromTellsMovedAndFailedApart() = callsTest { rig ->
        rig.answer("{}")
        assertEquals(NotifySent.Ok, rig.calls.answerMenuFrom("s1", "m1", 2, null))
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","selection":2,"alternate":false}""")
        rig.refuse(409, "dialog_closed", "Gone")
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
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","page":3}""")
        rig.calls.menuStep("s1", "m1").getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","shift":1}""")
        rig.calls.menuStep("s1", "m1", move = 7).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","shift":1}""")
        rig.calls.menuStep("s1", "m1", move = 0, step = 1).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/chats/s1/dialog", """{"dialogRef":"m1","page":1}""")
        assertTrue(rig.menus.isEmpty())
    }

    // ── stop, restart, delete ──

    @Test
    fun restartSessionOnAnOlderServerSaysSoWithoutUnpairing() = callsTest { rig ->
        rig.refuse(404, "nothing_there", "Route not found")
        val e = callsFailure(rig.calls.restartSession("s1"))
        assertEquals("err_restart_older", e.message)
        rig.refuse(404, null, null)
        assertEquals("err_restart_older", callsFailure(rig.calls.restartSession("s1")).message)
        rig.refuse(404, "chat_missing", "No such session")
        assertEquals("No such session", callsFailure(rig.calls.restartSession("s1")).message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun respawnOutdatedReadsTheResults() = callsTest { rig ->
        val answer = """{"hits":[{"ref":"s1","success":true,"spokenText":"fine"},{"ref":"s2","success":false,"spokenText":"no"}]}"""
        rig.answer(answer)
        assertEquals(OutdatedJobs.results(JSONObject(answer)), rig.calls.respawnOutdated(listOf("s1", "s2")).getOrThrow())
    }

    @Test
    fun deleteSessionForgetsItWhenTheAnswerCarriesNone() = callsTest { rig ->
        rig.answer("""{"success":true}""")
        rig.calls.deleteSession("s2").getOrThrow()
        assertNull(rig.state.wire("s2"))
        assertNull(rig.state.session("s2"))
    }

    @Test
    fun deleteSessionKeepsTheSessionTheAnswerCarries() = callsTest { rig ->
        rig.answer(withSession("s2", ""","condition":"over""""))
        rig.calls.deleteSession("s2").getOrThrow()
        assertEquals("over", rig.state.wire("s2")!!.condition)
    }

    @Test
    fun deleteSessionOnAnOlderServerSaysSo() = callsTest { rig ->
        rig.refuse(400, "not_job_mode", "Only jobs")
        assertEquals("err_delete_older", callsFailure(rig.calls.deleteSession("s1")).message)
        assertTrue(rig.state.wire("s1") != null)
    }

    // ── start ──

    @Test
    fun startInANewProjectWithFiles() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val req = ChatOrder(
            workspacePath = "/ignored", createWorkspace = "  fresh ", firstWords = "hi", backendRef = null, llm = null, askMode = "plan",
            documents = listOf(Enclosure("/up/a", "a", null, 1), Enclosure("/up/b", "b", null, 2)), depth = "high",
        )
        assertEquals("s9", rig.calls.start(req).getOrThrow())
        callsAssertRequest(
            rig.take(), "POST", "/api/chats",
            """{"prompt":"hi","askMode":"plan","createWorkspace":{"handle":"fresh","isRepo":true},"depth":"high","uploads":["/up/a","/up/b"]}""",
        )
    }

    @Test
    fun startForCodexLeavesTheProviderOut() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val req = ChatOrder("/p", null, "hi", "p1", "gpt", "read-only", engine = EngineKind.CODEX, depth = "low")
        rig.calls.start(req).getOrThrow()
        callsAssertRequest(
            rig.take(), "POST", "/api/chats",
            """{"prompt":"hi","askMode":"read-only","workspacePath":"/p","engine":"codex","depth":"low","llm":"gpt"}""",
        )
    }

    @Test
    fun startWithoutASessionInTheAnswerFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("fault_begin", callsFailure(rig.calls.start(ChatOrder("/p", null, "hi", null, null, "default"))).message)
        rig.answer("""{"chat":{"heading":"no id"}}""")
        assertEquals("fault_begin", callsFailure(rig.calls.start(ChatOrder("/p", null, "hi", null, null, "default"))).message)
    }

    @Test
    fun change11AStartTrustingItsFolderSendsTodaysBodyPlusTrustWorkspaceAndConfirmRun() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val req = ChatOrder("/p", null, " hi ", "p1", "opus", "default", depth = "high", trustWorkspace = "/p")
        assertEquals("s9", rig.calls.start(req).getOrThrow())
        callsAssertRequest(
            rig.take(), "POST", "/api/chats",
            """{"prompt":"hi","askMode":"default","workspacePath":"/p","backendRef":"p1","depth":"high","llm":"opus","trustWorkspace":"/p","confirmRun":true}""",
        )
    }

    @Test
    fun change11AStartWithoutTrustWorkspaceSendsExactlyTodaysBody() = callsTest { rig ->
        rig.answer(withSession("s9"))
        rig.calls.start(ChatOrder("/p", null, "hi", "p1", "opus", "default", depth = "high")).getOrThrow()
        val r = rig.take()
        val body = JSONObject(r.body.clone().readUtf8())
        callsAssertRequest(
            r, "POST", "/api/chats",
            """{"prompt":"hi","askMode":"default","workspacePath":"/p","backendRef":"p1","depth":"high","llm":"opus"}""",
        )
        assertFalse(body.has("trustWorkspace"))
        assertFalse(body.has("confirmRun"))
    }

    @Test
    fun change11AFolderClaudeCodeHasntTrustedFailsWithTheQuestion() = callsTest { rig ->
        rig.refuse(409, "folder_untrusted", "Do you trust the files in this folder?") {
            put("directory", "/srv/p")
            put("caution", org.json.JSONArray().put("Claude Code may read files here.").put("Hooks and MCP servers run."))
        }
        val e = callsFailure(rig.calls.start(ChatOrder("/srv/p", null, "hi", null, null, "default")))
        assertTrue(e is FolderTrustAsked)
        e as FolderTrustAsked
        assertEquals("/srv/p", e.folder)
        assertEquals(listOf("Claude Code may read files here.", "Hooks and MCP servers run."), e.words)
        assertEquals("Do you trust the files in this folder?", e.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun change11FolderUntrustedWithoutADirectoryFailsAsAnyRefusalDoes() = callsTest { rig ->
        rig.refuse(409, "folder_untrusted", "Not trusted") { put("caution", org.json.JSONArray().put("words")) }
        val e = callsFailure(rig.calls.start(ChatOrder("/p", null, "hi", null, null, "default")))
        assertFalse(e is FolderTrustAsked)
        assertTrue(e is StationException)
        assertEquals("Not trusted", e.message)
    }

    @Test
    fun change11TrustRefusedFailsWithTheServersSentence() = callsTest { rig ->
        rig.refuse(409, "trust_refused", "Couldn't trust that folder") { put("directory", "/p") }
        val e = callsFailure(rig.calls.start(ChatOrder("/p", null, "hi", null, null, "default", trustWorkspace = "/p")))
        assertFalse(e is FolderTrustAsked)
        assertTrue(e is StationException)
        assertEquals("Couldn't trust that folder", e.message)
    }

    @Test
    fun change12AnIsolatedStartSendsTodaysBodyPlusTheIsolatedKeys() = callsTest { rig ->
        rig.answer(withSession("s9"))
        val ask = IsolatedAsk(Isolation.LAN, listOf(IsolatedFolder("/srv/data", false), IsolatedFolder("/srv/out", true)))
        val req = ChatOrder("/p", null, " hi ", "p1", "opus", "default", depth = "high", isolated = ask)
        assertEquals("s9", rig.calls.start(req).getOrThrow())
        callsAssertRequest(
            rig.take(), "POST", "/api/chats",
            """{"prompt":"hi","askMode":"default","workspacePath":"/p","backendRef":"p1","depth":"high","llm":"opus",""" +
                """"isIsolated":true,"isolatedNetwork":"lan","isolatedFolders":[""" +
                """{"location":"/srv/data","isWritable":false},{"location":"/srv/out","isWritable":true}],""" +
                """"confirmIsolated":true}""",
        )
    }

    @Test
    fun change12AStartWithoutAnIsolatedAskSendsExactlyTodaysBody() = callsTest { rig ->
        rig.answer(withSession("s9"))
        rig.calls.start(ChatOrder("/p", null, "hi", "p1", "opus", "default", depth = "high")).getOrThrow()
        val r = rig.take()
        val body = JSONObject(r.body.clone().readUtf8())
        callsAssertRequest(
            r, "POST", "/api/chats",
            """{"prompt":"hi","askMode":"default","workspacePath":"/p","backendRef":"p1","depth":"high","llm":"opus"}""",
        )
        for (key in listOf("isIsolated", "isolatedNetwork", "isolatedFolders", "confirmIsolated")) {
            assertFalse(key, body.has(key))
        }
    }

    @Test
    fun change12AnIsolatedStartTheServerRefusesFailsWithTheServersSentence() = callsTest { rig ->
        rig.refuse(409, "isolated_token_missing", "Sign in on the server before starting an isolated session")
        val req = ChatOrder("/p", null, "hi", null, null, "default", isolated = IsolatedAsk())
        val e = callsFailure(rig.calls.start(req))
        assertFalse(e is FolderTrustAsked)
        assertTrue(e is StationException)
        assertEquals("Sign in on the server before starting an isolated session", e.message)
        assertEquals(0, rig.unpaired)
    }

    // ── terminal and open ──

    @Test
    fun terminalGivesATicketOnTheRouteInUse() = callsTest { rig ->
        rig.answer("""{"link":"wss://127.0.0.1:9/term/1"}""")
        val t = rig.calls.terminal("s1").getOrThrow()
        val expected = TtyPass.forLane("wss://127.0.0.1:9/term/1", rig.api.lane())
        assertEquals(expected.link, t.link)
        assertSame(expected.http, t.http)
    }

    @Test
    fun terminalWithoutAUrlFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("fault_tty", callsFailure(rig.calls.terminal("s1")).message)
    }

    @Test
    fun openOnMacGivesTheAppAndWhetherItWasOpen() = callsTest { rig ->
        rig.answer("""{"program":"iTerm","beforehand":"true"}""")
        assertEquals("iTerm" to true, rig.calls.openOnMac("s1").getOrThrow())
        rig.answer("{}")
        assertEquals("Terminal" to false, rig.calls.openOnMac("s1").getOrThrow())
        rig.answer("""{"latestApk":"iTerm","beforehand":"true"}""")
        assertEquals("Terminal" to true, rig.calls.openOnMac("s1").getOrThrow())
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
        val answer = """{"stoppedCalls":[{"ref":"b1","chatRef":"s1","function":"Bash","aim":"rm","cause":"no","moment":5}]}"""
        val expected = BlockedWire.list(JSONObject(answer))
        rig.answer(answer)
        assertEquals(expected, rig.calls.blocked("s1").getOrThrow())
        rig.answer(withSession("s1", top = ""","stoppedCalls":[{"ref":"b1","chatRef":"s1","function":"Bash","aim":"rm","cause":"no","moment":5}]"""))
        assertEquals(expected, rig.calls.retryBlocked("s1", "b1").getOrThrow())
        assertEquals("Applied", rig.state.wire("s1")!!.heading)
        rig.answer(answer)
        assertEquals(expected, rig.calls.dismissBlocked("s1", "b1").getOrThrow())
    }

    @Test
    fun autoContinueAppliesTheSession() = callsTest { rig ->
        rig.answer(withSession("s2"))
        rig.calls.autoContinue("s2", false).getOrThrow()
        callsAssertRequest(rig.take(), "POST", "/api/chats/s2/carry-on", """{"engaged":false}""")
        assertEquals("Applied", rig.state.wire("s2")!!.heading)
    }

    @Test
    fun sessionMcpOnAnOlderServerIsTooOld() = callsTest { rig ->
        rig.refuse(404, null, null)
        val e = callsFailure(rig.calls.sessionMcp("s1"))
        assertTrue(e is SessionMcpTooOld)
        assertEquals("sm_too_old", e.message)
        rig.refuse(404, "chat_missing", "No such session")
        val e2 = callsFailure(rig.calls.sessionMcp("s1"))
        assertFalse(e2 is SessionMcpTooOld)
        assertEquals("No such session", e2.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun sessionMcpReadsTheAnswer() = callsTest { rig ->
        val answer = """{"connectors":[{"handle":"x"}]}"""
        rig.answer(answer)
        assertEquals(SessionMcpReply.wire(JSONObject(answer)), rig.calls.sessionMcp("s1").getOrThrow())
    }
}
