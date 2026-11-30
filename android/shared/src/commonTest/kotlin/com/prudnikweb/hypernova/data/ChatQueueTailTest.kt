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

/** SPEC 4, "Where they're drawn": the queue tail, matching entries to copies, placing the rest. */
class ChatQueueTailTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat
    private val promptPath = "/api/chats/s1/say"

    @After fun close() = rig.close()

    private fun rows() = chat.transcript("s1")
    private fun keys() = rows().map { it.rowId }
    private fun user(key: String) = rows().first { it.rowId == key } as Post.Mine

    private fun send(text: String, answer: JSONObject): String {
        rig.answerPrompt("s1", answer)
        rig.call { chat.send("s1", text) }.getOrThrow()
        return rig.bodyOf(rig.requestsTo("POST", promptPath).last()).getString("sendRef")
    }

    private fun queued(text: String) = send(text, JSONObject().put("addedToUpcoming", true))

    private fun run(state: String = "busy", edit: Boolean = true, vararg q: JSONObject) =
        ChatSession("s1", state = state).put("upcomingEdit", edit).put("upcoming", JSONArray(q.toList())).put("waitingCount", q.size)

    @Test fun leavingCopiesThenEachEntryThenCopiesNotShownYet() {
        rig.snapshot(run())
        rig.openWith("s1", ChatEvents("a0"))
        val a = queued("A")
        rig.session(run(q = arrayOf(ChatQueued("qA", "A", clientId = a), ChatQueued("qX", "someone's"))))
        val b = queued("B")
        rig.session(run(q = arrayOf(ChatQueued("qX", "someone's"), ChatQueued("qB", "B", clientId = b))))
        queued("C")
        assertEquals(listOf("a0", "local-1", "queued:qX", "local-2", "local-3"), keys())
        assertEquals(Delivery.UpcomingReply, user("queued:qX").delivery)
        assertEquals("qX", user("queued:qX").queueId)
        assertEquals(Delivery.UpcomingReply, user("local-1").delivery)
        assertEquals(Delivery.UpcomingReply, user("local-3").delivery)
        assertNull(user("local-1").queueId)
    }

    @Test fun aCopyStillOnItsWayShowsItselfWhereItWasSent() {
        rig.snapshot(ChatTerm(run()))
        rig.openWith("s1", ChatEvents("a0"))
        val latch = rig.gate("POST", promptPath, JSONObject().put("addedToUpcoming", false))
        val done = CompletableDeferred<Unit>()
        rig.scope.launch { chat.send("s1", "hi"); done.complete(Unit) }
        rig.pump { rig.requestsTo("POST", promptPath).isNotEmpty() }
        val id = rig.bodyOf(rig.requestsTo("POST", promptPath).single()).getString("sendRef")
        rig.live("s1", ChatSaid("a1", ChatT0 + 10))
        rig.session(ChatTerm(run(q = arrayOf(ChatQueued("q1", "hi", clientId = id), ChatQueued("q2", "theirs")))))
        assertEquals(listOf("a0", "local-1", "a1", "queued:q2"), keys())
        assertEquals(Delivery.UpcomingStep, user("queued:q2").delivery)
        latch.countDown()
        rig.pump { done.isCompleted }
    }

    @Test fun anEntryNamingThisDevicesSendWithoutACopyHasNoRow() {
        rig.snapshot(run(state = "your_turn"))
        val id = send("held one", JSONObject().put("wasParked", true))
        rig.session(run(q = arrayOf(ChatQueued("q1", "held one", clientId = id))))
        assertEquals(emptyList<String>(), keys())
    }

    @Test fun aDeliveredEntryHasNoRow() {
        rig.snapshot(run(q = arrayOf(ChatQueued("q1", "deliver  me", at = ChatT0 + 10_000), ChatQueued("q2", "by name", clientId = "cx"))))
        rig.openWith("s1", listOf(ChatUser("u1", ChatT0 + 5_000, "deliver me"), ChatUser("u2", ChatT0, "other", clientId = "cx")))
        assertEquals(listOf("u1", "u2"), keys())
    }

    @Test fun anEntryLoggedTooEarlyOrOutOfTheLast20IsNotDelivered() {
        rig.snapshot(run(q = arrayOf(ChatQueued("q1", "deliver me", at = ChatT0 + 10_000), ChatQueued("q2", "far", clientId = "cx"))))
        val events = listOf(ChatUser("u1", ChatT0 + 4_999, "deliver me"), ChatUser("u2", ChatT0, "far", clientId = "cx")) +
            (0 until 20).map { ChatSaid("n$it", ChatT0 + 6_000 + it) }
        rig.openWith("s1", events)
        assertEquals(listOf("queued:q1", "queued:q2"), keys().takeLast(2))
    }

    @Test fun entriesMatchCopiesByNormalisedTextAndTheCutAt300() {
        rig.snapshot(run())
        val long = "word ".repeat(80).trim()
        queued("  run   the\ttests ")
        queued("! ls")
        queued(long)
        val cut = long.take(299) + "…"
        rig.session(run(q = arrayOf(ChatQueued("q1", "run the tests"), ChatQueued("q2", "!ls"), ChatQueued("q3", cut))))
        assertEquals(listOf("local-1", "local-2", "local-3"), keys())
        assertEquals("q3", user("local-3").queueId)
    }

    @Test fun aShortEntryEndingInAnEllipsisIsNotACut() {
        rig.snapshot(run())
        queued("abcdef")
        rig.session(run(q = arrayOf(ChatQueued("q1", "abc…"))))
        assertEquals("not matched: a copy not shown yet comes after the entries", listOf("queued:q1", "local-1"), keys())
    }

    @Test fun entriesMatchCopiesWithTheSameFilesInOrder() {
        rig.snapshot(run())
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", true))
        rig.call { chat.send("s1", "see", listOf(Enclosure("/f/a", "a", null, 1))) }
        rig.session(run(q = arrayOf(ChatQueued("q1", "see"))))
        assertEquals("no files: not the same", listOf("queued:q1", "local-1"), keys())
        rig.session(run(q = arrayOf(ChatQueued("q1", "see", files = listOf("/f/a")))))
        assertEquals(listOf("local-1"), keys())
    }

    @Test fun aSettledCopyIsNotMatchedByText() {
        rig.snapshot(ChatTerm(run()))
        send("/compact", JSONObject().put("addedToUpcoming", false))
        rig.advance(8_000)
        rig.session(ChatTerm(run(q = arrayOf(ChatQueued("q1", "/compact")))))
        assertEquals(listOf("local-1", "queued:q1"), keys())
        assertNull(user("local-1").delivery)
    }

    @Test fun stepAndReplySessionsAndQueueEdit() {
        rig.snapshot(run(edit = false, q = arrayOf(ChatQueued("q1", "/model x"))))
        assertEquals(Delivery.UpcomingReply, user("queued:q1").delivery)
        assertNull(user("queued:q1").queueId)
        assertEquals("/model", user("queued:q1").invocation?.name)
        rig.session(run(edit = false, q = arrayOf(ChatQueued("q1", "/model x"))).put("startedIn", "tty"))
        assertEquals(Delivery.UpcomingStep, user("queued:q1").delivery)
        rig.session(ChatTerm(run(edit = true, q = arrayOf(ChatQueued("q1", "x", files = listOf("/f/b"))))))
        assertEquals(Delivery.UpcomingStep, user("queued:q1").delivery)
        assertEquals("q1", user("queued:q1").queueId)
        assertNull("with files it's a prompt", user("queued:q1").invocation)
    }

    @Test fun aCopyToARunGoesAfterEveryRow() {
        rig.snapshot(run(state = "your_turn"))
        rig.openWith("s1", ChatEvents("a0"))
        send("one", JSONObject().put("addedToUpcoming", false))
        rig.live("s1", ChatSaid("a1", ChatT0 + 50))
        rig.state.message(HubMessage.ApprovalAsked(Decode.permit(JSONObject().put("ref", "ap").put("chatRef", "s1").put("function", "Bash"))))
        assertEquals(listOf("a0", "a1", "approval-ap", "local-1"), keys())
    }

    @Test fun aTypedCopyGoesRightAfterTheEventItFollows() {
        rig.snapshot(ChatTerm(run(state = "resting")))
        rig.openWith("s1", ChatEvents("a0", "a1"))
        send("one", JSONObject().put("addedToUpcoming", false))
        send("two", JSONObject().put("addedToUpcoming", false))
        rig.live("s1", ChatSaid("a2", ChatT0 + 5_000))
        assertEquals(listOf("a0", "a1", "local-1", "local-2", "a2"), keys())
    }

    @Test fun anUndecidedCopyIsInPlaceOnlyWhenTheSessionHasATerminalNow() {
        rig.snapshot(ChatTerm(run(state = "resting")))
        rig.openWith("s1", ChatEvents("a0"))
        val latch = rig.gate("POST", promptPath, JSONObject().put("addedToUpcoming", false))
        val done = CompletableDeferred<Unit>()
        rig.scope.launch { chat.send("s1", "hi"); done.complete(Unit) }
        rig.pump { rig.requestsTo("POST", promptPath).isNotEmpty() }
        rig.live("s1", ChatSaid("a1", ChatT0 + 10))
        assertEquals(listOf("a0", "local-1", "a1"), keys())
        rig.session(run(state = "resting"))
        assertEquals(listOf("a0", "a1", "local-1"), keys())
        latch.countDown()
        rig.pump { done.isCompleted }
        assertEquals("typed: it had a terminal before the request", listOf("a0", "local-1", "a1"), keys())
    }

    @Test fun whenItsEventIsGoneItGoesAfterTheLastStampedBeforeItsTimeElseFirst() {
        rig.snapshot(ChatTerm(run(state = "resting")))
        rig.openWith("s1", listOf(ChatSaid("a0", ChatT0 + 10)))
        send("one", JSONObject().put("addedToUpcoming", false))
        chat.eventWithdrawn("s1", "a0")
        rig.live("s1", ChatSaid("a1", ChatT0 + 20))
        assertEquals(listOf("local-1", "a1"), keys())
        rig.live("s1", ChatSaid("a00", ChatT0 + 5))
        assertEquals(listOf("a1", "a00", "local-1"), keys())
    }

    @Test fun anEmptyTailPlacesEveryCopy() {
        rig.snapshot(run(q = arrayOf(ChatQueued("q1", "x", clientId = "not-mine-but-delivered"))))
        rig.openWith("s1", listOf(ChatUser("u1", ChatT0, "x", clientId = "not-mine-but-delivered")))
        send("posted", JSONObject().put("addedToUpcoming", false))
        assertEquals(listOf("u1", "local-1"), keys())
        assertFalse(keys().any { it.startsWith("queued:") })
        assertTrue(chat.sending("s1"))
    }
}
