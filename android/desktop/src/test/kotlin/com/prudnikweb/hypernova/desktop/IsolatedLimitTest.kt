package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.platform
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * "Isolated sessions at once" on the desktop's Isolated sessions page (owner, 2026-12-20), through the real screen, the real hub
 * and a [FakeDaemon] that answers as the server does (protocol/fixtures): a slider with five stops, 1, 3, 5, 10 and Unlimited,
 * that snaps to each, says its value, sets the server, goes back when the server refuses, and isn't there for an older server.
 * The page is the phone's own (`ui.settings.IsolatedSettings`); the slider is the kit's `StopSliderRow`.
 */
@OptIn(ExperimentalTestApi::class)
class IsolatedLimitTest {
    private lateinit var d: FakeDaemon
    private lateinit var ready: JSONObject
    private val sent = mutableListOf<JSONObject>()
    private var refuse: String? = null

    private fun fixture(name: String): JSONObject = JSONObject(File("../../protocol/fixtures/$name.json").readText())
    private fun word(s: Str) = DesktopStrings.text(s)
    private fun field(name: String): JSONObject = (0 until ready.getJSONArray("fields").length()).map { ready.getJSONArray("fields").getJSONObject(it) }.first { it.getString("field") == name }
    private val heading = "Isolated sessions at once"
    private val title get() = word(Str.iso_settings_title)

