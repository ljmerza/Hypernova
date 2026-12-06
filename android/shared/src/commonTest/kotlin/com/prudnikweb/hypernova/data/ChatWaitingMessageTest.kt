package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 5, startFromWaiting; SPEC 6, changing or taking back a waiting message (every cell of its table). */
class ChatWaitingMessageTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun keys(id: String) = chat.transcript(id).map { it.rowId }

    // ── startFromWaiting ──

    @Test fun startFromWaitingStartsANewSessionWithItsFolderModeAndFiles() {
        val f = Enclosure("/up/a", "a", null, 1)
        rig.offline.put("gone", "do it", listOf(f), cwd = "/p/x", mode = "plan", id = "w1")
        rig.offline.markOver("w1")
        rig.startResult = Result.success("fresh")
        assertEquals("fresh", rig.call { chat.startFromWaiting("w1") }.getOrThrow())
        val r = rig.starts.single()
        assertEquals("/p/x", r.workspacePath)
        assertNull(r.createWorkspace)
        assertEquals("do it", r.firstWords)
        assertNull(r.backendRef)
        assertNull(r.llm)
        assertEquals("plan", r.askMode)
        assertEquals(listOf(f), r.documents)
        assertNull(rig.offline.get("w1"))
    }

    @Test fun startFromWaitingWithoutAModeIsDefaultAndAFailureKeepsIt() {
        rig.offline.put("gone", "do it", emptyList(), cwd = "/p/x", id = "w1")
        rig.startResult = Result.failure(StationException("nope"))
        assertEquals("nope", rig.call { chat.startFromWaiting("w1") }.exceptionOrNull()?.message)
        assertEquals("default", rig.starts.single().askMode)
        assertTrue(rig.offline.get("w1") != null)
        assertEquals(1, rig.offline.forChat("gone").size)
    }

    @Test fun startFromWaitingRefusals() {
        assertEquals("fault_begin", rig.call { chat.startFromWaiting("missing") }.exceptionOrNull()?.message)
        rig.offline.put("gone", "x", emptyList(), id = "nofolder")
        assertEquals("pending_no_folder", rig.call { chat.startFromWaiting("nofolder") }.exceptionOrNull()?.message)
        rig.offline.put("gone", "y", emptyList(), cwd = "/p", id = "editing")
        rig.offline.startEditing("editing")
        assertEquals("fault_begin", rig.call { chat.startFromWaiting("editing") }.exceptionOrNull()?.message)
        assertTrue(rig.starts.isEmpty())
    }

    // ── On the device ──

    private fun onDevice(text: String = "typed", files: List<Enclosure> = emptyList()): Post.Mine {
        rig.link = ReachState.Cut
        rig.offline.put("s1", text, files, id = "w1")
        return chat.waiting("s1").single()
    }

    @Test fun openingAWaitingPromptStopsItFromBeingSent() {
        rig.snapshot(ChatSession("s1"))
        val item = onDevice(files = listOf(Enclosure("/f", "f", null, 1)))
        val e = rig.call { chat.openWaitingEdit("s1", item.copy(content = "stale")) }.getOrThrow()
        assertEquals(WaitingEdit("s1", "typed", "w1", emptyOk = true), e)
        assertTrue(rig.offline.get("w1")!!.editing)
        assertTrue(rig.offline.ready().isEmpty())
    }

    @Test fun tooLateOnTheDeviceSaysSoInTheChat() {
        rig.snapshot(ChatSession("s1", at = ChatT0 + 77))
        rig.openWith("s1", listOf(ChatSaid("a0", ChatT0 + 5)))
        val item = onDevice()
        rig.offline.drop("w1")
        val r = rig.call { chat.openWaitingEdit("s1", item) }
        assertTrue(r.exceptionOrNull() is WaitingTooLate)
        assertEquals("waiting_too_late", r.exceptionOrNull()?.message)
        val notice = chat.transcript("s1").last() as Post.Alert
        assertEquals("local-n-1", notice.rowId)
        assertEquals("waiting_too_late", notice.content)
        assertEquals(ChatT0 + 77, chat.chatTimes("s1").at("local-n-1"))
        assertTrue(rig.call { chat.saveWaitingEdit(WaitingEdit("s1", "x", "w1"), "y") }.exceptionOrNull() is WaitingTooLate)
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
        assertEquals(listOf("a0", "local-n-1", "local-n-2", "local-n-3"), keys("s1"))
    }

    @Test fun aFlyingPromptIsTooLate() {
        rig.snapshot(ChatSession("s1"))
        val item = onDevice()
        rig.offline.delivering("w1")
        assertTrue(rig.call { chat.openWaitingEdit("s1", item) }.exceptionOrNull() is WaitingTooLate)
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
    }

    @Test fun savingAWaitingPromptEditsItAndSendsWhenConnected() {
        rig.snapshot(ChatSession("s1"))
        val item = onDevice()
        val e = rig.call { chat.openWaitingEdit("s1", item) }.getOrThrow()
        assertTrue(rig.call { chat.saveWaitingEdit(e, "changed") }.isSuccess)
        assertEquals("changed", rig.offline.get("w1")!!.content)
        assertFalse(rig.offline.get("w1")!!.editing)
        rig.drain()
        assertTrue("away: nothing sent", rig.requests.isEmpty())
        val e2 = rig.call { chat.openWaitingEdit("s1", chat.waiting("s1").single()) }.getOrThrow()
        assertTrue("empty without files is refused", rig.call { chat.saveWaitingEdit(e2, "  ") }.exceptionOrNull() is WaitingTooLate)
    }

    @Test fun cancellingAWaitingEditStopsEditing() {
        rig.snapshot(ChatSession("s1"))
        val item = onDevice()
        val e = rig.call { chat.openWaitingEdit("s1", item) }.getOrThrow()
        chat.cancelWaitingEdit(e)
        assertFalse(rig.offline.get("w1")!!.editing)
    }

    @Test fun removingAWaitingPrompt() {
        rig.snapshot(ChatSession("s1"))
        val item = onDevice()
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.isSuccess)
        assertTrue(rig.offline.everything.isEmpty())
    }

    // ── Held by the server ──

    private val heldPath = "/api/chats/s1/parked/h1"
    private fun heldSession(editing: Boolean = false, text: String = "held text") =
        ChatSession("s1", state = "your_turn").put("parked", JSONArray(listOf(ChatQueued("h1", text, clientId = "c1").put("openForChange", editing))))
    private fun heldItem() = chat.transcript("s1").first { it.rowId == "held:h1" } as Post.Mine

    @Test fun openingAHeldPromptAsksTheServerToHoldIt() {
        rig.snapshot(heldSession())
        rig.respond("PUT", heldPath, JSONObject().put("chat", heldSession(editing = true)))
        val e = rig.call { chat.openWaitingEdit("s1", heldItem()) }.getOrThrow()
        assertEquals(WaitingEdit("s1", "held text", heldId = "h1"), e)
        assertTrue(rig.bodyOf(rig.requestsTo("PUT", heldPath).single()).getBoolean("openForChange"))
        assertTrue(heldItem().editing)
    }

    @Test fun anOlderServerRefusingEmptyIsIgnored() {
        rig.snapshot(heldSession())
        rig.refuse("PUT", heldPath, 400, "nothing_given", "Text required")
        assertEquals(WaitingEdit("s1", "held text", heldId = "h1"), rig.call { chat.openWaitingEdit("s1", heldItem()) }.getOrThrow())
    }

    @Test fun heldRefusalsAreTooLateOrNot() {
        rig.snapshot(heldSession())
        val item = heldItem()
        for (code in listOf("parked_missing", "no_queued", "sending")) {
            rig.refuse("PUT", heldPath, 409, code, "Too late: $code")
            val e = rig.call { chat.openWaitingEdit("s1", item) }.exceptionOrNull()
            assertTrue(e is WaitingTooLate)
            assertEquals("Too late: $code", e?.message)
        }
        rig.refuse("PUT", heldPath, 500, "boom", null)
        val other = rig.call { chat.openWaitingEdit("s1", item) }.exceptionOrNull()
        assertFalse(other is WaitingTooLate)
        assertEquals("held_err_edit", other?.message)
        rig.refuse("DELETE", heldPath, 404, "parked_missing", "Already sent")
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
        rig.refuse("DELETE", heldPath, 500, null, null)
        assertEquals("held_err_remove", rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull()?.message)
        assertEquals("server-side: no notice in the chat", listOf("held:h1"), keys("s1"))
    }

    @Test fun savingAHeldPromptSendsTheTrimmedText() {
        rig.snapshot(heldSession(editing = true))
        rig.respond("PUT", heldPath, JSONObject().put("chat", heldSession(text = "new text")))
        assertTrue(rig.call { chat.saveWaitingEdit(WaitingEdit("s1", "held text", heldId = "h1"), "  new text ") }.isSuccess)
        assertEquals("new text", rig.bodyOf(rig.requestsTo("PUT", heldPath).single()).getString("content"))
        assertEquals("new text", heldItem().content)
    }

    @Test fun aFailedHeldSaveGivesTheTextBack() {
        rig.snapshot(ChatSession("hs2", state = "your_turn"))
        rig.refuse("PUT", "/api/chats/hs2/parked/h1", 409, "parked_missing", "It went")
        val e = rig.call { chat.saveWaitingEdit(WaitingEdit("hs2", "old", heldId = "h1"), " my words ") }.exceptionOrNull()
        assertTrue(e is WaitingTooLate)
        assertEquals("my words", EncloseDrafts.handedBack("hs2"))
        rig.refuse("PUT", "/api/chats/hs2/parked/h1", 500, null, null)
        assertEquals("held_err_edit", rig.call { chat.saveWaitingEdit(WaitingEdit("hs2", "old", heldId = "h1"), "more") }.exceptionOrNull()?.message)
    }

    @Test fun cancellingAHeldEditTellsTheServerInTheBackground() {
        rig.snapshot(heldSession(editing = true))
        rig.respond("PUT", heldPath, JSONObject().put("chat", heldSession()))
        chat.cancelWaitingEdit(WaitingEdit("s1", "held text", heldId = "h1"))
        rig.pump { !heldItem().editing }
        assertFalse(rig.bodyOf(rig.requestsTo("PUT", heldPath).single()).getBoolean("openForChange"))
        rig.refuse("PUT", heldPath, 500, null, null)
        chat.cancelWaitingEdit(WaitingEdit("s1", "held text", heldId = "h1"))
        rig.pump { rig.requestsTo("PUT", heldPath).size == 2 }
        rig.drain()
        assertTrue(rig.toasts.isEmpty())
    }

    @Test fun removingAHeldPrompt() {
        rig.snapshot(heldSession())
        rig.respond("DELETE", heldPath, JSONObject().put("chat", ChatSession("s1", state = "your_turn")))
        assertTrue(rig.call { chat.removeWaitingMessage("s1", heldItem()) }.isSuccess)
        assertEquals(emptyList<String>(), keys("s1"))
        assertEquals(0, chat.heldCount("s1"))
    }

    @Test fun editHeldAndItsFailure() {
        rig.snapshot(heldSession())
        assertEquals(1, chat.heldCount("s1"))
        assertEquals(0, chat.heldCount("unknown"))
        rig.respond("PUT", heldPath, JSONObject().put("chat", heldSession(text = "edited")))
        assertTrue(rig.call { chat.editHeld("s1", "h1", "edited") }.isSuccess)
        assertEquals("edited", rig.bodyOf(rig.requestsTo("PUT", heldPath).single()).getString("content"))
        assertEquals("edited", heldItem().content)
        rig.refuse("PUT", heldPath, 409, "parked_missing", "Gone")
        val e = rig.call { chat.editHeld("s1", "h1", "x") }.exceptionOrNull()
        assertFalse("editHeld isn't too-late aware", e is WaitingTooLate)
        assertEquals("Gone", e?.message)
    }

    // ── In the session's queue ──

    private val queuePath = "/api/chats/s1/upcoming/q1"
    private fun queueSession(vararg q: JSONObject) =
        ChatSession("s1", state = "busy").put("upcomingEdit", true).put("upcoming", JSONArray(q.toList())).put("waitingCount", q.size)
    private fun queueItem(key: String) = chat.transcript("s1").first { it.rowId == key } as Post.Mine

    @Test fun openingAQueuedEntryTurnsItIntoAHeldOne() {
        rig.snapshot(queueSession(ChatQueued("q1", "theirs")))
        val item = queueItem("queued:q1")
        assertEquals("q1", item.queueId)
        val answer = JSONObject().put("chat", ChatSession("s1", state = "busy").put("parked", JSONArray(listOf(ChatQueued("h7", "theirs!")))))
            .put("parkedRef", "h7").put("content", "theirs!")
        rig.respond("POST", "$queuePath/reopen", answer)
        val e = rig.call { chat.openWaitingEdit("s1", item) }.getOrThrow()
        assertEquals(WaitingEdit("s1", "theirs!", heldId = "h7"), e)
        assertEquals("{}", rig.bodyOf(rig.requestsTo("POST", "$queuePath/reopen").single()).toString())
        assertEquals(listOf("held:h7"), keys("s1"))
    }

    @Test fun openingAQueuedCopyTakesTheCopyAway() {
        rig.snapshot(queueSession())
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", true))
        rig.call { chat.send("s1", "mine") }
        val id = rig.bodyOf(rig.requestsTo("POST", "/api/chats/s1/say").single()).getString("sendRef")
        rig.session(queueSession(ChatQueued("q1", "mine", clientId = id)))
        val item = queueItem("local-1")
        assertEquals("q1", item.queueId)
        assertEquals(Delivery.UpcomingReply, item.delivery)
        rig.respond("POST", "$queuePath/reopen", JSONObject().put("chat", queueSession()))
        val e = rig.call { chat.openWaitingEdit("s1", item) }.getOrThrow()
        assertEquals(WaitingEdit("s1", "mine", heldId = null), e)
        assertEquals(emptyList<String>(), keys("s1"))
    }

    @Test fun queueRefusalsAreTooLateOrNot() {
        rig.snapshot(queueSession(ChatQueued("q1", "theirs")))
        val item = queueItem("queued:q1")
        rig.refuse("POST", "$queuePath/reopen", 404, "no_queued", "Claude has it")
        val e = rig.call { chat.openWaitingEdit("s1", item) }.exceptionOrNull()
        assertTrue(e is WaitingTooLate)
        assertEquals("Claude has it", e?.message)
        rig.refuse("POST", "$queuePath/reopen", 500, null, null)
        assertEquals("held_err_edit", rig.call { chat.openWaitingEdit("s1", item) }.exceptionOrNull()?.message)
        rig.refuse("DELETE", queuePath, 404, "no_queued", "Claude has it")
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull() is WaitingTooLate)
        rig.refuse("DELETE", queuePath, 500, null, null)
        assertEquals("held_err_remove", rig.call { chat.removeWaitingMessage("s1", item) }.exceptionOrNull()?.message)
    }

    @Test fun removingAQueuedCopyTakesItAndTheCopyAway() {
        rig.snapshot(queueSession())
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", true))
        rig.call { chat.send("s1", "mine") }
        rig.session(queueSession(ChatQueued("q1", "mine")))
        val item = queueItem("local-1")
        rig.respond("DELETE", queuePath, JSONObject().put("chat", queueSession()))
        assertTrue(rig.call { chat.removeWaitingMessage("s1", item) }.isSuccess)
        assertEquals(1, rig.requestsTo("DELETE", queuePath).size)
        assertEquals(emptyList<String>(), keys("s1"))
    }

    // ── None of these ──

    @Test fun aRowThatIsNoneOfTheseCannotBeChanged() {
        val plain = Post.Mine("u1", "text")
        assertEquals("held_err_edit", rig.call { chat.openWaitingEdit("s1", plain) }.exceptionOrNull()?.message)
        assertEquals("held_err_edit", rig.call { chat.saveWaitingEdit(WaitingEdit("s1", "x"), "y") }.exceptionOrNull()?.message)
        assertEquals("held_err_remove", rig.call { chat.removeWaitingMessage("s1", plain) }.exceptionOrNull()?.message)
        chat.cancelWaitingEdit(WaitingEdit("s1", "x"))
        rig.drain(50)
        assertTrue(rig.requests.isEmpty())
    }
}
