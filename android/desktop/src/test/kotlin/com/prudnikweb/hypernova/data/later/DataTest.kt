package com.prudnikweb.hypernova.data.later

import org.json.JSONObject
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

val UTC = LaterTime(ZoneOffset.UTC)

/** 2025-11-dd hh:mm in UTC. 3 Nov 2025 is a Monday. */
fun nov(day: Int, hour: Int, minute: Int = 0, month: Int = 11, year: Int = 2025): Long =
    ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

val MON_10AM = nov(3, 10)

fun item(
    whenToSend: SendWhen = SendWhen.WhenFinished,
    status: LaterStatus = LaterStatus.Waiting,
    why: LaterWhy? = null,
    nextAt: Long? = null,
    lastSentAt: Long? = null,
    timesSent: Int = 0,
    failuresInARow: Int = 0,
) = WaitingItem(
    id = "i1", sessionId = "s1", text = "Run the tests again", whenToSend = whenToSend,
    status = status, why = why, createdAt = 1L, updatedAt = 2L, nextAt = nextAt,
    lastSentAt = lastSentAt, timesSent = timesSent, failuresInARow = failuresInARow,
)

class ParseTest {
    private fun el(status: String, why: String?, whenJson: String, extra: String = "") = """
        {"ref":"a-$status-$why","chatRef":"s","content":"hi","schedule":$whenJson,"progress":"$status",
         "because":${why?.let { "\"$it\"" } ?: "null"},"madeTime":10,"revisedTime":20,"dueTime":null,
         "deliveredTime":null,"timesSent":0,"failuresInARow":0$extra}
    """.trimIndent()

    @Test
    fun parsesEveryKindOfWhen() {
        val json = "[" + listOf(
            el("queued_up", null, """{"category":"resting"}"""),
            el("queued_up", null, """{"category":"cap_hit"}"""),
            el("queued_up", null, """{"category":"once","moment":1762164000000}"""),
            el("queued_up", null, """{"category":"weekly","weekPattern":[1,2,3,4,5],"clock":"09:30"}"""),
        ).joinToString(",") + "]"
        val items = parseWaitingItems(json)
        assertEquals(
            listOf(
                SendWhen.WhenFinished,
                SendWhen.WhenLimitResets,
                SendWhen.At(1762164000000),
                SendWhen.Repeat(setOf(1, 2, 3, 4, 5), 9, 30),
            ),
            items.map { it.whenToSend },
        )
    }

    @Test
    fun parsesEveryStatusAndReason() {
        val cases = listOf(
            "queued_up" to null, "due" to null, "delivered" to null,
            "stalled" to "needs_person", "stalled" to "capped", "stalled" to "lapsed",
            "stalled" to "repeat_stopped", "stalled" to "unknown_delivery",
            "broke" to "chat_gone", "broke" to "delivery_failed",
        )
        val json = cases.joinToString(",", "[", "]") { (s, w) -> el(s, w, """{"category":"resting"}""") }
        val items = parseWaitingItems(json)
        assertEquals(cases.size, items.size)
        cases.zip(items).forEach { (case, it) ->
            assertEquals(case.first, it.status.wire)
            assertEquals(case.second, it.why?.wire)
        }
    }

    @Test
    fun readsEveryField() {
        val json = """[{"ref":"x","chatRef":"s9","content":"Hello\nthere","schedule":{"category":"once","moment":5},
            "progress":"stalled","because":"repeat_stopped","madeTime":1,"revisedTime":2,"dueTime":3,
            "deliveredTime":4,"timesSent":6,"failuresInARow":3}]"""
        val it = parseWaitingItems(json).single()
        assertEquals(
            WaitingItem("x", "s9", "Hello\nthere", SendWhen.At(5), LaterStatus.Held, LaterWhy.RepeatStopped, 1, 2, 3, 4, 6, 3),
            it,
        )
    }

