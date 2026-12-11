package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.home.AllHistoryTab
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.PastTab
import com.prudnikweb.hypernova.ui.session.TimePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * History: ended sessions under their day,
 * each opening what it is, a session's tap starting nothing; and the session sheet's TIME part, checked by its words, never
 * pictured (its Started is a wall-clock time).
 */
@RunWith(RobolectricTestRunner::class)
class HistoryTabTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private fun ended(id: String, name: String, agoMin: Long): Chat =
        Samples.session(id, name, ChatState.Resting, agoMin).copy(stage = ChatStage.Over)

    @Test fun endedSessionsByDay() {
        val hub = DemoStation(
            sessions = Samples.sessions() + listOf(
                ended("h-today", "Tidy the README", 1),
                ended("h-yday", "Port the plugin", 24 * 60),
            ),
        )
        val opened = mutableListOf<String>()
        rule.setContent { Harness(spy) { PastTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = { opened += it }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.past_today)).assertExists()
        rule.onNodeWithText(str(R.string.past_yesterday)).assertExists()
        // Only ended sessions: none of Home's live ones.
        rule.onNodeWithText("Fix the build").assertDoesNotExist()
        rule.onNodeWithText("Tidy the README").performClick()
        rule.waitForIdle()
        assertEquals(listOf("h-today"), opened)
        assertTrue("a tap opens it to read, and starts nothing", hub.calls.isEmpty())
    }

    /** History isn't grouped, so its cards keep the state's tag (owner, 2026-11-15: only Home's grouped cards lost it). */
    @Test fun historyCardsKeepTheStateTag() {
        val hub = DemoStation(sessions = listOf(ended("h-today", "Tidy the README", 1), ended("h-yday", "Port the plugin", 24 * 60)))
        rule.setContent { Harness(spy) { PastTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {}) } }
        rule.waitForIdle()
        assertEquals(2, rule.onAllNodes(hasText(str(R.string.console_tag_end)), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun allServersOpensOnTheRowsOwnComputerAndStartsNothingLinkedOrNot() {
        val vega = DemoStation(sessions = listOf(ended("h-vega", "Removed on vega", 1)))
        val juniper = DemoStation(sessions = listOf(ended("h-juniper", "Removed on juniper", 2)), link = Reach(ReachState.Reopening))
        val opened = mutableListOf<Pair<String, String>>()
        val e = Everywhere(
            servers = listOf(ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true) to vega, ServerStatus("juniper", "juniper", ReachState.Reopening, needsYou = 0, active = false) to juniper),
            pickedName = "vega", onOpen = { s, id -> opened += s to id }, onNewSession = {},
        )
        rule.setContent { Harness(spy) { AllHistoryTab(e, top = 0.dp, bottom = 0.dp, now = Samples.NOW) } }
        rule.onNodeWithText("Removed on vega").performClick()
        rule.onNodeWithText("Removed on juniper").performClick()
        rule.waitForIdle()
        assertEquals(listOf("vega" to "h-vega", "juniper" to "h-juniper"), opened)
        assertTrue(vega.calls.isEmpty())
        assertTrue(juniper.calls.isEmpty())
    }

    /**
     * History as the owner sees it (docs/DESIGN.md, "The kit"): over the star chart, at the owner's width (about 378dp) and
     * small text size (0.85), with two projects, a long title and two days.
     */
    @org.robolectric.annotation.Config(qualifiers = "w378dp-h1100dp")
    @Test fun overTheChart() {
        val hub = DemoStation(
            sessions = Samples.sessions() + listOf(
                ended("h-today", "Tidy the README", 1),
                ended("h-long", "Find out why the release workflow skips the Mac packages when a tag is pushed twice", 40),
                Samples.session("h-infra", "Rotate the certificates", ChatState.Resting, 90, project = "infra").copy(stage = ChatStage.Over),
                ended("h-yday", "Port the plugin", 24 * 60),
            ),
        )
        rule.setContent {
            Harness(spy) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        com.prudnikweb.hypernova.ui.fx.AtlasBackground(
                            0.2f, androidx.compose.ui.Modifier.fillMaxSize(),
                            chart = com.prudnikweb.hypernova.ui.fx.AtlasChart(), clock = { 1_794_000_000_000L },
                        )
                        PastTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.snap("kit_history_over_chart")
    }

    @Test fun nothingEndedYetSaysSo() {
        rule.setContent { Harness(spy) { PastTab(DemoStation(), top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {}) } }
        rule.onNodeWithText(str(R.string.past_blank)).assertExists()
    }

    @Test fun theSessionTabsTimeSaysHowLongItHasRunAndWhenItLastDidSomething() {
        val s = Samples.sessions().first { it.ref == Samples.MID }
        rule.setContent { Harness(spy) { TimePart(s) } }
        rule.onNodeWithText(str(R.string.session_sheet_started)).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_running_for)).assertExists()
        rule.onNodeWithText(durationWords(context.resources, 90 * 60_000L)).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_last_activity)).assertExists()
        rule.onNodeWithText(str(R.string.done_ago_minutes, 20)).assertExists()
    }
}
