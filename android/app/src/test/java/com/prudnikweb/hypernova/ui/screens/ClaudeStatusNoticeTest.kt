package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ClaudeStatus
import com.prudnikweb.hypernova.data.ClaudeStatusBook
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.StatusProblem
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.home.ClaudeStatusNotice
import com.prudnikweb.hypernova.ui.home.claudeStatusCard
import com.prudnikweb.hypernova.ui.home.claudeStatusHubs
import com.prudnikweb.hypernova.ui.settings.ClaudeStatusClock
import com.prudnikweb.hypernova.ui.settings.SettingsLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's notice that a server's Claude Code reports problems (ui/home/ClaudeStatusNotice.kt): what it says and opens, that a
 * swipe puts it away until the problems change, and how often Home asks a server by itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h900dp")
class ClaudeStatusNoticeTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val spy = AppSpy()
    private var clock = 1_800_000_000_000L

    @Before fun setUp() {
        ClaudeStatusBook.forget()
        ClaudeStatusBook.keyOf = { (it as? StatusHub)?.server ?: it.computer.name }
        ClaudeStatusClock.now = { clock }
        SettingsLink.served()
    }

    @After fun tearDown() {
        for (s in listOf("vega", "atlas")) CalloutStore.restore("claude-status:$s")
        ClaudeStatusBook.forget()
        ClaudeStatusClock.now = { System.currentTimeMillis() }
        SettingsLink.served()
    }

    private val problems: ClaudeStatus get() = ClaudeStatus.wire(ScreenFixtures.json("rest-agent-status"))

    @Test fun itSaysHowManyAndShowOpensTheServersClaudeCodePart() {
        val hub = StatusHub()
        ClaudeStatusBook.put(hub, ClaudeStatusBook.Entry(status = problems))
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 0.85f)) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp)) { ClaudeStatusNotice(hub) }
                }
            }
        }
        rule.waitForIdle()
        val title = context.resources.getQuantityString(R.plurals.ccs_notice_title, 9, 9, "vega")
        rule.onNodeWithText(title).assertExists()
        rule.onNodeWithText(str(R.string.ccs_notice_line)).assertExists()
        rule.snap("claude_status_notice")
        rule.onNodeWithText(str(R.string.ccs_notice_open)).performClick()
        assertEquals(SettingsLink.CLAUDE_CODE, SettingsLink.due())
        assertEquals("vega", SettingsLink.server)
    }

    @Test fun swipedAwayItStaysAwayUntilTheProblemsChange() {
        val hub = StatusHub()
        ClaudeStatusBook.put(hub, ClaudeStatusBook.Entry(status = problems, askedAt = clock))
        var shown by mutableStateOf(emptyList<Station>())
        rule.setContent { Harness(spy) { shown = claudeStatusHubs(listOf(hub)) } }
        rule.waitForIdle()
        assertEquals(listOf(hub), shown)
        CalloutStore.hide(claudeStatusCard(hub), problems.problemsKey)
        CalloutStore.finalise(claudeStatusCard(hub))
        rule.waitForIdle()
        assertEquals(emptyList<Station>(), shown)
        // The same problems read again: still away.
        ClaudeStatusBook.put(hub, ClaudeStatusBook.Entry(status = problems.copy(at = clock + 1), askedAt = clock))
        rule.waitForIdle()
        assertEquals(emptyList<Station>(), shown)
        // One of them fixed: back.
        ClaudeStatusBook.put(hub, ClaudeStatusBook.Entry(status = problems.copy(problems = problems.problems.drop(1)), askedAt = clock))
        rule.waitForIdle()
        assertEquals(listOf(hub), shown)
        // None left: gone.
        ClaudeStatusBook.put(hub, ClaudeStatusBook.Entry(status = problems.copy(problems = emptyList<StatusProblem>()), askedAt = clock))
        rule.waitForIdle()
        assertEquals(emptyList<Station>(), shown)
    }

    @Test fun homeAsksAConnectedServerOnceAndNotAgainForHalfAnHour() {
        val vega = StatusHub("vega")
        val atlas = StatusHub("atlas", DemoStation(link = Reach(ReachState.Cut)))
        var hubs by mutableStateOf(listOf<Station>(vega, atlas))
        var shown by mutableStateOf(emptyList<Station>())
        rule.setContent { Harness(spy) { shown = claudeStatusHubs(hubs) } }
        rule.waitForIdle()
        assertEquals(listOf("GET /api/engines/health-report?engine=claude"), vega.calls)
        assertEquals("a server that isn't connected isn't asked", emptyList<String>(), atlas.calls)
        assertEquals(listOf<Station>(vega), shown)
        // Home drawn again within the half hour: no new ask.
        clock += ClaudeStatusBook.HOME_EVERY_MS - 1
        hubs = listOf(atlas, vega)
        rule.waitForIdle()
        hubs = listOf(vega, atlas)
        rule.waitForIdle()
        assertEquals(1, vega.calls.size)
    }
}
