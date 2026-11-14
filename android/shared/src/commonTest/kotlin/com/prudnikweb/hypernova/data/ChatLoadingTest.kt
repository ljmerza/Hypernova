package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SPEC 1: loading a history; snapshotApplied and resynced. */
class ChatLoadingTest {
    private val rig = ChatRig()
    private val chat get() = rig.chat

    @After fun close() = rig.close()

    @Test fun loadAsksForTheEventsWithTheLimitAndTheBoard() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", ChatEvents("e1", "e2"))
        val r = rig.requestsTo("GET", "/v1/sessions/s1/events").single()
        assertEquals("/v1/sessions/s1/events?limit=200&output=8192", r.path)
        rig.pump { rig.requestsTo("GET", "/v1/sessions/s1/agents").isNotEmpty() }
        assertEquals(listOf("e1", "e2"), chat.transcript("s1").map { it.key })
        assertFalse(chat.loadingTranscript("s1"))
    }

    @Test fun liveEventsAndWithdrawalsDuringALoadAreAppliedOnTop() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        val latch = rig.gate("GET", "/v1/sessions/s1/events", JSONObject().put("events", JSONArray(ChatEvents("a1", "a2", "a3"))))
        chat.opened("s1")
        rig.pump { rig.requestsTo("GET", "/v1/sessions/s1/events").isNotEmpty() }
        assertTrue(chat.loadingTranscript("s1"))
        rig.live("s1", ChatSaid("a2", ChatT0 + 5000, "changed"))
        rig.live("s1", ChatSaid("a4", ChatT0 + 6000))
        chat.eventWithdrawn("s1", "a1")
        latch.countDown()
        rig.pump { !chat.loadingTranscript("s1") }
        val rows = chat.transcript("s1")
        assertEquals(listOf("a2", "a3", "a4"), rows.map { it.key })
        assertEquals("changed", (rows[0] as Item.Assistant).text)
    }

    @Test fun hasEarlierWhenTheAnswerFilledTheLimit() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        rig.openWith("s1", (0 until 200).map { ChatSaid("e$it", ChatT0 + it) })
        assertTrue(chat.hasEarlier("s1"))
        rig.openWith("s2", ChatEvents("x"))
        assertFalse(chat.hasEarlier("s2"))
    }

    @Test fun aFailedLoadSaysWhyWithoutAToastWhenNothingIsShown() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        rig.refuse("GET", "/v1/sessions/s1/events", 500, "boom", "The server broke")
        chat.opened("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals("The server broke", chat.transcriptError("s1"))
        assertTrue(rig.toasts.isEmpty())
    }

    @Test fun aFailedLoadWithoutServerWordsUsesTheFallback() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        rig.refuse("GET", "/v1/sessions/s1/events", 500, null, null)
        chat.opened("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals("err_history", chat.transcriptError("s1"))
    }

    @Test fun aFailedReloadToastsWhenSomethingIsShownAndReloadClearsTheError() {
        rig.snapshot(ChatSession("s1"))
        rig.openWith("s1", ChatEvents("e1"))
        rig.refuse("GET", "/v1/sessions/s1/events", 503, "down", "Try later")
        chat.reloadTranscript("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertEquals("Try later", chat.transcriptError("s1"))
        assertEquals(listOf("Try later"), rig.toasts)
        assertEquals(listOf("e1"), chat.transcript("s1").map { it.key })
        rig.history("s1", ChatEvents("e1", "e2"))
        chat.reloadTranscript("s1")
        assertNull(chat.transcriptError("s1"))
        rig.pump { !chat.loadingTranscript("s1") }
        assertNull(chat.transcriptError("s1"))
        assertEquals(listOf("e1", "e2"), chat.transcript("s1").map { it.key })
    }

    @Test fun a401UnpairsAndSetsNoError() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        rig.refuse("GET", "/v1/sessions/s1/events", 401, "unauthorized", "Who are you")
        chat.opened("s1")
        rig.pump { !chat.loadingTranscript("s1") }
        assertNull(chat.transcriptError("s1"))
        assertEquals(1, rig.unpaired)
        assertTrue(rig.toasts.isEmpty())
    }

    @Test fun openingAgainLoadsOnlyAfterASnapshotAndResyncReloadsTheOpenOne() {
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        rig.history("s1", ChatEvents("a"), sticky = true)
        rig.history("s2", ChatEvents("b"), sticky = true)
        rig.noBoard("s1")
        rig.noBoard("s2")
        fun loads(id: String) = rig.requestsTo("GET", "/v1/sessions/$id/events").size
        chat.opened("s1"); rig.pump { !chat.loadingTranscript("s1") }
        chat.opened("s2"); rig.pump { !chat.loadingTranscript("s2") }
        chat.opened("s1"); rig.drain()
        assertEquals(1, loads("s1"))
        rig.snapshot(ChatSession("s1"), ChatSession("s2"))
        chat.opened("s1"); rig.drain()
        assertEquals("the open one stays loaded", 1, loads("s1"))
        chat.opened("s2"); rig.pump { !chat.loadingTranscript("s2") }
        assertEquals(2, loads("s2"))
        chat.resynced()
        assertTrue(chat.loadingTranscript("s2"))
        rig.pump { !chat.loadingTranscript("s2") }
        assertEquals(3, loads("s2"))
        assertEquals(1, loads("s1"))
    }

    @Test fun neverTwoLoadsAtOnce() {
        rig.snapshot(ChatSession("s1"))
        rig.noBoard("s1")
        val latch = rig.gate("GET", "/v1/sessions/s1/events", JSONObject().put("events", JSONArray(ChatEvents("a"))))
        chat.opened("s1")
        rig.pump { rig.requestsTo("GET", "/v1/sessions/s1/events").isNotEmpty() }
        chat.reloadTranscript("s1")
        chat.opened("s1")
        rig.drain()
        assertEquals(1, rig.requestsTo("GET", "/v1/sessions/s1/events").size)
        latch.countDown()
        rig.pump { !chat.loadingTranscript("s1") }
    }
}
