package com.prudnikweb.hypernova.data.live

import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.NewSessionMemory
import com.prudnikweb.hypernova.data.AlwaysScope
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.Asides
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Resolution
import com.prudnikweb.hypernova.data.SendStatus
import com.prudnikweb.hypernova.data.WaitingTooLate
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the hub's actions ask of the daemon (docs/PROTOCOL.md, "REST", "Approvals", "Session menu", "Held prompts"). */
@RunWith(RigRunner::class)
class ActionsTest {
    private val daemon = FakeDaemon()
    private val rig by lazy { HubRig(daemon) }

    @After fun tearDown() = rig.close()

    private fun connect(vararg sessions: JSONObject, approvals: List<JSONObject> = emptyList()) {
        daemon.snapshot = snapshot(sessions = sessions.toList().ifEmpty { listOf(session("s1")) }, approvals = approvals)
        rig.connect()
    }

    private fun last(method: String, path: String): FakeDaemon.Req = daemon.calls(method, path).last()

    // ─── Approvals ───

    private fun answered(answer: Answer): JSONObject {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.ok("POST", "/api/permits/a1")
        assertTrue(rig.call { rig.hub.answerApproval("a1", answer) })
        assertTrue("answered: off the pending list", rig.hub.pendingApprovals.isEmpty())
        return last("POST", "/api/permits/a1").json
    }

    @Test fun allow() = assertEquals("grant", answered(Answer.Allow).getString("verdict"))

    @Test fun deny() = assertEquals("refuse", answered(Answer.Deny).getString("verdict"))

    @Test fun always() {
        val b = answered(Answer.Always)
        assertEquals("remember", b.getString("verdict"))
        assertFalse(b.has("reach"))
    }

    @Test fun alwaysWithAScopeAndRules() {
        val b = answered(Answer.AlwaysAs(AlwaysScope.Project, listOf("Bash(npm test:*)", "Bash(npm run lint)")))
        assertEquals("remember", b.getString("verdict"))
        assertEquals("project", b.getString("reach"))
        assertEquals(listOf("Bash(npm test:*)", "Bash(npm run lint)"), b.getJSONArray("policies").let { a -> (0 until a.length()).map(a::getString) })
    }

    @Test fun forTheSession() = assertEquals("chat", answered(Answer.Session).getString("verdict"))

    @Test fun approveAPlan() = assertEquals("grant", answered(Answer.ApprovePlan).getString("verdict"))

    @Test fun keepPlanningIsADenyWithAMessage() {
        val b = answered(Answer.KeepPlanning)
        assertEquals("refuse", b.getString("verdict"))
        assertTrue(b.getString("sentence").isNotBlank())
    }

    @Test fun answersToQuestions() {
        val b = answered(Answer.Answers(mapOf("Which DB?" to "Postgres")))
        assertEquals("grant", b.getString("verdict"))
        assertEquals("Postgres", b.getJSONObject("responses").getString("Which DB?"))
    }

