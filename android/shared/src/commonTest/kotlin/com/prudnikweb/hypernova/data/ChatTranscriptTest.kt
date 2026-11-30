package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 2: the order of the transcript's parts, the same object while nothing changed, chatTimes. */
class ChatTranscriptTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun withQueue(o: JSONObject, vararg q: JSONObject) = o.put("upcoming", JSONArray(q.toList())).put("waitingCount", q.size)
    private fun withHeld(o: JSONObject, vararg h: JSONObject) = o.put("parked", JSONArray(h.toList()))

    @Test fun eventsThenCopiesThenTheQueueThenHeldThenWaiting() {
        val s = ChatTerm(ChatSession("s1")).put("upcomingEdit", true)
        withQueue(s, ChatQueued("q1", "someone else's"))
        withHeld(s, ChatQueued("h1", "held one", clientId = "held-client"))
        rig.snapshot(s)
        rig.openWith("s1", listOf(ChatUser("u1", ChatT0, "hello"), ChatSaid("a1", ChatT0 + 1000)))
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", false))
        assertTrue(rig.call { chat.send("s1", "mine") }.isSuccess)
        rig.offline.put("s1", "typed while away", emptyList(), id = "w1")
        rig.live("s1", ChatSaid("a2", ChatT0 + 2000))
        val rows = chat.transcript("s1")
        assertEquals(listOf("u1", "a1", "local-1", "a2", "queued:q1", "held:h1", "waiting:w1"), rows.map { it.rowId })
        val q = rows[4] as Post.Mine
        assertEquals(Delivery.UpcomingStep, q.delivery)
        assertEquals("q1", q.queueId)
        assertEquals(Delivery.Held, (rows[5] as Post.Mine).delivery)
        assertEquals(Delivery.AwaitingComputer, (rows[6] as Post.Mine).delivery)
    }

    @Test fun sideQuestionsArePlacedInTime() {
        rig.snapshot(ChatSession("aside-s"))
        rig.openWith("aside-s", listOf(ChatSaid("a1", 100), ChatSaid("a2", 300)))
        Asides.note("aside-s", Aside("x", "why?", "finished", null, null, false, 200))
        assertEquals(listOf("a1", "aside:x", "a2"), chat.transcript("aside-s").map { it.rowId })
    }

    @Test fun theSameListWhileNothingChangedAndANewOneAfterEachKindOfChange() {
        val base = ChatSession("same1", state = "busy")
        rig.snapshot(base)
        rig.openWith("same1", ChatEvents("a1"))
        var last = chat.transcript("same1")
        fun same(why: String) {
            val now = chat.transcript("same1")
            assertSame(why, last, now)
        }
        fun changed(why: String) {
            val now = chat.transcript("same1")
            assertNotSame(why, last, now)
            last = now
            assertSame("$why, asked again", now, chat.transcript("same1"))
        }
        same("asked again")
        rig.session(ChatSession("same1", state = "busy", at = ChatT0 + 5))
        same("only the activity time changed")

        rig.live("same1", ChatSaid("a2", ChatT0 + 10))
        changed("an event")

        rig.answerPrompt("same1", JSONObject().put("addedToUpcoming", false))
        rig.call { chat.send("same1", "hi") }
        changed("a copy")

        rig.state.message(
            HubMessage.ApprovalAsked(
                Decode.permit(JSONObject().put("ref", "ap1").put("chatRef", "same1").put("function", "Bash").put("gist", "ls")),
            ),
        )
        changed("an approval")

        rig.state.message(HubMessage.ApprovalResolved("ap1", "same1", "allow", null))
        changed("resolved")

        rig.state.markAnswered(listOf("ap2"), Settlement.Granted)
        changed("answered")

        rig.session(ChatSession("same1", state = "resting", at = ChatT0 + 6))
        changed("active")

        rig.session(ChatTerm(ChatSession("same1", state = "resting", at = ChatT0 + 6)))
        changed("a terminal")

        rig.session(withQueue(ChatTerm(ChatSession("same1", state = "resting")), ChatQueued("q1", "x")))
        changed("the queue")
        rig.session(withQueue(ChatTerm(ChatSession("same1", state = "resting", at = ChatT0 + 99)), ChatQueued("q1", "x")))
        same("the same queue anew")

        rig.session(withQueue(ChatTerm(ChatSession("same1", state = "resting")), ChatQueued("q1", "x")).put("upcomingEdit", true))
        changed("queueEdit")

        rig.session(withHeld(withQueue(ChatTerm(ChatSession("same1", state = "resting")), ChatQueued("q1", "x")).put("upcomingEdit", true), ChatQueued("h1", "y")))
        changed("held")

        chat.agentChanged(
            Decode.worker(JSONObject().put("ref", "ag1").put("chatRef", "same1").put("progress", "in_flight"))!!,
            superseded = false,
        )
        changed("the board")

        rig.offline.put("other", "elsewhere", emptyList())
        changed("the offline queue")

        Asides.note("same1", Aside("as1", "q", "thinking_it_over", null, null, false, ChatT0 + 3))
        changed("a side question")
    }

    @Test fun settledComesWithTheFirstSnapshot() {
        rig.live("s9", ChatSaid("a1", 1))
        val before = chat.transcript("s9")
        rig.snapshot()
        assertNotSame(before, chat.transcript("s9"))
    }

    @Test fun anApprovalWithoutItsEventIsARowAndCopiesGoBeforeIt() {
        rig.snapshot(ChatTerm(ChatSession("s1", state = "your_turn")))
        rig.openWith("s1", ChatEvents("a1"))
        rig.answerPrompt("s1", JSONObject().put("addedToUpcoming", false))
        rig.call { chat.send("s1", "hi") }
        rig.state.message(
            HubMessage.ApprovalAsked(Decode.permit(JSONObject().put("ref", "ap1").put("chatRef", "s1").put("function", "Bash"))),
        )
        assertEquals(listOf("a1", "local-1", "approval-ap1"), chat.transcript("s1").map { it.rowId })
    }

    @Test fun chatTimesIsTheSameObjectUntilTheEventsChange() {
        rig.snapshot(ChatSession("times-s"))
        rig.openWith("times-s", listOf(ChatSaid("a1", 100)))
        val t = chat.chatTimes("times-s")
        assertSame(t, chat.chatTimes("times-s"))
        assertEquals(100L, t.at("a1"))
        rig.live("times-s", ChatSaid("a2", 200))
        val t2 = chat.chatTimes("times-s")
        assertNotSame(t, t2)
        assertEquals(200L, t2.lastMessage)
        Asides.note("times-s", Aside("y", "q", "finished", null, null, false, 300))
        val t3 = chat.chatTimes("times-s")
        assertNotSame(t2, t3)
        assertEquals(300L, t3.at("aside:y"))
        assertSame(t3, chat.chatTimes("times-s"))
    }
}
