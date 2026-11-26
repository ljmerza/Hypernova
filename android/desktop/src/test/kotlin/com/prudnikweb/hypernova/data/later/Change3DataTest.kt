package com.prudnikweb.hypernova.data.later

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The renamed protocol: new keys and words are read and written; old ones no longer have their old effect. */
class Change3RenameTest {
    // A made-up list answer in the new names (the host hands its `scheduled` array to the parser).
    private val listAnswer = """
        {
          "scheduled": [
            {
              "ref": "e1",
              "chatRef": "chat-9",
              "startChat": null,
              "lastChatRef": null,
              "content": "Tidy the changelog.",
              "schedule": { "category": "once", "moment": 1762200000000 },
              "progress": "queued_up",
              "because": null,
              "madeTime": 11,
              "revisedTime": 12,
              "dueTime": 1762200000000,
              "deliveredTime": null,
              "timesSent": 0,
              "failuresInARow": 0,
              "documents": [ { "location": "/tmp/a.png", "handle": "a.png", "mediaType": "image/png", "byteCount": 3 } ]
            },
            {
              "ref": "e2",
              "chatRef": null,
              "startChat": { "directory": "/srv/site", "engine": "codex", "askMode": "plan", "heading": "Nightly" },
              "lastChatRef": "chat-4",
              "content": "Check the build.",
              "schedule": { "category": "weekly", "weekPattern": [6, 0], "clock": "7:05" },
              "progress": "due",
              "because": null,
              "madeTime": 21,
              "revisedTime": 22,
              "dueTime": 23,
              "deliveredTime": 24,
              "timesSent": 5,
              "failuresInARow": 1,
              "documents": []
            },
            {
              "ref": "e3",
              "chatRef": "chat-9",
              "startChat": null,
              "lastChatRef": null,
              "content": "Try again later.",
              "schedule": { "category":"cap_hit" },
              "progress":"stalled",
              "because":"capped",
              "madeTime": 31,
              "revisedTime": 32,
              "dueTime": null,
              "deliveredTime": null,
              "timesSent": 0,
              "failuresInARow": 0,
              "documents": []
            },
            {
              "ref": "e4",
              "chatRef": "chat-9",
              "content": "Once it's done.",
              "schedule": { "category":"resting" },
              "progress":"broke",
              "because":"chat_gone"
            },
            {
              "ref": "e5",
              "chatRef": "chat-9",
              "content": "Done.",
              "schedule": { "category":"resting" },
              "progress":"delivered"
            }
          ],
          "onHold": false
        }
    """.trimIndent()

    private val expected = listOf(
        WaitingItem("e1", "chat-9", "Tidy the changelog.", SendWhen.At(1762200000000), LaterStatus.Waiting, null, 11, 12, 1762200000000, null, 0, 0),
        WaitingItem(
            "e2", null, "Check the build.", SendWhen.Repeat(setOf(0, 6), 7, 5), LaterStatus.Ready, null, 21, 22, 23, 24, 5, 1,
            newSession = NewSession("/srv/site", LaterAgent.Codex, "plan", "Nightly"), lastSessionId = "chat-4",
        ),
        WaitingItem("e3", "chat-9", "Try again later.", SendWhen.WhenLimitResets, LaterStatus.Held, LaterWhy.Limited, 31, 32),
        WaitingItem("e4", "chat-9", "Once it's done.", SendWhen.WhenFinished, LaterStatus.Failed, LaterWhy.SessionGone),
        WaitingItem("e5", "chat-9", "Done.", SendWhen.WhenFinished, LaterStatus.Sent),
    )

    @Test
    fun readsAListAnswerInTheNewNames() {
        val array = JSONObject(listAnswer).getJSONArray("scheduled").toString()
        assertEquals(expected, parseWaitingItems(array))
    }

    @Test
    fun readsALiveMessageInTheNewNames() {
        val message = JSONObject(listAnswer).put("topic", "later.changed")
        message.remove("onHold")
        assertEquals("later.changed", message.getString("topic"))
        assertEquals(expected, parseWaitingItems(message.getJSONArray("scheduled").toString()))
    }

    @Test
    fun readsASingleAnswerInTheNewNames() {
        val one = JSONObject(listAnswer).getJSONArray("scheduled").getJSONObject(1)
        val answer = JSONObject().put("planned", one)
        assertEquals(listOf(expected[1]), parseWaitingItems("[" + answer.getJSONObject("planned") + "]"))
    }

    @Test
    fun whatIsShownIsTheSame() {
        val items = parseWaitingItems(JSONObject(listAnswer).getJSONArray("scheduled").toString())
        val now = nov(3, 10)
        assertEquals(expected.map { whenLine(it, now, UTC) }, items.map { whenLine(it, now, UTC) })
        assertEquals("Going next", whenLine(items[1], now, UTC))
        assertEquals(expected.map { whenTone(it) }, items.map { whenTone(it) })
    }