    @Test fun theAnswerShowsAtOnceBeforeTheServerConfirms() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray().put(JSONObject().put("ref", "ev").put("category", "permit").put("stamp", 1L).put("permitRef", "a1"))))
        rig.hub.opened("s1")
        // The waiting approval has its card from the snapshot alone: the history is in when its load is over.
        rig.until("history") { !rig.hub.loadingTranscript("s1") }
        // The daemon holds the answer a moment; the card says Allowed meanwhile.
        val gate = java.util.concurrent.CountDownLatch(1)
        daemon.on("POST", "/api/permits/a1") { gate.await(); json(200, JSONObject()) }
        val d = rig.hub.answerAsync("a1", Answer.Allow)
        rig.pump()
        assertEquals(Resolution.Allowed, rig.hub.transcript("s1").filterIsInstance<Item.Approval>().single().resolved)
        assertTrue(rig.hub.waitingAsks("s1").isEmpty())
        gate.countDown()
        rig.until("the answer") { d.isCompleted }
    }

    @Test fun allowSeveralAtOnce() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1"), approval("a2", "s1"), approval("a3", "s1")))
        daemon.ok("POST", "/api/chats/s1/grant-all", JSONObject().put("allowed", JSONArray(listOf("a1", "a2"))))
        val r = rig.call { rig.hub.allowSeveral("s1", listOf("a1", "a2")) }
        assertEquals(2, r.getOrThrow())
        assertEquals(listOf("a1", "a2"), last("POST", "/api/chats/s1/grant-all").json.getJSONArray("refs").let { a -> (0 until a.length()).map(a::getString) })
        assertEquals(listOf("a3"), rig.hub.pendingApprovals.map { it.id })
    }

    @Test fun allowSeveralThatFailsPutsTheAsksBack() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1"), approval("a2", "s1")))
        daemon.on("POST", "/api/chats/s1/grant-all") { FakeDaemon.refusal(500, "boom", "Could not allow") }
        val r = rig.call { rig.hub.allowSeveral("s1", listOf("a1", "a2")) }
        assertEquals("Could not allow", r.exceptionOrNull()?.message)
        assertEquals(listOf("a1", "a2"), rig.hub.waitingAsks("s1").map { it.id })
    }

    // ─── Prompts ───

    @Test fun aPromptAsksToBeHeldAndCarriesItsClientId() {
        connect(session("s1", state = "busy"))
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "busy")))
        val r = rig.call { rig.hub.send("s1", "  run the tests  ", emptyList(), false) }
        assertEquals("s1", r.getOrThrow())
        val b = last("POST", "/api/chats/s1/say").json
        assertEquals("run the tests", b.getString("content"))
        assertTrue(b.getBoolean("park"))
        assertFalse(b.has("overwrite"))
        assertTrue(b.getString("sendRef").isNotBlank())
    }

    @Test fun aSentPromptShowsAsSendingUntilTheServersCopyArrives() {
        connect(session("s1", state = "resting"))
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray()))
        rig.hub.opened("s1")
        rig.until("history") { !rig.hub.loadingTranscript("s1") }
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "busy")))
        rig.call { rig.hub.send("s1", "hello", emptyList(), false) }
        val copy = rig.hub.transcript("s1").filterIsInstance<Item.User>().single()
        assertEquals(SendStatus.Sending, copy.status)
        assertTrue(rig.hub.sending("s1"))
        val cid = last("POST", "/api/chats/s1/say").json.getString("sendRef")
        rig.push(msg("post.added") { put("chatRef", "s1").put("post", JSONObject().put("ref", "e1").put("category", "user").put("stamp", 9L).put("content", "hello").put("sendRef", cid)) }) {
            rig.hub.transcript("s1").any { it.key == "e1" }
        }
        val users = rig.hub.transcript("s1").filterIsInstance<Item.User>()
        assertEquals(listOf("e1"), users.map { it.key })
        assertNull(users.single().status)
        assertFalse(rig.hub.sending("s1"))
    }

    @Test fun aPromptTheServerHeldIsShownByTheSessionsHeldNotACopy() {
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray()))
        rig.hub.opened("s1")
        rig.until("history") { !rig.hub.loadingTranscript("s1") }
        val held = JSONArray().put(JSONObject().put("ref", "h1").put("content", "after that, deploy").put("moment", 1L))
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "your_turn") { put("parked", held) }).put("addedToUpcoming", true).put("wasParked", true).put("parkedRef", "h1"))
        rig.call { rig.hub.send("s1", "after that, deploy", emptyList(), false) }
        val users = rig.hub.transcript("s1").filterIsInstance<Item.User>()
        assertEquals(listOf("held:h1"), users.map { it.key })
        assertEquals(SendStatus.Held, users.single().status)
        assertEquals(1, rig.hub.heldCount("s1"))
    }

    @Test fun anImmediateCommandTheServerTypesAtOnceIsNotHeld() {
        // The phone always asks for hold; the daemon types Claude Code's immediate commands (/btw, /status…) at once.
        connect(session("s1", state = "your_turn"), approvals = listOf(approval("a1", "s1")))
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray()))
        rig.hub.opened("s1")
        rig.until("history") { !rig.hub.loadingTranscript("s1") }
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "your_turn")).put("addedToUpcoming", false))
        rig.call { rig.hub.send("s1", "/status", emptyList(), false) }
        assertTrue(last("POST", "/api/chats/s1/say").json.getBoolean("park"))
        val users = rig.hub.transcript("s1").filterIsInstance<Item.User>()
        assertEquals(1, users.size)
        assertEquals(SendStatus.Sending, users.single().status)
        assertEquals(0, rig.hub.heldCount("s1"))
    }

    @Test fun replaceSendsWithoutHold() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1")))
        rig.call { rig.hub.send("s1", "new text", emptyList(), true) }
        val b = last("POST", "/api/chats/s1/say").json
        assertTrue(b.getBoolean("overwrite"))
        assertFalse(b.has("park"))
    }

    @Test fun aSideQuestionGoesToTheBtwRoute() {
        assertEquals("why is it slow?", Asides.sideQuestion("/btw why is it slow?"))
        assertNull("a bare /btw is not a question", Asides.sideQuestion("/btw"))
        connect(session("s1", state = "busy"))
        daemon.ok("POST", "/api/chats/s1/aside", JSONObject().put("aside", JSONObject().put("ref", "b1").put("inquiry", "why is it slow?").put("condition", "asking").put("askedAt", 1L)))
        rig.call { rig.hub.askAside("s1", "  why is it slow?  ") }
        assertEquals("why is it slow?", last("POST", "/api/chats/s1/aside").json.getString("inquiry"))
        assertEquals(0, daemon.count("POST", "/api/chats/s1/say"))
    }

    @Test fun whileTheServerIsAwayAPromptWaitsOnThePhoneAndGoesWhenItIsBack() {
        connect(session("s1"))
        daemon.down = true
        daemon.closeSocket()
        // The at-once retry has failed too: the next one waits 30 s.
        rig.until("not linked") { rig.hub.link.state != LinkState.Connected && rig.hub.link.retryAt != null }
        rig.call { rig.hub.send("s1", "when you're back", emptyList(), false) }
        assertEquals(0, daemon.count("POST", "/api/chats/s1/say"))
        assertEquals(1, rig.hub.waitingCount("s1"))
        assertEquals(SendStatus.WaitingMac, rig.hub.waiting("s1").single().status)

        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "busy")))
        daemon.down = false
        rig.advance(30_100)
        rig.until("the flush") { daemon.count("POST", "/api/chats/s1/say") == 1 && rig.hub.waitingCount("s1") == 0 }
        assertEquals("when you're back", last("POST", "/api/chats/s1/say").json.getString("content"))
    }

    @Test fun aPromptNothingAnsweredWaitsUnderTheSameNameAndGoesAgain() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/say") { FakeDaemon.drop() }
        val r = rig.call { rig.hub.send("s1", "are you there", emptyList(), false) }
        assertTrue("held on the phone, not failed", r.isSuccess)
        assertEquals("waiting (link ${rig.hub.link}, toasts ${rig.toasts}, calls ${daemon.count("POST", "/api/chats/s1/say")})", 1, rig.hub.waitingCount("s1"))
        val first = daemon.calls("POST", "/api/chats/s1/say").last().json.getString("sendRef")
        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1")))
        rig.advance(20_100)
        rig.until("sent again") { rig.hub.waitingCount("s1") == 0 }
        assertEquals("the same clientId, so a repeat is safe", first, last("POST", "/api/chats/s1/say").json.getString("sendRef"))
    }

    @Test fun editAndRemoveAHeldPrompt() {
        val held = JSONArray().put(JSONObject().put("ref", "h1").put("content", "deploy").put("moment", 1L))
        connect(session("s1", state = "your_turn") { put("parked", held) })
        daemon.ok("PUT", "/api/chats/s1/parked/h1", JSONObject().put("chat", session("s1", state = "your_turn") { put("parked", JSONArray().put(JSONObject().put("ref", "h1").put("content", "deploy to staging").put("moment", 1L))) }))
        assertTrue(rig.call { rig.hub.editHeld("s1", "h1", "deploy to staging") }.isSuccess)
        assertEquals("deploy to staging", last("PUT", "/api/chats/s1/parked/h1").json.getString("content"))
        daemon.ok("DELETE", "/api/chats/s1/parked/h1", JSONObject().put("chat", session("s1", state = "your_turn")))
        assertTrue(rig.call { rig.hub.removeHeld("s1", "h1") }.isSuccess)
        assertEquals(0, rig.hub.heldCount("s1"))
        // Taken back: no copy of it stands in as sent.
        assertTrue(rig.hub.transcript("s1").none { (it as? Item.User)?.text?.startsWith("deploy") == true })
    }

    @Test fun editingAHeldPromptStopsItBeingSentFirstThenSavesOrCancels() {
        val h = JSONObject().put("ref", "h1").put("content", "deploy").put("moment", 1L)
        connect(session("s1", state = "your_turn") { put("parked", JSONArray().put(h)) })
        val item = rig.hub.transcript("s1").filterIsInstance<Item.User>().single { it.heldId == "h1" }
        daemon.ok("PUT", "/api/chats/s1/parked/h1", JSONObject().put("chat", session("s1", state = "your_turn") { put("parked", JSONArray().put(JSONObject(h.toString()).put("openForChange", true))) }))
        val edit = rig.call { rig.hub.openWaitingEdit("s1", item) }.getOrThrow()
        assertTrue("the server is told before anything opens", last("PUT", "/api/chats/s1/parked/h1").json.getBoolean("openForChange"))
        assertTrue(rig.hub.transcript("s1").filterIsInstance<Item.User>().single { it.heldId == "h1" }.editing)
        assertEquals("deploy", edit.text)
        daemon.ok("PUT", "/api/chats/s1/parked/h1", JSONObject().put("chat", session("s1", state = "your_turn") { put("parked", JSONArray().put(h)) }))
        rig.hub.cancelWaitingEdit(edit)
        rig.until("told it's no longer being edited") { !last("PUT", "/api/chats/s1/parked/h1").json.getBoolean("openForChange") }
        assertTrue(rig.call { rig.hub.saveWaitingEdit(edit, " deploy to staging ") }.isSuccess)
        assertEquals("deploy to staging", last("PUT", "/api/chats/s1/parked/h1").json.getString("content"))
    }

    @Test fun aHeldPromptThatLeftBeforeTheChoiceSaysSoInTheChatNotInAToast() {
        val h = JSONObject().put("ref", "h1").put("content", "deploy").put("moment", 1L)
        connect(session("s1", state = "your_turn") { put("parked", JSONArray().put(h)) })
        val item = rig.hub.transcript("s1").filterIsInstance<Item.User>().single { it.heldId == "h1" }
        daemon.on("PUT", "/api/chats/s1/parked/h1") { refusal(404, "parked_missing", "That message isn’t held any more: it was sent or removed.") }
        val r = rig.call { rig.hub.openWaitingEdit("s1", item) }
        assertTrue(r.exceptionOrNull() is WaitingTooLate)
        daemon.on("DELETE", "/api/chats/s1/parked/h1") { refusal(409, "sending", "That message is being sent right now.") }
        assertTrue(rig.call { rig.hub.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
    }

    @Test fun aServerFromBeforeItCouldHoldOneBackStillEdits() {
        val h = JSONObject().put("ref", "h1").put("content", "deploy").put("moment", 1L)
        connect(session("s1", state = "your_turn") { put("parked", JSONArray().put(h)) })
        val item = rig.hub.transcript("s1").filterIsInstance<Item.User>().single { it.heldId == "h1" }
        daemon.on("PUT", "/api/chats/s1/parked/h1") { refusal(400, "nothing_given", "Write something first.") }
        assertEquals("h1", rig.call { rig.hub.openWaitingEdit("s1", item) }.getOrThrow().heldId)
    }

    @Test fun aQueueEntryCanBeRemovedOrTakenOutOnlyWhenTheServerSaysSo() {
        val q = { JSONArray().put(JSONObject().put("ref", "q:1").put("content", "and the docs").put("moment", 1L).put("sendRef", JSONObject.NULL)) }
        connect(session("s1", state = "busy") { put("upcoming", q()); put("waitingCount", 1); put("tty", JSONObject().put("ref", "t").put("computerCols", 0).put("handsetCols", 0)) })
        daemon.ok("GET", "/api/chats/s1/posts", JSONObject().put("posts", JSONArray()))
        rig.hub.opened("s1")
        rig.until("history") { !rig.hub.loadingTranscript("s1") }
        val older = rig.hub.transcript("s1").filterIsInstance<Item.User>().single()
        assertNull("an older server can't", older.queueId)
        assertFalse(older.changeable)

        daemon.push(JSONObject().put("topic", "chat.changed").put("chat", session("s1", state = "busy") { put("upcoming", q()); put("waitingCount", 1); put("upcomingEdit", true); put("tty", JSONObject().put("ref", "t").put("computerCols", 0).put("handsetCols", 0)) }))
        rig.until("it says so") { rig.hub.transcript("s1").filterIsInstance<Item.User>().singleOrNull()?.queueId == "q:1" }
        val item = rig.hub.transcript("s1").filterIsInstance<Item.User>().single()
        assertTrue(item.changeable)

        val heldNow = JSONArray().put(JSONObject().put("ref", "h9").put("content", "and the docs").put("moment", 1L).put("openForChange", true))
        daemon.ok("POST", "/api/chats/s1/upcoming/q:1/reopen", JSONObject().put("chat", session("s1", state = "busy") { put("parked", heldNow); put("upcomingEdit", true) }).put("parkedRef", "h9").put("content", "and the docs, whole"))
        val edit = rig.call { rig.hub.openWaitingEdit("s1", item) }.getOrThrow()
        assertEquals("h9", edit.heldId)
        assertEquals("and the docs, whole", edit.text)
        val shown = rig.hub.transcript("s1").filterIsInstance<Item.User>().single()
        assertEquals("h9", shown.heldId)
        assertTrue(shown.editing)

        // Removing one that's still queued; and one Claude took first.
        daemon.ok("DELETE", "/api/chats/s1/upcoming/q:1", JSONObject().put("chat", session("s1", state = "busy") { put("upcomingEdit", true) }))
        assertTrue(rig.call { rig.hub.removeWaitingMessage("s1", item) }.isSuccess)
        daemon.on("DELETE", "/api/chats/s1/upcoming/q:1") { refusal(404, "no_queued", "That message isn’t queued any more: Claude has it.") }
        assertTrue(rig.call { rig.hub.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
    }

    @Test fun anOfflineMessageBeingEditedDoesNotGoWhenTheServerComesBack() {
        connect(session("s1"))
        daemon.down = true
        daemon.closeSocket()
        rig.until("not linked") { rig.hub.link.state != LinkState.Connected && rig.hub.link.retryAt != null }
        rig.call { rig.hub.send("s1", "when you're back", emptyList(), false) }
        val item = rig.hub.waiting("s1").single()
        val edit = rig.call { rig.hub.openWaitingEdit("s1", item) }.getOrThrow()
        assertTrue(rig.hub.waiting("s1").single().editing)

        daemon.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "busy")))
        daemon.down = false
        rig.advance(30_100)
        rig.until("linked") { rig.hub.link.state == LinkState.Connected }
        rig.advance(3_000)
        assertEquals("the link is back and it stays", 0, daemon.count("POST", "/api/chats/s1/say"))
        assertTrue(rig.call { rig.hub.saveWaitingEdit(edit, "when you are back") }.isSuccess)
        rig.until("saved, it goes") { daemon.count("POST", "/api/chats/s1/say") == 1 }
        assertEquals("when you are back", last("POST", "/api/chats/s1/say").json.getString("content"))
    }

    // ─── Session settings ───

    @Test fun setModeSaysWhetherItAppliesNextTurn() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/ask-mode", JSONObject().put("chat", session("s1") { put("askMode", "plan") }).put("takesEffect", "following_round"))
        assertTrue(rig.call { rig.hub.setMode("s1", "plan") }.getOrThrow())
        assertEquals("plan", last("POST", "/api/chats/s1/ask-mode").json.getString("askMode"))
        assertEquals("plan", rig.hub.session("s1")!!.mode)
    }

    @Test fun setEffort() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/depth", JSONObject().put("chat", session("s1") { put("depth", "high") }))
        assertFalse(rig.call { rig.hub.setEffort("s1", "high") }.getOrThrow())
        assertEquals("high", last("POST", "/api/chats/s1/depth").json.getString("depth"))
        assertEquals("high", rig.hub.session("s1")!!.effort)
    }

    @Test fun setModelAndTheChipFollowsAtOnce() {
        connect(session("s1") { put("llm", "sonnet") })
        daemon.ok("POST", "/api/chats/s1/llm", JSONObject().put("llm", "opus").put("takesEffect", "following_round"))
        val m = rig.call { rig.hub.setModel("s1", "opus", false) }.getOrThrow()
        assertEquals("opus", m.model)
        assertTrue(m.nextTurn)
        val b = last("POST", "/api/chats/s1/llm").json
        assertEquals("opus", b.getString("llm"))
        assertFalse(b.has("okToPay"))
        assertEquals("opus", rig.hub.session("s1")!!.model)
    }

    @Test fun theDefaultModelIsSentAsNull() {
        connect(session("s1") { put("llm", "sonnet") })
        daemon.ok("POST", "/api/chats/s1/llm", JSONObject())
        rig.call { rig.hub.setModel("s1", null, true) }
        val b = last("POST", "/api/chats/s1/llm").json
        assertTrue(b.isNull("llm"))
        assertTrue(b.getBoolean("okToPay"))
    }

    // ─── The Home card's menu ───

    @Test fun renameTrimsTheName() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/retitle", JSONObject().put("chat", session("s1", title = "Parser fix")))
        assertTrue(rig.call { rig.hub.renameSession("s1", "  Parser fix ") }.isSuccess)
        assertEquals("Parser fix", last("POST", "/api/chats/s1/retitle").json.getString("handle"))
        assertEquals("Parser fix", rig.hub.session("s1")!!.name)
    }

    @Test fun stopRespawnAndDelete() {
        connect(session("s1", state = "busy"))
        daemon.ok("POST", "/api/chats/s1/end", JSONObject().put("chat", session("s1", state = "over")))
        assertTrue(rig.call { rig.hub.stopSession("s1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/chats/s1/end"))
        daemon.ok("POST", "/api/chats/s1/relaunch", JSONObject().put("chat", session("s1", state = "launching")))
        assertTrue(rig.call { rig.hub.respawnSession("s1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/chats/s1/relaunch"))
        daemon.ok("DELETE", "/api/chats/s1")
        assertTrue(rig.call { rig.hub.deleteSession("s1") }.isSuccess)
        assertEquals(1, daemon.count("DELETE", "/api/chats/s1"))
        // An older server's answer has no session: it's gone there.
        assertTrue(rig.hub.sessions.none { it.id == "s1" })
    }

    @Test fun writingInASessionWhoseFolderHasGoneSaysSo() {
        connect(session("s1", state = "over"))
        daemon.on("POST", "/api/chats/s1/say") { json(409, JSONObject().put("refusal", JSONObject().put("cause", "folder_gone").put("sentence", "The folder it ran in is gone."))) }
        assertEquals("The folder it ran in is gone.", rig.call { rig.hub.send("s1", "carry on", emptyList(), false) }.exceptionOrNull()?.message)
        assertEquals(com.prudnikweb.hypernova.data.Phase.Ended, rig.hub.session("s1")?.phase)
    }

    @Test fun removeLeavesItEndedForHistory() {
        connect(session("s1", state = "resting"))
        daemon.ok("DELETE", "/api/chats/s1", JSONObject().put("ok", true).put("chat", session("s1", state = "over")))
        assertTrue(rig.call { rig.hub.deleteSession("s1") }.isSuccess)
        assertEquals(com.prudnikweb.hypernova.data.Phase.Ended, rig.hub.session("s1")?.phase)
    }

    @Test fun deleteOnAnOlderServerSaysItNeedsUpdating() {
        connect(session("s1"))
        daemon.on("DELETE", "/api/chats/s1") { json(409, JSONObject().put("refusal", JSONObject().put("cause", "not_job_mode").put("sentence", "Only a session in claude agents can be stopped or deleted here."))) }
        val r = rig.call { rig.hub.deleteSession("s1") }
        assertTrue(r.isFailure)
        assertEquals(rig.res.getString(Str.err_delete_older), r.exceptionOrNull()?.message)
        // The card stays: nothing was deleted.
        assertTrue(rig.hub.sessions.any { it.id == "s1" })
    }

    @Test fun deleteRefusedSaysTheServersOwnWords() {
        connect(session("s1"))
        daemon.on("DELETE", "/api/chats/s1") { json(409, JSONObject().put("refusal", JSONObject().put("cause", "tty_showing").put("sentence", "It’s open in a terminal Hypernova doesn’t hold."))) }
        val r = rig.call { rig.hub.deleteSession("s1") }
        assertEquals("It’s open in a terminal Hypernova doesn’t hold.", r.exceptionOrNull()?.message)
        assertTrue(rig.hub.sessions.any { it.id == "s1" })
    }

    @Test fun restartPostsAndTakesTheSessionBack() {
        connect(session("s1"))
        daemon.ok("POST", "/api/chats/s1/reboot", JSONObject().put("chat", session("s1", state = "launching")))
        assertTrue(rig.call { rig.hub.restartSession("s1") }.isSuccess)
        assertEquals(1, daemon.count("POST", "/api/chats/s1/reboot"))
        assertEquals(1, rig.hub.sessions.count { it.id == "s1" })
        rig.until("it's starting") { rig.hub.session("s1")?.phase == com.prudnikweb.hypernova.data.Phase.Starting }
    }

    @Test fun restartOnAnOlderServerSaysItNeedsUpdating() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/reboot") { json(404, JSONObject().put("refusal", JSONObject().put("cause", "nothing_there").put("sentence", "Not found"))) }
        assertEquals(rig.res.getString(Str.err_restart_older), rig.call { rig.hub.restartSession("s1") }.exceptionOrNull()?.message)
    }

    @Test fun restartOfASessionGoneSaysSoNotUpdate() {
        connect(session("s1"))
        daemon.on("POST", "/api/chats/s1/reboot") { json(404, JSONObject().put("refusal", JSONObject().put("cause", "chat_missing").put("sentence", "That session no longer exists."))) }
        assertEquals("That session no longer exists.", rig.call { rig.hub.restartSession("s1") }.exceptionOrNull()?.message)
    }

    @Test fun respawnOutdatedJobsUsesTheSlowRoute() {
        connect(session("s1"), session("s2"))
        daemon.ok("POST", "/api/background-jobs/relaunch", JSONObject().put("results", JSONArray()))
        assertTrue(rig.call { rig.hub.respawnOutdated(listOf("s1", "s2")) }.isSuccess)
        assertEquals(2, last("POST", "/api/background-jobs/relaunch").json.getJSONArray("refs").length())
    }

    @Test fun interruptPosts() {
        connect(session("s1", state = "busy"))
        daemon.ok("POST", "/api/chats/s1/halt")
        rig.hub.interrupt("s1")
        rig.until("the interrupt") { daemon.count("POST", "/api/chats/s1/halt") == 1 }
    }

    // ─── The terminal's menu ───

    @Test fun answerAMenuChoiceAndCancelOne() {
        connect(session("s1", state = "your_turn"))
        daemon.ok("POST", "/api/chats/s1/dialog")
        rig.call { rig.hub.answerMenu("s1", "m1", 2, alt = true) }
        var b = last("POST", "/api/chats/s1/dialog").json
        assertEquals("m1", b.getString("dialogRef"))
        assertEquals(2, b.getInt("selection"))
        assertTrue(b.getBoolean("alternate"))
        rig.call { rig.hub.answerMenu("s1", "m1", null, alt = false) }
        b = last("POST", "/api/chats/s1/dialog").json
        assertTrue(b.getBoolean("backOut"))
        assertFalse(b.has("selection"))
    }

    @Test fun menuStepsMoveOrJump() {
        connect(session("s1", state = "your_turn"))
        daemon.ok("POST", "/api/chats/s1/dialog")
        rig.call { rig.hub.menuStep("s1", "m1", move = -3, step = null) }
        assertEquals(-1, last("POST", "/api/chats/s1/dialog").json.getInt("shift"))
        rig.call { rig.hub.menuStep("s1", "m1", move = null, step = 2) }
        val b = last("POST", "/api/chats/s1/dialog").json
        assertEquals(2, b.getInt("currentTool"))
        assertFalse(b.has("shift"))
    }

    // ─── Reads ───

    @Test fun historySearchAsksTheServerAndAnOlderServerMeansFilterOnThePhone() {
        connect(session("s1"))
        daemon.ok("GET", "/api/past/find", JSONObject().put("hits", JSONArray()))
        assertTrue(rig.call { rig.hub.searchHistory("  parser bug ") }.isSuccess)
        assertEquals("find=parser+bug", last("GET", "/api/past/find").query)
        daemon.on("GET", "/api/past/find") { FakeDaemon.refusal(404, "nothing_there", null) }
        assertNull(rig.call { rig.hub.searchHistory("x") }.getOrThrow())
    }

    @Test fun permissionRulesAreTheSessionsOwn() {
        connect(session("s1"))
        daemon.ok("GET", "/api/chats/s1/rules-in-force", JSONObject().put("allow", JSONArray().put("Bash(ls)")).put("deny", JSONArray()).put("ask", JSONArray()))
        assertTrue(rig.call { rig.hub.permissionRules("s1") }.isSuccess)
        assertEquals(1, daemon.count("GET", "/api/chats/s1/rules-in-force"))
    }

    @Test fun theSideQuestionsAnswerIsRead() {
        connect(session("s1"))
        daemon.ok("GET", "/api/chats/s1/aside", JSONObject())
        assertTrue(rig.call { rig.hub.aside("s1") }.isSuccess)
        assertEquals(1, daemon.count("GET", "/api/chats/s1/aside"))
    }

    @Test fun anOlderServerWithoutModelsListsNone() {
        connect(session("s1"))
        assertEquals(emptyList<Any>(), rig.call { rig.hub.models() }.getOrThrow())
    }

    @Test fun claudeAgentsSettingIsPostedAndApplied() {
        connect(session("s1"))
        daemon.ok("POST", "/api/claude-engine", JSONObject().put("claude", JSONObject().put("present", true).put("asJobs", true)))
        rig.call { rig.hub.setClaudeAgents(true) }
        assertTrue(last("POST", "/api/claude-engine").json.getBoolean("asJobs"))
        assertEquals(true, rig.hub.claude?.agents)
    }

    @Test fun loginContinueSettingIsPostedAndApplied() {
        connect(session("s1"))
        assertEquals(null, rig.hub.claude?.loginContinue)
        daemon.ok("POST", "/api/claude-engine", JSONObject().put("claude", JSONObject().put("present", true).put("loginContinue", false)))
        rig.call { rig.hub.setLoginContinue(false) }
        assertFalse(last("POST", "/api/claude-engine").json.getBoolean("loginContinue"))
        assertEquals(false, rig.hub.claude?.loginContinue)
    }

    // What a form opens on: the agent's own setting, as the server says it (docs/DECISIONS.md, "One starting mode, the agent's own").
    private fun serverSays(claude: String?, codex: String? = null) {
        daemon.snapshot = snapshot("z2") {
            put("claude", JSONObject().put("present", true).apply { if (claude != null) put("startMode", claude) })
            put("codex", JSONObject().put("present", true).put("isOn", true).put("linked", true).apply { if (codex != null) put("startMode", codex) })
        }
    }
    private fun opensOn(agent: String) = NewSessionMemory.startsIn(agent, rig.hub, NewSessionMemory.load(rig.storage))

    /** A row changed on any client, or the file by hand: the server says so, and the next form opens on it. No extra call. */
    @Test fun aFormFollowsWhatTheServerSaysForEachAgent() {
        serverSays("plan", "workspace-write")
        rig.connect()
        rig.until("linked") { rig.hub.claude != null && rig.hub.codex != null }
        assertEquals("plan", opensOn(AgentKind.CLAUDE))
        assertEquals("workspace-write", opensOn(AgentKind.CODEX))
        daemon.push(msg("claude.changed") { put("claude", JSONObject().put("present", true).put("startMode", "auto")) })
        rig.until("it's heard") { rig.hub.claude?.startMode == "auto" }
        assertEquals("auto", opensOn(AgentKind.CLAUDE))
        daemon.push(msg("codex.changed") { put("codex", JSONObject().put("present", true).put("isOn", true).put("linked", true).put("startMode", "read-only")) })
        rig.until("it's heard") { rig.hub.codex?.startMode == "read-only" }
        assertEquals("read-only", opensOn(AgentKind.CODEX))
        assertEquals("nothing's asked or sent for it", 0, daemon.count("GET", "/api/engines/preferences"))
        assertTrue(daemon.calls("POST", "/api/claude-engine").isEmpty())
        assertTrue(daemon.calls("POST", "/api/codex-engine").isEmpty())
    }

    /** v0.27.0's server still says what it kept, and one before it says nothing. */
    @Test fun anOlderServerOpensOnWhatItKeptElseAsk() {
        serverSays("plan")
        rig.connect()
        rig.until("linked") { rig.hub.claude != null }
        assertEquals("plan", opensOn(AgentKind.CLAUDE))
        serverSays(null)
        val n = daemon.count("GET", "/api/overview")
        daemon.closeSocket()
        rig.until("the next snapshot") { daemon.count("GET", "/api/overview") > n && rig.hub.link.state == LinkState.Connected && rig.hub.claude?.startMode == null }
        assertEquals("default", opensOn(AgentKind.CLAUDE))
    }

    /** A value left from v0.27.0 isn't sent anywhere, and doesn't open a form: not this hub's to use. */
    @Test fun anOldSettingLeftBehindIsNeverSentOrOpenedOn() {
        rig.storage.prefs("hypernova").edit().putString("newSession.startMode", "auto").putString("newSession.startModeOwed", rig.serverId).apply()
        serverSays("default")
        rig.connect()
        rig.until("linked") { rig.hub.claude != null }
        rig.sync()
        Thread.sleep(100)
        rig.pump()
        assertTrue(daemon.calls("POST", "/api/claude-engine").isEmpty())
        assertEquals("default", opensOn(AgentKind.CLAUDE))
    }
}
