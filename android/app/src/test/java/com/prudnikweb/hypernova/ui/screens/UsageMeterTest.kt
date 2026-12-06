package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Allowance
import com.prudnikweb.hypernova.data.AllowancePace
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.components.UsageMeter
import com.prudnikweb.hypernova.ui.components.UsageMeterCompact
import com.prudnikweb.hypernova.ui.components.usageSaid
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.session.UsageDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A meter shows what's used and when the window resets, and no estimate of when it runs out, while
 * work is running too (owner, 2026-11-01: he saw a red "2d 2h" at 12% of a week just after it reset).
 */
@RunWith(RobolectricTestRunner::class)
class UsageMeterTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hour = 3_600_000L
    private val res get() = context.resources

    @Before fun setUp() = resetPrefs()

    /** The owner's case: 12% of the week, six days left, at a rate that "runs out" in 2d 2h. */
    private fun working(): Allowance = Allowance(
        shortWindow = 0.12f, weeklyWindow = 0.12f,
        shortRefillTime = Samples.NOW + 2 * hour, weeklyRefillTime = Samples.NOW + 6 * 24 * hour,
        pace = AllowancePace(0.8f, 0.0293f),
    )

    private fun said(needle: String): String = rule.onNode(hasContentDescription(needle, substring = true)).fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString(" ")

    private fun assertNoEstimate(s: String) {
        for (word in listOf("pace", "spending", "a minute", "before the reset", "reach the limit")) assertFalse(s, s.contains(word))
    }

    @Test fun theSentenceIsUsedAndResetAtRestAndAtWork() {
        val at = Samples.NOW
        val w = UsageWindow.sevenDay(working(), at)
        assertEquals(str(R.string.usage_said_reset, "Weekly window", 12, durationWords(res, 6 * 24 * hour)), usageSaid(res, "Weekly window", w))
        assertEquals(usageSaid(res, "Weekly window", UsageWindow.sevenDay(working().copy(pace = null), at)), usageSaid(res, "Weekly window", w))
        assertNoEstimate(usageSaid(res, "Weekly window", w))
    }

    @Test fun aUsedUpWindowSaysSoUntilItsReset() {
        val at = Samples.NOW
        val w = UsageWindow.sevenDay(working().copy(weeklyWindow = 1f, weekCappedAt = at), at)
        assertEquals(str(R.string.allowance_spoken_maxed, "Weekly window", durationWords(res, 6 * 24 * hour)), usageSaid(res, "Weekly window", w))
    }

    @Test fun theCompactMeterShowsTheNumberAndTheResetAndNothingElse() {
        val w = UsageWindow.sevenDay(working(), Samples.NOW)
        rule.setContent { Harness(spy) { UsageMeterCompact("7d", w) } }
        rule.onNodeWithText("12%").assertExists()
        rule.onNodeWithText(durationWords(res, w.resetIn)).assertExists()
        rule.onNodeWithText("2d 2h").assertDoesNotExist()
    }

    @Test fun theFullMeterReadsItsSentence() {
        val w = UsageWindow.sevenDay(working(), Samples.NOW)
        rule.setContent { Harness(spy) { UsageMeter("7 days", w, usageSaid(res, "Weekly window", w)) } }
        assertNoEstimate(said("Weekly window"))
    }

    @Test fun theSessionSheetsUsageWhileWorkRuns() {
        rule.setContent { Harness(spy) { androidx.compose.foundation.layout.Column { UsageDetails(DemoStation(usage = working())) } } }
        rule.waitForIdle()
        for (name in listOf(R.string.allowance_naming_fivehr, R.string.allowance_naming_sevenday)) assertNoEstimate(said(str(name)))
    }
}
