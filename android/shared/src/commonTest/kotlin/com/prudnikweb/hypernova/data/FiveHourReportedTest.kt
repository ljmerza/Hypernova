package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 5-hour window shows only while Claude Code reports one (owner, 2026-10-31: Max dropped it).
 * The rule is the Mac's numbers, not a list of plans (data/UsageWindow.kt).
 */
class FiveHourReportedTest {
    private val now = 1_800_000_000_000L
    private val week = Bucket(62.0, now + 3 * 86_400_000L)
    private val five = Bucket(14.0, now + 2 * 3_600_000L)

    @Test fun reportedWhileTheMacHasOneOrNothingIsKnownYet() {
        assertTrue(UsageWindow.fiveHourReported(five, week))
        assertTrue(UsageWindow.fiveHourReported(five, null))
        // Nothing known: as before (the meters wait for numbers).
        assertTrue(UsageWindow.fiveHourReported(null, null))
    }

    @Test fun notReportedWhenTheMacHasTheWeekAlone() {
        assertFalse(UsageWindow.fiveHourReported(null, week))
        // A 5-hour limit the account is stopped at says there is one, whatever the numbers.
        assertTrue(UsageWindow.fiveHourReported(null, week, hit = true))
    }

    @Test fun aWeekIsReportedWhileItRunsOrItsLimitIsOn() {
        assertTrue(UsageWindow.weekReported(week, now))
        assertFalse(UsageWindow.weekReported(null, now))
        // Over, and the next one isn't in yet.
        assertFalse(UsageWindow.weekReported(week, week.refillTime))
        // A reset that was never said.
        assertFalse(UsageWindow.weekReported(week.copy(refillTime = 0L), now))
        assertTrue(UsageWindow.weekReported(null, now, hit = true))
    }

    @Test fun withoutOneTheSunsDiskFollowsTheWeek() {
        val read = Allowance(
            shortWindow = 0f, weeklyWindow = 0.62f, shortRefillTime = now + 5 * 3_600_000L, weeklyRefillTime = week.refillTime,
            heard = true, pace = AllowancePace(shortWindow = null, weeklyWindow = 0.02f),
        )
        val u = UsageWindow.weekAsDisk(read)
        assertFalse(u.fiveHourReported)
        assertEquals(0.62f, u.shortWindow, 1e-6f)
        assertEquals(week.refillTime, u.shortRefillTime)
        assertNull(u.cappedAt)
        assertEquals(0.02f, u.pace!!.shortWindow!!, 1e-6f)
        // The week's own numbers stay as they were.
        assertEquals(0.62f, u.weeklyWindow, 1e-6f)
        assertEquals(week.refillTime, u.weeklyRefillTime)
        // The 5-hour meter reads the week then.
        assertEquals(UsageWindow.sevenDay(u, now).used, UsageWindow.fiveHour(u, now).used, 1e-6f)
    }

    @Test fun aWeekOnlyCodexPlanSaysItHasNoFiveHourWindowToo() {
        fun codex(u: CodexAllowance) = CodexFacts(present = true, isOn = true, linked = true, identity = CodexIdentity(true, "chatgpt", "plus"), allowance = u)
        assertFalse(EngineLead.codexSunAllowance(codex(CodexAllowance(null, week, false, now)), now).fiveHourReported)
        assertTrue(EngineLead.codexSunAllowance(codex(CodexAllowance(five, week, false, now)), now).fiveHourReported)
        // No Codex numbers: nothing to say (not known).
        assertTrue(EngineLead.codexSunAllowance(null, now).fiveHourReported)
    }
}