    @Test
    fun skipsBadElements() {
        val good = el("queued_up", null, """{"category":"resting"}""")
        val json = "[" + listOf(
            "42",
            "null",
            """{"ref":"no-when","chatRef":"s","content":"t","progress":"queued_up"}""",
            el("bogus", null, """{"category":"resting"}"""),
            el("queued_up", null, """{"category":"soon"}"""),
            el("queued_up", null, """{"category":"once"}"""),
            el("queued_up", null, """{"category":"once","moment":"tomorrow"}"""),
            el("queued_up", null, """{"category":"weekly","weekPattern":[7],"clock":"09:00"}"""),
            el("queued_up", null, """{"category":"weekly","weekPattern":[],"clock":"09:00"}"""),
            el("queued_up", null, """{"category":"weekly","weekPattern":[1],"clock":"25:00"}"""),
            el("queued_up", null, """{"category":"weekly","weekPattern":[1],"clock":"9am"}"""),
            """{"ref":5,"chatRef":"s","content":"t","schedule":{"category":"resting"},"progress":"queued_up"}""",
            good,
        ).joinToString(",") + "]"
        val items = parseWaitingItems(json)
        assertEquals(1, items.size)
        assertEquals(SendWhen.WhenFinished, items.single().whenToSend)
    }

    @Test
    fun unknownReasonIsKeptAsNull() {
        val items = parseWaitingItems("[" + el("stalled", "something_new", """{"category":"resting"}""") + "]")
        assertNull(items.single().why)
    }

    @Test
    fun emptyArrayIsEmpty() = assertEquals(emptyList(), parseWaitingItems("[]"))

    @Test
    fun nonArrayThrows() {
        assertFailsWith<IllegalArgumentException> { parseWaitingItems("""{"ref":"x"}""") }
        assertFailsWith<IllegalArgumentException> { parseWaitingItems("not json") }
        assertFailsWith<IllegalArgumentException> { parseWaitingItems("") }
    }
}

class ToJsonTest {
    private fun obj(w: SendWhen) = JSONObject(w.toJson())

    @Test
    fun idle() {
        val o = obj(SendWhen.WhenFinished)
        assertEquals("resting", o.getString("category")); assertEquals(1, o.length())
    }

    @Test
    fun limit() {
        val o = obj(SendWhen.WhenLimitResets)
        assertEquals("cap_hit", o.getString("category")); assertEquals(1, o.length())
    }

    @Test
    fun at() {
        val o = obj(SendWhen.At(1762164000000))
        assertEquals("once", o.getString("category")); assertEquals(1762164000000, o.getLong("moment"))
    }

    @Test
    fun repeat() {
        val o = obj(SendWhen.Repeat(setOf(5, 1, 3), 7, 5))
        assertEquals("weekly", o.getString("category"))
        assertEquals(listOf<Any>(1, 3, 5), o.getJSONArray("weekPattern").toList())
        assertEquals("07:05", o.getString("clock"))
    }

    @Test
    fun roundTrips() {
        listOf(SendWhen.WhenFinished, SendWhen.WhenLimitResets, SendWhen.At(9), SendWhen.Repeat(setOf(0, 6), 23, 55)).forEach { w ->
            val json = """[{"ref":"x","chatRef":"s","content":"t","schedule":${w.toJson()},"progress":"queued_up"}]"""
            assertEquals(w, parseWaitingItems(json).single().whenToSend)
        }
    }
}

class WhenLineTest {
    private fun line(i: WaitingItem, now: Long = MON_10AM) = whenLine(i, now, UTC)

    @Test
    fun waitingIdle() = assertEquals("When this finishes", line(item()))

    @Test
    fun waitingLimit() {
        assertEquals("When your limit resets", line(item(SendWhen.WhenLimitResets)))
        assertEquals("When your limit resets, about 4:00 PM", line(item(SendWhen.WhenLimitResets, nextAt = nov(3, 16))))
        assertEquals(
            "When your limit resets, about tomorrow at 4:00 PM",
            line(item(SendWhen.WhenLimitResets, nextAt = nov(4, 16))),
        )
    }

    @Test
    fun waitingAt() {
        assertEquals("Today at 9:00 PM", line(item(SendWhen.At(nov(3, 21)))))
        assertEquals("Tomorrow at 9:00 AM", line(item(SendWhen.At(nov(4, 9)))))
        assertEquals("Tue 4 Nov at 9:00 AM", line(item(SendWhen.At(nov(4, 9))), now = nov(2, 10)))
        assertEquals("Fri 7 Nov at 12:05 AM", line(item(SendWhen.At(nov(7, 0, 5)))))
        assertEquals("Today at 12:30 PM", line(item(SendWhen.At(nov(3, 12, 30)))))
        assertEquals("Thu 1 Jan 2026 at 9:00 AM", line(item(SendWhen.At(nov(1, 9, month = 1, year = 2026)))))
    }

