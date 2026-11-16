package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FIVE_H = 18_000_000L
private const val WEEK = 604_800_000L

private fun usage(five: Window? = null, week: Window? = null, limited: Boolean = false, observedAt: Long? = 500L) =
    CodexUsage(fiveHour = five, sevenDay = week, limited = limited, observedAt = observedAt)

private fun codex(u: CodexUsage?, signedIn: Boolean? = null) = CodexState(
    available = true, enabled = true, connected = true,
    account = signedIn?.let { CodexAccount(signedIn = it, type = null, planType = null) }, usage = u,
)

class BoardLeadCodexUsageTest {
    private val f = Window(pct = 40.0, resetsAt = 1_000L)
    private val w = Window(pct = 70.0, resetsAt = 9_000L)
    private val eps = 1e-6f

    @Test fun leadingWindowAndLength() {
        assertNull(AgentLead.codexWindow(null))
        assertNull(AgentLead.codexWindow(usage()))
        assertSame(f, AgentLead.codexWindow(usage(five = f, week = w)))
        assertSame(f, AgentLead.codexWindow(usage(five = f)))
        assertSame(w, AgentLead.codexWindow(usage(week = w)))
        assertEquals(WEEK, AgentLead.codexWindowMs(null))
        assertEquals(WEEK, AgentLead.codexWindowMs(usage()))
        assertEquals(FIVE_H, AgentLead.codexWindowMs(usage(five = f, week = w)))
        assertEquals(FIVE_H, AgentLead.codexWindowMs(usage(five = f)))
        assertEquals(WEEK, AgentLead.codexWindowMs(usage(week = w)))
    }

    @Test fun limitedWindowRows() {
        val full5 = Window(pct = 100.0, resetsAt = 1L)
        val full7 = Window(pct = 120.0, resetsAt = 2L)
        assertNull(AgentLead.codexLimitedWindow(null))
        assertNull(AgentLead.codexLimitedWindow(usage(five = f, week = w)))
        assertNull(AgentLead.codexLimitedWindow(usage(limited = true)))
        assertSame(full7, AgentLead.codexLimitedWindow(usage(five = f, week = full7)))
        assertSame(full5, AgentLead.codexLimitedWindow(usage(five = full5, week = w)))
        assertSame(full7, AgentLead.codexLimitedWindow(usage(five = full5, week = full7)))
        assertSame(f, AgentLead.codexLimitedWindow(usage(five = f, week = w, limited = true)))
        assertSame(w, AgentLead.codexLimitedWindow(usage(week = w, limited = true)))
        assertSame(full7, AgentLead.codexLimitedWindow(usage(five = f, week = full7, limited = true)))
    }

    @Test fun usedClampsAndFollowsTheLimit() {
        assertNull(AgentLead.codexUsed(null))
        assertNull(AgentLead.codexUsed(usage(limited = true)))
        assertEquals(0.4f, AgentLead.codexUsed(usage(five = f, week = w))!!, eps)
        assertEquals(0.7f, AgentLead.codexUsed(usage(week = w))!!, eps)
        assertEquals(1f, AgentLead.codexUsed(usage(five = Window(pct = 250.0, resetsAt = 0)))!!, eps)
        assertEquals(0f, AgentLead.codexUsed(usage(five = Window(pct = -10.0, resetsAt = 0)))!!, eps)
        // limited, the limit on the leading slot
        assertEquals(1f, AgentLead.codexUsed(usage(five = f, week = w, limited = true))!!, eps)
        assertEquals(1f, AgentLead.codexUsed(usage(week = w, limited = true))!!, eps)
        // limited, but the limit is the week while the five-hour window leads
        assertEquals(0.4f, AgentLead.codexUsed(usage(five = f, week = Window(pct = 100.0, resetsAt = 0), limited = true))!!, eps)
    }

    @Test fun equalWindowsGoBySlot() {
        val same = Window(pct = 100.0, resetsAt = 77L)
        val u = usage(five = same, week = same)
        assertSame(same, AgentLead.codexLimitedWindow(u))
        val s = AgentLead.codexSunUsage(codex(u), now = 0)
        // week full wins, so the five-hour meter is not marked limited
        assertEquals(500L, s.weekLimitedAt)
        assertNull(s.limitedAt)
        assertEquals(1f, s.sevenDay, eps)
        assertEquals(1f, s.fiveHour, eps)

        val half = Window(pct = 50.0, resetsAt = 5L)
        val lim = usage(five = half, week = half, limited = true)
        // the leading slot is the five-hour one, limited lands there and not on the week
        assertEquals(1f, AgentLead.codexUsed(lim)!!, eps)
        val sl = AgentLead.codexSunUsage(codex(lim), now = 0)
        assertEquals(500L, sl.limitedAt)
        assertNull(sl.weekLimitedAt)
        assertEquals(1f, sl.fiveHour, eps)
        assertEquals(0.5f, sl.sevenDay, eps)
    }

    @Test fun sunNoUsage() {
        val s = AgentLead.codexSunUsage(codex(null), now = 1_000)
        assertEquals(Usage(fiveHour = 0f, sevenDay = 0f, fiveHourResetAt = 1_000 + FIVE_H, sevenDayResetAt = 1_000 + WEEK, known = false, stale = false), s)
        val n = AgentLead.codexSunUsage(null, now = 0)
        assertFalse(n.known)
        assertFalse(n.stale)
        assertEquals(FIVE_H, n.fiveHourResetAt)
        assertEquals(WEEK, n.sevenDayResetAt)
    }

