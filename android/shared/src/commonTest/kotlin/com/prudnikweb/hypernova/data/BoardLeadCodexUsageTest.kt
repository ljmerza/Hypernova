package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FIVE_H = 18_000_000L
private const val WEEK = 604_800_000L

private fun usage(five: Bucket? = null, week: Bucket? = null, limited: Boolean = false, observedAt: Long? = 500L) =
    CodexAllowance(shortWindow = five, weeklyWindow = week, capped = limited, seenTime = observedAt)

private fun codex(u: CodexAllowance?, signedIn: Boolean? = null) = CodexFacts(
    present = true, isOn = true, linked = true,
    identity = signedIn?.let { CodexIdentity(loggedIn = it, variety = null, tier = null) }, allowance = u,
)

class BoardLeadCodexUsageTest {
    private val f = Bucket(percentUsed = 40.0, refillTime = 1_000L)
    private val w = Bucket(percentUsed = 70.0, refillTime = 9_000L)
    private val eps = 1e-6f

    @Test fun leadingWindowAndLength() {
        assertNull(EngineLead.codexBucket(null))
        assertNull(EngineLead.codexBucket(usage()))
        assertSame(f, EngineLead.codexBucket(usage(five = f, week = w)))
        assertSame(f, EngineLead.codexBucket(usage(five = f)))
        assertSame(w, EngineLead.codexBucket(usage(week = w)))
        assertEquals(WEEK, EngineLead.codexBucketMs(null))
        assertEquals(WEEK, EngineLead.codexBucketMs(usage()))
        assertEquals(FIVE_H, EngineLead.codexBucketMs(usage(five = f, week = w)))
        assertEquals(FIVE_H, EngineLead.codexBucketMs(usage(five = f)))
        assertEquals(WEEK, EngineLead.codexBucketMs(usage(week = w)))
    }

    @Test fun limitedWindowRows() {
        val full5 = Bucket(percentUsed = 100.0, refillTime = 1L)
        val full7 = Bucket(percentUsed = 120.0, refillTime = 2L)
        assertNull(EngineLead.codexCappedBucket(null))
        assertNull(EngineLead.codexCappedBucket(usage(five = f, week = w)))
        assertNull(EngineLead.codexCappedBucket(usage(limited = true)))
        assertSame(full7, EngineLead.codexCappedBucket(usage(five = f, week = full7)))
        assertSame(full5, EngineLead.codexCappedBucket(usage(five = full5, week = w)))
        assertSame(full7, EngineLead.codexCappedBucket(usage(five = full5, week = full7)))
        assertSame(f, EngineLead.codexCappedBucket(usage(five = f, week = w, limited = true)))
        assertSame(w, EngineLead.codexCappedBucket(usage(week = w, limited = true)))
        assertSame(full7, EngineLead.codexCappedBucket(usage(five = f, week = full7, limited = true)))
    }

    @Test fun usedClampsAndFollowsTheLimit() {
        assertNull(EngineLead.codexSpent(null))
        assertNull(EngineLead.codexSpent(usage(limited = true)))
        assertEquals(0.4f, EngineLead.codexSpent(usage(five = f, week = w))!!, eps)
        assertEquals(0.7f, EngineLead.codexSpent(usage(week = w))!!, eps)
        assertEquals(1f, EngineLead.codexSpent(usage(five = Bucket(percentUsed = 250.0, refillTime = 0)))!!, eps)
        assertEquals(0f, EngineLead.codexSpent(usage(five = Bucket(percentUsed = -10.0, refillTime = 0)))!!, eps)
        // limited, the limit on the leading slot
        assertEquals(1f, EngineLead.codexSpent(usage(five = f, week = w, limited = true))!!, eps)
        assertEquals(1f, EngineLead.codexSpent(usage(week = w, limited = true))!!, eps)
        // limited, but the limit is the week while the five-hour window leads
        assertEquals(0.4f, EngineLead.codexSpent(usage(five = f, week = Bucket(percentUsed = 100.0, refillTime = 0), limited = true))!!, eps)
    }

    @Test fun equalWindowsGoBySlot() {
        val same = Bucket(percentUsed = 100.0, refillTime = 77L)
        val u = usage(five = same, week = same)
        assertSame(same, EngineLead.codexCappedBucket(u))
        val s = EngineLead.codexSunAllowance(codex(u), now = 0)
        // week full wins, so the five-hour meter is not marked limited
        assertEquals(500L, s.weekCappedAt)
        assertNull(s.cappedAt)
        assertEquals(1f, s.weeklyWindow, eps)
        assertEquals(1f, s.shortWindow, eps)

        val half = Bucket(percentUsed = 50.0, refillTime = 5L)
        val lim = usage(five = half, week = half, limited = true)
        // the leading slot is the five-hour one, limited lands there and not on the week
        assertEquals(1f, EngineLead.codexSpent(lim)!!, eps)
        val sl = EngineLead.codexSunAllowance(codex(lim), now = 0)
        assertEquals(500L, sl.cappedAt)
        assertNull(sl.weekCappedAt)
        assertEquals(1f, sl.shortWindow, eps)
        assertEquals(0.5f, sl.weeklyWindow, eps)
    }

    @Test fun sunNoUsage() {
        val s = EngineLead.codexSunAllowance(codex(null), now = 1_000)
        assertEquals(Allowance(shortWindow = 0f, weeklyWindow = 0f, shortRefillTime = 1_000 + FIVE_H, weeklyRefillTime = 1_000 + WEEK, heard = false, old = false), s)
        val n = EngineLead.codexSunAllowance(null, now = 0)
        assertFalse(n.heard)
        assertFalse(n.old)
        assertEquals(FIVE_H, n.shortRefillTime)
        assertEquals(WEEK, n.weeklyRefillTime)
    }