    @Before fun fresh() {
        DesktopRig.reset()
        shell.settings = false
        DesktopRig.allowSlowCpu()
        platform.storage.prefs("hypernova").edit().clear().apply()
        sent.clear()
        refuse = null
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "An old one")))
        ready = fixture("rest-isolated-setup").put("isReady", true)
        ready.remove("obstacle")
        ready.remove("guidance")
        d.on("GET", IsolatedCalls.SETUP) { json(200, ready) }
        d.on("PUT", IsolatedCalls.SETUP) { req ->
            sent += req.json
            val why = refuse
            if (why != null) FakeDaemon.refusal(400, "setting_wrong", why)
            else {
                field(req.json.getString("field")).put("setTo", req.json.get("setTo"))
                json(200, ready)
            }
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        shell.settings = false
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.openPage() {
        onNodeWithTextClick(Ui.desk_settings.text())
        until("the server was asked") { d.count("GET", IsolatedCalls.SETUP) > 0 }
        val row = hasText(title) and hasClickAction() and !SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Switch)
        until("the row") { onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        onNode(row).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.onNodeWithTextClick(text: String) {
        onNode(hasText(text) and hasClickAction()).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.slider(): SemanticsNodeInteraction =
        onNode(hasContentDescription(heading) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))

    private fun ComposeUiTest.sliders() = onAllNodes(hasContentDescription(heading) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes()

    private fun ComposeUiTest.onPage() {
        up()
        openPage()
        until("the slider") { sliders().isNotEmpty() }
        slider().performScrollTo()
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.says(words: String) {
        val got = fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
        assertEquals(words, got)
    }

    private fun SemanticsNodeInteraction.at(): Int = fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.roundToInt()

    /** The x, inside the slider's own node, of stop [i], and the y of its middle. */
    private fun ComposeUiTest.stopAt(i: Int, plus: Float = 0f): Offset {
        val n = slider().fetchSemanticsNode()
        val inset = 34f * density.density
        val step = (n.size.width - 2 * inset) / 4
        return Offset(inset + i * step + plus * step, n.size.height / 2f)
    }

    private fun ComposeUiTest.stateIs(words: String) = until("the slider says $words") { runCatching { slider().says(words) }.isSuccess }
    private fun ComposeUiTest.valueBeside(words: String) = until("$words beside it") { onAllNodes(hasText(words)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun theSliderIsOnTheIsolatedPageWithFiveStopsAndOneInForce() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        assertEquals(1, sliders().size)
        slider().assertIsEnabled()
        val info = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0f..4f, info.range)
        assertEquals(3, info.steps)
        assertEquals(0, slider().at())
        slider().says("1 at once")
        // Its value is said beside it, and the server's own words for the setting are on the row.
        valueBeside("1 at once")
        until("the server's words") { onAllNodes(hasText("Lowering it stops none", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(sent.isEmpty())
    }

    @Test fun aClickAnywhereOnTheTrackGoesToTheNearestStopAndNeverBetween() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        // Just past stop 1 and just before stop 2, a hair either side of the middle between them.
        slider().performMouseInput { click(stopAt(1, 0.4f)) }
        until("the call") { sent.size == 1 }
        assertEquals(3, sent.last().getInt("setTo"))
        stateIs("3 at once")
        slider().performMouseInput { click(stopAt(1, 0.6f)) }
        until("the second call") { sent.size == 2 }
        assertEquals(5, sent.last().getInt("setTo"))
        stateIs("5 at once")
        // Past both ends, still a stop.
        slider().performMouseInput { click(Offset(1f, stopAt(0).y)) }
        until("the third call") { sent.size == 3 }
        assertEquals(1, sent.last().getInt("setTo"))
        slider().performMouseInput { click(Offset(slider().fetchSemanticsNode().size.width - 1f, stopAt(0).y)) }
        until("the fourth call") { sent.size == 4 }
        assertEquals("unlimited", sent.last().getString("setTo"))
        stateIs(word(Str.iso_limit_unlimited))
        // Only ever one of the five, whatever was done.
        assertTrue(sent.all { it.getString("field") == "isolatedCommandLimit" && it.get("setTo") in listOf(1, 3, 5, 10, "unlimited") })
        // A click on the stop already in force asks nothing.
        slider().performMouseInput { click(stopAt(4)) }
        waitForIdle()
        assertEquals(4, sent.size)
    }

    @Test fun aDragShowsTheNearestStopAndAsksTheServerOnceAtItsEnd() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        slider().performTouchInput {
            down(stopAt(0))
            moveTo(stopAt(1, 0.45f))
            moveTo(stopAt(2, 0.3f))
            moveTo(stopAt(3, 0.45f))
        }
        waitForIdle()
        // Still going: nothing asked, nothing between two stops.
        assertTrue(sent.isEmpty())
        slider().performTouchInput { up() }
        until("the call") { sent.size == 1 }
        assertEquals(10, sent.single().getInt("setTo"))
        stateIs("10 at once")
    }

    @Test fun theArrowsHomeAndEndMoveItOnceItHasTheKeys() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        slider().requestFocus()
        slider().performKeyInput { pressKey(Key.DirectionRight) }
        until("3") { sent.size == 1 }
        assertEquals(3, sent.last().getInt("setTo"))
        stateIs("3 at once")
        slider().performKeyInput { pressKey(Key.MoveEnd) }
        until("unlimited") { sent.size == 2 }
        assertEquals("unlimited", sent.last().getString("setTo"))
        stateIs(word(Str.iso_limit_unlimited))
        slider().performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals("nothing past the last", 2, sent.size)
        slider().performKeyInput { pressKey(Key.DirectionLeft) }
        until("10") { sent.size == 3 }
        assertEquals(10, sent.last().getInt("setTo"))
        slider().performKeyInput { pressKey(Key.MoveHome) }
        until("1") { sent.size == 4 }
        assertEquals(1, sent.last().getInt("setTo"))
        stateIs("1 at once")
    }

    @Test fun aScreenReaderHearsItsNameAndValueAndCanStepIt() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        slider().says("1 at once")
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        until("5") { sent.size == 1 }
        assertEquals(5, sent.single().getInt("setTo"))
        stateIs("5 at once")
        // A value between two stops is the nearest stop, never a place between.
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(3.4f) }
        until("a second call") { sent.size == 2 }
        assertEquals(10, sent.last().getInt("setTo"))
        // The value as the app says it, beside the slider and to a reader: the words of "Str".
        valueBeside("10 at once")
    }

    @Test fun whenTheServerRefusesItGoesBackAndSaysWhy() = runDesktopComposeUiTest(1200, 1000) {
        onPage()
        refuse = "Isolated sessions at once is 1, 3, 5, 10 or unlimited."
        slider().performMouseInput { click(stopAt(2)) }
        until("the refusal said") { onAllNodes(hasText(refuse!!, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, sent.size)
        assertEquals(5, sent.single().getInt("setTo"))
        // Back where the server has it.
        stateIs("1 at once")
        assertEquals(0, slider().at())
        onAllNodes(hasText(word(Str.iso_settings_failed))).fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
        // And it can be set again once the server takes it.
        refuse = null
        slider().performMouseInput { click(stopAt(2)) }
        until("the second call") { sent.size == 2 }
        stateIs("5 at once")
    }

    @Test fun anOlderServerHasNoSlider() = runDesktopComposeUiTest(1200, 1000) {
        val old = fixture("rest-isolated-setup").put("isReady", true)
        old.remove("obstacle")
        old.remove("guidance")
        val fields = old.getJSONArray("fields")
        val kept = JSONArray()
        for (i in 0 until fields.length()) if (fields.getJSONObject(i).getString("field") != "isolatedCommandLimit") kept.put(fields.getJSONObject(i))
        old.put("fields", kept)
        d.on("GET", IsolatedCalls.SETUP) { json(200, old) }
        up()
        openPage()
        until("the page") { onAllNodes(hasText("Allow starting from the server")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, sliders().size)
        assertEquals(0, onAllNodes(hasText(heading)).fetchSemanticsNodes().size)
    }

    private fun ComposeUiTest.pictures(name: String, stop: Int) {
        field("isolatedCommandLimit").put("setTo", listOf(1, 3, 5, 10, "unlimited")[stop])
        onPage()
        // The page's end, where the row is, with the whole row in the picture.
        onAllNodes(androidx.compose.ui.test.hasScrollAction()).onLast().performTouchInput { swipeUp() }
        waitForIdle()
        render("isolated-limit-$name")
    }

    // The page keeps its 640dp column in any window (IsolatedSettingsPane), so the row is as wide in all three.
    @Test fun drawnInAWideWindow() = runDesktopComposeUiTest(1600, 900) { pictures("wide", 1) }
    @Test fun drawnInAnOrdinaryWindow() = runDesktopComposeUiTest(1200, 800) { pictures("ordinary", 4) }
    @Test fun drawnInANarrowWindow() = runDesktopComposeUiTest(600, 700) { pictures("narrow", 3) }
}