    @Test
    fun waitingAtFollowsZone() {
        val tokyo = LaterTime.of("Asia/Tokyo")
        // 10:00 UTC Monday is 19:00 Monday in Tokyo; 16:00 UTC is 01:00 Tuesday there.
        assertEquals("Tomorrow at 1:00 AM", whenLine(item(SendWhen.At(nov(3, 16))), MON_10AM, tokyo))
    }

    @Test
    fun twentyFourHour() {
        val t = LaterTime(ZoneOffset.UTC, use24Hour = true)
        assertEquals("Today at 21:00", whenLine(item(SendWhen.At(nov(3, 21))), MON_10AM, t))
    }

    @Test
    fun waitingRepeat() {
        assertEquals("Every day at 9:00 AM", line(item(SendWhen.Repeat(EVERY_DAY, 9, 0))))
        assertEquals("Weekdays at 9:00 AM", line(item(SendWhen.Repeat(WEEKDAYS, 9, 0))))
        assertEquals("Weekends at 9:00 AM", line(item(SendWhen.Repeat(setOf(0, 6), 9, 0))))
        assertEquals("Mon and Thu at 9:00 AM", line(item(SendWhen.Repeat(setOf(4, 1), 9, 0))))
        assertEquals("Thu at 9:00 AM", line(item(SendWhen.Repeat(setOf(4), 9, 0))))
        assertEquals("Mon, Wed and Sun at 6:15 PM", line(item(SendWhen.Repeat(setOf(0, 3, 1), 18, 15))))
    }

    @Test
    fun waitingRepeatWithNext() {
        val r = SendWhen.Repeat(setOf(1, 4), 9, 0)
        assertEquals("Mon and Thu at 9:00 AM, next Mon", line(item(r, nextAt = nov(10, 9)), now = nov(5, 10)))
        assertEquals("Mon and Thu at 9:00 AM, next Thu", line(item(r, nextAt = nov(6, 9)), now = nov(4, 10)))
        assertEquals("Mon and Thu at 9:00 AM, next tomorrow", line(item(r, nextAt = nov(6, 9)), now = nov(5, 10)))
        assertEquals("Every day at 9:00 PM, next today", line(item(SendWhen.Repeat(EVERY_DAY, 21, 0), nextAt = nov(3, 21))))
        assertEquals("Mon and Thu at 9:00 AM, next Thu 13 Nov", line(item(r, nextAt = nov(13, 9))))
    }

    @Test
    fun ready() = assertEquals("Going next", line(item(status = LaterStatus.Ready)))

    @Test
    fun held() {
        fun h(why: LaterWhy, failures: Int = 0) = line(item(status = LaterStatus.Held, why = why, failuresInARow = failures))
        assertEquals("Waiting for you to answer it first", h(LaterWhy.NeedsPerson))
        assertEquals("Waiting for your limit to reset", h(LaterWhy.Limited))
        assertEquals("Missed its time. Send it or cancel it?", h(LaterWhy.Missed))
        assertEquals("Stopped after 3 failed tries", h(LaterWhy.RepeatStopped, 3))
        assertEquals("Stopped after 1 failed try", h(LaterWhy.RepeatStopped, 1))
        assertEquals("May have sent already. Check, then send or cancel.", h(LaterWhy.UnknownDelivery))
        assertEquals("On hold", line(item(status = LaterStatus.Held)))
    }

    @Test
    fun failed() {
        assertEquals("That session has ended", line(item(status = LaterStatus.Failed, why = LaterWhy.SessionGone)))
        assertEquals("Couldn't send it", line(item(status = LaterStatus.Failed, why = LaterWhy.DeliveryFailed)))
        assertEquals("Couldn't send it", line(item(status = LaterStatus.Failed)))
    }

