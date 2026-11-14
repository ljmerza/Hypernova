package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 1: "Show earlier" and its merges; live events, the cap; withoutEvents. */
class ChatEarlierAndLiveTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    private fun keys(id: String = "s1") = chat.transcript(id).map { it.key }

    private fun earlier(events: List<org.json.JSONObject>, id: String = "s1") {
        rig.history(id, events)
        chat.loadEarlier(id)
        assertTrue(chat.loadingEarlier(id))
        rig.pump { !chat.loadingEarlier(id) }
    }

    @Test fun earlierEventsGoInFrontWhenTheFirstShownIsAmongThem() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", listOf(ChatSaid("e3", 3), ChatSaid("e4", 4), ChatSaid("e5", 5)))
        earlier(listOf(ChatSaid("e1", 1), ChatSaid("e2", 2), ChatSaid("e3", 3), ChatSaid("e4", 4)))
        assertEquals(listOf("e1", "e2", "e3", "e4", "e5"), keys())
        assertEquals("/v1/sessions/s1/events?limit=400&output=8192", rig.requestsTo("GET", "/v1/sessions/s1/events").last().path)
        assertFalse(chat.hasEarlier("s1"))
    }

    @Test fun earlierWithNothingShownIsTheAnswer() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", emptyList())
        earlier(listOf(ChatSaid("e1", 1), ChatSaid("e2", 2)))
        assertEquals(listOf("e1", "e2"), keys())
    }

    @Test fun aRewrittenHistoryKeepsOnlyShownEventsNoEarlierThanItsLast() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", listOf(ChatSaid("x1", 10), ChatSaid("x2", 20), ChatSaid("x3", 30)))
        earlier(listOf(ChatSaid("y1", 15), ChatSaid("x2", 25), ChatSaid("y2", 25)))
        assertEquals(listOf("y1", "x2", "y2", "x3"), keys())
    }

    @Test fun anEmptyRewrittenAnswerKeepsEverythingShown() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", listOf(ChatSaid("x1", 10)))
        earlier(emptyList())
        assertEquals(listOf("x1"), keys())
    }

    @Test fun earlierSetsTheNewLimitAndHasEarlier() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", (200 until 400).map { ChatSaid("e$it", it.toLong()) })
        assertTrue(chat.hasEarlier("s1"))
        earlier((0 until 400).map { ChatSaid("e$it", it.toLong()) })
        assertTrue(chat.hasEarlier("s1"))
        assertEquals(400, keys().size)
        earlier((0 until 450).map { ChatSaid("e$it", it.toLong()) })
        assertFalse(chat.hasEarlier("s1"))
        assertEquals("/v1/sessions/s1/events?limit=600&output=8192", rig.requestsTo("GET", "/v1/sessions/s1/events").last().path)
        // A reload asks with the grown limit.
        rig.history("s1", ChatEvents("z"))
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals("/v1/sessions/s1/events?limit=600&output=8192", rig.requestsTo("GET", "/v1/sessions/s1/events").last().path)
    }

    @Test fun aFailedEarlierToastsAndChangesNothing() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", listOf(ChatSaid("e3", 3)))
        rig.refuse("GET", "/v1/sessions/s1/events", 500, "x", "No earlier for you")
        chat.loadEarlier("s1")
        rig.pump { !chat.loadingEarlier("s1") }
        assertEquals(listOf("No earlier for you"), rig.toasts)
        assertEquals(listOf("e3"), keys())
        assertTrue(chat.transcriptError("s1") == null)
        // The limit didn't grow.
        earlier(listOf(ChatSaid("e2", 2), ChatSaid("e3", 3)))
        assertEquals("/v1/sessions/s1/events?limit=400&output=8192", rig.requestsTo("GET", "/v1/sessions/s1/events").last().path)
    }

    @Test fun earlierDoesNothingWhileAHistoryLoadRuns() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        val latch = rig.gate("GET", "/v1/sessions/s1/events", org.json.JSONObject().put("events", org.json.JSONArray()))
        chat.opened("s1")
        rig.pump { rig.requestsTo("GET", "/v1/sessions/s1/events").size == 1 }
        chat.loadEarlier("s1")
        assertFalse(chat.loadingEarlier("s1"))
        latch.countDown()
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals(1, rig.requestsTo("GET", "/v1/sessions/s1/events").size)
    }

    @Test fun liveEventsNeverUndoShowEarlier() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", (200 until 400).map { ChatSaid("e$it", it.toLong()) })
        earlier((0 until 400).map { ChatSaid("e$it", it.toLong()) })
        for (i in 400 until 550) rig.live("s1", ChatSaid("e$i", i.toLong()))
        val k = keys()
        assertEquals(550, k.size)
        assertEquals("e0", k.first())
        for (i in 550 until 700) rig.live("s1", ChatSaid("e$i", i.toLong()))
        assertEquals(600, keys().size)
        assertEquals("e100", keys().first())
    }

    @Test fun aLiveEventReplacesTheSameIdWhereItIsAndANewOneGoesAtTheEnd() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", ChatEvents("a", "b", "c"))
        rig.live("s1", ChatSaid("b", 50, "new b"))
        rig.live("s1", ChatSaid("d", 60))
        val rows = chat.transcript("s1")
        assertEquals(listOf("a", "b", "c", "d"), rows.map { it.key })
        assertEquals("new b", (rows[1] as Item.Assistant).text)
    }

    @Test fun liveEventsKeepTheNewest400() {
        rig.snapshot(ChatSession("s1"))
        for (i in 0 until 450) rig.live("s1", ChatSaid("e$i", i.toLong()))
        val k = keys()
        assertEquals(400, k.size)
        assertEquals("e50", k.first())
        assertEquals("e449", k.last())
    }

    @Test fun aWithdrawnEventLeavesTheList() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", ChatEvents("a", "b", "c"))
        chat.eventWithdrawn("s1", "b")
        assertEquals(listOf("a", "c"), keys())
        val before = chat.transcript("s1")
        chat.eventWithdrawn("s1", "nope")
        assertSame(before, chat.transcript("s1"))
    }

    @Test fun withoutEventsIsTheSameListWhenNothingGoes() {
        val list: List<WEvent> = listOf(WEvent.Assistant("a", 1, "x", false), WEvent.Assistant("b", 2, "y", false))
        assertSame(list, withoutEvents(list, emptyList()))
        assertSame(list, withoutEvents(list, setOf("zz", "yy")))
        val out = withoutEvents(list, listOf("a"))
        assertNotSame(list, out)
        assertEquals(listOf("b"), ChatIds(out))
        assertEquals(emptyList<String>(), ChatIds(withoutEvents(list, setOf("a", "b"))))
    }
}
