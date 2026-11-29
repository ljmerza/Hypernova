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
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.ui.home.AllHistoryTab
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HistoryTab
import com.prudnikweb.hypernova.ui.session.TimePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * History (FEATURES Y1): ended sessions under their day,
 * each opening what it is, a session's tap starting nothing; and the session sheet's TIME part (S11), checked by its words, never
 * pictured (its Started is a wall-clock time).
 */
@RunWith(RobolectricTestRunner::class)
class HistoryTabTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private fun ended(id: String, name: String, agoMin: Long): Chat =
        Samples.session(id, name, ChatState.Idle, agoMin).copy(stage = ChatStage.Ended)

    @Test fun endedSessionsByDay() {
        val hub = DemoStation(
            sessions = Samples.sessions() + listOf(
                ended("h-today", "Tidy the README", 1),
                ended("h-yday", "Port the plugin", 24 * 60),
            ),
        )
        val opened = mutableListOf<String>()
        rule.setContent { Harness(spy) { HistoryTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = { opened += it }) } }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.history_today)).assertExists()
        rule.onNodeWithText(str(R.string.history_yesterday)).assertExists()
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
        rule.setContent { Harness(spy) { HistoryTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {}) } }
        rule.waitForIdle()
        assertEquals(2, rule.onAllNodes(hasText(str(R.string.console_tag_end)), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun allServersOpensOnTheRowsOwnComputerAndStartsNothingLinkedOrNot() {
        val z2 = DemoStation(sessions = listOf(ended("h-z2", "Removed on z2", 1)))
        val k1 = DemoStation(sessions = listOf(ended("h-k1", "Removed on k1", 2)), link = Reach(ReachState.Reconnecting))
        val opened = mutableListOf<Pair<String, String>>()
        val e = Everywhere(
            servers = listOf(ServerStatus("z2", "z2", ReachState.Connected, needsYou = 0, active = true) to z2, ServerStatus("k1", "k1", ReachState.Reconnecting, needsYou = 0, active = false) to k1),
            pickedName = "z2", onOpen = { s, id -> opened += s to id }, onNewSession = {},
        )
        rule.setContent { Harness(spy) { AllHistoryTab(e, top = 0.dp, bottom = 0.dp, now = Samples.NOW) } }
        rule.onNodeWithText("Removed on z2").performClick()
        rule.onNodeWithText("Removed on k1").performClick()
        rule.waitForIdle()
        assertEquals(listOf("z2" to "h-z2", "k1" to "h-k1"), opened)
        assertTrue(z2.calls.isEmpty())
        assertTrue(k1.calls.isEmpty())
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
                Samples.session("h-infra", "Rotate the certificates", ChatState.Idle, 90, project = "infra").copy(stage = ChatStage.Ended),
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
                        HistoryTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.snap("kit_history_over_chart")
    }

    @Test fun nothingEndedYetSaysSo() {
        rule.setContent { Harness(spy) { HistoryTab(DemoStation(), top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {}) } }
        rule.onNodeWithText(str(R.string.history_empty)).assertExists()
    }

    @Test fun theSessionTabsTimeSaysHowLongItHasRunAndWhenItLastDidSomething() {
        val s = Samples.sessions().first { it.ref == Samples.MID }
        rule.setContent { Harness(spy) { TimePart(s) } }
        rule.onNodeWithText(str(R.string.session_sheet_started)).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_running_for)).assertExists()
        rule.onNodeWithText(formatDuration(context.resources, 90 * 60_000L)).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_last_activity)).assertExists()
        rule.onNodeWithText(str(R.string.done_ago_minutes, 20)).assertExists()
    }
}
