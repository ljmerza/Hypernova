package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.files.parseFolderPage
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.activity.Fetched
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec "Tests", 7: one member of each part, through LiveHub, reaching the server as that part does. */
class LiveHubDelegationTest {
    private val rig = LiveRig()

    @After
    fun tearDown() = rig.close()

    private fun connected(): LiveHub = rig.make().also(rig::connect)

    private fun withSession(more: JSONObject.() -> Unit) {
        rig.server.snapshot = LiveJson.snapshot(
            sessions = listOf(LiveJson.session("s1", "Fix the parser", more = more), LiveJson.session("s2", "Write the docs", at = LiveJson.NOW - 120_000)),
            approvals = listOf(LiveJson.approval("a1", "s1", "npm test"), LiveJson.approval("a2", "s1", "npm run lint", createdAt = LiveJson.NOW + 1)),
        )
    }

    // ── The actions ──

    @Test
    fun setModeGoesToTheServerAndItsAnswerToTheState() {
        val hub = connected()
        rig.server.reply("POST", "/v1/sessions/s1/mode", 200,
            JSONObject().put("applies", "next_turn").put("session", LiveJson.session("s1", "Fix the parser") { put("permissionMode", "plan") }).toString())
        assertEquals(Result.success(true), rig.call { hub.setMode("s1", "plan") })
        assertEquals("plan", rig.server.seen("POST", "/v1/sessions/s1/mode").single().json.getString("permissionMode"))
        assertEquals("plan", hub.session("s1")?.mode)
    }

    @Test
    fun reopenPostsResumeAndResolvesTheSessionInTheAnswer() {
        // Change 2: reopen is the actions' (HubCalls.reopen), not the interface's unsupported failure.
        val hub = connected()
        rig.server.reply("POST", "/v1/sessions/s1/resume", 200,
            JSONObject().put("session", LiveJson.session("s1r", "Fix the parser, reopened", at = LiveJson.NOW)).toString())
        assertEquals(Result.success("s1r"), rig.call { hub.reopen("s1") })
        assertEquals(1, rig.server.count("POST", "/v1/sessions/s1/resume"))
        assertEquals(0, rig.server.count("POST", "/v1/sessions/s1/continue"))
        assertNotNull("the answer's session is the state's", hub.session("s1r"))
    }

    @Test
    fun answerApprovalAnswerSentAndAnswerAsyncPostTheDecision() {
        withSession {}
        val hub = connected()
        assertEquals(listOf("a1", "a2"), hub.waitingAsks("s1").map { it.id })

        assertTrue(rig.call { hub.answerApproval("a1", Answer.Allow) })
        assertEquals("allow", rig.server.seen("POST", "/v1/approvals/a1").single().json.getString("decision"))
        assertEquals(listOf("a2"), hub.pendingApprovals.map { it.id })

        val sent = hub.answerSent("a2", Answer.Deny)
        assertEquals(listOf<String>(), hub.waitingAsks("s1").map { it.id }) // marked answered at once
        assertEquals(NotifySent.Ok, rig.call { sent.await() })
        assertEquals("deny", rig.server.seen("POST", "/v1/approvals/a2").single().json.getString("decision"))

        rig.server.reply("POST", "/v1/approvals/a3", 409, """{"error":{"code":"resolved","message":"gone"}}""")
        assertEquals(NotifySent.Moved, rig.call { hub.answerSent("a3", Answer.Always).await() })

        rig.server.reply("POST", "/v1/approvals/a4", 200, "{}")
        val async = hub.answerAsync("a4", Answer.Session)
        assertTrue(rig.call { async.await() })
        assertEquals("session", rig.server.seen("POST", "/v1/approvals/a4").single().json.getString("decision"))
    }

    @Test
    fun answerMenuFromPostsTheChoiceAndSaysWhenTheMenuMoved() {
        val hub = connected()
        assertEquals(NotifySent.Ok, rig.call { hub.answerMenuFrom("s1", "m1", 2, 1234L) })
        val body = rig.server.seen("POST", "/v1/sessions/s1/menu").single().json
        assertEquals("m1", body.getString("menuId"))
        assertEquals(2, body.getInt("choice"))
        assertEquals(1234L, body.getLong("shownAt"))

        rig.server.reply("POST", "/v1/sessions/s2/menu", 409, """{"error":{"code":"menu_gone","message":"gone"}}""")
        assertEquals(NotifySent.Moved, rig.call { hub.answerMenuFrom("s2", "m2", 0, null) })
        assertFalse(rig.server.seen("POST", "/v1/sessions/s2/menu").single().json.has("shownAt"))

        assertTrue(rig.call { hub.answerMenu("s1", "m3", null) }.isSuccess)
        assertTrue(rig.server.seen("POST", "/v1/sessions/s1/menu").last().json.getBoolean("cancel"))
    }

