package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the chat may show as a time (data/ChatTimes.kt): only what really has one. */
class ChatTimesTest {
    private fun tool(id: String, ts: Long) = PostRecord.Call(id, ts, null, "Read", null, emptyMap(), "done", null, null, null, null, null)

    @Test fun anEventWithATimeHasItUnderItsItemsKey() {
        val t = ChatTimes.of(listOf(PostRecord.Mine("u", 1_000L, "hi"), tool("t", 2_000L), PostRecord.Alert("n", 3_000L, "note", "info")))
        assertEquals(1_000L, t.at("u"))
        assertEquals(2_000L, t.at("t"))
        assertEquals(3_000L, t.at("n"))
        assertNull(t.at("queued:1"))
    }

    @Test fun aTimeOfZeroIsNoTime() {
        val t = ChatTimes.of(listOf(PostRecord.Mine("u", 0L, "hi")))
        assertNull(t.at("u"))
        assertNull(t.lastMessage)
    }

    @Test fun anEventTheMacSentNoTimeForKeepsThePhonesClockForOrderButShowsNone() {
        val before = System.currentTimeMillis()
        val e = Decode.post(JSONObject().put("ref", "u").put("category", "user").put("content", "hi"))
        assertTrue("still ordered by the phone's clock", e.stamp >= before)
        assertTrue(e.tsGuessed)
        val t = ChatTimes.of(listOf(e))
        assertNull(t.at("u"))
        assertNull(t.lastMessage)
    }

    @Test fun everyKindOfEventSaysWhenItsTimeWasGuessedAndNotOtherwise() {
        for (kind in listOf("user", "assistant", "reasoning", "call", "permit", "outcome_text", "heads_up", "something-new")) {
            val o = JSONObject().put("ref", "e").put("category", kind)
            assertTrue(kind, Decode.post(o).tsGuessed)
            assertFalse(kind, Decode.post(o.put("stamp", 5_000L)).tsGuessed)
            assertEquals(kind, 5_000L, ChatTimes.of(listOf(Decode.post(o))).at("e"))
        }
    }

    @Test fun theLastMessageIsTheNewestOfTheOwnersAndClaudesNotAToolOrANote() {
        val t = ChatTimes.of(listOf(PostRecord.Mine("u", 1_000L, "hi"), PostRecord.Reply("a", 2_000L, "hello", false), tool("t", 9_000L), PostRecord.Alert("n", 9_500L, "note", "info")))
        assertEquals(2_000L, t.lastMessage)
    }

    @Test fun aSideQuestionsLineHasTheTimeItWasAsked() {
        val aside = Aside("x", "why?", Aside.ANSWERED, null, null, false, 3_000L)
        val all = Asides.into(listOf(PostRecord.Mine("u", 1_000L, "hi")), listOf(Asides.Entry(aside, chat = true)))
        val t = ChatTimes.of(all)
        assertEquals(3_000L, t.at("${Asides.KEY}x"))
        assertEquals(3_000L, t.lastMessage)
    }
}
