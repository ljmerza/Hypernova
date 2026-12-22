package com.prudnikweb.hypernova.ui.activity

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import com.prudnikweb.hypernova.data.activity.ActivitySource
import com.prudnikweb.hypernova.data.activity.ActivityState
import com.prudnikweb.hypernova.data.activity.Fetched
import com.prudnikweb.hypernova.data.activity.FakeServer
import com.prudnikweb.hypernova.data.activity.Period
import com.prudnikweb.hypernova.data.activity.Samples
import com.prudnikweb.hypernova.data.activity.rememberActivityState
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.semantics.LiveRegionMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val testLook = ActivityLook(
    ink = Color(0xFF111111), muted = Color(0xFF666666), faint = Color(0xFF999999), accent = Color(0xFF0066FF),
    second = Color(0xFF88AACC), warning = Color(0xFFAA6600), danger = Color(0xFFCC0000), rule = Color(0xFFDDDDDD),
    lead = TextStyle(fontSize = 22.sp), body = TextStyle(fontSize = 16.sp), small = TextStyle(fontSize = 13.sp),
    figure = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
    reducedMotion = true,
)

@OptIn(ExperimentalTestApi::class)
fun page(
    width: Dp = 400.dp,
    look: ActivityLook = testLook,
    combined: Boolean = false,
    servers: Array<FakeServer>,
    clock: () -> Long = { Samples.now },
    test: ComposeUiTest.(state: () -> ActivityState) -> Unit,
) = runDesktopComposeUiTest(width = 1800, height = 4000) {
    var state: ActivityState? = null
    val sources: List<ActivitySource> = servers.map { it.source }
    setContent {
        val s = rememberActivityState(sources, combined, clock)
        state = s
        Column {
            Header(s, look)
            Box(Modifier.width(width).testTag("host")) { ActivityReportBody(s, look) }
        }
    }
    waitForIdle()
    test { state!! }
}

@Composable
private fun Header(s: ActivityState, look: ActivityLook) {
    BasicText(ActivityTitle(s), Modifier.testTag("title"))
    ActivityPeriodMenu(s, look)
}

fun SemanticsNodeInteraction.stateDescription() = fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
fun SemanticsNodeInteraction.role() = fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role)
fun SemanticsNodeInteraction.description() = fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

@OptIn(ExperimentalTestApi::class)
class BodyTest {
    private val full = { Samples.full().toString() }

    private fun ComposeUiTest.menuItem(label: String) = onNode(hasText(label) and hasAnyAncestor(hasTestTag(ActivityTags.MenuList)))

