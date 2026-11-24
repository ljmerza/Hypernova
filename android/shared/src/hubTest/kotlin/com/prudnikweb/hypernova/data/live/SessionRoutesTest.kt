package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.Attachment
import com.prudnikweb.hypernova.data.BlockedWire
import com.prudnikweb.hypernova.data.FileRefused
import com.prudnikweb.hypernova.data.FolderPick
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.NewSessionRequest
import com.prudnikweb.hypernova.data.SendStatus
import com.prudnikweb.hypernova.data.Upload
import com.prudnikweb.hypernova.data.Wire
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.refusal
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import org.json.JSONArray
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
 * The hub's session routes against the daemon's own answers: each route answered with its contract
 * fixture (protocol/fixtures, what daemon/test/contract.test.ts gets from the real daemon), and its
 * refusals in the daemon's words. New session and its refusals (FEATURES N1, N3), the folder browser
 * (N2), Codex's models (N6), attachments (Q7), load earlier (C4), blocked calls (S5), the "/" list
 * (S10), going on with a session (Y4), carrying on after a limit (C13), another provider (S12), the
 * live terminal (C11), Stop (Q8), a waiting prompt as a new session (Q4), a Codex approval (A9).
 */
@RunWith(RigRunner::class)
class SessionRoutesTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private companion object {
        const val STARTED = "c0ffee00-0000-4000-8000-00000000f001"
        const val CWD = "/home/me/Projects/app-parser-fix"
        /** The session the auto-continue and provider fixtures name (the daemon's normalised id). */
        const val LIMITED = "00000000-0000-4000-8000-000000000001"
    }

    /** protocol/fixtures/[name].json, on the test classpath (app/build.gradle.kts). */
    private fun fixture(name: String): JSONObject =
        JSONObject(javaClass.classLoader!!.getResource("fixtures/$name.json")!!.readText())

    /** A refusal fixture's body as the daemon sent it (its `status` is the fixture's own note). */
    private fun refusalBody(name: String): Pair<Int, JSONObject> = fixture(name).let { it.getInt("status") to JSONObject().put("refusal", it.getJSONObject("refusal")) }

    /** Connected to a Mac (the app's plain words, so a test can name them). */
    private fun connect(vararg sessions: JSONObject, approvals: List<JSONObject> = emptyList()) {
        daemon.snapshot = snapshot(sessions = sessions.toList().ifEmpty { listOf(session("s1")) }, approvals = approvals, platform = "darwin")
        rig.connect()
    }

    private fun words(id: Str) = rig.res.getString(id)
    private fun last(method: String, path: String): FakeDaemon.Req = daemon.calls(method, path).last()
    private fun JSONArray.strings() = (0 until length()).map(::getString)
    private fun req(projectPath: String? = CWD, prompt: String = "Tidy the README", model: String? = null, mode: String = "default", effort: String? = null, providerId: String? = null, newProject: String? = null, files: List<Attachment> = emptyList(), agent: String = AgentKind.CLAUDE) =
        NewSessionRequest(projectPath = projectPath, newProject = newProject, prompt = prompt, providerId = providerId, model = model, permissionMode = mode, files = files, agent = agent, effort = effort)

    // ─── New session (POST /api/chats) ───

    @Test fun startSendsTheSheetsChoicesAndTheNewSessionIsThereAtOnce() {
        connect()
        daemon.ok("POST", "/api/chats", fixture("rest-sessions-start"))
        val r = rig.call { rig.hub.start(req(prompt = "  Tidy the README  ", model = "sonnet", mode = "acceptEdits", effort = "high")) }
        assertEquals(STARTED, r.getOrThrow())
        val b = last("POST", "/api/chats").json
        // The body the daemon's contract test sends for this fixture, key for key.
        assertEquals(setOf("prompt", "workspacePath", "askMode", "llm", "depth"), b.keys().asSequence().toSet())
        assertEquals("Tidy the README", b.getString("prompt"))
        assertEquals(CWD, b.getString("workspacePath"))
        assertEquals("acceptEdits", b.getString("askMode"))
        assertEquals("sonnet", b.getString("llm"))
        assertEquals("high", b.getString("depth"))
        // On Home before the socket says so.
        assertEquals("Tidy the README", rig.hub.session(STARTED)?.name)
    }

    @Test fun aNewProjectGoesByItsNameAndTheProviderAndFilesGoWithIt() {
        connect()
        daemon.ok("POST", "/api/chats", fixture("rest-sessions-start"))
        val file = Attachment("/tmp/hn/support/attachments/0123456789ab/notes.txt", "notes.txt", "text/plain", 23)
        rig.call { rig.hub.start(req(projectPath = null, newProject = "  sketchpad ", providerId = "or-1", files = listOf(file))) }.getOrThrow()
        val b = last("POST", "/api/chats").json
        assertFalse(b.has("workspacePath"))
        assertEquals("sketchpad", b.getJSONObject("createWorkspace").getString("handle"))
        assertTrue(b.getJSONObject("createWorkspace").getBoolean("isRepo"))
        assertEquals("or-1", b.getString("backendRef"))
        assertEquals(listOf(file.path), b.getJSONArray("uploads").strings())
        assertFalse("no effort: Claude Code's own default", b.has("depth"))
        assertFalse(b.has("engine"))
    }

    @Test fun aCodexSessionNamesItsAgentAndNoProvider() {
        connect()
        daemon.ok("POST", "/api/chats", fixture("rest-sessions-start"))
        rig.call { rig.hub.start(req(model = "gpt-5.5", mode = "read-only", effort = "high", providerId = "or-1", agent = AgentKind.CODEX)) }.getOrThrow()
        val b = last("POST", "/api/chats").json
        assertEquals("codex", b.getString("engine"))
        assertEquals("gpt-5.5", b.getString("llm"))
        assertEquals("high", b.getString("depth"))
        assertEquals("read-only", b.getString("askMode"))
        assertFalse("Codex's providers aren't Claude Code's", b.has("backendRef"))
    }

    @Test fun theRefusalsAreTheServersOwnWordsAndStartNothing() {
        connect()
        val (status, body) = refusalBody("rest-sessions-bad-project")
        val refusals = listOf(
            Triple(status, body, "That project folder doesn’t exist."),
            Triple(409, refusal(409, "computer_privacy", "macOS hasn’t let Hypernova open Documents.").getBody()!!.readUtf8().let(::JSONObject), "macOS hasn’t let Hypernova open Documents."),
            Triple(409, refusal(409, "agent_kit_absent", "Claude Code’s SDK isn’t here yet.").getBody()!!.readUtf8().let(::JSONObject), "Claude Code’s SDK isn’t here yet."),
            Triple(503, refusal(503, "codex_unreachable", "Codex isn’t answering on this Mac.").getBody()!!.readUtf8().let(::JSONObject), "Codex isn’t answering on this Mac."),
        )
        for ((s, b, said) in refusals) {
            daemon.on("POST", "/api/chats") { json(s, b) }
            val r = rig.call { rig.hub.start(req()) }
            assertEquals(said, r.exceptionOrNull()?.message)
        }
        // An answer without a session is the app's own words.
        daemon.ok("POST", "/api/chats", JSONObject())
        assertEquals(words(Str.err_start), rig.call { rig.hub.start(req()) }.exceptionOrNull()?.message)
        assertEquals(listOf("s1"), rig.hub.sessions.map { it.id })
        assertEquals(LinkState.Connected, rig.hub.link.state)
    }

    @Test fun aWaitingPromptWhoseSessionIsGoneStartsANewSessionInItsFolder() {
        connect(session("s1", more = { put("askMode", "acceptEdits") }))
        daemon.down = true
        daemon.closeSocket()
        rig.until("not linked") { rig.hub.link.state != LinkState.Connected && rig.hub.link.retryAt != null }
        rig.call { rig.hub.send("s1", "still there?", emptyList(), false) }
        daemon.on("POST", "/api/chats/s1/say") { refusal(404, "chat_missing", "No such session") }
        // The first try at a new session fails: it stays where it was, to try again.
        daemon.on("POST", "/api/chats") { refusal(409, "agent_kit_absent", "Claude Code’s SDK isn’t here yet.") }
        daemon.down = false
        rig.advance(30_100)
        rig.until("the flush") { rig.hub.orphanedPrompts().isNotEmpty() }
        val w = rig.hub.orphanedPrompts().single()
        assertEquals(SendStatus.SessionGone, w.status)
        assertEquals("Claude Code’s SDK isn’t here yet.", rig.call { rig.hub.startFromWaiting(w.waitingId!!) }.exceptionOrNull()?.message)
        assertEquals(1, rig.hub.orphanedPrompts().size)
        daemon.ok("POST", "/api/chats", fixture("rest-sessions-start"))
        assertEquals(STARTED, rig.call { rig.hub.startFromWaiting(w.waitingId!!) }.getOrThrow())
        val b = last("POST", "/api/chats").json
        assertEquals("/home/me/proj-s1", b.getString("workspacePath"))
        assertEquals("still there?", b.getString("prompt"))
        assertTrue(rig.hub.orphanedPrompts().isEmpty())
        // Gone once sent: there's nothing to start again.
        assertTrue(rig.call { rig.hub.startFromWaiting(w.waitingId!!) }.isFailure)
    }

    // ─── The folder browser (GET /api/directories) and Codex's models ───

    @Test fun theFolderBrowserAsksForAFolderAndItsHiddenOnes() {
        connect()
        daemon.ok("GET", "/api/directories", fixture("rest-folders"))
        val f = rig.call { rig.hub.folders("~/Projects", hidden = true) }.getOrThrow()
        assertEquals(FolderPick.wire(fixture("rest-folders")), f)
        assertEquals("location=%7E%2FProjects&dotfiles=1", last("GET", "/api/directories").query)
        rig.call { rig.hub.folders(null) }.getOrThrow()
        assertEquals("", last("GET", "/api/directories").query)
        daemon.on("GET", "/api/directories") { refusal(403, "beyond_workspaces", "That folder is outside your projects.") }
        val e = rig.call { rig.hub.folders("/etc") }.exceptionOrNull() as FileRefused
        assertEquals("beyond_workspaces", e.refusal.code)
        assertEquals(403, e.refusal.status)
        assertEquals("That folder is outside your projects.", e.message)
    }

    @Test fun codexsModelsAreAskedForOnceInAWhile() {
        connect()
        val models = JSONObject().put("llms", JSONArray().put(JSONObject().put("setTo", "gpt-5.5").put("handle", "GPT-5.5").put("thinkingLevels", JSONArray(listOf("low", "high"))).put("usualEffort", "high").put("isUsual", true)))
        daemon.ok("GET", "/api/codex-engine/llms", models)
        val list = rig.call { rig.hub.codexModels() }.getOrThrow()
        assertEquals(listOf("gpt-5.5"), list.map { it.value })
        assertEquals(listOf("low", "high"), list.single().efforts)
        assertTrue(list.single().isDefault)
        rig.call { rig.hub.codexModels() }.getOrThrow()
        assertEquals("kept, not asked again", 1, daemon.count("GET", "/api/codex-engine/llms"))
    }

    // The New session sheet asks both lists afresh as it opens: the default the owner set can change with no word.
    @Test fun aFreshAskGoesPastThePhonesKeepAndCodexsListIsntReadAgainForIt() {
        connect()
        daemon.ok("GET", "/api/codex-engine/llms", JSONObject().put("llms", JSONArray()))
        rig.call { rig.hub.codexModels() }.getOrThrow()
        rig.call { rig.hub.codexModels(fresh = true) }.getOrThrow()
        assertEquals(2, daemon.count("GET", "/api/codex-engine/llms"))
        assertEquals("no ?fresh=1: the Mac keeps Codex's own list and says its default anew", "", last("GET", "/api/codex-engine/llms").query)
        val set = JSONObject().put("setTo", "sonnet").put("llm", "claude-sonnet-5-5").put("handle", "Sonnet 5.5")
        daemon.ok("GET", "/api/llms", JSONObject().put("backends", JSONArray().put(JSONObject().put("backendRef", "anthropic").put("comesFrom", "claude").put("llms", JSONArray()).put("setDefault", set))))
        rig.call { rig.hub.models() }.getOrThrow()
        rig.call { rig.hub.models() }.getOrThrow()
        assertEquals("kept", 1, daemon.count("GET", "/api/llms"))
        val fresh = rig.call { rig.hub.models(fresh = true) }.getOrThrow()
        assertEquals(2, daemon.count("GET", "/api/llms"))
        assertEquals(com.prudnikweb.hypernova.data.SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5"), fresh.single().setDefault)
    }

    @Test fun codexsModelsWhileItIsOffSayTheServersWords() {
        connect()
        daemon.on("GET", "/api/codex-engine/llms") { refusal(409, "codex_disabled", "Codex is off on this Mac.") }
        assertEquals("Codex is off on this Mac.", rig.call { rig.hub.codexModels() }.exceptionOrNull()?.message)
    }

    // ─── Attachments (POST /api/uploads, then the prompt) ───

    @Test fun anUploadStreamsTheFileUnderItsName() {
        connect()
        daemon.ok("POST", "/api/uploads", fixture("rest-attachment"))
        val bytes = "Trim before splitting.\n".toByteArray()
        val a = rig.call { rig.hub.upload(Upload("notes \"draft\".txt", "text/plain", bytes.size.toLong()) { it.write(bytes) }) }.getOrThrow()
        assertEquals(Wire.attachment(fixture("rest-attachment").getJSONObject("upload")), a)
        val r = last("POST", "/api/uploads")
        assertEquals("handle=notes+%22draft%22.txt", r.query)
        assertEquals("Trim before splitting.\n", r.body)
    }

    @Test fun anUploadTheServerRefusesSaysWhy() {
        connect()
        daemon.on("POST", "/api/uploads") { refusal(413, "oversized", "That file is too big to attach (30 MB at most).") }
        assertEquals("That file is too big to attach (30 MB at most).", rig.call { rig.hub.upload(Upload("big.bin", "application/octet-stream", 3) { it.write(byteArrayOf(1, 2, 3)) }) }.exceptionOrNull()?.message)
        daemon.ok("POST", "/api/uploads", JSONObject())
        assertEquals(words(Str.err_upload), rig.call { rig.hub.upload(Upload("a.txt", "text/plain", 1) { it.write(1) }) }.exceptionOrNull()?.message)
    }

    @Test fun aPromptCarriesItsFilesPathsAndAGoneFileIsSaid() {
        connect(session("sess-prompt"))
        daemon.ok("POST", "/api/chats/sess-prompt/say", fixture("rest-prompt"))
        val file = Wire.attachment(fixture("rest-attachment").getJSONObject("upload"))!!
        rig.call { rig.hub.send("sess-prompt", "Read my notes", listOf(file), false) }.getOrThrow()
        val b = last("POST", "/api/chats/sess-prompt/say").json
        assertEquals("Read my notes", b.getString("content"))
        assertEquals(listOf(file.path), b.getJSONArray("uploads").strings())
        val (status, body) = refusalBody("rest-prompt-attachment-gone")
        daemon.on("POST", "/api/chats/sess-prompt/say") { json(status, body) }
        assertEquals(body.getJSONObject("refusal").getString("sentence"), rig.call { rig.hub.send("sess-prompt", "Again", listOf(file), false) }.exceptionOrNull()?.message)
    }

    @Test fun aWaitingPromptWhoseFilesAreGoneGoesWithoutThem() {
        connect(session("s1"))
        daemon.down = true
        daemon.closeSocket()
        rig.until("not linked") { rig.hub.link.state != LinkState.Connected && rig.hub.link.retryAt != null }
        val file = Attachment("/tmp/hn/support/attachments/0123456789ab/gone.txt", "gone.txt", "text/plain", 3)
        rig.call { rig.hub.send("s1", "with my notes", listOf(file), false) }
        val (status, body) = refusalBody("rest-prompt-attachment-gone")
        daemon.on("POST", "/api/chats/s1/say") { r ->
            if (r.json.has("uploads")) json(status, body) else json(200, JSONObject().put("chat", session("s1", state = "busy")))
        }
        daemon.down = false
        rig.advance(30_100)
        rig.until("sent without the file") { daemon.count("POST", "/api/chats/s1/say") == 2 && rig.hub.waitingCount("s1") == 0 }
        val (first, second) = daemon.calls("POST", "/api/chats/s1/say").map { it.json }
        assertEquals(listOf(file.path), first.getJSONArray("uploads").strings())
        assertFalse(second.has("uploads"))
        assertEquals("with my notes", second.getString("content"))
        assertEquals("the same send, under its name", first.getString("sendRef"), second.getString("sendRef"))
        assertTrue(rig.toasts.toString(), words(Str.waiting_files_gone) in rig.toasts)
    }

    // ─── Load earlier (GET …/events with a bigger limit) ───

    /** A Mac whose session s1 has [n] prompts ("prompt 1" oldest), answering the last `limit` of them. */
    private fun history(n: Int, ts: (Int) -> Long = { it.toLong() }, id: (Int) -> String = { "e$it" }) = daemon.on("GET", "/api/chats/s1/posts") { r ->
        val limit = Regex("most=(\\d+)").find(r.query)!!.groupValues[1].toInt()
        val all = (1..n).map { JSONObject().put("ref", id(it)).put("category", "user").put("stamp", ts(it)).put("content", "prompt $it") }
        json(200, JSONObject().put("posts", JSONArray(all.takeLast(limit))))
    }

    private fun prompts() = rig.hub.transcript("s1").filterIsInstance<Item.User>().map { it.text }

    @Test fun aLongHistoryOpensOnItsLatestAndLoadEarlierPutsTheRestInFront() {
        connect()
        history(450)
        rig.hub.opened("s1")
        rig.until("the history") { prompts().isNotEmpty() }
        assertEquals("most=200&tail=8192", last("GET", "/api/chats/s1/posts").query)
        assertEquals(200, prompts().size)
        assertEquals("prompt 251", prompts().first())
        assertTrue(rig.hub.hasEarlier("s1"))

        rig.hub.loadEarlier("s1")
        assertTrue(rig.hub.loadingEarlier("s1"))
        // A second tap meanwhile asks for nothing more.
        rig.hub.loadEarlier("s1")
        rig.until("the earlier part") { !rig.hub.loadingEarlier("s1") }
        assertEquals(2, daemon.count("GET", "/api/chats/s1/posts"))
        assertEquals("most=400&tail=8192", last("GET", "/api/chats/s1/posts").query)
        assertEquals(400, prompts().size)
        assertEquals(listOf("prompt 51", "prompt 52"), prompts().take(2))
        assertEquals("prompt 450", prompts().last())
        assertTrue("400 of 400 asked for: there may be more", rig.hub.hasEarlier("s1"))

        rig.hub.loadEarlier("s1")
        rig.until("the start") { !rig.hub.loadingEarlier("s1") && daemon.count("GET", "/api/chats/s1/posts") == 3 }
        assertEquals(450, prompts().size)
        assertEquals("prompt 1", prompts().first())
        assertFalse(rig.hub.hasEarlier("s1"))
    }

    @Test fun aHistoryTheMacRewroteMeanwhileIsTakenWholeWithWhatCameSince() {
        connect()
        history(300)
        rig.hub.opened("s1")
        rig.until("the history") { prompts().size == 200 }
        // A live prompt arrives, then the Mac's history is rewritten (a compact): new ids throughout,
        // newer than what the phone had, but not newer than the live prompt it hasn't logged yet.
        rig.push(msg("post.added") { put("chatRef", "s1").put("post", JSONObject().put("ref", "live").put("category", "user").put("stamp", 1_000L).put("content", "a live one")) }) { "a live one" in prompts() }
        history(120, ts = { 500L + it }) { "r$it" }
        rig.hub.loadEarlier("s1")
        rig.until("taken whole") { !rig.hub.loadingEarlier("s1") && daemon.count("GET", "/api/chats/s1/posts") == 2 }
        assertEquals((1..120).map { "prompt $it" } + "a live one", prompts())
        assertFalse(rig.hub.hasEarlier("s1"))
    }

    @Test fun aShortHistoryHasNothingEarlierAndAFailedLoadEarlierIsSaid() {
        connect(session(LIMITED_ID))
        daemon.ok("GET", "/api/chats/$LIMITED_ID/posts", fixture("rest-session-events-limit"))
        rig.hub.opened(LIMITED_ID)
        rig.until("the history") { rig.hub.transcript(LIMITED_ID).isNotEmpty() }
        assertFalse(rig.hub.hasEarlier(LIMITED_ID))
        // Asked for anyway (an older screen): a failure is a toast, and what's shown stays.
        val shown = rig.hub.transcript(LIMITED_ID)
        daemon.on("GET", "/api/chats/$LIMITED_ID/posts") { refusal(500, "boom", null) }
        rig.hub.loadEarlier(LIMITED_ID)
        rig.until("the toast") { rig.toasts.isNotEmpty() && !rig.hub.loadingEarlier(LIMITED_ID) }
        assertEquals(words(Str.err_history), rig.toasts.last())
        assertEquals(shown, rig.hub.transcript(LIMITED_ID))
    }

    // ─── Blocked calls (GET …/blocked, Allow & retry, Dismiss) ───

    @Test fun blockedCallsAreListedRetriedAndDismissed() {
        connect(session("sess-blocked"))
        daemon.ok("GET", "/api/chats/sess-blocked/stopped-calls", fixture("rest-blocked"))
        val list = rig.call { rig.hub.blocked("sess-blocked") }.getOrThrow()
        assertEquals(BlockedWire.list(fixture("rest-blocked")), list)
        assertEquals(setOf("Bash", "WebFetch"), list.map { it.tool }.toSet())
        val bash = list.first { it.tool == "Bash" }
        val web = list.first { it.tool == "WebFetch" }

        daemon.ok("POST", "/api/chats/sess-blocked/stopped-calls/${bash.id}/again", fixture("rest-blocked-retry"))
        // (Each fixture numbers its random ids afresh: the calls are told apart by their tools here.)
        assertEquals(listOf("WebFetch"), rig.call { rig.hub.retryBlocked("sess-blocked", bash.id) }.getOrThrow().map { it.tool })
        // The session as the retry left it: in its shared terminal now.
        assertNotNull(rig.hub.session("sess-blocked")?.term)

        daemon.ok("DELETE", "/api/chats/sess-blocked/stopped-calls/${web.id}", fixture("rest-blocked-dismiss"))
        assertEquals(emptyList<Any>(), rig.call { rig.hub.dismissBlocked("sess-blocked", web.id) }.getOrThrow())
        assertEquals(1, daemon.count("DELETE", "/api/chats/sess-blocked/stopped-calls/${web.id}"))
    }

    @Test fun aRetryTheSessionCantTakeSaysWhy() {
        connect(session("sess-blocked"))
        daemon.on("POST", "/api/chats/sess-blocked/stopped-calls/b1/again") { refusal(409, "moved_on", "The conversation went on with Codex.") { put("to", "s2") } }
        assertEquals("The conversation went on with Codex.", rig.call { rig.hub.retryBlocked("sess-blocked", "b1") }.exceptionOrNull()?.message)
        daemon.on("DELETE", "/api/chats/sess-blocked/stopped-calls/b1") { refusal(404, "no_blocked", "That call isn’t blocked any more.") }
        assertEquals("That call isn’t blocked any more.", rig.call { rig.hub.dismissBlocked("sess-blocked", "b1") }.exceptionOrNull()?.message)
    }

    // ─── The "/" list (GET /api/shortcuts) ───

    @Test fun theSlashListIsTheProjectsOwnAndKeptAFewMinutes() {
        connect()
        daemon.ok("GET", "/api/shortcuts", fixture("rest-commands"))
        val list = rig.call { rig.hub.commands(CWD) }.getOrThrow()
        assertEquals(Wire.commands(fixture("rest-commands")), list)
        assertEquals("workspace=%2Fhome%2Fme%2FProjects%2Fapp-parser-fix", last("GET", "/api/shortcuts").query)
        rig.call { rig.hub.commands(CWD) }.getOrThrow()
        assertEquals("kept for the same folder", 1, daemon.count("GET", "/api/shortcuts"))
        rig.call { rig.hub.commands(null) }.getOrThrow()
        assertEquals("", last("GET", "/api/shortcuts").query)
        daemon.on("GET", "/api/shortcuts") { refusal(409, "agent_kit_absent", "Claude Code’s SDK isn’t here yet.") }
        assertEquals("Claude Code’s SDK isn’t here yet.", rig.call { rig.hub.commands("/home/me/Projects/demo") }.exceptionOrNull()?.message)
    }

    // ─── Going on: after the away stop, after a limit, on another provider ───

    @Test fun goingOnWithASessionPostsContinueAndHidesItsContinueAtOnce() {
        connect(session("sess-back") { put("pausedAway", true) })
        // The Mac's answer still says stopped: the phone hides Continue anyway until the update comes.
        daemon.ok("POST", "/api/chats/sess-back/proceed", fixture("rest-session-continue").also { it.getJSONObject("chat").put("pausedAway", true) })
        assertEquals("sess-back", rig.call { rig.hub.resume("sess-back") }.getOrThrow())
        assertEquals(JSONObject().toString(), last("POST", "/api/chats/sess-back/proceed").json.toString())
        assertFalse(rig.hub.session("sess-back")!!.stoppedForAway)
        // A terminal session still open goes on in a fork: the new one.
        daemon.ok("POST", "/api/chats/sess-back/proceed", JSONObject().put("chat", session("fork-1")).put("forked", true))
        assertEquals("fork-1", rig.call { rig.hub.resume("sess-back") }.getOrThrow())
        assertNotNull(rig.hub.session("fork-1"))
        daemon.on("POST", "/api/chats/sess-back/proceed") { refusal(409, "permit_open", "Claude is waiting for your answer above.") }
        assertEquals("Claude is waiting for your answer above.", rig.call { rig.hub.resume("sess-back") }.exceptionOrNull()?.message)
    }

    @Test fun afterALimitContinueSaysWhyAndCarryingOnByItselfCanBeTurnedOff() {
        connect(session(LIMITED))
        daemon.ok("POST", "/api/chats/$LIMITED/proceed", JSONObject().put("chat", session(LIMITED, state = "busy")))
        assertEquals(LIMITED, rig.call { rig.hub.continueAfterLimit(LIMITED) }.getOrThrow())
        assertEquals("cap_hit", last("POST", "/api/chats/$LIMITED/proceed").json.getString("cause"))

        daemon.ok("POST", "/api/chats/$LIMITED/carry-on", fixture("rest-session-auto-continue"))
        rig.call { rig.hub.autoContinue(LIMITED, false) }.getOrThrow()
        assertEquals(false, last("POST", "/api/chats/$LIMITED/carry-on").json.getBoolean("engaged"))
        val resume = rig.hub.session(LIMITED)!!.blocked!!.resume!!
        assertTrue("off, as the Mac's answer has it", resume.off)
        assertTrue(resume.canArm)
        daemon.on("POST", "/api/chats/$LIMITED/carry-on") { refusal(409, "not_available", "This session can’t carry on by itself from here.") }
        assertEquals("This session can’t carry on by itself from here.", rig.call { rig.hub.autoContinue(LIMITED, true) }.exceptionOrNull()?.message)
        assertEquals(true, last("POST", "/api/chats/$LIMITED/carry-on").json.getBoolean("engaged"))
    }

    @Test fun aSessionMovesToAnotherProviderHereOrInAFork() {
        connect(session(LIMITED) { put("backendRef", "openrouter-1") })
        daemon.ok("POST", "/api/chats/$LIMITED/backend", fixture("rest-session-provider"))
        assertEquals(LIMITED, rig.call { rig.hub.switchProvider(LIMITED, "anthropic") }.getOrThrow())
        assertEquals("anthropic", last("POST", "/api/chats/$LIMITED/backend").json.getString("backendRef"))
        assertEquals("anthropic", rig.hub.session(LIMITED)!!.providerId)
        daemon.ok("POST", "/api/chats/$LIMITED/backend", JSONObject().put("chat", session("fork-2")).put("forked", true))
        assertEquals("fork-2", rig.call { rig.hub.switchProvider(LIMITED, "anthropic") }.getOrThrow())
        daemon.on("POST", "/api/chats/$LIMITED/backend") { refusal(409, "backend_unchanged", "It's on that provider already.") }
        assertEquals("It's on that provider already.", rig.call { rig.hub.switchProvider(LIMITED, "anthropic") }.exceptionOrNull()?.message)
    }

    // ─── The live terminal, Stop ───

    @Test fun theTerminalsTicketIsOnTheRouteInUse() {
        connect(session("sess-term"))
        daemon.ok("POST", "/api/chats/sess-term/tty", fixture("rest-session-terminal"))
        val t = rig.call { rig.hub.terminal("sess-term") }.getOrThrow()
        assertEquals(daemon.base.replaceFirst("http", "ws") + "/api/ttys/term-id/live?pass=ticket", t.url)
        assertNull("the base URL: the page opens the socket itself", t.client)
        daemon.on("POST", "/api/chats/sess-term/tty") { refusal(409, "tty_missing", "This session isn’t running in a shared terminal.") }
        assertEquals("This session isn’t running in a shared terminal.", rig.call { rig.hub.terminal("sess-term") }.exceptionOrNull()?.message)
        daemon.ok("POST", "/api/chats/sess-term/show-window", JSONObject().put("latestApk", "Ghostty").put("beforehand", true))
        assertEquals("Ghostty" to true, rig.call { rig.hub.openOnMac("sess-term") }.getOrThrow())
    }

    @Test fun stopThatTheServerCantDoIsSaid() {
        connect(session("s1", state = "busy"))
        daemon.ok("POST", "/api/chats/s1/halt", fixture("rest-session-interrupt"))
        rig.hub.interrupt("s1")
        rig.until("Esc") { daemon.count("POST", "/api/chats/s1/halt") == 1 }
        rig.pump()
        assertTrue(rig.toasts.isEmpty())
        daemon.on("POST", "/api/chats/s1/halt") { refusal(409, "tty_chat", "This session runs in a terminal on your Mac. Press Esc there to stop it.") }
        rig.hub.interrupt("s1")
        rig.until("the toast") { rig.toasts.isNotEmpty() }
        assertEquals("This session runs in a terminal on your Mac. Press Esc there to stop it.", rig.toasts.single())
    }

    // ─── A Codex approval, answered from the phone ───

    @Test fun aCodexApprovalIsAnsweredFromThePhoneAndGoesWhenResolved() {
        connect(
            session("cx-1", state = "your_turn") { put("engine", "codex") },
            approvals = listOf(approval("cx-a1", "cx-1", summary = "Bash: npm test") { put("engine", "codex") }),
        )
        assertEquals(listOf("cx-a1"), rig.hub.waitingAsks("cx-1").map { it.id })
        daemon.ok("POST", "/api/permits/cx-a1", fixture("rest-approval-answer"))
        assertTrue(rig.call { rig.hub.answerApproval("cx-a1", Answer.Deny) })
        assertEquals("refuse", last("POST", "/api/permits/cx-a1").json.getString("verdict"))
        assertTrue(rig.hub.waitingAsks("cx-1").isEmpty())
        rig.push(msg("permit.settled") { put("ref", "cx-a1").put("chatRef", "cx-1").put("verdict", "refuse").put("actor", "handset") }) { "cx-a1" in rig.gone }
        assertTrue(rig.hub.pendingApprovals.isEmpty())
    }

    @Test fun aCodexApprovalAnsweredElsewhereFirstCountsAsDone() {
        connect(session("cx-1", state = "your_turn") { put("engine", "codex") }, approvals = listOf(approval("cx-a1", "cx-1")))
        val (status, body) = refusalBody("rest-approval-already")
        daemon.on("POST", "/api/permits/cx-a1") { json(status, body) }
        assertTrue(rig.call { rig.hub.answerApproval("cx-a1", Answer.Allow) })
        assertTrue(rig.hub.pendingApprovals.isEmpty())
    }

    // ─── A model switch Claude Code asks about ("Switch model?") ───

    @Test fun aModelSwitchClaudeCodeAsksAboutComesBackWithItsWordsAndGoesOnlyOnceConfirmed() {
        connect(session("s1") { put("llm", "claude-opus-5-5") })
        val (status, body) = refusalBody("rest-session-model-confirm")
        daemon.on("POST", "/api/chats/s1/llm") { json(status, body) }
        val e = rig.call { rig.hub.setModel("s1", "sonnet") }.exceptionOrNull()
        assertTrue("$e", e is com.prudnikweb.hypernova.data.SwitchAsked)
        e as com.prudnikweb.hypernova.data.SwitchAsked
        assertEquals("Switch model?", e.title)
        assertEquals(listOf("Your next response will be slower and use more tokens", "This conversation is cached for the current model. Switching to Sonnet 5.5 means the full history gets re-read."), e.warning)
        assertFalse("not confirmed yet", JSONObject(last("POST", "/api/chats/s1/llm").body).has("confirmSwitch"))
        assertEquals("the chip doesn't move", "claude-opus-5-5", rig.hub.session("s1")!!.model)
        // Switch: the same request, confirmed, and only its answer moves the chip.
        daemon.ok("POST", "/api/chats/s1/llm", JSONObject().put("llm", "claude-sonnet-5-5").put("takesEffect", "immediately"))
        rig.call { rig.hub.setModel("s1", "sonnet", confirmSwitch = true) }.getOrThrow()
        val b = JSONObject(last("POST", "/api/chats/s1/llm").body)
        assertEquals(true, b.getBoolean("confirmSwitch"))
        assertEquals("sonnet", b.getString("llm"))
        assertEquals("claude-sonnet-5-5", rig.hub.session("s1")!!.model)
    }

    @Test fun anEffortChangeClaudeCodeAsksAboutComesBackWithItsWordsAndGoesOnlyOnceConfirmed() {
        connect(session("s1") { put("depth", "high") })
        val (status, body) = refusalBody("rest-session-effort-confirm")
        daemon.on("POST", "/api/chats/s1/depth") { json(status, body) }
        val e = rig.call { rig.hub.setEffort("s1", "low") }.exceptionOrNull()
        assertTrue("$e", e is com.prudnikweb.hypernova.data.SwitchAsked)
        e as com.prudnikweb.hypernova.data.SwitchAsked
        assertEquals("Change effort level?", e.title)
        assertEquals(listOf("Your next response will be slower and use more tokens", "This conversation is cached for the current effort level. Switching to low means the full history gets re-read."), e.warning)
        assertFalse("not confirmed yet", JSONObject(last("POST", "/api/chats/s1/depth").body).has("confirmSwitch"))
        // Switch: the same request, confirmed.
        daemon.ok("POST", "/api/chats/s1/depth", JSONObject().put("depth", "low").put("takesEffect", "immediately"))
        assertFalse(rig.call { rig.hub.setEffort("s1", "low", confirmSwitch = true) }.getOrThrow())
        val b = JSONObject(last("POST", "/api/chats/s1/depth").body)
        assertEquals(true, b.getBoolean("confirmSwitch"))
        assertEquals("low", b.getString("depth"))
    }

    // ─── Q5: Claude Code's own queue ───

    @Test fun promptsInClaudeCodesQueueShowAsQueuedAndGoWhenItTakesThem() {
        // As the snapshot fixture has the main session's queue: one prompt waiting behind the turn.
        val q = JSONArray().put(JSONObject().put("ref", "q:2").put("content", "Check the lexer as well").put("moment", 900L).put("sendRef", JSONObject.NULL))
        connect(session("s1", state = "busy") { put("upcoming", q).put("waitingCount", 1) })
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray().put(JSONObject().put("ref", "u1").put("category", "user").put("stamp", 800L).put("content", "Fix the parser"))))
        rig.hub.opened("s1")
        rig.until("the queue drawn") { rig.hub.transcript("s1").any { it is Item.User && it.key == "queued:q:2" } }
        val queued = rig.hub.transcript("s1").filterIsInstance<Item.User>().single { it.key == "queued:q:2" }
        assertEquals("Check the lexer as well", queued.text)
        assertTrue(queued.queued)
        // Claude Code takes it: off the queue, and its own copy is the prompt.
        rig.push(msg("chat.changed") { put("chat", session("s1", state = "busy") { put("upcoming", JSONArray()).put("waitingCount", 0) }) }) {
            rig.hub.transcript("s1").none { it is Item.User && it.key == "queued:q:2" }
        }
    }
}

private const val LIMITED_ID = "c0ffee00-0000-4000-8000-00000000beef"
