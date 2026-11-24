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

/** SPEC 4, "The copies" and "When the request comes back": each stage and its status. */
class ChatCopyStagesTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat
    private val promptPath = "/api/chats/s1/say"

    @After fun close() = rig.close()

    private fun copy(id: String = "s1"): Item.User? = chat.transcript(id).filterIsInstance<Item.User>().firstOrNull { it.key.startsWith("local-") }

    private fun sendWith(answer: JSONObject, text: String = "hello"): Result<String> {
        rig.answerPrompt("s1", answer)
        return rig.call { chat.send("s1", text) }
    }

    @Test fun postedIsSendingThenSettledAfter8Seconds() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", ChatEvents("a1"))
        sendWith(JSONObject().put("addedToUpcoming", false))
        assertEquals(SendStatus.Sending, copy()?.status)
        assertTrue(chat.sending("s1"))
        rig.advance(7_999)
        assertEquals(SendStatus.Sending, copy()?.status)
        rig.advance(1)
        assertNull(copy()!!.status)
        assertFalse(chat.sending("s1"))
        assertEquals(listOf("a1", "local-1"), chat.transcript("s1").map { it.key })
    }

    @Test fun queuedToARunIsQueuedReplyDrawnLast() {
        rig.snapshot(ChatSession("s1", state = "busy"))
        rig.openWith("s1", ChatEvents("a1"))
        sendWith(JSONObject().put("addedToUpcoming", true))
        rig.live("s1", ChatSaid("a2", ChatT0 + 9000))
        assertEquals(SendStatus.QueuedReply, copy()?.status)
        assertEquals(listOf("a1", "a2", "local-1"), chat.transcript("s1").map { it.key })
        assertFalse(chat.sending("s1"))
    }

    @Test fun queuedInATerminalIsQueuedStep() {
        rig.snapshot(ChatTerm(ChatSession("s1", state = "busy")))
        sendWith(JSONObject().put("addedToUpcoming", true))
        assertEquals(SendStatus.QueuedStep, copy()?.status)
    }

    @Test fun withoutTheQueuedFieldARunWithAQueueCountsAsQueued() {
        rig.snapshot(ChatSession("s1", state = "busy").put("waitingCount", 1))
        sendWith(JSONObject())
        assertEquals(SendStatus.QueuedReply, copy()?.status)
    }

    @Test fun withoutTheQueuedFieldATypedPromptIsPosted() {
        rig.snapshot(ChatTerm(ChatSession("s1", state = "busy").put("waitingCount", 1)))
        sendWith(JSONObject())
        assertEquals(SendStatus.Sending, copy()?.status)
        rig.advance(8_000)
        assertNull(copy()!!.status)
    }

    @Test fun withoutTheQueuedFieldAnIdleRunIsPosted() {
        rig.snapshot(ChatSession("s1"))
        sendWith(JSONObject())
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun aHeldAnswerTakesTheCopyAway() {
        rig.snapshot(ChatSession("s1", state = "your_turn"))
        val held = ChatSession("s1", state = "your_turn").put("parked", JSONArray(listOf(ChatQueued("h1", "hello", clientId = "c1"))))
        assertEquals("s1", sendWith(JSONObject().put("wasParked", true).put("addedToUpcoming", true).put("chat", held)).getOrThrow())
        assertNull(copy())
        assertEquals(listOf("held:h1"), chat.transcript("s1").map { it.key })
        assertEquals(1, chat.heldCount("s1"))
        assertFalse(chat.sending("s1"))
    }

    @Test fun aMenuShownNowSettlesATypedCopyAtOnce() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        sendWith(JSONObject().put("addedToUpcoming", false).put("chat", ChatMenu(ChatTerm(ChatSession("s1")))), "/model")
        assertNull(copy()!!.status)
    }

    @Test fun aMenuShownNowLeavesAPromptToARunPosted() {
        rig.snapshot(ChatSession("s1"))
        sendWith(JSONObject().put("addedToUpcoming", false).put("chat", ChatMenu(ChatSession("s1"))))
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun aTerminalOnlyNowStillMakesItTyped() {
        rig.snapshot(ChatSession("s1"))
        sendWith(JSONObject().put("addedToUpcoming", false).put("chat", ChatMenu(ChatTerm(ChatSession("s1")))))
        assertNull(copy()!!.status)
    }

    private fun duringTheRequest(meanwhile: () -> Unit) {
        val latch = rig.gate("POST", promptPath, JSONObject().put("addedToUpcoming", false))
        val done = CompletableDeferred<Result<String>>()
        rig.scope.launch { done.complete(chat.send("s1", "/config")) }
        rig.pump { rig.requestsTo("POST", promptPath).isNotEmpty() }
        meanwhile()
        latch.countDown()
        rig.pump { done.isCompleted }
    }

    @Test fun aMenuAnsweredWhileItWentSettlesItAtOnce() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        duringTheRequest {
            rig.now += 10
            chat.menuAnswered("s1")
        }
        assertNull(copy()!!.status)
    }

    @Test fun aMenuAnsweredBeforeItWentDoesNot() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        chat.menuAnswered("s1")
        rig.now += 10
        duringTheRequest {}
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun aWarningLoggedAfterItWentSettlesItAtOnce() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.openWith("s1", ChatEvents("a1"))
        duringTheRequest { rig.live("s1", ChatNotice("w1", ChatT0 + 5000, "Unknown command: /config", tone = "alert")) }
        assertNull(copy()!!.status)
    }

    @Test fun anInfoNoticeOrACommandsOutputIsNoWarning() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.openWith("s1", ChatEvents("a1"))
        duringTheRequest {
            rig.live("s1", ChatNotice("n1", ChatT0 + 5000, "fyi"))
            rig.live("s1", ChatNotice("n2", ChatT0 + 5001, "output", tone = "broke") { put("slashCall", "u0") })
        }
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun aWarningBeforeItWentDoesNotSettleIt() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.openWith("s1", listOf(ChatNotice("w0", ChatT0, "old warning", tone = "alert")))
        duringTheRequest {}
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun theRequestComingBackAfterTheServersCopyChangesNothing() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.openWith("s1", ChatEvents("a1"))
        duringTheRequest { rig.live("s1", ChatUser("u1", ChatT0 + 5000, "/config")) }
        assertNull(copy())
        assertEquals(listOf("a1", "u1"), chat.transcript("s1").map { it.key })
    }
}
