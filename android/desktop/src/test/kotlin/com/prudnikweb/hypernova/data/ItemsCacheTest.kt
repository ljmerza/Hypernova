package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.NOW
import com.prudnikweb.hypernova.data.ItemsFixtures.approval
import com.prudnikweb.hypernova.data.ItemsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ItemsFixtures.assistant
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.notice
import com.prudnikweb.hypernova.data.ItemsFixtures.thinking
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import com.prudnikweb.hypernova.data.ItemsFixtures.user
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class ItemsCacheTest {
    @Test fun sameObjectSameRow() {
        val cache = Items.Cache()
        val events = listOf(user("u"), assistant("a"), tool("t", "Read", path = "/p/x"), WEvent.Result("r", 0, true, 1, null, null, null), notice("n"))
        val first = build(events, cache = cache)
        val second = build(events, cache = cache)
        for (i in first.indices) assertSame(first[i], second[i])
        assertEquals(build(events), second)
    }

    @Test fun equalButDifferentObjectGivesNewRow() {
        val cache = Items.Cache()
        val first = build(listOf(assistant("a", "x")), cache = cache)
        val second = build(listOf(assistant("a", "x")), cache = cache)
        assertEquals(first, second)
        assertNotSame(first[0], second[0])
    }

    @Test fun streamingReplyUpdates() {
        val cache = Items.Cache()
        build(listOf(assistant("a", "par", streaming = true)), cache = cache)
        val rows = build(listOf(assistant("a", "partial", streaming = true)), cache = cache)
        assertEquals(Item.Assistant("a", "partial", true, emptyList()), rows.single())
    }

    @Test fun noRowRemembered() {
        val cache = Items.Cache()
        val blank = assistant("a", " ")
        assertEquals(emptyList(), build(listOf(blank), cache = cache))
        assertEquals(emptyList(), build(listOf(blank), cache = cache))
    }

    @Test fun clearedOnCwdChange() {
        val cache = Items.Cache()
        val ev = tool("t", "Read", path = "/p/app/a.kt")
        val first = build(listOf(ev), cache = cache, cwd = "/p/app")
        assertEquals("a.kt", (first[0] as Item.Tool).target)
        val second = build(listOf(ev), cache = cache, cwd = "/p")
        assertEquals("app/a.kt", (second[0] as Item.Tool).target)
        val third = build(listOf(ev), cache = cache, cwd = "/p")
        assertSame(second[0], third[0])
    }

    @Test fun clearedOnActiveChange() {
        val cache = Items.Cache()
        val ev = tool("t", "Read", status = "in_flight")
        val first = build(listOf(ev), cache = cache)
        assertEquals(true, (first[0] as Item.Tool).running)
        val second = build(listOf(ev), cache = cache, active = false)
        assertEquals(false, (second[0] as Item.Tool).running)
        val back = build(listOf(ev), cache = cache, active = true)
        assertEquals(true, (back[0] as Item.Tool).running)
    }

    @Test fun newCacheCountsAsNullCwdAndActive() {
        val cache = Items.Cache()
        val ev = user("u")
        val first = build(listOf(ev), cache = cache)
        assertSame(first[0], build(listOf(ev), cache = cache)[0])
        val other = Items.Cache()
        val a = build(listOf(ev), cache = other, cwd = "/x")
        assertSame(a[0], build(listOf(ev), cache = other, cwd = "/x")[0])
    }

    @Test fun runningCommandClockMoves() {
        val cache = Items.Cache()
        val ev = tool("b", "Bash", status = "in_flight", ts = NOW - 100)
        assertEquals(100L, (build(listOf(ev), cache = cache)[0] as Item.Terminal).elapsedMs)
        assertEquals(600L, (build(listOf(ev), cache = cache, now = NOW + 500)[0] as Item.Terminal).elapsedMs)
    }

    @Test fun thinkingStillRightWhenReused() {
        val cache = Items.Cache()
        val u = user("u", ts = 0)
        val t = thinking("t", ts = 2_000)
        val first = build(listOf(u, t), cache = cache)
        assertEquals(Item.Thinking("t", 10, ongoing = true, tookMs = 2_000), first[1])
        val a = assistant("a")
        val second = build(listOf(u, t, a), cache = cache)
        assertEquals(Item.Thinking("t", 10, ongoing = false, tookMs = 2_000), second[1])
        val third = build(listOf(t, a), cache = cache)
        assertEquals(Item.Thinking("t", 10, ongoing = false, tookMs = null), third[0])
        val fourth = build(listOf(u, t), cache = cache)
        assertEquals(first[1], fourth[1])
    }

    @Test fun userOutputStillRightWhenReused() {
        val cache = Items.Cache()
        val u = user("u", text = "/cost")
        val n1 = notice("n1", "one", command = "u")
        val n2 = notice("n2", "two", "alert", command = "u")
        val first = build(listOf(u, n1), cache = cache)
        assertEquals(listOf(CommandOutput("n1", "one", Tone.Info)), (first[0] as Item.User).output)
        val second = build(listOf(u, n1, n2), cache = cache)
        assertEquals(listOf(CommandOutput("n1", "one", Tone.Info), CommandOutput("n2", "two", Tone.Warn)), (second[0] as Item.User).output)
        assertEquals(1, second.size)
        // without its user event, the notice is its own row again
        val third = build(listOf(n1), cache = cache)
        assertEquals(Item.Notice("n1", "one", Tone.Info, command = "u"), third.single())
        val fourth = build(listOf(u), cache = cache)
        assertEquals(emptyList(), (fourth[0] as Item.User).output)
    }

    @Test fun approvalsNeverCached() {
        val cache = Items.Cache()
        val ev = approvalEvent("e", "p")
        val approvals = mapOf("p" to approval("p"))
        val first = build(listOf(ev), approvals = approvals, cache = cache)
        assertEquals(null, (first[0] as Item.Approval).resolved)
        val second = build(listOf(ev), approvals = approvals, answered = mapOf("p" to Resolution.Allowed), cache = cache)
        assertEquals(Resolution.Allowed, (second[0] as Item.Approval).resolved)
    }

    @Test fun sizeBound() {
        val cache = Items.Cache()
        val many = (0 until 200).map { assistant("a$it", "text $it") }
        val firstRows = build(many, cache = cache)
        val few = many.take(3)
        val fewRows = build(few, cache = cache)
        for (i in 0 until 3) assertSame(firstRows[i], fewRows[i])
        assertEquals(build(few), fewRows)
        // the dropped ids are gone: the very same event objects get fresh rows
        val again = build(many, cache = cache)
        assertEquals(firstRows, again)
        for (i in 0 until 3) assertSame(firstRows[i], again[i])
        for (i in 3 until 200) assertNotSame(firstRows[i], again[i])
    }

    @Test fun boundNotHitKeepsEntries() {
        val cache = Items.Cache()
        val many = (0 until 60).map { assistant("a$it") }
        val firstRows = build(many, cache = cache)
        build(many.take(1), cache = cache)
        val again = build(many, cache = cache)
        for (i in many.indices) assertSame(firstRows[i], again[i])
    }
}
