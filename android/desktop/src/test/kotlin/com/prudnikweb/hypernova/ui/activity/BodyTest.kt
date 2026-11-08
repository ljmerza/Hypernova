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
import androidx.compose.ui.test.runDesktopComposeUiTest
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
import org.json.JSONObject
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

    // ----- Loading, failure, stale -----

    @Test fun firstLoadIsCalm() {
        val gate = CompletableDeferred<Fetched>()
        page(servers = arrayOf(FakeServer("k1") { gate.await() })) {
            onNodeWithText("Adding it up…").assertExists()
            onAllNodesWithText("hours", substring = true).assertCountEquals(0)
            gate.complete(Fetched.Report(full()))
            waitForIdle()
            onNodeWithText("Adding it up…").assertDoesNotExist()
            onNodeWithText("12 hours").assertExists()
        }
    }

    @Test fun failureThenTryAgain() {
        val k1 = FakeServer("k1") { Fetched.Failed("Connection refused") }
        page(servers = arrayOf(k1)) {
            onNodeWithText("Couldn't get this report").assertExists()
            onNodeWithText("Connection refused").assertExists()
            val retry = onNodeWithTag(ActivityTags.Retry)
            assertEquals(Role.Button, retry.role())
            assertTrue(retry.getUnclippedBoundsInRoot().height >= 48.dp)
            k1.answer = { Fetched.Report(full()) }
            onNodeWithText("Try again").performClick()
            waitForIdle()
            onNodeWithText("Couldn't get this report").assertDoesNotExist()
            onNodeWithText("Claude put in").assertExists()
            assertEquals(2, k1.asked.size)
        }
    }

    @Test fun staleAnswerIsKeptWithASmallLine() {
        var clock = Samples.now
        val k1 = FakeServer.reporting("k1")
        page(servers = arrayOf(k1), clock = { clock }) {
            onNodeWithText("12 hours").assertExists()
            clock += 45_000
            k1.answer = { Fetched.Failed("timeout") }
            onNodeWithTag(ActivityTags.Menu).performClick()
            onNodeWithText("Today").performClick()
            waitForIdle()
            onNodeWithText("Couldn't get this report").assertExists() // the day has no older answer
            onNodeWithTag(ActivityTags.Menu).performClick()
            onNodeWithText("This week").performClick()
            waitForIdle()
            val time = Instant.ofEpochMilli(Samples.now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            onNodeWithText("Couldn't update this. Showing the numbers from $time.").assertExists()
            onNodeWithText("12 hours").assertExists()
        }
    }

    @Test fun tooOldWithOneSource() = page(servers = arrayOf(FakeServer("k1") { Fetched.TooOld })) {
        onNodeWithText("k1 needs an update to show this.").assertExists()
        onNodeWithText("Claude put in").assertDoesNotExist()
    }

    @Test fun combinedWarnings() = page(
        combined = true,
        servers = arrayOf(FakeServer.reporting("k1"), FakeServer("m3") { Fetched.Failed("x") }, FakeServer("z2") { Fetched.Failed("y") }),
    ) {
        onNodeWithText("m3 and z2 aren't responding, so they aren't counted.").assertExists()
        onNodeWithText("Counted from the history on all your servers.").assertExists()
        onNodeWithText("12 hours").assertExists() // only k1 is counted
    }

    // ----- Paragraphs -----

    @Test fun everyParagraphOfABusyWeek() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        onNodeWithText("Claude put in").assertExists()
        onNodeWithTag(ActivityTags.Hours, useUnmergedTree = true).assert(hasText("12 hours"))
        onNodeWithText("across 3 sessions, using 2M tokens.").assertExists()
        onNodeWithText("Most of it went to nebrio (5h 26m), then site (2h).").assertExists()
        onNodeWithText("Your biggest day was Saturday 24 October, at 5½ hours.").assertExists()
        onNodeWithText("The longest session was Fix the login, 3 hours in nebrio.").assertExists()
        onNodeWithText("You're on a 4-day run and hit a limit 3 times.").assertExists()
        onNodeWithTag(ActivityTags.Rule).assertExists()
        onNodeWithText(
            "You asked 45 times, 12 from your phone, 3 of them spoken. It ran 420 tools, mostly Bash, edited 64 files, and you approved 40 requests, 25 on your phone.",
        ).assertExists()
        onNodeWithText("Counted from the history on k1.").assertExists()
        onAllNodesWithText("·", substring = true).assertCountEquals(0)
    }

    @Test fun nothingRanLeavesOutTheRest() =
        page(servers = arrayOf(FakeServer.reporting("k1") { Samples.empty().toString() })) {
            onNodeWithText("Nothing ran this week.").assertExists()
            onAllNodesWithText("Most of it", substring = true).assertCountEquals(0)
            onAllNodesWithText("biggest day", substring = true).assertCountEquals(0)
            onAllNodesWithText("longest session", substring = true).assertCountEquals(0)
            onAllNodesWithText("You asked", substring = true).assertCountEquals(0)
            onNodeWithText("Show the details", substring = true).assertDoesNotExist()
            onAllNodesWithTag(ActivityTags.StripBar).assertCountEquals(30)
        }

    @Test fun headlineWithBothAgents() = page(
        servers = arrayOf(FakeServer.reporting("k1") {
            Samples.full().put(
                "perAgent",
                JSONObject().put("claude", Samples.agent(5 * Samples.H + 10 * Samples.M)).put("codex", Samples.agent(Samples.H + 20 * Samples.M)),
            ).toString()
        }),
    ) {
        onNodeWithText("Your agents put in").assertExists()
        onNodeWithText("Claude 5h 10m and Codex 1h 20m.").assertExists()
    }

    @Test fun biggestDayNotForToday() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        onNodeWithText("Your biggest day", substring = true).assertExists()
        onNodeWithTag(ActivityTags.Menu).performClick()
        onNodeWithText("Today").performClick()
        waitForIdle()
        onNodeWithText("Your biggest day", substring = true).assertDoesNotExist()
        onNodeWithText("12 hours").assertExists()
    }

    // ----- The strip -----

    @Test fun stripTapShowsTheDayWithoutMovingAnything() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        onAllNodesWithTag(ActivityTags.StripBar).assertCountEquals(30)
        onNodeWithTag(ActivityTags.StripLine).assertDoesNotExist()
        val stripBefore = onNodeWithTag(ActivityTags.Strip).getUnclippedBoundsInRoot()
        val ruleBefore = onNodeWithTag(ActivityTags.Rule).getUnclippedBoundsInRoot()
        onAllNodesWithTag(ActivityTags.StripBar)[27].performClick()
        waitForIdle()
        onNodeWithTag(ActivityTags.StripLine).assert(hasText("Sun 25 Oct: 5h 26m and 2M tokens."))
        assertEquals(stripBefore, onNodeWithTag(ActivityTags.Strip).getUnclippedBoundsInRoot())
        assertEquals(ruleBefore, onNodeWithTag(ActivityTags.Rule).getUnclippedBoundsInRoot())
        onAllNodesWithTag(ActivityTags.StripBar)[27].assertIsSelected()
        onAllNodesWithTag(ActivityTags.StripBar)[0].performClick()
        onNodeWithTag(ActivityTags.StripLine).assert(hasText("Mon 28 Sep: nothing ran."))
        onAllNodesWithTag(ActivityTags.StripBar)[27].assertIsNotSelected()
        onAllNodesWithTag(ActivityTags.StripBar)[0].performClick()
        onNodeWithTag(ActivityTags.StripLine).assertDoesNotExist()
        assertEquals(ruleBefore, onNodeWithTag(ActivityTags.Rule).getUnclippedBoundsInRoot())
    }

    @Test fun stripHover() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        onAllNodesWithTag(ActivityTags.StripBar)[29].performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithTag(ActivityTags.StripLine).assert(hasText("Tue 27 Oct: 2h and 2M tokens."))
    }

    @Test fun stripSemantics() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        assertEquals(
            "The last 30 days, one bar a day. The busiest was Sunday 25 October, at 5 hours 26 minutes.",
            onNodeWithTag(ActivityTags.Strip).description(),
        )
        assertEquals("Sunday 25 October: 5 hours 26 minutes and 2 million tokens.", onAllNodesWithTag(ActivityTags.StripBar)[27].description())
        assertEquals(Role.Button, onAllNodesWithTag(ActivityTags.StripBar)[27].role())
        assertTrue(onAllNodesWithTag(ActivityTags.StripBar)[0].getUnclippedBoundsInRoot().height >= 48.dp)
    }

    @Test fun emptyStrip() = page(servers = arrayOf(FakeServer.reporting("k1") { Samples.empty().toString() })) {
        assertEquals("The last 30 days, one bar a day: nothing ran.", onNodeWithTag(ActivityTags.Strip).description())
        onAllNodesWithTag(ActivityTags.StripBar)[29].performClick()
        onNodeWithTag(ActivityTags.StripLine).assert(hasText("Tue 27 Oct: nothing ran."))
    }

    // ----- Expandable parts -----

    private fun ComposeUiTest.checkToggle(label: String, revealed: String) {
        val toggle = onNode(hasText(label, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))
        assertEquals(Role.Button, toggle.role())
        assertEquals("Collapsed", toggle.stateDescription())
        assertTrue(toggle.getUnclippedBoundsInRoot().height >= 48.dp)
        onAllNodesWithText(revealed, substring = true).assertCountEquals(0)
        toggle.performClick()
        waitForIdle()
        assertEquals("Expanded", toggle.stateDescription())
        onAllNodesWithText(revealed, substring = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty(), revealed) }
        toggle.performClick()
        waitForIdle()
        assertEquals("Collapsed", toggle.stateDescription())
        onAllNodesWithText(revealed, substring = true).assertCountEquals(0)
    }

    @Test fun expandableParts() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        checkToggle("See all 3 projects", "6 sessions and 2.9M tokens")
        checkToggle("Which limits", "The 5-hour window")
        checkToggle("Show the details", "Hours worked")
    }

    @Test fun expandablePartsWithMotion() = page(look = testLook.copy(reducedMotion = false), servers = arrayOf(FakeServer.reporting("k1"))) {
        checkToggle("Show the details", "Cache read")
    }

    @Test fun detailsContent() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        onNode(hasText("Show the details", substring = true)).performClick()
        waitForIdle()
        onNodeWithText("12h 3m").assertExists()
        onNodeWithText("1,500,000").assertExists()
        onNode(hasContentDescription("Hours worked, 12 hours 3 minutes")).assertExists()
        onNodeWithText("Agents started").assertExists()
        onNodeWithTag(ActivityTags.Details).assertExists()
    }

    @Test fun twoProjectsHaveNoList() = page(
        servers = arrayOf(FakeServer.reporting("k1") {
            Samples.full().put("projects", org.json.JSONArray().put(Samples.project("a", Samples.H)).put(Samples.project("b", Samples.M))).toString()
        }),
    ) {
        onNodeWithText("Most of it went to a (1h), then b (1m).").assertExists()
        onAllNodesWithText("See all", substring = true).assertCountEquals(0)
    }

    // ----- Period menu -----

    @Test fun periodMenu() {
        val k1 = FakeServer.reporting("k1")
        page(servers = arrayOf(k1)) {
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
            onNodeWithText("This year").performClick()
            waitForIdle()
            onNodeWithTag(ActivityTags.MenuList).assertDoesNotExist()
            onNodeWithTag("title").assert(hasText("Your year"))
            onNodeWithTag(ActivityTags.Menu).assert(hasText("This year", substring = true))
            assertEquals(listOf(Period.Week, Period.Year), k1.asked)
            val titles = mapOf("Today" to "Your day", "Last 30 days" to "Your month", "All time" to "All time")
            for ((label, title) in titles) {
                onNodeWithTag(ActivityTags.Menu).performClick()
                onNodeWithText(label).performClick()
                waitForIdle()
                onNodeWithTag("title").assert(hasText(title))
            }
        }
    }

    // ----- Width -----

    @Test fun narrowIsOneColumn() = page(width = 600.dp, servers = arrayOf(FakeServer.reporting("k1"))) {
        onNodeWithTag(ActivityTags.OneColumn).assertExists()
        onNodeWithTag(ActivityTags.TwoColumns).assertDoesNotExist()
        assertTrue(onNodeWithTag(ActivityTags.OneColumn).getUnclippedBoundsInRoot().width <= 560.dp)
    }

    @Test fun wideIsTwoColumns() = page(width = 720.dp, servers = arrayOf(FakeServer.reporting("k1"))) {
        onNodeWithTag(ActivityTags.TwoColumns).assertExists()
        onNodeWithTag(ActivityTags.OneColumn).assertDoesNotExist()
        onNode(hasTestTag(ActivityTags.Headline) and hasAnyAncestor(hasTestTag(ActivityTags.Left))).assertExists()
        onNode(hasText("Most of it", substring = true) and hasAnyAncestor(hasTestTag(ActivityTags.Left))).assertExists()
        onNode(hasTestTag(ActivityTags.Strip) and hasAnyAncestor(hasTestTag(ActivityTags.Right))).assertExists()
        onNode(hasText("You asked", substring = true) and hasAnyAncestor(hasTestTag(ActivityTags.Right))).assertExists()
        val strip = onNodeWithTag(ActivityTags.Strip).getUnclippedBoundsInRoot()
        val right = onNodeWithTag(ActivityTags.Right).getUnclippedBoundsInRoot()
        assertEquals(right.top, strip.top) // across the top of the right column
    }

    @Test fun veryWideIsCappedAndCentred() = page(width = 1700.dp, servers = arrayOf(FakeServer.reporting("k1"))) {
        val cols = onNodeWithTag(ActivityTags.TwoColumns).getUnclippedBoundsInRoot()
        val host = onNodeWithTag("host").getUnclippedBoundsInRoot()
        assertTrue(cols.width <= 1200.dp)
        val leftGap = cols.left - host.left
        val rightGap = host.right - cols.right
        assertTrue((leftGap - rightGap).value in -1f..1f, "centred: $leftGap vs $rightGap")
    }

    // ----- Screen reader -----

    @Test fun paragraphsReadInFullWords() = page(servers = arrayOf(FakeServer.reporting("k1"))) {
        assertEquals("Claude put in 12 hours across 3 sessions, using 2 million tokens.", onNodeWithTag(ActivityTags.Headline).description())
        onNode(hasContentDescription("Most of it went to nebrio, 5 hours 26 minutes, then site, 2 hours.")).assertExists()
        onNode(hasContentDescription("Your biggest day was Saturday 24 October, at 5 and a half hours.")).assertExists()
    }
}
