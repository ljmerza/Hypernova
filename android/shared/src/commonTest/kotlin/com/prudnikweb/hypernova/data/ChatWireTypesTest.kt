package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireTypesTest {
    @Test fun dueFirstTime() {
        assertTrue(AllowanceRefresh.time(1_800_000_000_000L, 0L))
        assertTrue(AllowanceRefresh.time(5L, 0L))
    }

    @Test fun dueJustUnderAndExactlyAt() {
        val last = 1_800_000_000_000L
        assertFalse(AllowanceRefresh.time(last, last))
        assertFalse(AllowanceRefresh.time(last + AllowanceRefresh.PERIOD_MS - 1, last))
        assertTrue(AllowanceRefresh.time(last + AllowanceRefresh.PERIOD_MS, last))
    }

    @Test fun dueLongAfter() {
        val last = 1_800_000_000_000L
        assertTrue(AllowanceRefresh.time(last + 24L * 3600 * 1000, last))
    }

    @Test fun dueClockSetBack() {
        val last = 1_800_000_000_000L
        assertTrue(AllowanceRefresh.time(last - 1, last))
        assertTrue(AllowanceRefresh.time(last - AllowanceRefresh.PERIOD_MS * 10, last))
    }

    @Test fun everyIsFiveMinutes() = assertEquals(5L * 60 * 1000, AllowanceRefresh.PERIOD_MS)

    @Test fun sessionUsagePositionalAndTokens() {
        val u = ChatSpend("m", "M", 1L, 2L, 3, true, 10L, 20L, 30L, 40L, 500L, 0.5, false)
        assertEquals("m", u.llm)
        assertEquals("M", u.modelCaption)
        assertEquals(1L, u.windowUsed)
        assertEquals(2L, u.windowSize)
        assertEquals(3, u.windowPercent)
        assertTrue(u.windowExact)
        assertEquals(10L, u.promptUnits)
        assertEquals(20L, u.replyUnits)
        assertEquals(30L, u.cacheHits)
        assertEquals(40L, u.cacheFills)
        assertEquals(500L, u.workerUnits)
        assertEquals(0.5, u.dollars!!, 0.0)
        assertFalse(u.preciseCost)
        assertEquals(100L, u.units)
        assertEquals(100L, u.copy(workerUnits = 0L).units)
    }

    @Test fun todoPositional() {
        val t = Task("1", "text", "doing", TaskStatus.Ongoing)
        assertEquals(listOf("1", "text", "doing"), listOf(t.ref, t.content, t.ongoing))
        assertEquals(TaskStatus.Ongoing, t.standing)
    }

    @Test fun rewoundDefaultOriginalStays() {
        val r = WentBack("s", "t", emptyList())
        assertNull(r.originalStays)
        val a = Enclosure(location = "/a/b.txt", name = "b.txt", mediaType = null, byteCount = 3L)
        val full = WentBack("s", "t", listOf(a), "kept")
        assertEquals("kept", full.originalStays)
        assertEquals(listOf(a), full.documents)
    }

    @Test fun todoStatusOrder() {
        assertEquals(listOf(TaskStatus.Awaiting, TaskStatus.Ongoing, TaskStatus.Finished), TaskStatus.values().toList())
        assertEquals(0, TaskStatus.Awaiting.ordinal)
        assertEquals(2, TaskStatus.Finished.ordinal)
    }
}