    @Test fun sunNoWindows() {
        val s = EngineLead.codexSunAllowance(codex(usage(limited = true), signedIn = true), now = 10)
        assertEquals(Allowance(shortWindow = 0f, weeklyWindow = 0f, shortRefillTime = 10 + FIVE_H, weeklyRefillTime = 10 + WEEK, heard = false, old = false), s)
        assertTrue(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertNull(s.cappedAt)
    }

    @Test fun sunSignedOut() {
        assertTrue(EngineLead.codexSunAllowance(codex(null, signedIn = false), now = 0).old)
        val withNumbers = EngineLead.codexSunAllowance(codex(usage(five = f, week = w), signedIn = false), now = 0)
        assertTrue(withNumbers.old)
        assertTrue(withNumbers.heard)
        assertFalse(EngineLead.codexSunAllowance(codex(usage(five = f, week = w), signedIn = true), now = 0).old)
        assertFalse(EngineLead.codexSunAllowance(codex(usage(five = f, week = w), signedIn = null), now = 0).old)
    }

    @Test fun sunPlainNumbers() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = f, week = w)), now = 0)
        assertEquals(
            Allowance(
                shortWindow = 0.4f, weeklyWindow = 0.7f, shortRefillTime = 1_000L, weeklyRefillTime = 9_000L, cappedAt = null,
                weekCappedAt = null, heard = true, old = false, fiveHourReported = true, weekReported = true,
            ),
            s,
        )
        assertNull(s.pace)
        assertTrue(s.perLlm.isEmpty())
    }

    @Test fun sunFiveHourLimit() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = Bucket(percentUsed = 100.0, refillTime = 3L), week = w)), now = 0)
        assertEquals(1f, s.shortWindow, eps)
        assertEquals(0.7f, s.weeklyWindow, eps)
        assertEquals(500L, s.cappedAt)
        assertNull(s.weekCappedAt)
        assertEquals(3L, s.shortRefillTime)
        assertEquals(9_000L, s.weeklyRefillTime)
    }

    @Test fun sunWeekLimit() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = f, week = Bucket(percentUsed = 101.0, refillTime = 8L))), now = 0)
        assertEquals(0.4f, s.shortWindow, eps)
        assertEquals(1f, s.weeklyWindow, eps)
        assertNull(s.cappedAt)
        assertEquals(500L, s.weekCappedAt)
        assertEquals(1_000L, s.shortRefillTime)
        assertEquals(8L, s.weeklyRefillTime)
    }

    @Test fun sunLimitedWithNeitherAtHundred() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = f, week = w, limited = true)), now = 0)
        assertEquals(1f, s.shortWindow, eps)
        assertEquals(0.7f, s.weeklyWindow, eps)
        assertEquals(500L, s.cappedAt)
        assertNull(s.weekCappedAt)
    }

    @Test fun sunLimitedWithOnlyAWeek() {
        val s = EngineLead.codexSunAllowance(codex(usage(week = w, limited = true)), now = 0)
        assertEquals(1f, s.shortWindow, eps)
        assertEquals(1f, s.weeklyWindow, eps)
        assertNull(s.cappedAt)
        assertEquals(500L, s.weekCappedAt)
        assertFalse(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertEquals(9_000L, s.shortRefillTime)
        assertEquals(9_000L, s.weeklyRefillTime)
    }

    @Test fun sunWeekOnlyPlan() {
        val s = EngineLead.codexSunAllowance(codex(usage(week = w)), now = 0)
        assertEquals(0.7f, s.shortWindow, eps)
        assertEquals(0.7f, s.weeklyWindow, eps)
        assertEquals(9_000L, s.shortRefillTime)
        assertEquals(9_000L, s.weeklyRefillTime)
        assertNull(s.cappedAt)
        assertNull(s.weekCappedAt)
        assertFalse(s.fiveHourReported)
        assertTrue(s.weekReported)
        assertTrue(s.heard)
    }

    @Test fun sunFiveOnlyPlan() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = f)), now = 0)
        assertEquals(0.4f, s.shortWindow, eps)
        assertEquals(0.4f, s.weeklyWindow, eps)
        assertEquals(1_000L, s.shortRefillTime)
        assertEquals(1_000L, s.weeklyRefillTime)
        assertTrue(s.fiveHourReported)
        assertFalse(s.weekReported)
    }

    @Test fun sunMissingObservedAtStampsOne() {
        val five = EngineLead.codexSunAllowance(codex(usage(five = f, week = w, limited = true, observedAt = null)), now = 99)
        assertEquals(1L, five.cappedAt)
        val week = EngineLead.codexSunAllowance(codex(usage(five = f, week = Bucket(percentUsed = 100.0, refillTime = 0), observedAt = null)), now = 99)
        assertEquals(1L, week.weekCappedAt)
    }

    @Test fun sunSharesClamped() {
        val s = EngineLead.codexSunAllowance(codex(usage(five = Bucket(percentUsed = -5.0, refillTime = 0), week = Bucket(percentUsed = 99.9, refillTime = 0))), now = 0)
        assertEquals(0f, s.shortWindow, eps)
        assertEquals(0.999f, s.weeklyWindow, eps)
        val hi = EngineLead.codexSunAllowance(codex(usage(week = Bucket(percentUsed = -1.0, refillTime = 0), five = Bucket(percentUsed = 99.0, refillTime = 0))), now = 0)
        assertEquals(0.99f, hi.shortWindow, eps)
        assertEquals(0f, hi.weeklyWindow, eps)
    }
}