    @Test
    fun forgetDeletesThisDevice() {
        val hub = connected()
        assertTrue(rig.call { hub.forget() }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/v1/devices/me"))

        rig.server.reply("DELETE", "/v1/devices/me", 500, """{"error":{"code":"x","message":"no"}}""")
        assertTrue(rig.call { hub.forget() }.isFailure)
    }

    @Test
    fun modelsAndOtherReadsComeFromTheServer() {
        // Each answer is read by the host's own reader: the expected value is that reader's result on the same answer.
        val hub = connected()
        val modelsAnswer = """{"providers":[{"providerId":"anthropic","source":"server"},{"providerId":"p2","source":"provider","error":"offline"}]}"""
        rig.server.reply("GET", "/v1/models", 200, modelsAnswer)
        assertEquals(ModelCatalog.wire(JSONObject(modelsAnswer)), rig.call { hub.models() }.getOrThrow())
        assertEquals(1, rig.server.count("GET", "/v1/models"))

        val hitsAnswer = """{"hits":[{"id":"s1","snippet":"parser"}],"partial":true}"""
        rig.server.reply("GET", "/v1/history/search", 200, hitsAnswer)
        assertEquals(HistorySearch.wire(JSONObject(hitsAnswer)), rig.call { hub.searchHistory(" parser ") }.getOrThrow())
        assertEquals("/v1/history/search?q=parser", rig.server.seen("GET", "/v1/history/search").single().path)

        val filesAnswer = """{"path":"/home/me","total":3}"""
        rig.server.reply("GET", "/v1/files", 200, filesAnswer)
        assertEquals(parseFolderPage(JSONObject(filesAnswer), "/home/me"), rig.call { hub.files("/home/me") }.getOrThrow())
        assertEquals("/v1/files?path=%2Fhome%2Fme", rig.server.seen("GET", "/v1/files").single().path)

        val foldersAnswer = """{"path":"/home/me/Projects","home":"/home/me"}"""
        rig.server.reply("GET", "/v1/folders", 200, foldersAnswer)
        assertEquals(FolderPick.wire(JSONObject(foldersAnswer)), rig.call { hub.folders("/home/me/Projects") }.getOrThrow())

        val codexAnswer = """{"models":[{"value":"gpt-5","name":"GPT-5","isDefault":true}]}"""
        rig.server.reply("GET", "/v1/codex/models", 200, codexAnswer)
        assertEquals(CodexWire.models(JSONObject(codexAnswer)), rig.call { hub.codexModels() }.getOrThrow())

        rig.server.reply("POST", "/v1/account/check", 200, """{"account":{"state":"limited","since":3}}""")
        assertTrue(rig.call { hub.checkAccount() }.isSuccess)
        assertEquals("limited", hub.account.state)

        rig.server.reply("GET", "/v2/activity?period=week", 200, """{"sessions":4}""")
        assertEquals(Fetched.Report("""{"sessions":4}"""), rig.call { hub.activityReport(Period.Week) })
        rig.server.reply("GET", "/v2/activity?period=year", 404, "{}")
        assertEquals(Fetched.TooOld, rig.call { hub.activityReport(Period.Year) })
    }

    @Test
    fun anAnswerThatIsNotAJsonObjectIsTheServersFailure() {
        // The host's Api reads a GET's blank answer, and one that isn't a JSON object, as the server's failure.
        val hub = connected()
        rig.server.reply("GET", "/v1/models", 200, "")
        assertTrue(rig.call { hub.models(fresh = true) }.isFailure)
        rig.server.reply("GET", "/v1/history/search", 200, "[]")
        assertTrue(rig.call { hub.searchHistory("parser") }.isFailure)
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun startMakesASessionAndInterruptAndRenameReachTheServer() {
        val hub = connected()
        rig.server.reply("POST", "/v1/sessions", 200, JSONObject().put("session", LiveJson.session("s9", "Brand new", at = LiveJson.NOW)).toString())
        val req = NewSessionRequest("/home/me/Projects/app", null, "  start here ", null, null, "default")
        assertEquals(Result.success("s9"), rig.call { hub.start(req) })
        val body = rig.server.seen("POST", "/v1/sessions").single().json
        assertEquals("start here", body.getString("prompt"))
        assertEquals("/home/me/Projects/app", body.getString("projectPath"))
        assertNotNull(hub.session("s9"))

        hub.interrupt("s1")
        rig.pump("the interrupt") { rig.server.count("POST", "/v1/sessions/s1/interrupt") == 1 }

        assertTrue(rig.call { hub.renameSession("s1", "  Parser fix ") }.isSuccess)
        assertEquals("Parser fix", rig.server.seen("POST", "/v1/sessions/s1/rename").single().json.getString("name"))
    }

    @Test
    fun loadDeferredFillsDeferredJsonAndATooOldServerIsNamedByTheComputersName() {
        val hub = connected()
        rig.server.reply("GET", "/v2/deferred?session=s1", 200, """[{"id":"d1","sessionId":"s1","text":"later"}]""")
        assertTrue(rig.call { hub.loadDeferred("s1") }.isSuccess)
        assertTrue(hub.deferredJson("s1").contains("d1"))

        rig.server.reply("GET", "/v2/deferred", 200, """{"items":[{"id":"d1"},{"id":"d2"}]}""")
        assertTrue(rig.call { hub.loadScheduled() }.isSuccess)
        assertEquals(2, JSONArray(hub.scheduledJson()).length())

        rig.server.reply("POST", "/v2/deferred", 404, """{"error":{"code":"not_found","message":"no"}}""")
        rig.server.reply("GET", "/v2/deferred?session=s2", 404, """{"error":{"code":"not_found","message":"no"}}""")
        val e = rig.call { hub.loadDeferred("s2") }.exceptionOrNull()
        assertTrue(e is DeferredTooOld)
        val words = ComputerWords.wordedFor(rig.platform.strings, hub.mac.platform)
        assertEquals("the computer's name, read when asked", words.getString(Str.deferred_too_old, hub.mac.name), e!!.message)
        assertEquals("studio", hub.mac.name)
    }

    // ── The actions and the chat, wired to each other ──

    @Test
    fun aModelChangeAnOlderTerminalSessionRefusesGoesAsATypedPromptThroughTheChat() {
        withSession { put("term", JSONObject().put("id", "t1").put("mac", 1).put("phone", 1)) }
        val hub = connected()
        rig.server.reply("POST", "/v1/sessions/s1/model", 404, """{"error":{"code":"not_found","message":"no"}}""")
        val r = rig.call { hub.setModel("s1", "opus") }
        assertEquals("opus", r.getOrThrow().model)
        val prompt = rig.server.seen("POST", "/v1/sessions/s1/prompt").single().json
        assertEquals("/model opus", prompt.getString("text"))
        assertTrue("no files, not a replace", prompt.optBoolean("hold") && !prompt.has("replace") && !prompt.has("attachments"))
    }

    @Test
    fun startingFromAWaitingPromptGoesThroughTheActionsStart() {
        val hub = connected()
        hub.pause()
        rig.call { hub.send("s1", "make it a new session") }
        val id = hub.waiting("s1").single().waitingId!!
        rig.server.reply("POST", "/v1/sessions", 200, JSONObject().put("session", LiveJson.session("s7", "From the queue", at = LiveJson.NOW)).toString())
        assertEquals(Result.success("s7"), rig.call { hub.startFromWaiting(id) })
        val body = rig.server.seen("POST", "/v1/sessions").single().json
        assertEquals("make it a new session", body.getString("prompt"))
        assertEquals("/home/me/Projects/app", body.getString("projectPath"))
        assertEquals(0, hub.waitingCount("s1"))
    }

    // ── The chat ──

    @Test
    fun theTranscriptLoadsPagesAndSaysItsError() {
        val page = JSONArray((1..200).map { JSONObject().put("id", "h$it").put("kind", "assistant").put("ts", LiveJson.NOW - 1_000_000 + it).put("text", "line $it") })
        rig.server.reply("GET", "/v1/sessions/s1/events?limit=200&output=8192", 200, JSONObject().put("events", page).toString())
        val older = JSONArray((-199..200).map { JSONObject().put("id", "h$it").put("kind", "assistant").put("ts", LiveJson.NOW - 1_000_000 + it).put("text", "line $it") })
        rig.server.reply("GET", "/v1/sessions/s1/events?limit=400&output=8192", 200, JSONObject().put("events", older).toString())
        val hub = connected()
        hub.opened("s1")
        assertTrue(hub.loadingTranscript("s1"))
        rig.pump("the history") { !hub.loadingTranscript("s1") && hub.transcript("s1").size == 200 }
        assertTrue(hub.hasEarlier("s1"))
        assertEquals(1, rig.server.count("GET", "/v1/sessions/s1/agents"))

        hub.loadEarlier("s1")
        assertTrue(hub.loadingEarlier("s1"))
        rig.pump("the earlier page") { !hub.loadingEarlier("s1") && hub.transcript("s1").size == 400 }
        assertEquals("h-199", hub.transcript("s1").first().key)

        val broken = """{"error":{"code":"x","message":"history is broken"}}"""
        rig.server.reply("GET", "/v1/sessions/s2/events", 500, broken)
        hub.opened("s2")
        rig.pump("the error") { hub.transcriptError("s2") != null }
        assertEquals("the server's own words", Api.errorOf(500, broken).serverMessage, hub.transcriptError("s2"))
        rig.server.reply("GET", "/v1/sessions/s2/events", 200, """{"events":[{"id":"x1","kind":"assistant","ts":5,"text":"ok now"}]}""")
        hub.reloadTranscript("s2")
        rig.pump("the reload") { hub.transcript("s2").map { it.key } == listOf("x1") }
        assertEquals(null, hub.transcriptError("s2"))
    }

    @Test
    fun agentEventsAndTheirTranscriptComeThroughTheChat() {
        val hub = connected()
        rig.server.reply("GET", "/v1/sessions/s1/agents/ag1/events", 200,
            """{"events":[{"id":"ae1","kind":"assistant","ts":10,"text":"looking"}],"cursor":"c1","full":true}""")
        val events = rig.call { hub.agentEvents("s1", "ag1") }.getOrThrow()
        assertEquals(listOf("ae1"), events.map { it.id })
        assertTrue(rig.server.seen("GET", "/v1/sessions/s1/agents/ag1/events").single().path.contains("limit="))
        val rows = hub.agentTranscript("s1", "ag1", events)
        assertEquals("looking", (rows.single() as Item.Assistant).text)
        assertTrue("the same rows while nothing changed", rows === hub.agentTranscript("s1", "ag1", events))
    }

    @Test
    fun heldAndQueuedPromptsAreTheChatsToChangeOrTakeBack() {
        withSession {
            put("held", JSONArray().put(JSONObject().put("id", "h1").put("text", "held one").put("at", LiveJson.NOW)))
            put("queue", JSONArray().put(JSONObject().put("id", "q1").put("text", "queued one").put("at", LiveJson.NOW)))
        }
        val hub = connected()
        assertEquals(1, hub.heldCount("s1"))

        assertTrue(rig.call { hub.editHeld("s1", "h1", "held, changed") }.isSuccess)
        assertEquals("held, changed", rig.server.seen("PUT", "/v1/sessions/s1/held/h1").single().json.getString("text"))

        val queued = Item.User("q", "queued one", queueId = "q1")
        assertTrue(rig.call { hub.removeWaitingMessage("s1", queued) }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/v1/sessions/s1/queue/q1"))

        assertTrue(rig.call { hub.removeHeld("s1", "h1") }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/v1/sessions/s1/held/h1"))

        rig.server.reply("POST", "/v1/sessions/s1/queue/q2/edit", 200, """{"text":"from the server","heldId":"h2"}""")
        val edit = rig.call { hub.openWaitingEdit("s1", Item.User("q2", "queued two", queueId = "q2")) }.getOrThrow()
        assertEquals("from the server", edit.text)
        assertEquals("h2", edit.heldId)
        hub.cancelWaitingEdit(edit)
        rig.pump("editing off") { rig.server.seen("PUT", "/v1/sessions/s1/held/h2").any { it.json.has("editing") } }
        assertFalse(rig.server.seen("PUT", "/v1/sessions/s1/held/h2").single().json.getBoolean("editing"))
    }

    @Test
    fun aWaitingPromptsEditIsTheChatsAndHoldsItBack() {
        val hub = rig.make()
        rig.call { hub.send("s1", "first draft") }
        val item = hub.waiting("s1").single()
        val edit = rig.call { hub.openWaitingEdit("s1", item) }.getOrThrow()
        assertTrue("being edited", hub.waiting("s1").single().editing)

        rig.connect(hub)
        rig.idle(300)
        assertEquals("it doesn't go while edited", 0, rig.server.count("POST", "/v1/sessions/s1/prompt"))

        assertTrue(rig.call { hub.saveWaitingEdit(edit, "second draft") }.isSuccess)
        rig.pump("the prompt") { rig.server.count("POST", "/v1/sessions/s1/prompt") == 1 }
        assertEquals("second draft", rig.server.seen("POST", "/v1/sessions/s1/prompt").single().json.getString("text"))
        assertTrue(hub.orphanedPrompts().isEmpty())
    }

    @Test
    fun aPromptForASessionThatIsGoneBecomesAnOrphan() {
        val hub = rig.make()
        rig.call { hub.send("gone", "for a session that went") }
        rig.server.reply("POST", "/v1/sessions/gone/prompt", 404, """{"error":{"code":"no_session","message":"no such session"}}""")
        rig.connect(hub)
        rig.pump("the orphan") { hub.orphanedPrompts().isNotEmpty() }
        assertEquals("for a session that went", hub.orphanedPrompts().single().text)
        assertEquals(0, hub.waitingCount("gone"))
        assertFalse(hub.sending("gone"))
    }
}
