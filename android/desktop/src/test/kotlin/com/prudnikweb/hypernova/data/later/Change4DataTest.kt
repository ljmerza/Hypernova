package com.prudnikweb.hypernova.data.later

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Change 4: a scheduled message's status, reason and condition words in the server's new form. */
class Change4WordsTest {
    private fun el(ref: String, progress: String, because: String? = null, category: String = "once") =
        """{"ref":"$ref","chatRef":"c","content":"t","schedule":{"category":"$category"${
            if (category == "once") ""","moment":5""" else ""
        }},"progress":"$progress"${if (because != null) ""","because":"$because"""" else ""}}"""

    private fun parse(vararg els: String) = parseWaitingItems(els.joinToString(",", "[", "]"))

    @Test
    fun newStatusWordsAreRead() {
        val items = parse(
            el("a", "queued_up"), el("b", "due"),
            el("c", "stalled", "needs_person"), el("d", "delivered"), el("e", "broke", "delivery_failed"),
        )
        assertEquals(
            listOf(LaterStatus.Waiting, LaterStatus.Ready, LaterStatus.Held, LaterStatus.Sent, LaterStatus.Failed),
            items.map { it.status },
        )
    }

    @Test
    fun oldStatusWordsAreUnknown() {
        // An unknown status skips the element, as any unknown status always did.
        val items = parse(
            el("held", "held", "needs_person"), el("sent", "sent"), el("failed", "failed", "delivery_failed"),
            el("ok", "stalled", "needs_person"),
        )
        assertEquals(listOf("ok"), items.map { it.id })
        assertNull(LaterStatus.fromWire("held"))
        assertNull(LaterStatus.fromWire("sent"))
        assertNull(LaterStatus.fromWire("failed"))
    }

    @Test
    fun newReasonWordsAreRead() {
        val items = parse(
            el("1", "stalled", "capped"), el("2", "stalled", "lapsed"), el("3", "broke", "chat_gone"),
            el("4", "stalled", "needs_person"), el("5", "broke", "delivery_failed"),
            el("6", "stalled", "repeat_stopped"), el("7", "stalled", "unknown_delivery"),
            el("8", "broke", "folder_gone"),
        )
        assertEquals(
            listOf(
                LaterWhy.Limited, LaterWhy.Missed, LaterWhy.SessionGone, LaterWhy.NeedsPerson,
                LaterWhy.DeliveryFailed, LaterWhy.RepeatStopped, LaterWhy.UnknownDelivery, LaterWhy.FolderGone,
            ),
            items.map { it.why },
        )
    }

    @Test
    fun oldReasonWordsAreUnknown() {
        // An unknown reason keeps the item with no reason, as any unknown reason always did.
        val items = parse(el("1", "stalled", "limited"), el("2", "stalled", "missed"), el("3", "broke", "session_gone"))
        assertEquals(listOf("1", "2", "3"), items.map { it.id })
        assertEquals(listOf<LaterWhy?>(null, null, null), items.map { it.why })
        listOf("limited", "missed", "session_gone").forEach { assertNull(LaterWhy.fromWire(it)) }
        val now = 1_000_000L
        assertEquals("On hold", whenLine(items[0], now, LaterTime.of("UTC")))
        assertEquals("Couldn't send it", whenLine(items[2], now, LaterTime.of("UTC")))
    }

    @Test
    fun newConditionWordsAreRead() {
        val items = parse(el("r", "queued_up", category = "resting"), el("c", "queued_up", category = "cap_hit"))
        assertEquals(listOf(SendWhen.WhenFinished, SendWhen.WhenLimitResets), items.map { it.whenToSend })
    }

    @Test
    fun oldConditionWordsAreUnknown() {
        // An unknown kind skips the element.
        val items = parse(
            el("idle", "queued_up", category = "idle"), el("limit", "queued_up", category = "limit"),
            el("ok", "queued_up", category = "resting"),
        )
        assertEquals(listOf("ok"), items.map { it.id })
    }

    @Test
    fun conditionsAreSentInTheNewWords() {
        val finished = JSONObject(SendWhen.WhenFinished.toJson())
        assertEquals("resting", finished.getString("category")); assertEquals(1, finished.length())
        val limit = JSONObject(SendWhen.WhenLimitResets.toJson())
        assertEquals("cap_hit", limit.getString("category")); assertEquals(1, limit.length())
    }

    @Test
    fun wireWordsAreTheNewOnes() {
        assertEquals(
            listOf("queued_up", "due", "stalled", "delivered", "broke"),
            LaterStatus.entries.map { it.wire },
        )
        assertEquals(
            listOf(
                "needs_person", "capped", "chat_gone", "delivery_failed", "repeat_stopped",
                "unknown_delivery", "lapsed", "folder_gone",
            ),
            LaterWhy.entries.map { it.wire },
        )
        LaterStatus.entries.forEach { assertEquals(it, LaterStatus.fromWire(it.wire)) }
        LaterWhy.entries.forEach { assertEquals(it, LaterWhy.fromWire(it.wire)) }
    }

    @Test
    fun roundTripOfEveryConditionThroughToJson() {
        val whens = listOf(
            SendWhen.WhenFinished, SendWhen.WhenLimitResets, SendWhen.At(42), SendWhen.Repeat(setOf(1, 3), 9, 30),
        )
        val json = whens.mapIndexed { i, w ->
            """{"ref":"$i","chatRef":"c","content":"t","schedule":${w.toJson()},"progress":"queued_up"}"""
        }.joinToString(",", "[", "]")
        assertEquals(whens, parseWaitingItems(json).map { it.whenToSend })
    }
}
