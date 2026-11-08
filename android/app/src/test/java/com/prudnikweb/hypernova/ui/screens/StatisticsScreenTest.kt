package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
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
                JSONObject().put("date", first.plusDays(i.toLong()).toString()).put("ms", ms).put("codexMs", 0)
                    .put("elapsedMs", ms).put("tokens", ms / 1000).put("sessions", if (ms > 0) 2 else 0).put("asked", if (ms > 0) 3 else 0),
            )
        }
        val tally = JSONObject().put("ms", hours * h).put("tokens", 2_400_000).put("sessions", 6).put("asked", 45).put("toolRuns", 420)
        val day = 1_793_500_000_000L
        return JSONObject()
            .put("period", "week").put("periodStart", day).put("periodEnd", day + 7 * 86_400_000L).put("lookedAt", day + 7 * 86_400_000L)
            .put("firstWorkDay", "2026-08-01").put("localCountsSince", day - 86_400_000L)
            .put("effort", JSONObject().put("summedMs", hours * h).put("elapsedMs", 9 * h).put("helperMs", 2 * h))
            .put("usage", JSONObject().put("fresh", 40_000).put("written", 60_000).put("cacheRead", 2_200_000).put("cacheStored", 100_000))
            .put("newSessions", 6).put("helpersStarted", 3)
            .put("asked", JSONObject().put("all", 45).put("viaApp", 12).put("dictated", 3))
            .put("toolRuns", JSONObject().put("all", 420).put("top", JSONArray().put(JSONObject().put("tool", "Bash").put("runs", 300)).put(JSONObject().put("tool", "Edit").put("runs", 120))))
            .put("distinctFilesChanged", 64)
            .put("decisions", JSONObject().put("all", 40).put("onPhone", 25).put("onServer", 15))
            .put("limitsReached", JSONObject().put("shortWindow", 1).put("weeklyWindow", 0).put("modelWindow", 0))
            .put("peakDay", JSONObject().put("date", "2026-10-29").put("ms", 5 * h).put("tokens", 900_000))
            .put("longestRun", JSONObject().put("id", "s1").put("title", "Fix the login").put("project", "web").put("ms", 3 * h).put("startedAt", day))
            .put("runOfDays", 4)
            .put("projects", JSONArray().put(JSONObject().put("name", "web").put("path", "/srv/web").put("ms", 7 * h).put("tokens", 1_400_000).put("sessions", 4)).put(JSONObject().put("name", "api").put("path", "/srv/api").put("ms", 5 * h).put("tokens", 1_000_000).put("sessions", 2)))
            .put("trailing30", days)
            .put("perAgent", JSONObject().put("claude", tally))
            .toString()
    }

    private fun page(hub: Hub, every: List<Pair<ServerStatus, Hub>>? = null) {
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
        rule.onNodeWithText("z2 needs an update to show this.").assertExists()
    }

    @Test fun allServersAsksEveryOneAndNamesTheNote() {
        val a = hub { Fetched.Report(report()) }
        val b = hub { Fetched.Report(report(3)) }
        val every = listOf<Pair<ServerStatus, Hub>>(
            ServerStatus("a", "z2", LinkState.Connected, 0, true) to a,
            ServerStatus("b", "gym", LinkState.Connected, 0, false) to b,
        )
        page(a, every)
        rule.waitUntil(5_000) { a.calls.contains("activityReport(Week)") && b.calls.contains("activityReport(Week)") }
        rule.waitForIdle()
        rule.onNodeWithText("Counted from the history on all your servers.").assertExists()
    }

    @Test fun backLeavesThePage() {
        page(hub { Fetched.Report(report()) })
        rule.onNode(hasContentDescription(str(R.string.back))).performClick()
        assertEquals(1, backs)
        assertTrue(spy.toasts.isEmpty())
    }
}
