package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 4, "The server's copy": which copy a user event stands in for, once ever. */
class ChatServerCopyTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat
    private val promptPath = "/api/chats/s1/say"

    @After fun close() = rig.close()

    private fun keys() = chat.transcript("s1").map { it.rowId }
    private fun copies() = chat.transcript("s1").filterIsInstance<Post.Mine>().filter { it.rowId.startsWith("local-") }

    private fun send(text: String, files: List<Enclosure> = emptyList(), answer: JSONObject = JSONObject().put("addedToUpcoming", false)): String {
        rig.answerPrompt("s1", answer)
        rig.call { chat.send("s1", text, files) }.getOrThrow()
        return rig.bodyOf(rig.requestsTo("POST", promptPath).last()).getString("sendRef")
    }

    private fun begin(term: Boolean = true, cwd: String = "/p/s1") {
        val s = ChatSession("s1").put("workFolder", cwd)
        rig.snapshot(if (term) ChatTerm(s) else s)
        rig.openWith("s1", listOf(ChatSaid("a0", ChatT0)))
    }

    @Test fun anEventNamingTheSendTakesItsCopyWhateverItsText() {
        begin()
        val id = send("first")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "rewritten by a hook", clientId = id))
        assertEquals(listOf("a0", "u1"), keys())
        assertFalse(chat.sending("s1"))
    }

    @Test fun anEventNamingAnotherSendIsNotThisDevices() {
        begin()
        send("same")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "same", clientId = "someone-else"))
        assertEquals(listOf("a0", "local-1", "u1"), keys())
    }

    @Test fun textMatchesIgnoringWhitespace() {
        begin()
        send("copy the clip board")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "copy the clipboard"))
        assertEquals(listOf("a0", "u1"), keys())
        send("! ls -la")
        rig.live("s1", ChatUser("u2", ChatT0 + 200, "!ls -la"))
        assertEquals(listOf("a0", "u1", "u2"), keys())
    }

    @Test fun filesMustBeTheSame() {
        begin()
        val f = Enclosure("/up/a.txt", "a.txt", "text/plain", 1)
        send("see", listOf(f))
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "see"))
        assertEquals(listOf("a0", "local-1", "u1"), keys())
        rig.live("s1", ChatUser("u2", ChatT0 + 200, "see", files = listOf("/up/a.txt")))
        assertEquals(listOf("a0", "u1", "u2"), keys())
    }

    @Test fun aCommandMatchesByItsOtherName() {
        alertShortcuts("/p/alias", listOf(Shortcut("usage", "", "", listOf("cost"), true)))
        begin(cwd = "/p/alias")
        send("/cost  now")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "/usage now"))
        assertEquals(listOf("a0", "u1"), keys())
    }

    @Test fun commandsWithOtherArgumentsOrUnknownNamesDoNotMatch() {
        begin()
        send("/cost")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "/usage"))
        assertEquals("no project list: only the same name", listOf("a0", "local-1", "u1"), keys())
        send("/model opus")
        rig.live("s1", ChatUser("u2", ChatT0 + 200, "/model sonnet"))
        assertTrue(keys().contains("local-2"))
    }

    @Test fun anEventLoggedBeforeTheCopyWentIsNotItsCopy() {
        rig.snapshot(ChatTerm(ChatSession("s1")))
        rig.openWith("s1", listOf(ChatUser("u0", ChatT0, "hi"), ChatSaid("a0", ChatT0 + 10)))
        send("hi")
        // The history reloaded: the old "hi" is before the event the copy follows.
        rig.history("s1", listOf(ChatUser("u0", ChatT0, "hi"), ChatSaid("a0", ChatT0 + 10)))
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals(listOf("u0", "a0", "local-1"), keys())
    }

    @Test fun whenTheEventItFollowsIsGoneItsServerTimeDecides() {
        rig.snapshot(ChatTerm(ChatSession("s1", at = ChatT0 + 1000)))
        rig.openWith("s1", listOf(ChatSaid("a0", ChatT0)))
        send("hi")
        chat.eventWithdrawn("s1", "a0")
        rig.live("s1", ChatUser("old", ChatT0 + 500, "hi"))
        assertEquals("stamped before the copy's server time; the copy goes after it", listOf("old", "local-1"), keys())
        rig.live("s1", ChatUser("new", ChatT0 + 1500, "hi"))
        assertEquals(listOf("old", "new"), keys())
    }

    @Test fun aSettledCopyIsMatchedWithinThreeMinutes() {
        begin()
        send("/compact")
        rig.advance(8_000)
        assertEquals(null, copies().single().delivery)
        rig.live("s1", ChatUser("u1", ChatT0 + 3 * 60_000, "/compact"))
        assertEquals(listOf("a0", "u1"), keys())
    }

    @Test fun aSettledCopyLaterThanThreeMinutesOnlyWhenNoOtherUserEventCameBetween() {
        begin()
        send("/compact")
        rig.advance(8_000)
        rig.live("s1", ChatUser("other", ChatT0 + 1000, "something else"))
        rig.live("s1", ChatUser("late", ChatT0 + 3 * 60_000 + 1, "/compact"))
        assertTrue("a new /compact typed on the server", keys().contains("local-1"))
    }

    @Test fun aSettledCopyLaterThanThreeMinutesWithNothingBetweenIsMatched() {
        begin()
        send("/compact")
        rig.advance(8_000)
        rig.live("s1", ChatUser("late", ChatT0 + 10 * 60_000, "/compact"))
        assertFalse(keys().contains("local-1"))
    }

    @Test fun twoIdenticalPromptsAreConfirmedInTurnAndUnsettledFirst() {
        begin()
        send("/clear")
        rig.advance(8_000)
        send("/clear")
        assertEquals(listOf(null, Delivery.Delivering), copies().map { it.delivery })
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "/clear"))
        assertEquals("the one on its way first", listOf("local-1"), copies().map { it.rowId })
        send("again")
        send("again")
        rig.live("s1", ChatUser("u2", ChatT0 + 200, "again"))
        assertEquals(listOf("local-1", "local-4"), copies().map { it.rowId })
        rig.live("s1", ChatUser("u3", ChatT0 + 300, "again"))
        assertEquals(listOf("local-1"), copies().map { it.rowId })
    }

    @Test fun anEventStandsInOnceEvenAcrossAReloadOrResend() {
        begin()
        send("hi")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "hi"))
        send("hi")
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "hi"))
        assertTrue("a resent event doesn't take the next", keys().contains("local-2"))
        rig.history("s1", listOf(ChatSaid("a0", ChatT0), ChatUser("u1", ChatT0 + 100, "hi")))
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertTrue("nor does a reload", keys().contains("local-2"))
    }

    @Test fun aHistoryLoadMatchesItsUserEventsInOrder() {
        begin()
        send("one")
        send("two")
        rig.history("s1", listOf(ChatSaid("a0", ChatT0), ChatUser("u1", ChatT0 + 100, "one"), ChatUser("u2", ChatT0 + 200, "two")))
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals(listOf("a0", "u1", "u2"), keys())
    }

    @Test fun copiesSentAfterItAndDrawnAboveItNowFollowIt() {
        begin()
        send("one")
        send("two")
        assertEquals(listOf("a0", "local-1", "local-2"), keys())
        rig.live("s1", ChatSaid("a1", ChatT0 + 50))
        rig.live("s1", ChatUser("u1", ChatT0 + 100, "one"))
        assertEquals(listOf("a0", "a1", "u1", "local-2"), keys())
    }

    @Test fun sameSentTextRemovesEveryWhitespace() {
        assertTrue(sameSentText("a b\tc\n", "abc"))
        assertTrue(sameSentText("! ls", "!ls"))
        assertFalse(sameSentText("abc", "abd"))
    }
}
