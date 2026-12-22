package io.github.ljmerza.nebrio.data

import io.github.ljmerza.nebrio.data.StateKit.BASE
import io.github.ljmerza.nebrio.data.StateKit.line
import io.github.ljmerza.nebrio.data.StateKit.obj
import io.github.ljmerza.nebrio.data.StateKit.session
import io.github.ljmerza.nebrio.data.StateKit.snapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateUsageTest {
    private val hour = 3_600_000L
    private val fiveHours = 5 * hour
    private val week = 7 * 24 * hour

    private fun win(pct: Number, resetsAt: Long) = obj("percentUsed" to pct, "refillTime" to resetsAt)

    private fun usage(fiveHour: JSONObject?, sevenDay: JSONObject?, source: String = "from_anthropic", vararg extra: Pair<String, Any?>) =
        obj("shortWindow" to fiveHour, "weeklyWindow" to sevenDay, "comesFrom" to source, "seenTime" to BASE - 5).also { o -> extra.forEach { (k, v) -> o.put(k, v) } }

    private fun ready(account: JSONObject? = null): StateHarness = StateHarness().also {
        it.snap(snapshot(extra = arrayOf("identity" to (account ?: obj("condition" to "fine")))))
    }

    private fun StateHarness.usage(u: JSONObject?) = msg(JSONObject().put("topic", "allowance.changed").put("allowance", u ?: JSONObject.NULL).toString())

    private fun limited(window: String, resetsAt: Long, usingCredits: Boolean = false, since: Long? = BASE - 100) = obj(
        "condition" to "capped", "tier" to "max", "verifiedTime" to 11, "accessLapseTime" to 22, "cause" to "r", "beganTime" to since,
        "cap" to obj("bucket" to window, "refillTime" to resetsAt, "onCredits" to usingCredits),
    )

    /** [u] as the screens get it: when the host's [UsageWindow.fiveHourReported] says the 5-hour window isn't reported, its [UsageWindow.weekAsDisk]. */
    private fun shown(u: Allowance, w: AllowanceRecord?, fiveHourHit: Boolean = false): Allowance =
        if (UsageWindow.fiveHourReported(w?.shortWindow, w?.weeklyWindow, fiveHourHit)) u else UsageWindow.weekAsDisk(u)

    /** Equal, the meters within float rounding. */
    private fun assertUsage(expected: Allowance, actual: Allowance) {
        assertEquals(expected.shortWindow, actual.shortWindow, 1e-6f)
        assertEquals(expected.weeklyWindow, actual.weeklyWindow, 1e-6f)
        assertEquals(expected, actual.copy(shortWindow = expected.shortWindow, weeklyWindow = expected.weeklyWindow))
    }

    private val okAccount = Decode.identity(obj("condition" to "fine"))

    @Test fun officialWindowsFillTheMeters() {
        val h = ready()
        val json = usage(win(40, BASE + hour), win(62.5, BASE + 2 * hour), "from_anthropic",
            "pace" to obj("shortWindow" to 1.5, "weeklyWindow" to 0.5),
            "perLlm" to org.json.JSONArray().put(obj("caption" to "Sonnet", "percentUsed" to 12, "refillTime" to BASE + 3 * hour)))
        h.usage(json)
        val w = Decode.allowance(json)!!
        val now = h.now()
        val expected = Allowance(
            0.4f, 0.625f, BASE + hour, BASE + 2 * hour, cappedAt = null, weekCappedAt = null, heard = true, old = false,
            perLlm = LlmWeeks.build(w.perLlm, okAccount, now), pace = AllowancePace(1.5f, 0.5f),
            weekReported = UsageWindow.weekReported(w.weeklyWindow, now, false),
        )
        assertUsage(shown(expected, w), h.state.usage)
    }

    @Test fun metersAreKeptWithinZeroToOne() {
        val h = ready()
        h.usage(usage(win(150, BASE + hour), win(-3, BASE + hour)))
        assertEquals(1f, h.state.usage.shortWindow, 0f)
        assertEquals(0f, h.state.usage.weeklyWindow, 0f)
    }

    @Test fun onlyOfficialWindowsCount() {
        val h = ready()
        val json = usage(win(40, BASE + hour), win(50, BASE + hour), "outdated", "pace" to obj("shortWindow" to 1))
        h.usage(json)
        val w = Decode.allowance(json)!!
        val now = h.now()
        val expected = Allowance(
            0f, 0f, now + fiveHours, now + week, heard = false, old = true,
            perLlm = LlmWeeks.build(w.perLlm, okAccount, now), pace = null,
            // No official weekly window: the host is asked about none.
            weekReported = UsageWindow.weekReported(null, now, false),
        )
        // The server's own windows decide "reported", official or not.
        assertUsage(shown(expected, w), h.state.usage)
    }

    @Test fun aPassedResetEmptiesTheMeter() {
        val h = ready()
        h.usage(usage(win(80, BASE - 1), win(70, BASE)))
        val u = h.state.usage
        assertEquals(0f, u.shortWindow, 0f)
        assertEquals(0f, u.weeklyWindow, 0f)
        assertEquals(h.now() + fiveHours, u.shortRefillTime)
        assertEquals(h.now() + week, u.weeklyRefillTime)
        assertFalse(u.heard)
        // A reset of 0 is unknown, not passed.
        h.usage(usage(win(30, 0), null))
        assertEquals(0.3f, h.state.usage.shortWindow, 1e-6f)
        assertEquals(h.now() + fiveHours, h.state.usage.shortRefillTime)
        assertTrue(h.state.usage.heard)
    }

    @Test fun aFullWindowIsLimitedFromWhenTheServerSawIt() {
        val h = ready()
        h.usage(usage(win(100, BASE + hour), win(100, BASE + 2 * hour)))
        assertEquals(BASE - 5, h.state.usage.cappedAt)
        assertEquals(BASE - 5, h.state.usage.weekCappedAt)
        // Kept while it stays full.
        h.advance(1000)
        h.usage(usage(win(99.95, BASE + hour), win(100, BASE + 2 * hour), "from_anthropic", "seenTime" to BASE + 999))
        assertEquals(BASE - 5, h.state.usage.cappedAt)
        assertEquals(BASE - 5, h.state.usage.weekCappedAt)
        h.usage(usage(win(50, BASE + hour), win(50, BASE + 2 * hour)))
        assertNull(h.state.usage.cappedAt)
        assertNull(h.state.usage.weekCappedAt)
        // No observedAt: now.
        h.usage(obj("shortWindow" to win(100, BASE + hour), "comesFrom" to "from_anthropic"))
        assertEquals(h.now(), h.state.usage.cappedAt)
    }

    @Test fun aFiveHourLimitHitFillsItsMeter() {
        val h = ready(limited("short_window", BASE + hour))
        h.usage(usage(win(20, BASE + 2 * hour), win(30, BASE + 3 * hour)))
        val u = h.state.usage
        assertEquals(1f, u.shortWindow, 0f)
        assertEquals(BASE + hour, u.shortRefillTime)
        assertEquals("the account's since, with a hit", BASE - 100, u.cappedAt)
        assertEquals(0.3f, u.weeklyWindow, 1e-6f)
        assertTrue(u.heard)
    }

    @Test fun aWeeklyLimitHitFillsItsMeter() {
        val account = limited("weekly_window", BASE + hour)
        val h = ready(account)
        h.usage(null)
        val now = h.now()
        val reported = UsageWindow.fiveHourReported(null, null, false)
        // Known: no 5-hour window nor hit when reported; else by the week, which has its hit.
        val worked = Allowance(
            0f, 1f, now + fiveHours, BASE + hour, cappedAt = null, weekCappedAt = BASE - 100, heard = !reported, old = false,
            perLlm = LlmWeeks.build(emptyList(), Decode.identity(account), now), pace = null, weekReported = UsageWindow.weekReported(null, now, true),
        )
        assertUsage(shown(worked, null), h.state.usage)
    }

    @Test fun aLimitOnCreditsIsNoHit() {
        val h = ready(limited("short_window", BASE + hour, usingCredits = true))
        h.usage(usage(win(20, BASE + 2 * hour), null))
        assertEquals(0.2f, h.state.usage.shortWindow, 1e-6f)
    }

    @Test fun anExpiredLimitBecomesOk() {
        val h = StateHarness()
        h.snap(snapshot(
            listOf(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE + 1000))),
            extra = arrayOf("identity" to limited("short_window", BASE + 1000)),
        ))
        assertEquals(Identity.CAPPED, h.state.account.condition)
        val blocked = Decode.chat(session("s", "resting", "heldUp" to obj("cause" to "cap_hit", "content" to "t", "refillTime" to BASE + 1000))).heldUp!!
        val anthropic = Decode.backend(StateKit.anthropic())
        assertEquals(
            IdentityText.busyWith(h.platform.strings, blocked, Decode.identity(limited("short_window", BASE + 1000)), anthropic.name, h.now(), p = anthropic),
            h.state.session("s")!!.busyWith,
        )
        val published = h.events.published
        h.advance(1_500)
        assertEquals(Identity(tier = "max", verifiedTime = 11, loginExpiresAt = 22), h.state.account)
        assertEquals("the list is rebuilt", published + 1, h.events.published)
        assertEquals(line(h.word(Str.doing_pending)), h.state.session("s")!!.busyWith)
    }

    @Test fun withoutAFiveHourWindowTheWeekStandsIn() {
        val h = ready()
        val now = h.now()
        val json = usage(null, win(62, BASE + 2 * hour))
        h.usage(json)
        val w = Decode.allowance(json)!!
        val reported = UsageWindow.fiveHourReported(w.shortWindow, w.weeklyWindow, false)
        // Known: by the 5-hour window when reported (there is none), else by the week (an official one, not passed).
        val worked = Allowance(
            0f, 0.62f, now + fiveHours, BASE + 2 * hour, cappedAt = null, weekCappedAt = null, heard = !reported, old = false,
            perLlm = LlmWeeks.build(w.perLlm, okAccount, now), pace = null, weekReported = UsageWindow.weekReported(w.weeklyWindow, now, false),
        )
        assertUsage(shown(worked, w), h.state.usage)
        // A full week: limited from when the server saw it.
        val fullJson = usage(null, win(100, BASE + 2 * hour))
        h.usage(fullJson)
        val full = Decode.allowance(fullJson)!!
        val fullWorked = worked.copy(weeklyWindow = 1f, weekCappedAt = BASE - 5, weekReported = UsageWindow.weekReported(full.weeklyWindow, now, false))
        assertUsage(shown(fullWorked, full), h.state.usage)
    }

    @Test fun theTimerWorksTheUsageOutAgainAtTheNextReset() {
        val h = ready()
        h.usage(usage(win(50, BASE + 25_000), win(40, BASE + hour)))
        h.advance(25_499)
        assertEquals(0.5f, h.state.usage.shortWindow, 1e-6f)
        h.advance(1)
        assertEquals(0f, h.state.usage.shortWindow, 0f)
        assertEquals(0.4f, h.state.usage.weeklyWindow, 1e-6f)
        assertEquals(h.now() + fiveHours, h.state.usage.shortRefillTime)
    }

    @Test fun theTimerFollowsTheClockInStepsWhileTheDeviceSleeps() {
        val h = ready()
        h.usage(usage(win(50, BASE + hour), null))
        // The device sleeps an hour: the clock moves on, the scheduler doesn't.
        h.slept = hour
        h.advance(9_999)
        assertEquals(0.5f, h.state.usage.shortWindow, 1e-6f)
        h.advance(1)
        assertEquals("caught up within one 10-second step", 0f, h.state.usage.shortWindow, 0f)
    }

    @Test fun theTimerAlsoWatchesModelMetersAndTheLimit() {
        val h = ready()
        h.usage(usage(null, null, "from_anthropic", "perLlm" to org.json.JSONArray().put(obj("caption" to "Opus", "percentUsed" to 10, "refillTime" to BASE + 4_000))))
        val before = h.state.usage
        h.advance(4_500)
        // Worked out again (a new now: the default resets moved).
        assertTrue(h.state.usage.shortRefillTime > before.shortRefillTime)
    }

    /** The server's own message for one model's limit ("llm_window") fills that model's weekly meter at once, and no other. */
    @Test fun aModelsOwnLimitFillsItsWeeklyMeterAtOnce() {
        val lifts = BASE + 5 * hour
        val account = limited("llm_window", lifts).also { it.getJSONObject("cap").put("caption", "Opus limit") }
        val h = ready(account)
        h.usage(usage(win(40, BASE + hour), win(60, BASE + 2 * hour), "from_anthropic", "perLlm" to org.json.JSONArray()
            .put(obj("caption" to "Opus", "percentUsed" to 91, "refillTime" to BASE + 3 * hour))
            .put(obj("caption" to "Sonnet", "percentUsed" to 12, "refillTime" to BASE + 3 * hour))))
        assertEquals(listOf(LlmWeek("Opus", 1f, lifts), LlmWeek("Sonnet", 0.12f, BASE + 3 * hour)), h.state.usage.perLlm)
    }

    @Test fun foregroundAndCloseAndTheTimer() {
        val h = ready()
        h.usage(usage(win(50, BASE + 25_000), null))
        h.state.close()
        h.advance(60_000)
        assertEquals("closed: the timer stopped", 0.5f, h.state.usage.shortWindow, 1e-6f)
        h.state.foreground()
        assertEquals("foreground works it out at once", 0f, h.state.usage.shortWindow, 0f)
    }
}