    private fun el(progress: String, schedule: String) =
        """{"ref":"r-$progress-${schedule.length}","chatRef":"c","content":"t","schedule":$schedule,"progress":"$progress"}"""

    @Test
    fun oldStatusWordsAreUnknown() {
        // An unknown status word skips the element, as "bogus" always did.
        val json = listOf(
            el("waiting", """{"category":"resting"}"""),
            el("ready", """{"category":"resting"}"""),
            el("bogus", """{"category":"resting"}"""),
            el("queued_up", """{"category":"resting"}"""),
            el("due", """{"category":"resting"}"""),
        ).joinToString(",", "[", "]")
        assertEquals(listOf(LaterStatus.Waiting, LaterStatus.Ready), parseWaitingItems(json).map { it.status })
    }

    @Test
    fun oldWhenWordsAreUnknown() {
        val json = listOf(
            el("queued_up", """{"category":"at","moment":5}"""),
            el("queued_up", """{"category":"repeat","weekPattern":[1],"clock":"09:00"}"""),
            el("queued_up", """{"category":"soon"}"""),
            el("queued_up", """{"category":"once","moment":5}"""),
            el("queued_up", """{"category":"weekly","weekPattern":[1],"clock":"09:00"}"""),
        ).joinToString(",", "[", "]")
        assertEquals(
            listOf(SendWhen.At(5), SendWhen.Repeat(setOf(1), 9, 0)),
            parseWaitingItems(json).map { it.whenToSend },
        )
    }

    @Test
    fun oldKeysAreNotRead() {
        val old = """[
            {"id":"a","sessionId":"s","text":"t","when":{"kind":"resting"},"status":"queued_up"},
            {"ref":"b","chatRef":"s","content":"t","schedule":{"kind":"resting"},"progress":"queued_up"},
            {"ref":"c","chatRef":"s","content":"t","schedule":{"category":"once","at":5},"progress":"queued_up"},
            {"ref":"d","chatRef":"s","content":"t","schedule":{"category":"weekly","days":[1],"time":"09:00"},"progress":"queued_up"},
            {"ref":"e","content":"t","schedule":{"category":"resting"},"progress":"queued_up","newSession":{"directory":"/x","engine":"claude"}},
            {"ref":"f","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"folder":"/x","engine":"claude"}},
            {"ref":"g","content":"t","schedule":{"category":"resting"},"progress":"queued_up","startChat":{"directory":"/x","agent":"claude"}},
            {"ref":"ok","chatRef":"s","content":"t","schedule":{"category":"resting"},"progress":"queued_up"}]"""
        assertEquals(listOf("ok"), parseWaitingItems(old).map { it.id })
    }

    @Test
    fun oldOptionalKeysAreIgnored() {
        val json = """[{"ref":"x","chatRef":"s","content":"t","schedule":{"category":"resting"},"progress":"stalled",
            "why":"capped","createdAt":1,"updatedAt":2,"nextAt":3,"lastSentAt":4,"lastSessionId":"s2",
            "startChat":{"directory":"/x","engine":"claude","permissionMode":"plan","title":"T"}}]"""
        val it = parseWaitingItems(json).single()
        assertNull(it.why)
        assertEquals(0L, it.createdAt); assertEquals(0L, it.updatedAt)
        assertNull(it.nextAt); assertNull(it.lastSentAt); assertNull(it.lastSessionId)
        assertEquals(NewSession("/x", LaterAgent.Claude, null, null), it.newSession)
    }

    @Test
    fun wireWordsAreTheNewOnes() {
        assertEquals(
            listOf("queued_up", "due", "stalled", "delivered", "broke"),
            LaterStatus.entries.map { it.wire },
        )
        assertNull(LaterStatus.fromWire("waiting"))
        assertNull(LaterStatus.fromWire("ready"))
        assertEquals(LaterAgent.Claude, LaterAgent.fromWire("claude"))
        assertEquals(LaterAgent.Codex, LaterAgent.fromWire("codex"))
    }

    @Test
    fun toJsonWritesTheNewNames() {
        val once = JSONObject(SendWhen.At(77).toJson())
        assertEquals(setOf("category", "moment"), once.keySet())
        assertEquals("once", once.getString("category"))
        val weekly = JSONObject(SendWhen.Repeat(setOf(2), 21, 0).toJson())
        assertEquals(setOf("category", "weekPattern", "clock"), weekly.keySet())
        assertEquals("weekly", weekly.getString("category"))
        assertEquals("21:00", weekly.getString("clock"))
        assertEquals("resting", JSONObject(SendWhen.WhenFinished.toJson()).getString("category"))
        assertEquals("cap_hit", JSONObject(SendWhen.WhenLimitResets.toJson()).getString("category"))
        listOf("kind", "at", "days", "time").forEach { k ->
            assertFalse(once.has(k)); assertFalse(weekly.has(k))
        }
        assertTrue(weekly.getJSONArray("weekPattern").toList() == listOf<Any>(2))
    }
}
