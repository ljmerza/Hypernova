package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.ui.settings.StatisticsScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** What the phone's Statistics page does with its server or servers, with a fake hub; the report itself is `ui.activity`'s and has its own tests. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class StatisticsScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var backs = 0

    @Before fun setUp() = resetPrefs()

    /** A week's report as the server sends it: fixed days, so the picture doesn't move with the date. */
    private fun report(hours: Long = 12): String {
        val h = 3_600_000L
        val first = LocalDate.of(2026, 10, 2)
        val days = JSONArray()
        for (i in 0 until 30) {
            val ms = if (i % 3 == 0) h * ((i % 5) + 1) else 0L
            days.put(
                JSONObject().put("date", first.plusDays(i.toLong()).toString()).put("timeSpent", ms).put("codexTimeSpent", 0)
                    .put("elapsedMs", ms).put("units", ms / 1000).put("chats", if (ms > 0) 2 else 0).put("prompted", if (ms > 0) 3 else 0),
            )
        }
        val tally = JSONObject().put("timeSpent", hours * h).put("units", 2_400_000).put("chats", 6).put("prompted", 45).put("toolRuns", 420)
        val day = 1_793_500_000_000L
        return JSONObject()
            .put("span", "last7").put("periodStart", day).put("periodEnd", day + 7 * 86_400_000L).put("computedTime", day + 7 * 86_400_000L)
            .put("firstWorkDay", "2026-08-01").put("localCountsSince", day - 86_400_000L)
            .put("timeUse", JSONObject().put("summedMs", hours * h).put("elapsedMs", 9 * h).put("helperMs", 2 * h))
            .put("unitTotals", JSONObject().put("newUnits", 40_000).put("outUnits", 60_000).put("reusedUnits", 2_200_000).put("cacheStored", 100_000))
            .put("newChats", 6).put("helpersStarted", 3)
            .put("prompted", JSONObject().put("overall", 45).put("viaApp", 12).put("spoken", 3))
            .put("toolRuns", JSONObject().put("overall", 420).put("leaders", JSONArray().put(JSONObject().put("function", "Bash").put("tally", 300)).put(JSONObject().put("function", "Edit").put("tally", 120))))
            .put("distinctFilesChanged", 64)
            .put("decisions", JSONObject().put("overall", 40).put("onPhone", 25).put("onServer", 15))
            .put("limitsReached", JSONObject().put("shortWindow", 1).put("weeklyWindow", 0).put("modelWindow", 0))
            .put("peakDay", JSONObject().put("date", "2026-10-29").put("timeSpent", 5 * h).put("units", 900_000))
            .put("longestRun", JSONObject().put("ref", "s1").put("heading", "Fix the login").put("workspace", "web").put("timeSpent", 3 * h).put("launchTime", day))
            .put("runOfDays", 4)
            .put("workspaces", JSONArray().put(JSONObject().put("handle", "web").put("location", "/srv/web").put("timeSpent", 7 * h).put("units", 1_400_000).put("chats", 4)).put(JSONObject().put("handle", "api").put("location", "/srv/api").put("timeSpent", 5 * h).put("units", 1_000_000).put("chats", 2)))
            .put("trailing30", days)
            .put("perEngine", JSONObject().put("claude", tally))
            .toString()
    }

    private fun page(hub: Station, every: List<Pair<ServerStatus, Station>>? = null) {
        rule.setContent { Harness(spy) { StatisticsScreen(hub, onBack = { backs++ }, every = every) } }
        rule.waitForIdle()
    }

    private fun hub(answer: (Period) -> Fetched) = FeatureHub().apply { activity = answer }

    @Test fun itAsksForTheWeekAndDrawsTheReport() {
        val h = hub { Fetched.Report(report()) }
        page(h)
        rule.waitUntil(5_000) { h.calls.contains("activityReport(Week)") }
        rule.waitForIdle()
        rule.onNodeWithText("Your week").assertExists()
        rule.snap("statistics_report")
    }

    @Test fun anOldServerSaysItNeedsAnUpdate() {
        page(hub { Fetched.TooOld })
        rule.waitForIdle()
        rule.onNodeWithText("vega needs an update to show this.").assertExists()
    }

    @Test fun allServersAsksEveryOneAndNamesTheNote() {
        val a = hub { Fetched.Report(report()) }
        val b = hub { Fetched.Report(report(3)) }
        val every = listOf<Pair<ServerStatus, Station>>(
            ServerStatus("a", "vega", ReachState.Open, 0, true) to a,
            ServerStatus("b", "atlas", ReachState.Open, 0, false) to b,
        )
        page(a, every)
        rule.waitUntil(5_000) { a.calls.contains("activityReport(Week)") && b.calls.contains("activityReport(Week)") }
        rule.waitForIdle()
        rule.onNodeWithText("Counted from the history on all your servers.").assertExists()
    }

    @Test fun backLeavesThePage() {
        page(hub { Fetched.Report(report()) })
        rule.onNode(hasContentDescription(str(R.string.go_previous))).performClick()
        assertEquals(1, backs)
        assertTrue(spy.toasts.isEmpty())
    }
}