    @Test
    fun sent() {
        fun s(at: Long) = line(item(status = LaterStatus.Sent, lastSentAt = at))
        assertEquals("Sent just now", s(MON_10AM - 20_000))
        assertEquals("Sent 1 minute ago", s(MON_10AM - 60_000))
        assertEquals("Sent 2 minutes ago", s(MON_10AM - 2 * 60_000 - 5_000))
        assertEquals("Sent 59 minutes ago", s(MON_10AM - 59 * 60_000))
        assertEquals("Sent at 9:00 AM", s(nov(3, 9)))
        assertEquals("Sent yesterday at 9:00 PM", s(nov(2, 21)))
        assertEquals("Sent Sat 1 Nov at 9:00 AM", s(nov(1, 9)))
    }

    @Test
    fun tones() {
        assertEquals(LaterTone.Muted, whenTone(item()))
        assertEquals(LaterTone.Muted, whenTone(item(SendWhen.Repeat(WEEKDAYS, 9, 0))))
        assertEquals(LaterTone.Accent, whenTone(item(status = LaterStatus.Ready)))
        LaterWhy.entries.filter { it != LaterWhy.SessionGone && it != LaterWhy.FolderGone }.forEach {
            assertEquals(LaterTone.Warning, whenTone(item(status = LaterStatus.Held, why = it)))
        }
        assertEquals(LaterTone.Danger, whenTone(item(status = LaterStatus.Failed, why = LaterWhy.SessionGone)))
        assertEquals(LaterTone.Danger, whenTone(item(status = LaterStatus.Failed, why = LaterWhy.DeliveryFailed)))
        assertEquals(LaterTone.Faint, whenTone(item(status = LaterStatus.Sent)))
    }

    @Test
    fun noDotSeparators() {
        val lines = listOf(
            line(item(SendWhen.Repeat(setOf(1, 4), 9, 0), nextAt = nov(6, 9))),
            line(item(SendWhen.WhenLimitResets, nextAt = nov(3, 16))),
        )
        lines.forEach { assertTrue('·' !in it, it) }
    }
}

class ChooserMathTest {
    @Test
    fun quickChoicesInTheMorning() {
        val q = quickChoices(MON_10AM, UTC)
        assertEquals(
            listOf(
                QuickChoice.InOneHour to nov(3, 11),
                QuickChoice.InThreeHours to nov(3, 13),
                QuickChoice.TonightAt9 to nov(3, 21),
                QuickChoice.TomorrowAt9 to nov(4, 9),
            ),
            q,
        )
    }

    @Test
    fun tonightLeftOutOnceItHasPassed() {
        val q = quickChoices(nov(3, 21, 30), UTC).map { it.first }
        assertEquals(listOf(QuickChoice.InOneHour, QuickChoice.InThreeHours, QuickChoice.TomorrowAt9), q)
        assertEquals(3, quickChoices(nov(3, 21), UTC).size)
    }

    @Test
    fun steppersWrap() {
        assertEquals(0, hourStep(23, up = true))
        assertEquals(23, hourStep(0, up = false))
        assertEquals(0, minuteStep(55, up = true))
        assertEquals(55, minuteStep(0, up = false))
        assertEquals(10, minuteStep(7, up = true))
        assertEquals(5, minuteStep(7, up = false))
    }

    @Test
    fun dayTimeRoundTrip() {
        val dt = dayTimeOf(nov(5, 14, 35), MON_10AM, UTC)
        assertEquals(DayTime(2, 14, 35), dt)
        assertEquals(nov(5, 14, 35), dt.toEpochMs(MON_10AM, UTC))
        assertEquals("Wed 5 Nov at 2:35 PM", dt.words(MON_10AM, UTC))
        assertEquals(DayTime(0, 11, 0), defaultDayTime(MON_10AM, UTC))
        assertEquals(DayTime(1, 0, 0), defaultDayTime(nov(3, 23, 10), UTC))
    }

    @Test
    fun dayRow() = assertEquals(listOf("Today", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), dayRowLabels(MON_10AM, UTC))

    @Test
    fun plurals() {
        assertEquals("Sent once so far.", LaterWords.sentSoFar(1))
        assertEquals("Sent 3 times so far.", LaterWords.sentSoFar(3))
        assertEquals("Sent 1 minute ago", LaterWords.sentMinutesAgo(1))
    }
}