    private fun ComposeUiTest.hours() = onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true)

    // ----- Loading, failure, stale -----

    @Test fun firstLoadIsCalm() {
        val gate = CompletableDeferred<Fetched>()
        page(servers = arrayOf(FakeServer("juniper") { gate.await() })) {
            onNodeWithText("Adding it up…").assertExists()
            onAllNodesWithText("hours", substring = true).assertCountEquals(0)
            gate.complete(Fetched.Report(full()))
            waitForIdle()
            onNodeWithText("Adding it up…").assertDoesNotExist()
            hours().assert(hasText("12h 3m"))
        }
    }

    @Test fun failureThenTryAgain() {
        val juniper = FakeServer("juniper") { Fetched.Failed("Connection refused") }
        page(servers = arrayOf(juniper)) {
            onNodeWithText("Couldn't get this report").assertExists()
            onNodeWithText("Connection refused").assertExists()
            val retry = onNodeWithTag(ActivityTags.Retry)
            assertEquals(Role.Button, retry.role())
            assertTrue(retry.getUnclippedBoundsInRoot().height >= 48.dp)
            juniper.answer = { Fetched.Report(full()) }
            onNodeWithText("Try again").performClick()
            waitForIdle()
            onNodeWithText("Couldn't get this report").assertDoesNotExist()
            hours().assert(hasText("12h 3m"))
            assertEquals(2, juniper.asked.size)
        }
    }

    @Test fun staleAnswerIsKeptWithASmallLine() {
        var clock = Samples.now
        val juniper = FakeServer.reporting("juniper")
        page(servers = arrayOf(juniper), clock = { clock }) {
            hours().assert(hasText("12h 3m"))
            clock += 45_000
            juniper.answer = { Fetched.Failed("timeout") }
            onNodeWithTag(ActivityTags.Menu).performClick()
            menuItem("Today").performClick()
            waitForIdle()
            onNodeWithText("Couldn't get this report").assertExists() // the day has no older answer
            onNodeWithTag(ActivityTags.Menu).performClick()
            menuItem("This week").performClick()
            waitForIdle()
            val time = Instant.ofEpochMilli(Samples.now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            onNodeWithText("Couldn't update this. Showing the numbers from $time.").assertExists()
            hours().assert(hasText("12h 3m"))
        }
    }

    @Test fun tooOldWithOneSource() = page(servers = arrayOf(FakeServer("juniper") { Fetched.TooOld })) {
        onNodeWithText("juniper needs an update to show this.").assertExists()
        onNodeWithTag(ActivityTags.Headline).assertDoesNotExist()
    }

    @Test fun combinedWarnings() = page(
        combined = true,
        servers = arrayOf(FakeServer.reporting("juniper"), FakeServer("m3") { Fetched.Failed("x") }, FakeServer("vega") { Fetched.Failed("y") }),
    ) {
        onNodeWithText("m3 and vega aren't responding, so they aren't counted.").assertExists()
        onNodeWithText("Counted from the history on all your servers.").assertExists()
        hours().assert(hasText("12h 3m")) // only juniper is counted
    }

    // ----- The parts -----

    private fun report(o: JSONObject) = arrayOf(FakeServer.reporting("juniper") { o.toString() })
    private fun inPart(tag: String) = hasAnyAncestor(hasTestTag(tag))
    private val removed = listOf("Show the details", "See all", "Which limits")

    @Test fun everyPartOfABusyWeek() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        hours().assert(hasText("12h 3m"))
        onNodeWithTag(ActivityTags.Headline).assert(hasText("3 sessions")).assert(hasText("2M tokens"))
        onNodeWithText("Hours, last 30 days").assertExists()
        onNodeWithText("Tokens, last 30 days").assertExists()
        onAllNodesWithText("30 days ago").assertCountEquals(2)
        onAllNodesWithTag(ActivityTags.HoursBar).assertCountEquals(30)
        onAllNodesWithTag(ActivityTags.TokensBar).assertCountEquals(30)
        onNodeWithTag(ActivityTags.Peak).assert(hasText("Busiest: Sat 24 Oct, 5h 26m"))
        for (heading in listOf("Projects", "Token mix", "Tools, 420 runs", "Time", "You")) onNodeWithText(heading).assertExists()
        onNodeWithTag(ActivityTags.Agents).assertDoesNotExist()
        onNodeWithText("Almost all of this is cache.").assertDoesNotExist()
        onNodeWithText("4 helper agents started").assertExists()
        onNodeWithText("Edited 64 files.").assertExists()
        onNodeWithText("The longest session was Fix the login, 3 hours in nebrio.").assertExists()
        onNodeWithText("You're on a 4-day run and hit limits 3 times: 2 five-hour, 1 weekly.").assertExists()
        onNodeWithText("Counted from the history on juniper.").assertExists()
        onAllNodesWithText("·", substring = true).assertCountEquals(0)
        for (r in removed) onAllNodesWithText(r, substring = true).assertCountEquals(0)
    }

    @Test fun nothingRanLeavesTheSentenceAndTheFirstChart() = page(servers = report(Samples.empty())) {
        onNodeWithText("Nothing ran this week.").assertExists()
        onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true).assertDoesNotExist()
        onAllNodesWithTag(ActivityTags.HoursBar).assertCountEquals(30)
        for (tag in listOf(
            ActivityTags.TokensChart, ActivityTags.Peak, ActivityTags.Projects, ActivityTags.TokenMix, ActivityTags.Tools,
            ActivityTags.Time, ActivityTags.Agents, ActivityTags.You, ActivityTags.Sentences,
        )) onNodeWithTag(tag).assertDoesNotExist()
        onNodeWithTag(ActivityTags.Notes).assertExists()
    }

    @Test fun bothAgents() = page(
        servers = report(
            Samples.full().put(
                "perEngine",
                JSONObject().put("claude", Samples.agent(5 * Samples.H + 10 * Samples.M)).put("codex", Samples.agent(Samples.H + 20 * Samples.M)),
            ),
        ),
    ) {
        onNodeWithText("Claude 5h 10m and Codex 1h 20m.", useUnmergedTree = true).assertExists()
        onNodeWithText("Agents").assertExists()
        val split = onNode(hasTestTag(ActivityTags.Split) and inPart(ActivityTags.Agents))
        assertEquals("Agents: Claude 5 hours 10 minutes, Codex 1 hour 20 minutes.", split.description())
        split.assert(hasText("Claude")).assert(hasText("5h 10m")).assert(hasText("Codex")).assert(hasText("1h 20m"))
    }

    @Test fun busiestLineNotForToday() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        onNodeWithTag(ActivityTags.Peak).assertExists()
        onNodeWithTag(ActivityTags.Menu).performClick()
        menuItem("Today").performClick()
        waitForIdle()
        onNodeWithTag(ActivityTags.Peak).assertDoesNotExist()
        onNodeWithTag(ActivityTags.HoursChart).assertExists()
        hours().assert(hasText("12h 3m"))
    }

    // ----- Choosing a day -----

    @Test fun choosingADaySelectsItInBothCharts() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        val hoursBars = { onAllNodesWithTag(ActivityTags.HoursBar) }
        val tokenBars = { onAllNodesWithTag(ActivityTags.TokensBar) }
        val hoursChart = onNodeWithTag(ActivityTags.HoursChart).getUnclippedBoundsInRoot()
        val tokensChart = onNodeWithTag(ActivityTags.TokensChart).getUnclippedBoundsInRoot()
        val projects = onNodeWithTag(ActivityTags.Projects).getUnclippedBoundsInRoot()
        assertEquals(120.dp, hoursChart.height)
        assertEquals(72.dp, tokensChart.height)
        onNodeWithTag(ActivityTags.HoursLine).assertDoesNotExist()
        onNodeWithTag(ActivityTags.TokensLine).assertDoesNotExist()

        hoursBars()[27].performClick()
        waitForIdle()
        onNodeWithTag(ActivityTags.HoursLine).assert(hasText("Sun 25 Oct: 5h 26m and 2M tokens."))
        onNodeWithTag(ActivityTags.TokensLine).assertDoesNotExist()
        hoursBars()[27].assertIsSelected()
        tokenBars()[27].assertIsSelected()
        hoursBars()[26].assertIsNotSelected()
        assertEquals(hoursChart, onNodeWithTag(ActivityTags.HoursChart).getUnclippedBoundsInRoot())
        assertEquals(tokensChart, onNodeWithTag(ActivityTags.TokensChart).getUnclippedBoundsInRoot())
        assertEquals(projects, onNodeWithTag(ActivityTags.Projects).getUnclippedBoundsInRoot())

        // Touching the other chart moves the line under it.
        tokenBars()[0].performClick()
        waitForIdle()
        onNodeWithTag(ActivityTags.TokensLine).assert(hasText("Mon 28 Sep: nothing ran."))
        onNodeWithTag(ActivityTags.HoursLine).assertDoesNotExist()
        hoursBars()[0].assertIsSelected()
        hoursBars()[27].assertIsNotSelected()
        tokenBars()[27].assertIsNotSelected()
        assertEquals(hoursChart, onNodeWithTag(ActivityTags.HoursChart).getUnclippedBoundsInRoot())
        assertEquals(tokensChart, onNodeWithTag(ActivityTags.TokensChart).getUnclippedBoundsInRoot())
        assertEquals(projects, onNodeWithTag(ActivityTags.Projects).getUnclippedBoundsInRoot())

        tokenBars()[0].performClick()
        waitForIdle()
        onNodeWithTag(ActivityTags.TokensLine).assertDoesNotExist()
        hoursBars()[0].assertIsNotSelected()
        assertEquals(projects, onNodeWithTag(ActivityTags.Projects).getUnclippedBoundsInRoot())
    }

    @Test fun hoverChoosesADay() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        onAllNodesWithTag(ActivityTags.TokensBar)[29].performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithTag(ActivityTags.TokensLine).assert(hasText("Tue 27 Oct: 2h and 2M tokens."))
        onAllNodesWithTag(ActivityTags.HoursBar)[29].assertIsSelected()
    }

    @Test fun chartSemantics() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        assertEquals(
            "Hours, last 30 days, one bar a day. The busiest was Sunday 25 October, at 5 hours 26 minutes.",
            onNodeWithTag(ActivityTags.HoursChart).description(),
        )
        assertEquals(
            "Tokens, last 30 days, one bar a day. The most was Saturday 24 October, with 2 million tokens.",
            onNodeWithTag(ActivityTags.TokensChart).description(),
        )
        val bar = onAllNodesWithTag(ActivityTags.HoursBar)[27]
        assertEquals("Sunday 25 October: 5 hours 26 minutes and 2 million tokens.", bar.description())
        assertEquals(Role.Button, bar.role())
        assertTrue(onAllNodesWithTag(ActivityTags.TokensBar)[0].getUnclippedBoundsInRoot().height >= 48.dp)
        bar.performClick()
        waitForIdle()
        val line = onNodeWithTag(ActivityTags.HoursLine)
        assertEquals("Sunday 25 October: 5 hours 26 minutes and 2 million tokens.", line.description())
        assertEquals(LiveRegionMode.Polite, line.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals("Busiest day: Saturday 24 October, 5 hours 26 minutes.", onNodeWithTag(ActivityTags.Peak).description())
    }

    @Test fun emptyChart() = page(servers = report(Samples.empty())) {
        assertEquals("Hours, last 30 days, one bar a day: nothing ran.", onNodeWithTag(ActivityTags.HoursChart).description())
        onAllNodesWithTag(ActivityTags.HoursBar)[29].performClick()
        onNodeWithTag(ActivityTags.HoursLine).assert(hasText("Tue 27 Oct: nothing ran."))
    }

    // ----- Bar lists -----

    private fun ComposeUiTest.fills(part: String): List<Float> {
        val fills = onAllNodes(hasTestTag(ActivityTags.BarFill) and inPart(part), useUnmergedTree = true).fetchSemanticsNodes()
        val tracks = onAllNodes(hasTestTag(ActivityTags.BarTrack) and inPart(part), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(tracks.size, fills.size)
        return fills.zip(tracks).map { (f, t) -> f.size.width.toFloat() / t.size.width }
    }

    private fun assertNear(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size, "$actual")
        expected.zip(actual).forEach { (e, a) -> assertTrue(kotlin.math.abs(e - a) < 0.02f, "expected $expected, got $actual") }
    }

    @Test fun barListsAreScaledToTheirLargest() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        assertNear(listOf(1f, 120f / 326, 30f / 326), fills(ActivityTags.Projects))
        assertNear(listOf(1f, 0.6f, 0.5f), fills(ActivityTags.Tools))
        assertNear(listOf(1f, 540f / 723, 120f / 723), fills(ActivityTags.Time))
    }

    @Test fun listRowsAreOneUnitWithTheirExactNumber() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        val projects = onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Projects))
        projects.assertCountEquals(3)
        projects[0].assert(hasText("nebrio")).assert(hasText("5h 26m")).assert(hasText("6 sessions and 2.9M tokens"))
        assertEquals("nebrio, 5 hours 26 minutes, 6 sessions and 2.9 million tokens", projects[0].description())
        val tools = onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Tools))
        tools.assertCountEquals(3)
        tools[2].assert(hasText("Other")).assert(hasText("100"))
        assertEquals("Bash, 200 runs", tools[0].description())
        val time = onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Time))
        time.assertCountEquals(3)
        time[1].assert(hasText("On the clock")).assert(hasText("9h"))
        assertEquals("Worked, 12 hours 3 minutes", time[0].description())
    }

    @Test fun oneAndManyRows() {
        val one = Samples.full()
            .put("workspaces", JSONArray().put(Samples.project("solo", Samples.H)))
            .put("toolRuns", JSONObject().put("overall", 1).put("leaders", JSONArray().put(Samples.tool("Bash", 1))))
            .put("timeUse", JSONObject().put("summedMs", Samples.H).put("elapsedMs", Samples.H).put("helperMs", 0))
            .put("helpersStarted", 0)
        page(servers = report(one)) {
            onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Projects)).assertCountEquals(1)
            onNodeWithText("Tools, 1 run").assertExists()
            onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Tools)).assertCountEquals(1)
            onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Time)).assertCountEquals(2)
            onAllNodesWithText("Helpers").assertCountEquals(0)
            onAllNodesWithText("helper agent", substring = true).assertCountEquals(0)
            assertNear(listOf(1f, 1f), fills(ActivityTags.Time))
        }
        val nine = JSONArray().apply { for (i in 1..9) put(Samples.project("p$i", i * Samples.H)) }
        val tools = JSONArray().apply { for (i in 1..8) put(Samples.tool("t$i", 10L * i)) }.put(Samples.tool("Other", 5))
        page(servers = report(Samples.full().put("workspaces", nine).put("toolRuns", JSONObject().put("overall", 365).put("leaders", tools)))) {
            onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Projects)).assertCountEquals(8)
            val rows = onAllNodes(hasTestTag(ActivityTags.BarRow) and inPart(ActivityTags.Tools))
            rows.assertCountEquals(9)
            rows[8].assert(hasText("Other"))
            onNodeWithText("Tools, 365 runs").assertExists()
        }
        page(servers = report(Samples.full().put("workspaces", JSONArray()).put("toolRuns", JSONObject().put("overall", 0).put("leaders", JSONArray())))) {
            onNodeWithTag(ActivityTags.Projects).assertDoesNotExist()
            onNodeWithTag(ActivityTags.Tools).assertDoesNotExist()
        }
    }

    // ----- Split bars -----

    @Test fun tokenMixSplit() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        val split = onNode(hasTestTag(ActivityTags.Split) and inPart(ActivityTags.TokenMix))
        assertEquals("Token mix: 100 thousand new, 200 thousand written, 1.5 million cache read, 200 thousand cache stored.", split.description())
        split.assert(hasText("New")).assert(hasText("100k")).assert(hasText("Cache read")).assert(hasText("1.5M")).assert(hasText("Cache stored"))
    }

    @Test fun cacheNote() = page(
        servers = report(Samples.full().put("unitTotals", JSONObject().put("newUnits", 5).put("outUnits", 4).put("reusedUnits", 90).put("cacheStored", 1))),
    ) {
        onNode(hasText("Almost all of this is cache.") and inPart(ActivityTags.TokenMix)).assertExists()
    }

    @Test fun youSplits() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        val asked = onNode(hasText("Asked") and inPart(ActivityTags.You))
        assertEquals("Asked 45: On your phone by voice 3, On your phone otherwise 9, Elsewhere 33.", asked.description())
        asked.assert(hasText("45")).assert(hasText("33"))
        val approved = onNode(hasText("Approved") and inPart(ActivityTags.You))
        assertEquals("Approved 40: On your phone 25, On the server 15.", approved.description())
        onNode(hasText("Edited 64 files.") and inPart(ActivityTags.You)).assertExists()
    }

    @Test fun youLeavesOutZeros() {
        val zero = Samples.full()
            .put("prompted", JSONObject().put("overall", 0).put("viaApp", 0).put("spoken", 0))
            .put("decisions", JSONObject().put("overall", 1).put("onPhone", 1).put("onServer", 0))
        page(servers = report(zero)) {
            onAllNodesWithText("Asked").assertCountEquals(0)
            val approved = onNode(hasText("Approved") and inPart(ActivityTags.You))
            approved.assert(hasText("1"))
            assertEquals("Approved 1: On your phone 1.", approved.description())
            onAllNodesWithText("On the server").assertCountEquals(0)
        }
        page(servers = report(zero.put("decisions", JSONObject().put("overall", 0).put("onPhone", 0).put("onServer", 0)).put("distinctFilesChanged", 0))) {
            onNodeWithTag(ActivityTags.You).assertDoesNotExist()
        }
    }

    // ----- Sentences -----

    @Test fun limitsWording() {
        fun limits(s: Long, w: Long, m: Long) = JSONObject().put("shortWindow", s).put("weeklyWindow", w).put("modelWindow", m)
        page(servers = report(Samples.full().put("runOfDays", 1).put("limitsReached", limits(0, 2, 0)))) {
            onNodeWithText("You hit the weekly limit twice.").assertExists()
        }
        page(servers = report(Samples.full().put("limitsReached", limits(1, 0, 0)))) {
            onNodeWithText("You're on a 4-day run and hit the 5-hour limit once.").assertExists()
        }
        page(servers = report(Samples.full().put("runOfDays", 0).put("limitsReached", limits(0, 0, 0)).put("longestRun", JSONObject.NULL))) {
            onNodeWithTag(ActivityTags.Sentences).assertDoesNotExist()
        }
    }

    // ----- Period menu -----

    @Test fun periodMenu() {
        val juniper = FakeServer.reporting("juniper")
        page(servers = arrayOf(juniper)) {
            onNodeWithTag("title").assert(hasText("Your week"))
            val menu = onNodeWithTag(ActivityTags.Menu)
            menu.assert(hasText("This week", substring = true))
            assertEquals(Role.DropdownList, menu.role())
            assertEquals("Collapsed", menu.stateDescription())
            assertTrue(menu.getUnclippedBoundsInRoot().height >= 48.dp)
            menu.performClick()
            waitForIdle()
            assertEquals("Expanded", menu.stateDescription())
            for (label in listOf("Today", "This week", "Last 30 days", "This year", "All time")) {
                val item = onNode(hasText(label) and hasAnyAncestor(hasTestTag(ActivityTags.MenuList)))
                assertEquals(Role.RadioButton, item.role())
                assertTrue(item.getUnclippedBoundsInRoot().height >= 48.dp)
            }
            onNode(hasText("This week") and hasAnyAncestor(hasTestTag(ActivityTags.MenuList))).assertIsSelected()
            menuItem("This year").performClick()
            waitForIdle()
            onNodeWithTag(ActivityTags.MenuList).assertDoesNotExist()
            onNodeWithTag("title").assert(hasText("Your year"))
            onNodeWithTag(ActivityTags.Menu).assert(hasText("This year", substring = true))
            assertEquals(listOf(Period.Week, Period.Year), juniper.asked)
            val titles = mapOf("Today" to "Your day", "Last 30 days" to "Your month", "All time" to "All time")
            for ((label, title) in titles) {
                onNodeWithTag(ActivityTags.Menu).performClick()
                menuItem(label).performClick()
                waitForIdle()
                onNodeWithTag("title").assert(hasText(title))
            }
        }
    }

    // ----- Width -----

    @Test fun narrowIsOneColumn() = page(width = 600.dp, servers = arrayOf(FakeServer.reporting("juniper"))) {
        onNodeWithTag(ActivityTags.OneColumn).assertExists()
        onNodeWithTag(ActivityTags.TwoColumns).assertDoesNotExist()
        assertTrue(onNodeWithTag(ActivityTags.OneColumn).getUnclippedBoundsInRoot().width <= 560.dp)
        // In order: charts, then the bar lists, then the sentences, then the notes.
        val order = listOf(ActivityTags.Headline, ActivityTags.HoursChart, ActivityTags.TokensChart, ActivityTags.Projects,
            ActivityTags.TokenMix, ActivityTags.Tools, ActivityTags.Time, ActivityTags.You, ActivityTags.Sentences, ActivityTags.Notes)
        val tops = order.map { onNodeWithTag(it).getUnclippedBoundsInRoot().top }
        assertEquals(tops.sorted(), tops)
    }

    @Test fun wideIsTwoColumnsWithNotesUnderBoth() = page(width = 720.dp, servers = arrayOf(FakeServer.reporting("juniper"))) {
        onNodeWithTag(ActivityTags.TwoColumns).assertExists()
        onNodeWithTag(ActivityTags.OneColumn).assertDoesNotExist()
        for (tag in listOf(ActivityTags.Headline, ActivityTags.HoursChart, ActivityTags.TokensChart, ActivityTags.Peak)) {
            onNode(hasTestTag(tag) and inPart(ActivityTags.Left)).assertExists()
        }
        for (tag in listOf(ActivityTags.Projects, ActivityTags.TokenMix, ActivityTags.Tools, ActivityTags.Time, ActivityTags.You, ActivityTags.Sentences)) {
            onNode(hasTestTag(tag) and inPart(ActivityTags.Right)).assertExists()
        }
        val notes = onNodeWithTag(ActivityTags.Notes)
        notes.assert(inPart(ActivityTags.Left).not()).assert(inPart(ActivityTags.Right).not())
        val left = onNodeWithTag(ActivityTags.Left).getUnclippedBoundsInRoot()
        val right = onNodeWithTag(ActivityTags.Right).getUnclippedBoundsInRoot()
        assertEquals(left.top, right.top)
        assertTrue(notes.getUnclippedBoundsInRoot().top >= maxOf(left.bottom, right.bottom))
        assertEquals(right.top, onNodeWithTag(ActivityTags.Projects).getUnclippedBoundsInRoot().top)
        assertEquals(120.dp, onNodeWithTag(ActivityTags.HoursChart).getUnclippedBoundsInRoot().height)
    }

    @Test fun justUnderTheBreakIsOneColumn() = page(width = 719.dp, servers = arrayOf(FakeServer.reporting("juniper"))) {
        onNodeWithTag(ActivityTags.OneColumn).assertExists()
    }

    @Test fun veryWideIsCappedAndCentred() = page(width = 1700.dp, servers = arrayOf(FakeServer.reporting("juniper"))) {
        val cols = onNodeWithTag(ActivityTags.TwoColumns).getUnclippedBoundsInRoot()
        val host = onNodeWithTag("host").getUnclippedBoundsInRoot()
        assertTrue(cols.width <= 1200.dp)
        val leftGap = cols.left - host.left
        val rightGap = host.right - cols.right
        assertTrue((leftGap - rightGap).value in -1f..1f, "centred: $leftGap vs $rightGap")
    }

    // ----- Screen reader -----

    @Test fun partsReadInFullWords() = page(servers = arrayOf(FakeServer.reporting("juniper"))) {
        assertEquals("12 hours 3 minutes worked, 3 sessions, 2 million tokens.", onNodeWithTag(ActivityTags.Headline).description())
        onNode(hasContentDescription("The longest session was Fix the login, 3 hours in nebrio.")).assertExists()
        assertEquals("Counted from the history on juniper.", onNode(hasText("Counted from the history on juniper.")).description())
    }
}
