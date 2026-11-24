package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
/** SPEC 4, "Watching the queue": posted to queued, the waits, menus, warnings, unsent notices. */
class ChatWatchingTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun keys(id: String = "s1") = chat.transcript(id).map { it.key }
    private fun copy(key: String = "local-1", id: String = "s1") = chat.transcript(id).firstOrNull { it.key == key } as Item.User?

    private fun send(text: String, answer: JSONObject, id: String = "s1", files: List<Attachment> = emptyList()): String {
        rig.answerPrompt(id, answer)
        rig.call { chat.send(id, text, files) }.getOrThrow()
        return rig.bodyOf(rig.requestsTo("POST", "/api/chats/$id/say").last()).getString("sendRef")
    }

    private fun sess(id: String = "s1", state: String = "busy", term: Boolean = true, menu: Boolean = false, vararg q: JSONObject): JSONObject {
        var s = ChatSession(id, state = state).put("upcoming", JSONArray(q.toList())).put("waitingCount", q.size)
        if (term) s = ChatTerm(s)
        if (menu) s = ChatMenu(s)
        return s
    }

    @Test fun aPostedCopyTheQueueShowsBecomesQueuedAndSeen() {
        rig.snapshot(sess())
        rig.openWith("s1", ChatEvents("a0"))
        val id = send("next", JSONObject().put("addedToUpcoming", false))
        assertEquals(SendStatus.Sending, copy()?.status)
        rig.session(sess(q = arrayOf(ChatQueued("q1", "next", clientId = id))))
        assertEquals(SendStatus.QueuedStep, copy()?.status)
        rig.advance(8_000)
        assertEquals("the posted timer doesn't settle a queued copy", SendStatus.QueuedStep, copy()?.status)
        // Seen: once the queue drops it, it waits 15 seconds, then settles where the chat is now.
        rig.session(sess())
        rig.live("s1", ChatSaid("a1", ChatT0 + 20_000))
        rig.advance(14_999)
        assertEquals(SendStatus.QueuedStep, copy()?.status)
        rig.advance(1)
        assertNull(copy()!!.status)
        rig.live("s1", ChatSaid("a2", ChatT0 + 30_000))
        assertEquals(listOf("a0", "a1", "local-1", "a2"), keys())
    }

    @Test fun showingItAgainCancelsTheWait() {
        rig.snapshot(sess())
        val id = send("next", JSONObject().put("addedToUpcoming", true))
        rig.session(sess(q = arrayOf(ChatQueued("q1", "next", clientId = id))))
        rig.session(sess())
        rig.advance(10_000)
        rig.session(sess(q = arrayOf(ChatQueued("q1", "next", clientId = id))))
        rig.advance(10_000)
        assertEquals(SendStatus.QueuedStep, copy()?.status)
        rig.advance(60_000)
        assertEquals(SendStatus.QueuedStep, copy()?.status)
    }

    @Test fun backInTheQueueWhenTheWaitEndsKeepsItQueued() {
        rig.snapshot(sess(term = false))
        val id = send("next", JSONObject().put("addedToUpcoming", true))
        rig.session(sess(term = false, q = arrayOf(ChatQueued("q1", "next", clientId = id))))
        rig.session(sess(term = false))
        rig.advance(15_000)
        assertNull(copy()!!.status)
    }

    @Test fun anUnseenCopyWaitsThreeSecondsOnlyWhileTheSessionIsntBusy() {
        rig.snapshot(sess(term = false))
        send("next", JSONObject().put("addedToUpcoming", true))
        rig.advance(60_000)
        assertEquals("busy: Claude Code that doesn't show its queue", SendStatus.QueuedReply, copy()?.status)
        rig.session(sess(state = "resting", term = false))
        rig.advance(2_999)
        assertEquals(SendStatus.QueuedReply, copy()?.status)
        rig.advance(1)
        assertNull(copy()!!.status)
    }

    @Test fun anUnseenCopyWhoseSessionTurnsBusyAgainStaysQueued() {
        rig.snapshot(sess(state = "resting", term = false))
        send("next", JSONObject().put("addedToUpcoming", true))
        rig.session(sess(state = "busy", term = false))
        rig.advance(3_000)
        assertEquals(SendStatus.QueuedReply, copy()?.status)
    }

    @Test fun aGoneSessionSettlesItsQueuedCopies() {
        rig.snapshot(sess())
        val id = send("next", JSONObject().put("addedToUpcoming", true))
        rig.session(sess(q = arrayOf(ChatQueued("q1", "next", clientId = id))))
        rig.state.message(HubMessage.SessionRemoved("s1", null))
        rig.advance(15_000)
        assertNull(copy()!!.status)
    }

    @Test fun aMenuSettlesLandingCopies() {
        rig.snapshot(sess(state = "resting"))
        rig.openWith("s1", ChatEvents("a0"))
        send("/config", JSONObject().put("addedToUpcoming", false))
        send("/model", JSONObject().put("addedToUpcoming", true))
        val seenId = send("plain words", JSONObject().put("addedToUpcoming", true))
        rig.session(sess(state = "resting", q = arrayOf(ChatQueued("q3", "plain words", clientId = seenId))))
        rig.live("s1", ChatSaid("a1", ChatT0 + 5_000))
        rig.session(sess(state = "resting", menu = true, q = arrayOf(ChatQueued("q3", "plain words", clientId = seenId))))
        assertNull("posted and typed", copy("local-1")!!.status)
        assertNull("queued, unseen, a command", copy("local-2")!!.status)
        assertEquals("seen", SendStatus.QueuedStep, copy("local-3")?.status)
        assertEquals(listOf("a0", "local-1", "a1", "local-2", "local-3"), keys())
    }

    @Test fun aMenuDoesNothingToCopiesSentToARun() {
        rig.snapshot(sess(state = "resting", term = false))
        send("/config", JSONObject().put("addedToUpcoming", false))
        rig.session(sess(state = "resting", term = false, menu = true))
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun menuAnsweredSettlesLandingCopiesWithoutAMenu() {
        rig.snapshot(sess(state = "resting"))
        send("/config", JSONObject().put("addedToUpcoming", false))
        chat.menuAnswered("s1")
        assertNull(copy()!!.status)
        assertFalse(chat.sending("s1"))
    }

    @Test fun aWarningSettlesTypedCopiesLoggedBeforeIt() {
        rig.snapshot(sess(state = "resting"))
        rig.openWith("s1", ChatEvents("a0"))
        send("/effot", JSONObject().put("addedToUpcoming", false))
        rig.live("s1", ChatNotice("w1", ChatT0 + 5_000, "Unknown command: /effot", tone = "alert"))
        assertNull(copy()!!.status)
        send("/effort", JSONObject().put("addedToUpcoming", false))
        assertEquals(SendStatus.Sending, copy("local-2")?.status)
        // Anything logged later still confirms its copy.
        rig.live("s1", ChatUser("u1", ChatT0 + 6_000, "/effot"))
        assertNull(copy("local-1"))
    }

    @Test fun aWarningLeavesCopiesToARunAndSeenQueuedOnes() {
        rig.snapshot(sess(state = "resting", term = false))
        rig.openWith("s1", ChatEvents("a0"))
        send("hello", JSONObject().put("addedToUpcoming", false))
        rig.live("s1", ChatNotice("w1", ChatT0 + 5_000, "Careful", tone = "broke"))
        assertEquals(SendStatus.Sending, copy()?.status)
    }

    @Test fun aHistoryWithAWarningSettlesTheCopiesItOvertook() {
        rig.snapshot(sess(state = "resting"))
        rig.openWith("s1", ChatEvents("a0"))
        send("/effot", JSONObject().put("addedToUpcoming", false))
        rig.history("s1", listOf(ChatSaid("a0", ChatT0), ChatNotice("w1", ChatT0 + 5_000, "Unknown command", tone = "alert")))
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertNull(copy()!!.status)
    }

    @Test fun anUnsentNoticeReturnsTheNamedCopiesToTheBox() {
        rig.snapshot(sess("un1"))
        rig.openWith("un1", ChatEvents("a0"))
        val file = Attachment("/up/pic.png", "pic.png", "image/png", 9)
        val id = send("first", JSONObject().put("addedToUpcoming", true), "un1", listOf(file))
        rig.live("un1", ChatUnsent("n1", ChatT0 + 5_000, true, "first" to id))
        assertNull(copy(id = "un1"))
        assertEquals("first", AttachDrafts.givenBack("un1"))
        val d = AttachDrafts.of("un1").single()
        assertEquals("pic.png", d.name)
        assertTrue(d.isImage)
        assertEquals(file, d.attachment)
        assertEquals("thumb:/up/pic.png", d.thumb)
        assertEquals(listOf("queued_returned"), rig.toasts)
    }

    @Test fun anUnsentNoticeWithoutNamesTakesTheFirstQueuedCopyWithTheText() {
        rig.snapshot(sess("un2"))
        rig.openWith("un2", ChatEvents("a0"))
        send("same  text", JSONObject().put("addedToUpcoming", false), "un2")
        send("same text", JSONObject().put("addedToUpcoming", true), "un2")
        send("same text", JSONObject().put("addedToUpcoming", true), "un2")
        rig.live("un2", ChatUnsent("n1", ChatT0 + 5_000, false, "same text" to null))
        assertEquals(listOf("a0", "local-1", "n1", "local-3"), keys("un2"))
        assertEquals("same text", AttachDrafts.givenBack("un2"))
        assertEquals(listOf("queued_dropped"), rig.toasts)
    }

    @Test fun anUnsentNoticeAboutOtherPromptsSaysNothing() {
        rig.snapshot(sess("un3"))
        send("mine", JSONObject().put("addedToUpcoming", true), "un3")
        rig.live("un3", ChatUnsent("n1", ChatT0 + 5_000, true, "theirs" to null, "also" to "not-mine"))
        assertTrue(rig.toasts.isEmpty())
        assertNull(AttachDrafts.givenBack("un3"))
        assertEquals(SendStatus.QueuedStep, copy(id = "un3")?.status)
    }

    // ── Held prompts leaving ──

    private fun held(vararg h: JSONObject) = ChatSession("s1", state = "your_turn", at = ChatT0 + 50).put("parked", JSONArray(h.toList()))

    @Test fun aHeldPromptTheServerTypedInBecomesACopy() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1"), ChatQueued("h2", "then commit", clientId = "c2")))
        rig.openWith("s1", ChatEvents("a0"))
        assertEquals(listOf("a0", "held:h1", "held:h2"), keys())
        rig.now += 1_000
        rig.session(held(ChatQueued("h2", "then commit", clientId = "c2")))
        val c = copy()!!
        assertEquals("lint it", c.text)
        assertEquals(SendStatus.Sending, c.status)
        assertNull(c.heldId)
        assertEquals(ChatT0 + 1_000, c.sentAt)
        assertTrue(chat.sending("s1"))
        rig.live("s1", ChatSaid("a1", ChatT0 + 60))
        assertEquals(listOf("a0", "local-1", "a1", "held:h2"), keys())
        rig.advance(14_999)
        assertTrue(chat.sending("s1"))
        rig.advance(1)
        assertNull(copy())
    }

    @Test fun aHeldPromptLeavingIsConfirmedByItsEvent() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1")))
        rig.openWith("s1", ChatEvents("a0"))
        rig.session(held())
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "lint it, rewritten", clientId = "c1"))
        assertEquals(listOf("a0", "u1"), keys())
    }

    @Test fun aHeldPromptAlreadyLoggedLeavesNoCopy() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1")))
        rig.openWith("s1", ChatEvents("a0"))
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "lint it", clientId = "c1"))
        rig.session(held())
        assertEquals(listOf("a0", "u1"), keys())
    }

    @Test fun aHeldPromptTheQueueShowsIsQueued() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1")))
        rig.session(ChatTerm(ChatSession("s1", state = "busy")).put("upcoming", JSONArray(listOf(ChatQueued("q1", "lint it", clientId = "c1")))))
        assertEquals(SendStatus.QueuedStep, copy()?.status)
        assertEquals(listOf("local-1"), keys())
    }

    @Test fun removeHeldTakesItBackBeforeTheRequest() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1"), ChatQueued("h2", "x", clientId = "c2")))
        val latch = rig.gate("DELETE", "/api/chats/s1/parked/h1", JSONObject().put("chat", held(ChatQueued("h2", "x", clientId = "c2"))))
        val done = CompletableDeferred<Result<Unit>>()
        rig.scope.launch { done.complete(chat.removeHeld("s1", "h1")) }
        rig.pump { rig.requestsTo("DELETE", "/api/chats/s1/parked/h1").isNotEmpty() }
        rig.session(held(ChatQueued("h2", "x", clientId = "c2")))
        latch.countDown()
        rig.pump { done.isCompleted }
        assertTrue(done.getCompleted().isSuccess)
        assertEquals(listOf("held:h2"), keys())
    }

    @Test fun aFailedRemoveHeldNoLongerCountsAsTakenBack() {
        rig.snapshot(held(ChatQueued("h1", "lint it", clientId = "c1")))
        rig.refuse("DELETE", "/api/chats/s1/parked/h1", 500, "x", "Could not")
        val r = rig.call { chat.removeHeld("s1", "h1") }
        assertEquals("Could not", r.exceptionOrNull()?.message)
        rig.session(held())
        assertEquals(listOf("local-1"), keys())
    }
}