    @Test fun sunNoWindows() {
        val s = AgentLead.codexSunUsage(codex(usage(limited = true), signedIn = true), now = 10)
        assertEquals(Usage(fiveHour = 0f, sevenDay = 0f, fiveHourResetAt = 10 + FIVE_H, sevenDayResetAt = 10 + WEEK, known = false, stale = false), s)
        assertTrue(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertNull(s.limitedAt)
    }

    @Test fun sunSignedOut() {
        assertTrue(AgentLead.codexSunUsage(codex(null, signedIn = false), now = 0).stale)
        val withNumbers = AgentLead.codexSunUsage(codex(usage(five = f, week = w), signedIn = false), now = 0)
        assertTrue(withNumbers.stale)
        assertTrue(withNumbers.known)
        assertFalse(AgentLead.codexSunUsage(codex(usage(five = f, week = w), signedIn = true), now = 0).stale)
        assertFalse(AgentLead.codexSunUsage(codex(usage(five = f, week = w), signedIn = null), now = 0).stale)
    }

    @Test fun sunPlainNumbers() {
        val s = AgentLead.codexSunUsage(codex(usage(five = f, week = w)), now = 0)
        assertEquals(
            Usage(
                fiveHour = 0.4f, sevenDay = 0.7f, fiveHourResetAt = 1_000L, sevenDayResetAt = 9_000L, limitedAt = null,
                weekLimitedAt = null, known = true, stale = false, fiveHourReported = true, weekReported = true,
            ),
            s,
        )
        assertNull(s.rate)
        assertTrue(s.models.isEmpty())
    }

    @Test fun sunFiveHourLimit() {
        val s = AgentLead.codexSunUsage(codex(usage(five = Window(pct = 100.0, resetsAt = 3L), week = w)), now = 0)
        assertEquals(1f, s.fiveHour, eps)
        assertEquals(0.7f, s.sevenDay, eps)
        assertEquals(500L, s.limitedAt)
        assertNull(s.weekLimitedAt)
        assertEquals(3L, s.fiveHourResetAt)
        assertEquals(9_000L, s.sevenDayResetAt)
    }

    @Test fun sunWeekLimit() {
        val s = AgentLead.codexSunUsage(codex(usage(five = f, week = Window(pct = 101.0, resetsAt = 8L))), now = 0)
        assertEquals(0.4f, s.fiveHour, eps)
        assertEquals(1f, s.sevenDay, eps)
        assertNull(s.limitedAt)
        assertEquals(500L, s.weekLimitedAt)
        assertEquals(1_000L, s.fiveHourResetAt)
        assertEquals(8L, s.sevenDayResetAt)
    }

    @Test fun sunLimitedWithNeitherAtHundred() {
        val s = AgentLead.codexSunUsage(codex(usage(five = f, week = w, limited = true)), now = 0)
        assertEquals(1f, s.fiveHour, eps)
        assertEquals(0.7f, s.sevenDay, eps)
        assertEquals(500L, s.limitedAt)
        assertNull(s.weekLimitedAt)
    }

    @Test fun sunLimitedWithOnlyAWeek() {
        val s = AgentLead.codexSunUsage(codex(usage(week = w, limited = true)), now = 0)
        assertEquals(1f, s.fiveHour, eps)
        assertEquals(1f, s.sevenDay, eps)
        assertNull(s.limitedAt)
        assertEquals(500L, s.weekLimitedAt)
        assertFalse(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertEquals(9_000L, s.fiveHourResetAt)
        assertEquals(9_000L, s.sevenDayResetAt)
    }

    @Test fun sunWeekOnlyPlan() {
        val s = AgentLead.codexSunUsage(codex(usage(week = w)), now = 0)
        assertEquals(0.7f, s.fiveHour, eps)
        assertEquals(0.7f, s.sevenDay, eps)
        assertEquals(9_000L, s.fiveHourResetAt)
        assertEquals(9_000L, s.sevenDayResetAt)
        assertNull(s.limitedAt)
        assertNull(s.weekLimitedAt)
        assertFalse(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertTrue(s.known)
    }

    @Test fun sunFiveOnlyPlan() {
        val s = AgentLead.codexSunUsage(codex(usage(five = f)), now = 0)
        assertEquals(0.4f, s.fiveHour, eps)
        assertEquals(0.4f, s.sevenDay, eps)
        assertEquals(1_000L, s.fiveHourResetAt)
        assertEquals(1_000L, s.sevenDayResetAt)
        assertTrue(s.fiveHourReported)
        assertFalse(s.weekReported)
    }

    @Test fun sunMissingObservedAtStampsOne() {
        val five = AgentLead.codexSunUsage(codex(usage(five = f, week = w, limited = true, observedAt = null)), now = 99)
        assertEquals(1L, five.limitedAt)
        val week = AgentLead.codexSunUsage(codex(usage(five = f, week = Window(pct = 100.0, resetsAt = 0), observedAt = null)), now = 99)
        assertEquals(1L, week.weekLimitedAt)
    }

    @Test fun sunSharesClamped() {
        val s = AgentLead.codexSunUsage(codex(usage(five = Window(pct = -5.0, resetsAt = 0), week = Window(pct = 99.9, resetsAt = 0))), now = 0)
        assertEquals(0f, s.fiveHour, eps)
        assertEquals(0.999f, s.sevenDay, eps)
        val hi = AgentLead.codexSunUsage(codex(usage(week = Window(pct = -1.0, resetsAt = 0), five = Window(pct = 99.0, resetsAt = 0))), now = 0)
        assertEquals(0.99f, hi.fiveHour, eps)
        assertEquals(0f, hi.sevenDay, eps)
    }
}
