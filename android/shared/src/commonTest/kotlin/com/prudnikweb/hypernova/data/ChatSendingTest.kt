package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 4, "Sending" and "Sending now": the request, its outcomes, the copy going on failure. */
class ChatSendingTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat
    private val promptPath = "/api/chats/s1/say"

    @After fun close() = rig.close()

    private fun copies(id: String = "s1") = chat.transcript(id).filterIsInstance<Post.Mine>().filter { it.rowId.startsWith("local-") }

    @Test fun nothingToSendSendsNothing() {
        rig.snapshot(ChatSession("s1"))
        assertEquals("s1", rig.call { chat.send("s1", "  \n ") }.getOrThrow())
        rig.drain(50)
        assertTrue(rig.requestsTo("POST", promptPath).isEmpty())
        assertTrue(copies().isEmpty())
    }

    @Test fun whileTheServerIsAwayThePromptWaitsOnTheDevice() {
        rig.snapshot(ChatSession("s1"))
        for ((i, s) in listOf(ReachState.Cut, ReachState.Opening, ReachState.Reopening).withIndex()) {
            rig.link = s
            assertEquals("s1", rig.call { chat.send("s1", " wait $i ") }.getOrThrow())
        }
        val w = rig.offline.forChat("s1")
        assertEquals(listOf("wait 0", "wait 1", "wait 2"), w.map { it.content })
        assertEquals("/p/s1", w[0].workFolder)
        assertEquals("acceptEdits", w[0].permissionLevel)
        assertTrue(rig.requests.isEmpty())
        assertEquals(listOf("waiting:${w[0].ref}", "waiting:${w[1].ref}", "waiting:${w[2].ref}"), chat.transcript("s1").map { it.rowId })
        assertEquals(3, chat.waitingCount("s1"))
        assertEquals(w.map { "waiting:${it.ref}" }, chat.waiting("s1").map { it.rowId })
    }

    @Test fun aReplaceWhileAwayIsSentNow() {
        rig.snapshot(ChatSession("s1"))
        rig.link = ReachState.Cut
        rig.answerPrompt("s1")
        rig.call { chat.send("s1", "again", replace = true) }
        val body = rig.bodyOf(rig.requestsTo("POST", promptPath).single())
        assertTrue(body.getBoolean("overwrite"))
        assertFalse(body.has("park"))
        assertTrue(rig.offline.forChat("s1").isEmpty())
    }

    @Test fun sendingNowPostsTheTextItsNameAndFilesAndAppliesTheAnswer() {
        rig.snapshot(ChatSession("s1"))
        rig.answerPrompt("s1", JSONObject().put("chat", ChatSession("s1").put("heading", "Renamed")).put("addedToUpcoming", false))
        val file = Enclosure("/up/a.png", "a.png", "image/png", 3)
        assertEquals("s1", rig.call { chat.send("s1", "  look  ", listOf(file)) }.getOrThrow())
        val body = rig.bodyOf(rig.requestsTo("POST", promptPath).single())
        assertEquals("look", body.getString("content"))
        assertTrue(body.getString("sendRef").length >= 32)
        assertEquals(JSONArray(listOf("/up/a.png")).toString(), body.getJSONArray("uploads").toString())
        assertTrue(body.getBoolean("park"))
        assertFalse(body.has("overwrite"))
        assertEquals("Renamed", rig.state.wire("s1")?.heading)
        val c = copies().single()
        assertEquals("look", c.content)
        assertEquals(listOf(file), c.documents)
        assertNull("a prompt with files isn't read as a command", c.invocation)
    }

    @Test fun aPromptWithoutFilesHasNoAttachmentsAndAReplaceIsNotHeld() {
        rig.snapshot(ChatSession("s1"))
        rig.answerPrompt("s1")
        rig.call { chat.send("s1", "/model opus", replace = true) }
        val body = rig.bodyOf(rig.requestsTo("POST", promptPath).single())
        assertFalse(body.has("uploads"))
        assertTrue(body.getBoolean("overwrite"))
        assertFalse(body.has("park"))
        assertEquals("/model", copies().single().invocation?.name)
    }

    @Test fun anAnswerFromAnotherSessionIsAForkAndItsIdTheResult() {
        rig.snapshot(ChatSession("s1"))
        rig.answerPrompt("s1", JSONObject().put("chat", ChatSession("s2")).put("addedToUpcoming", false))
        assertEquals("s2", rig.call { chat.send("s1", "fork me") }.getOrThrow())
        assertTrue(copies().isEmpty())
        assertTrue(rig.state.wire("s2") != null)
    }

    @Test fun whenNothingAnswersThePromptWaitsUnderTheSameNameAndGoesAgain20SecondsLater() {
        rig.snapshot(ChatSession("s1"))
        rig.drop("POST", promptPath)
        assertEquals("s1", rig.call { chat.send("s1", "lost?") }.getOrThrow())
        val first = rig.bodyOf(rig.requestsTo("POST", promptPath).first()).getString("sendRef")
        val w = rig.offline.forChat("s1").single()
        assertEquals(first, w.ref)
        assertEquals("lost?", w.content)
        assertTrue(copies().isEmpty())
        rig.undrop("POST", promptPath)
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", false))
        val tries = rig.requestsTo("POST", promptPath).size
        rig.advance(19_000)
        rig.drain(50)
        assertEquals(tries, rig.requestsTo("POST", promptPath).size)
        rig.advance(1_000)
        rig.pump { rig.offline.everything.isEmpty() }
        assertEquals(first, rig.bodyOf(rig.requestsTo("POST", promptPath).last()).getString("sendRef"))
    }

    @Test fun aReplaceThatNothingAnsweredFails() {
        rig.snapshot(ChatSession("s1"))
        rig.drop("POST", promptPath)
        val r = rig.call { chat.send("s1", "x", replace = true) }
        assertTrue(r.exceptionOrNull() is StationException)
        assertTrue(rig.offline.everything.isEmpty())
    }

    @Test fun aBusyTerminalIsTerminalBusyAndTheCopyGoes() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.refuse("POST", promptPath, 409, "unsent_text", "Something is typed there") { put("unsentText", "half a line") }
        val e = rig.call { chat.send("s1", "hi") }.exceptionOrNull()
        assertTrue(e is TtyBusy)
        assertEquals("half a line", (e as TtyBusy).unsentText)
        assertEquals("Something is typed there", e.message)
        assertTrue(copies().isEmpty())
        assertFalse(chat.sending("s1"))
    }

    @Test fun aSwitchedConversationIsSessionSwitched() {
        rig.snapshot(ChatSession("s1"))
        rig.refuse("POST", promptPath, 409, "moved_on", "Went on elsewhere") { put("nowIn", "s9") }
        val e = rig.call { chat.send("s1", "hi") }.exceptionOrNull()
        assertTrue(e is ChatMoved)
        assertEquals("s9", (e as ChatMoved).toward)
        assertEquals("Went on elsewhere", e.message)
        rig.refuse("POST", promptPath, 409, "moved_on", null) { put("nowIn", "s9") }
        assertEquals("engine_went_on", rig.call { chat.send("s1", "hi") }.exceptionOrNull()?.message)
        // Without `to` it's an ordinary refusal.
        rig.refuse("POST", promptPath, 409, "moved_on", "No target")
        val plain = rig.call { chat.send("s1", "hi") }.exceptionOrNull()
        assertTrue(plain !is ChatMoved && plain is StationException)
        assertTrue(copies().isEmpty())
    }

    @Test fun anyOtherRefusalIsSaidAndNothingWaits() {
        rig.snapshot(ChatSession("s1"))
        rig.refuse("POST", promptPath, 400, "bad", "Not like that")
        assertEquals("Not like that", rig.call { chat.send("s1", "hi") }.exceptionOrNull()?.message)
        rig.refuse("POST", promptPath, 500, null, null)
        assertEquals("fault_deliver", rig.call { chat.send("s1", "hi") }.exceptionOrNull()?.message)
        rig.refuse("POST", promptPath, 409, "unsent_text", "no pending field")
        assertFalse(rig.call { chat.send("s1", "hi") }.exceptionOrNull() is TtyBusy)
        assertTrue(rig.offline.everything.isEmpty())
        assertTrue(copies().isEmpty())
        assertTrue(rig.toasts.isEmpty())
    }

    @Test fun a401UnpairsWhenSending() {
        rig.snapshot(ChatSession("s1"))
        rig.refuse("POST", promptPath, 401, "not_signed", null)
        assertTrue(rig.call { chat.send("s1", "hi") }.isFailure)
        assertEquals(1, rig.unpaired)
    }

    @Test fun theCopyIsDrawnWhileTheRequestIsOnItsWay() {
        rig.snapshot(ChatSession("s1"))
        val latch = rig.gate("POST", promptPath, JSONObject().put("addedToUpcoming", false))
        val d = CompletableDeferred<Result<String>>()
        rig.scope.launch { d.complete(chat.send("s1", "on its way")) }
        rig.pump { rig.requestsTo("POST", promptPath).isNotEmpty() }
        val c = copies().single()
        assertEquals("local-1", c.rowId)
        assertEquals(Delivery.Delivering, c.delivery)
        assertEquals(ChatT0, c.deliveredAt)
        assertTrue(chat.sending("s1"))
        latch.countDown()
        rig.pump { d.isCompleted }
    }
}
