package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireTypesTest {
    @Test fun dueFirstTime() {
        assertTrue(UsageRefresh.due(1_800_000_000_000L, 0L))
        assertTrue(UsageRefresh.due(5L, 0L))
    }

    @Test fun dueJustUnderAndExactlyAt() {
        val last = 1_800_000_000_000L
        assertFalse(UsageRefresh.due(last, last))
        assertFalse(UsageRefresh.due(last + UsageRefresh.EVERY_MS - 1, last))
        assertTrue(UsageRefresh.due(last + UsageRefresh.EVERY_MS, last))
    }

    @Test fun dueLongAfter() {
        val last = 1_800_000_000_000L
        assertTrue(UsageRefresh.due(last + 24L * 3600 * 1000, last))
    }

    @Test fun dueClockSetBack() {
        val last = 1_800_000_000_000L
        assertTrue(UsageRefresh.due(last - 1, last))
        assertTrue(UsageRefresh.due(last - UsageRefresh.EVERY_MS * 10, last))
    }

    @Test fun everyIsFiveMinutes() = assertEquals(5L * 60 * 1000, UsageRefresh.EVERY_MS)

    @Test fun sessionUsagePositionalAndTokens() {
        val u = SessionUsage("m", "M", 1L, 2L, 3, true, 10L, 20L, 30L, 40L, 500L, 0.5, false)
        assertEquals("m", u.model)
        assertEquals("M", u.modelName)
        assertEquals(1L, u.contextUsed)
        assertEquals(2L, u.contextWindow)
        assertEquals(3, u.contextPct)
        assertTrue(u.contextExact)
        assertEquals(10L, u.input)
        assertEquals(20L, u.output)
        assertEquals(30L, u.cacheRead)
        assertEquals(40L, u.cacheWrite)
        assertEquals(500L, u.agentTokens)
        assertEquals(0.5, u.costUsd!!, 0.0)
        assertFalse(u.costExact)
        assertEquals(100L, u.tokens)
        assertEquals(100L, u.copy(agentTokens = 0L).tokens)
    }

    @Test fun todoPositional() {
        val t = Todo("1", "text", "doing", TodoStatus.Active)
        assertEquals(listOf("1", "text", "doing"), listOf(t.id, t.text, t.active))
        assertEquals(TodoStatus.Active, t.status)
    }

    @Test fun rewoundDefaultOriginalStays() {
        val r = Rewound("s", "t", emptyList())
        assertNull(r.originalStays)
        val a = Attachment(path = "/a/b.txt", name = "b.txt", mime = null, size = 3L)
        val full = Rewound("s", "t", listOf(a), "kept")
        assertEquals("kept", full.originalStays)
        assertEquals(listOf(a), full.files)
    }

    @Test fun todoStatusOrder() {
        assertEquals(listOf(TodoStatus.Pending, TodoStatus.Active, TodoStatus.Done), TodoStatus.values().toList())
        assertEquals(0, TodoStatus.Pending.ordinal)
        assertEquals(2, TodoStatus.Done.ordinal)
    }
}
