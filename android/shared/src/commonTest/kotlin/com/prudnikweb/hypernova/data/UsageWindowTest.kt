package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a usage meter shows (data/UsageWindow.kt): how much is used and when it resets, both facts.
 * No estimate of when it runs out (owner, 2026-11-01), whatever the spend rate says.
 */
class UsageWindowTest {
    private val now = 1_765_432_100_000L
    private val minute = 60_000L

    @Test fun aWindowIsWhatsUsedAndWhenItResets() {
        val w = UsageWindow.of(0.63f, now + 251 * minute, now)
        assertEquals(UsageWindow(0.63f, 251 * minute), w)
        assertFalse(w.full)
    }

    @Test fun whileWorkRunsTheWindowIsTheSame() {
        // The owner's case: a week only just reset, at a pace that would "run out" well before its end.
        val working = Allowance(0.07f, 0.07f, now + 188 * minute, now + 9_500 * minute, pace = AllowancePace(1.4f, 0.02f))
        val idle = working.copy(pace = null)
        assertEquals(UsageWindow.fiveHour(idle, now), UsageWindow.fiveHour(working, now))
        assertEquals(UsageWindow.sevenDay(idle, now), UsageWindow.sevenDay(working, now))
        assertEquals(UsageWindow(0.07f, 9_500 * minute), UsageWindow.sevenDay(working, now))
    }

    @Test fun aUsedUpWindowIsFullUntilItsReset() {
        val w = UsageWindow.of(0.91f, now + 23 * minute, now, limited = true)
        assertTrue(w.full)
        assertEquals(UsageWindow(1f, 23 * minute), w)
        // Used up by the numbers, with no limit reported yet.
        assertTrue(UsageWindow.of(1f, now + 23 * minute, now).full)
        // A limit Claude Code reported, on either window.
        val u = Allowance(0.55f, 0.29f, now + 251 * minute, now + 4_020 * minute, pace = AllowancePace(1.4f, 0.04f))
        assertTrue(UsageWindow.fiveHour(u.copy(cappedAt = now), now).full)
        assertTrue(UsageWindow.sevenDay(u.copy(weekCappedAt = now), now).full)
        assertFalse(UsageWindow.sevenDay(u.copy(cappedAt = now), now).full)
    }

    @Test fun aPastResetReadsZeroAndAnUnknownOneReadsNothing() {
        assertEquals(0L, UsageWindow.of(0.66f, now - 90_000, now).resetIn)
        assertEquals(-1L, UsageWindow.of(0.25f, 0L, now).resetIn)
    }

    @Test fun anOlderDaemonsTimeToTheLimitIsIgnored() {
        val old = JSONObject("""{"shortWindow":{"percentUsed":37,"refillTime":$now},"weeklyWindow":null,"comesFrom":"from_anthropic","seenTime":$now,
            "pace":{"shortWindow":1.4,"weeklyWindow":null,"fiveHourEtaMs":2700000,"sevenDayEtaMs":null,"fiveHourLimitAt":$now,"sevenDayLimitAt":null,"isBusy":true}}""")
        assertEquals(AllowancePace(1.4f, null), Decode.allowance(old)!!.pace)
    }

    @Test fun aDaemonWithoutTheTimeToTheLimitOrAnyRateIsRead() {
        val new = JSONObject("""{"shortWindow":null,"weeklyWindow":null,"comesFrom":"nothing","seenTime":null,"pace":{"shortWindow":1.4,"weeklyWindow":0.04,"isBusy":true}}""")
        assertEquals(AllowancePace(1.4f, 0.04f), Decode.allowance(new)!!.pace)
        assertNull(Decode.allowance(JSONObject("""{"shortWindow":null,"weeklyWindow":null,"comesFrom":"nothing"}"""))!!.pace)
    }
}
