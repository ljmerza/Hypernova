package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 5, "Sending them": the offline queue's rounds and every outcome. */
class ChatOfflineSendingTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun path(id: String) = "/api/chats/$id/say"
    private fun tries(id: String) = rig.requestsTo("POST", path(id)).size
    private fun wait(id: String, text: String, files: List<Enclosure> = emptyList()) =
        rig.offline.put(id, text, files, cwd = "/p/$id", mode = "default", id = "$id-$text").also { rig.now += 1 }

    /** No prompt is flying (each answer has been taken in). */
    private fun settled() = rig.offline.everything.all { w -> w.over || rig.offline.forChat(w.chatId).any { it.ref == w.ref } }

    @Test fun connectingSendsEveryDuePromptUnderItsOwnName() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        wait("s1", "one")
        wait("s2", "two")
        wait("s1", "three")
        rig.answerPrompt("s1")
        rig.answerPrompt("s2")
        rig.answerPrompt("s1")
        chat.connected()
        rig.pump { rig.offline.everything.isEmpty() }
        val bodies = rig.requests.filter { it.method == "POST" }.map { rig.bodyOf(it) }
        assertEquals(listOf("one", "two", "three"), bodies.map { it.getString("content") })
        assertEquals(listOf("s1-one", "s2-two", "s1-three"), bodies.map { it.getString("sendRef") })
        assertTrue(bodies.all { it.getBoolean("park") })
        assertEquals(listOf("local-1", "local-3"), chat.transcript("s1").map { it.rowId })
    }

    @Test fun nothingIsSentWhileAway() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        rig.link = ReachState.Reopening
        chat.connected()
        rig.drain()
        assertEquals(0, tries("s1"))
    }

    @Test fun oneSendingAtATime() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        wait("s1", "two")
        val latch = rig.gate("POST", path("s1"), JSONObject())
        rig.answerPrompt("s1")
        chat.connected()
        rig.pump { tries("s1") == 1 }
        chat.connected()
        chat.cancelWaitingEdit(WaitingEdit("s1", "two", waitingId = "s1-two"))
        rig.drain()
        assertEquals(1, tries("s1"))
        latch.countDown()
        rig.pump { rig.offline.everything.isEmpty() }
        assertEquals(2, tries("s1"))
    }

    @Test fun aSwitchedSessionIsPassedOverWithoutAnotherRound() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        wait("s1", "one")
        wait("s2", "two")
        rig.refuse("POST", path("s1"), 409, "moved_on", "Went on") { put("nowIn", "s9") }
        rig.answerPrompt("s2")
        chat.connected()
        rig.pump { rig.offline.forChat("s2").isEmpty() && tries("s2") == 1 }
        rig.drain()
        assertEquals(listOf("s1-one"), rig.offline.forChat("s1").map { it.ref })
        rig.advance(60_000)
        rig.drain()
        assertEquals(1, tries("s1"))
        assertTrue(rig.toasts.isEmpty())
    }

    @Test fun aBusyTerminalIsTriedAgainIn20SecondRoundsAtMostFour() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        wait("s1", "two")
        repeat(5) { rig.refuse("POST", path("s1"), 409, "unsent_text", "Busy") { put("unsentText", "x") } }
        chat.connected()
        rig.pump { tries("s1") == 1 && settled() }
        rig.drain()
        assertEquals("its session is passed over this round", 1, tries("s1"))
        rig.advance(19_999)
        rig.drain()
        assertEquals(1, tries("s1"))
        rig.advance(1)
        rig.pump { tries("s1") == 2 && settled() }
        rig.advance(20_000)
        rig.pump { tries("s1") == 3 && settled() }
        rig.advance(20_000)
        rig.pump { tries("s1") == 4 && settled() }
        rig.advance(60_000)
        rig.drain()
        assertEquals(4, tries("s1"))
        assertEquals(listOf("s1-one", "s1-two"), rig.offline.forChat("s1").map { it.ref })
        assertTrue("not a send failure: no toast", rig.toasts.isEmpty())
    }

    @Test fun aGoneSessionEndsThePrompt() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        rig.refuse("POST", path("s1"), 404, "chat_missing", "No such session")
        chat.connected()
        rig.pump { rig.offline.strays().isNotEmpty() }
        assertEquals("s1-one", rig.offline.strays().single().ref)
        assertEquals(listOf("waiting:s1-one"), chat.orphanedPrompts().map { it.rowId })
        assertEquals(0, chat.waitingCount("s1"))
        rig.advance(60_000)
        rig.drain()
        assertEquals(1, tries("s1"))
    }

    @Test fun goneFilesAreDroppedAndTheWordsGoWithoutThem() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "look", listOf(Enclosure("/up/x.png", "x.png", "image/png", 1)))
        rig.refuse("POST", path("s1"), 410, "upload_missing", "Gone")
        rig.answerPrompt("s1")
        chat.connected()
        rig.pump { rig.offline.everything.isEmpty() }
        assertEquals(listOf("pending_documents_vanished"), rig.toasts)
        val second = rig.bodyOf(rig.requestsTo("POST", path("s1")).last())
        assertEquals("look", second.getString("content"))
        assertTrue(!second.has("uploads"))
    }

    @Test fun whenNothingAnswersSendingStops() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        wait("s1", "one")
        wait("s2", "two")
        rig.drop("POST", path("s1"))
        chat.connected()
        rig.pump { tries("s1") >= 1 }
        rig.drain(300)
        rig.undrop("POST", path("s1"))
        rig.advance(60_000)
        rig.drain()
        assertEquals(0, tries("s2"))
        assertEquals(2, rig.offline.everything.size)
        // The next connection sends them.
        rig.answerPrompt("s1")
        rig.answerPrompt("s2")
        chat.connected()
        rig.pump { rig.offline.everything.isEmpty() }
    }

    @Test fun anyOtherRefusalToastsInTheFirstRoundOnly() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        wait("s1", "one")
        wait("s2", "two")
        rig.refuse("POST", path("s1"), 409, "approval_open", "Answer the question first")
        rig.answerPrompt("s2")
        rig.refuse("POST", path("s1"), 409, "approval_open", "Answer the question first")
        rig.answerPrompt("s1")
        chat.connected()
        rig.pump { rig.offline.forChat("s2").isEmpty() }
        rig.drain()
        assertEquals(listOf("Answer the question first"), rig.toasts)
        rig.pump { settled() }
        rig.advance(20_000)
        rig.pump { tries("s1") == 2 && settled() }
        rig.drain()
        assertEquals(listOf("Answer the question first"), rig.toasts)
        rig.advance(20_000)
        rig.pump { rig.offline.everything.isEmpty() }
    }

    @Test fun aPromptBeingEditedWaits() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        rig.answerPrompt("s1")
        val edit = rig.call { chat.openWaitingEdit("s1", chat.waiting("s1").single()) }.getOrThrow()
        chat.connected()
        rig.drain()
        assertEquals(0, tries("s1"))
        assertTrue(rig.call { chat.saveWaitingEdit(edit, " one, edited ") }.isSuccess)
        rig.pump { rig.offline.everything.isEmpty() }
        assertEquals("one, edited", rig.bodyOf(rig.requestsTo("POST", path("s1")).single()).getString("content"))
    }

    @Test fun cancellingAnEditSendsIt() {
        rig.snapshot(ChatSession("s1"))
        wait("s1", "one")
        rig.answerPrompt("s1")
        val edit = rig.call { chat.openWaitingEdit("s1", chat.waiting("s1").single()) }.getOrThrow()
        chat.connected()
        rig.drain()
        assertEquals(0, tries("s1"))
        chat.cancelWaitingEdit(edit)
        rig.pump { rig.offline.everything.isEmpty() }
    }

    @Test fun editingAndRemovingWaitingPromptsDirectly() {
        rig.snapshot(ChatSession("s1"))
        rig.link = ReachState.Cut
        wait("s1", "one")
        assertTrue(chat.editWaiting("s1-one", "uno"))
        assertEquals("uno", chat.waiting("s1").single().content)
        assertTrue(!chat.editWaiting("nope", "x"))
        chat.removeWaiting("s1-one")
        assertTrue(chat.waiting("s1").isEmpty())
    }
}
