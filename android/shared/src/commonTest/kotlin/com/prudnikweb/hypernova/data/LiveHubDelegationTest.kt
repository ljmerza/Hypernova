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
        rig.server.reply("POST", "/api/chats/s1/ask-mode", 200,
            JSONObject().put("takesEffect", "following_round").put("chat", LiveJson.session("s1", "Fix the parser") { put("askMode", "plan") }).toString())
        assertEquals(Result.success(true), rig.call { hub.setMode("s1", "plan") })
        assertEquals("plan", rig.server.seen("POST", "/api/chats/s1/ask-mode").single().json.getString("askMode"))
        assertEquals("plan", hub.session("s1")?.mode)
    }

    @Test
    fun reopenPostsResumeAndResolvesTheSessionInTheAnswer() {
        // Change 2: reopen is the actions' (HubCalls.reopen), not the interface's unsupported failure.
        val hub = connected()
        rig.server.reply("POST", "/api/chats/s1/pick-up", 200,
            JSONObject().put("chat", LiveJson.session("s1r", "Fix the parser, reopened", at = LiveJson.NOW)).toString())
        assertEquals(Result.success("s1r"), rig.call { hub.reopen("s1") })
        assertEquals(1, rig.server.count("POST", "/api/chats/s1/pick-up"))
        assertEquals(0, rig.server.count("POST", "/api/chats/s1/proceed"))
        assertNotNull("the answer's session is the state's", hub.session("s1r"))
    }

    @Test
    fun answerApprovalAnswerSentAndAnswerAsyncPostTheDecision() {
        withSession {}
        val hub = connected()
        assertEquals(listOf("a1", "a2"), hub.waitingAsks("s1").map { it.id })

        assertTrue(rig.call { hub.answerApproval("a1", Answer.Allow) })
        assertEquals("grant", rig.server.seen("POST", "/api/permits/a1").single().json.getString("verdict"))
        assertEquals(listOf("a2"), hub.pendingApprovals.map { it.id })

        val sent = hub.answerSent("a2", Answer.Deny)
        assertEquals(listOf<String>(), hub.waitingAsks("s1").map { it.id }) // marked answered at once
        assertEquals(NotifySent.Ok, rig.call { sent.await() })
        assertEquals("refuse", rig.server.seen("POST", "/api/permits/a2").single().json.getString("verdict"))

        rig.server.reply("POST", "/api/permits/a3", 409, LiveJson.refusal("settled_already", "gone"))
        assertEquals(NotifySent.Moved, rig.call { hub.answerSent("a3", Answer.Always).await() })

        rig.server.reply("POST", "/api/permits/a4", 200, "{}")
        val async = hub.answerAsync("a4", Answer.Session)
        assertTrue(rig.call { async.await() })
        assertEquals("chat", rig.server.seen("POST", "/api/permits/a4").single().json.getString("verdict"))
    }

    @Test
    fun answerMenuFromPostsTheChoiceAndSaysWhenTheMenuMoved() {
        val hub = connected()
        assertEquals(NotifySent.Ok, rig.call { hub.answerMenuFrom("s1", "m1", 2, 1234L) })
        val body = rig.server.seen("POST", "/api/chats/s1/dialog").single().json
        assertEquals("m1", body.getString("dialogRef"))
        assertEquals(2, body.getInt("selection"))
        assertEquals(1234L, body.getLong("appearTime"))

        rig.server.reply("POST", "/api/chats/s2/dialog", 409, LiveJson.refusal("dialog_closed", "gone"))
        assertEquals(NotifySent.Moved, rig.call { hub.answerMenuFrom("s2", "m2", 0, null) })
        assertFalse(rig.server.seen("POST", "/api/chats/s2/dialog").single().json.has("appearTime"))

        assertTrue(rig.call { hub.answerMenu("s1", "m3", null) }.isSuccess)
        assertTrue(rig.server.seen("POST", "/api/chats/s1/dialog").last().json.getBoolean("backOut"))
    }

    @Test
    fun forgetDeletesThisDevice() {
        val hub = connected()
        assertTrue(rig.call { hub.forget() }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/api/phones/self"))

        rig.server.reply("DELETE", "/api/phones/self", 500, LiveJson.refusal("x", "no"))
        assertTrue(rig.call { hub.forget() }.isFailure)
    }

    @Test
    fun modelsAndOtherReadsComeFromTheServer() {
        // Each answer is read by the host's own reader: the expected value is that reader's result on the same answer.
        val hub = connected()
        val modelsAnswer = """{"backends":[{"backendRef":"anthropic","comesFrom":"stock"},{"backendRef":"p2","comesFrom":"config_file","trouble":"offline"}]}"""
        rig.server.reply("GET", "/api/llms", 200, modelsAnswer)
        assertEquals(ModelCatalog.wire(JSONObject(modelsAnswer)), rig.call { hub.models() }.getOrThrow())
        assertEquals(1, rig.server.count("GET", "/api/llms"))

        val hitsAnswer = """{"hits":[{"ref":"s1","snippet":"parser"}],"incomplete":true}"""
        rig.server.reply("GET", "/api/past/find", 200, hitsAnswer)
        assertEquals(HistorySearch.wire(JSONObject(hitsAnswer)), rig.call { hub.searchHistory(" parser ") }.getOrThrow())
        assertEquals("/api/past/find?find=parser", rig.server.seen("GET", "/api/past/find").single().path)

        val filesAnswer = """{"location":"/home/me","count":3}"""
        rig.server.reply("GET", "/api/listing", 200, filesAnswer)
        assertEquals(parseFolderPage(JSONObject(filesAnswer), "/home/me"), rig.call { hub.files("/home/me") }.getOrThrow())
        assertEquals("/api/listing?location=%2Fhome%2Fme", rig.server.seen("GET", "/api/listing").single().path)

        val foldersAnswer = """{"location":"/home/me/Projects","userDir":"/home/me"}"""
        rig.server.reply("GET", "/api/directories", 200, foldersAnswer)
        assertEquals(FolderPick.wire(JSONObject(foldersAnswer)), rig.call { hub.folders("/home/me/Projects") }.getOrThrow())
        assertEquals("/api/directories?location=%2Fhome%2Fme%2FProjects", rig.server.seen("GET", "/api/directories").single().path)

        val codexAnswer = """{"llms":[{"setTo":"gpt-5","handle":"GPT-5","isUsual":true}]}"""
        rig.server.reply("GET", "/api/codex-engine/llms", 200, codexAnswer)
        assertEquals(CodexWire.models(JSONObject(codexAnswer)), rig.call { hub.codexModels() }.getOrThrow())

        rig.server.reply("POST", "/api/identity/verify", 200, """{"identity":{"condition":"capped","beganTime":3}}""")
        assertTrue(rig.call { hub.checkAccount() }.isSuccess)
        assertEquals("capped", hub.account.state)

        rig.server.reply("GET", "/api/stats?span=last7", 200, """{"chats":4}""")
        assertEquals(Fetched.Report("""{"chats":4}"""), rig.call { hub.activityReport(Period.Week) })
        rig.server.reply("GET", "/api/stats?span=sinceJanuary", 404, "{}")
        assertEquals(Fetched.TooOld, rig.call { hub.activityReport(Period.Year) })
    }

    @Test
    fun anAnswerThatIsNotAJsonObjectIsTheServersFailure() {
        // The host's Api reads a GET's blank answer, and one that isn't a JSON object, as the server's failure.
        val hub = connected()
        rig.server.reply("GET", "/api/llms", 200, "")
        assertTrue(rig.call { hub.models(fresh = true) }.isFailure)
        rig.server.reply("GET", "/api/past/find", 200, "[]")
        assertTrue(rig.call { hub.searchHistory("parser") }.isFailure)
        assertEquals(LinkState.Connected, hub.link.state)
    }

    @Test
    fun startMakesASessionAndInterruptAndRenameReachTheServer() {
        val hub = connected()
        rig.server.reply("POST", "/api/chats", 200, JSONObject().put("chat", LiveJson.session("s9", "Brand new", at = LiveJson.NOW)).toString())
        val req = NewSessionRequest("/home/me/Projects/app", null, "  start here ", null, null, "default")
        assertEquals(Result.success("s9"), rig.call { hub.start(req) })
        val body = rig.server.seen("POST", "/api/chats").single().json
        assertEquals("start here", body.getString("prompt"))
        assertEquals("/home/me/Projects/app", body.getString("workspacePath"))
        assertNotNull(hub.session("s9"))

        hub.interrupt("s1")
        rig.pump("the interrupt") { rig.server.count("POST", "/api/chats/s1/halt") == 1 }

        assertTrue(rig.call { hub.renameSession("s1", "  Parser fix ") }.isSuccess)
        assertEquals("Parser fix", rig.server.seen("POST", "/api/chats/s1/retitle").single().json.getString("handle"))
    }

    @Test
    fun loadDeferredFillsDeferredJsonAndATooOldServerIsNamedByTheComputersName() {
        val hub = connected()
        rig.server.reply("GET", "/api/later?chat=s1", 200, """[{"ref":"d1","chatRef":"s1","content":"later"}]""")
        assertTrue(rig.call { hub.loadDeferred("s1") }.isSuccess)
        assertTrue(hub.deferredJson("s1").contains("d1"))

        rig.server.reply("GET", "/api/later", 200, """{"scheduled":[{"ref":"d1"},{"ref":"d2"}]}""")
        assertTrue(rig.call { hub.loadScheduled() }.isSuccess)
        assertEquals(2, JSONArray(hub.scheduledJson()).length())

        rig.server.reply("POST", "/api/later", 404, LiveJson.refusal("nothing_there", "no"))
        rig.server.reply("GET", "/api/later?chat=s2", 404, LiveJson.refusal("nothing_there", "no"))
        val e = rig.call { hub.loadDeferred("s2") }.exceptionOrNull()
        assertTrue(e is DeferredTooOld)
        val words = ComputerWords.wordedFor(rig.platform.strings, hub.mac.platform)
        assertEquals("the computer's name, read when asked", words.getString(Str.deferred_too_old, hub.mac.name), e!!.message)
        assertEquals("studio", hub.mac.name)
    }

    // ── The actions and the chat, wired to each other ──

    @Test
    fun aModelChangeAnOlderTerminalSessionRefusesGoesAsATypedPromptThroughTheChat() {
        withSession { put("tty", JSONObject().put("ref", "t1").put("computerCols", 1).put("handsetCols", 1)) }
        val hub = connected()
        rig.server.reply("POST", "/api/chats/s1/llm", 404, LiveJson.refusal("nothing_there", "no"))
        val r = rig.call { hub.setModel("s1", "opus") }
        assertEquals("opus", r.getOrThrow().model)
        val prompt = rig.server.seen("POST", "/api/chats/s1/say").single().json
        assertEquals("/model opus", prompt.getString("content"))
        assertTrue("no files, not a replace", prompt.optBoolean("park") && !prompt.has("overwrite") && !prompt.has("uploads"))
    }

    @Test
    fun startingFromAWaitingPromptGoesThroughTheActionsStart() {
        val hub = connected()
        hub.pause()
        rig.call { hub.send("s1", "make it a new session") }
        val id = hub.waiting("s1").single().waitingId!!
        rig.server.reply("POST", "/api/chats", 200, JSONObject().put("chat", LiveJson.session("s7", "From the queue", at = LiveJson.NOW)).toString())
        assertEquals(Result.success("s7"), rig.call { hub.startFromWaiting(id) })
        val body = rig.server.seen("POST", "/api/chats").single().json
        assertEquals("make it a new session", body.getString("prompt"))
        assertEquals("/home/me/Projects/app", body.getString("workspacePath"))
        assertEquals(0, hub.waitingCount("s1"))
    }

    // ── The chat ──

    @Test
    fun theTranscriptLoadsPagesAndSaysItsError() {
        val page = JSONArray((1..200).map { JSONObject().put("ref", "h$it").put("category", "assistant").put("stamp", LiveJson.NOW - 1_000_000 + it).put("content", "line $it") })
        rig.server.reply("GET", "/api/chats/s1/posts?most=200&tail=8192", 200, JSONObject().put("posts", page).toString())
        val older = JSONArray((-199..200).map { JSONObject().put("ref", "h$it").put("category", "assistant").put("stamp", LiveJson.NOW - 1_000_000 + it).put("content", "line $it") })
        rig.server.reply("GET", "/api/chats/s1/posts?most=400&tail=8192", 200, JSONObject().put("posts", older).toString())
        val hub = connected()
        hub.opened("s1")
        assertTrue(hub.loadingTranscript("s1"))
        rig.pump("the history") { !hub.loadingTranscript("s1") && hub.transcript("s1").size == 200 }
        assertTrue(hub.hasEarlier("s1"))
        assertEquals(1, rig.server.count("GET", "/api/chats/s1/workers"))

        hub.loadEarlier("s1")
        assertTrue(hub.loadingEarlier("s1"))
        rig.pump("the earlier page") { !hub.loadingEarlier("s1") && hub.transcript("s1").size == 400 }
        assertEquals("h-199", hub.transcript("s1").first().key)

        val broken = LiveJson.refusal("x", "history is broken")
        rig.server.reply("GET", "/api/chats/s2/posts", 500, broken)
        hub.opened("s2")
        rig.pump("the error") { hub.transcriptError("s2") != null }
        assertEquals("the server's own words", Api.errorOf(500, broken).serverMessage, hub.transcriptError("s2"))
        rig.server.reply("GET", "/api/chats/s2/posts", 200, """{"posts":[{"ref":"x1","category":"assistant","stamp":5,"content":"ok now"}]}""")
        hub.reloadTranscript("s2")
        rig.pump("the reload") { hub.transcript("s2").map { it.key } == listOf("x1") }
        assertEquals(null, hub.transcriptError("s2"))
    }

    @Test
    fun agentEventsAndTheirTranscriptComeThroughTheChat() {
        val hub = connected()
        rig.server.reply("GET", "/api/chats/s1/workers/ag1/posts", 200,
            """{"posts":[{"ref":"ae1","category":"assistant","stamp":10,"content":"looking"}],"pageMark":"c1","whole":true}""")
        val events = rig.call { hub.agentEvents("s1", "ag1") }.getOrThrow()
        assertEquals(listOf("ae1"), events.map { it.id })
        assertTrue(rig.server.seen("GET", "/api/chats/s1/workers/ag1/posts").single().path.contains("most="))
        val rows = hub.agentTranscript("s1", "ag1", events)
        assertEquals("looking", (rows.single() as Item.Assistant).text)
        assertTrue("the same rows while nothing changed", rows === hub.agentTranscript("s1", "ag1", events))
    }

    @Test
    fun heldAndQueuedPromptsAreTheChatsToChangeOrTakeBack() {
        withSession {
            put("parked", JSONArray().put(JSONObject().put("ref", "h1").put("content", "held one").put("moment", LiveJson.NOW)))
            put("upcoming", JSONArray().put(JSONObject().put("ref", "q1").put("content", "queued one").put("moment", LiveJson.NOW)))
        }
        val hub = connected()
        assertEquals(1, hub.heldCount("s1"))

        assertTrue(rig.call { hub.editHeld("s1", "h1", "held, changed") }.isSuccess)
        assertEquals("held, changed", rig.server.seen("PUT", "/api/chats/s1/parked/h1").single().json.getString("content"))

        val queued = Item.User("q", "queued one", queueId = "q1")
        assertTrue(rig.call { hub.removeWaitingMessage("s1", queued) }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/api/chats/s1/upcoming/q1"))

        assertTrue(rig.call { hub.removeHeld("s1", "h1") }.isSuccess)
        assertEquals(1, rig.server.count("DELETE", "/api/chats/s1/parked/h1"))

        rig.server.reply("POST", "/api/chats/s1/upcoming/q2/reopen", 200, """{"content":"from the server","parkedRef":"h2"}""")
        val edit = rig.call { hub.openWaitingEdit("s1", Item.User("q2", "queued two", queueId = "q2")) }.getOrThrow()
        assertEquals("from the server", edit.text)
        assertEquals("h2", edit.heldId)
        hub.cancelWaitingEdit(edit)
        rig.pump("editing off") { rig.server.seen("PUT", "/api/chats/s1/parked/h2").any { it.json.has("openForChange") } }
        assertFalse(rig.server.seen("PUT", "/api/chats/s1/parked/h2").single().json.getBoolean("openForChange"))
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
        assertEquals("it doesn't go while edited", 0, rig.server.count("POST", "/api/chats/s1/say"))

        assertTrue(rig.call { hub.saveWaitingEdit(edit, "second draft") }.isSuccess)
        rig.pump("the prompt") { rig.server.count("POST", "/api/chats/s1/say") == 1 }
        assertEquals("second draft", rig.server.seen("POST", "/api/chats/s1/say").single().json.getString("content"))
        assertTrue(hub.orphanedPrompts().isEmpty())
    }

    @Test
    fun aPromptForASessionThatIsGoneBecomesAnOrphan() {
        val hub = rig.make()
        rig.call { hub.send("gone", "for a session that went") }
        rig.server.reply("POST", "/api/chats/gone/say", 404, LiveJson.refusal("chat_missing", "no such session"))
        rig.connect(hub)
        rig.pump("the orphan") { hub.orphanedPrompts().isNotEmpty() }
        assertEquals("for a session that went", hub.orphanedPrompts().single().text)
        assertEquals(0, hub.waitingCount("gone"))
        assertFalse(hub.sending("gone"))
    }
}
