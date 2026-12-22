package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.activity.Samples
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.main
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.ui.activity.ActivityTags
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What the desktop's Statistics page does with its server: the real screen over [FakeDaemon] on real mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class ActivityPaneTest {
    private lateinit var d: FakeDaemon
    private var second: FakeDaemon? = null

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = emptyList())
    }

    @After fun tearDown() {
        main { shell.statsAll = false }
        DesktopRig.reset()
        d.close()
        second?.close()
    }

    private fun ComposeUiTest.opened() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        main { shell.page = Page.Statistics }
        waitForIdle()
    }

    private fun ComposeUiTest.untilReport() = until("the report") {
        onAllNodesWithTag(ActivityTags.Hours, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun itAsksTheServerForTheWeekAndShowsTheReport() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/api/stats") { json(200, Samples.full()) }
        opened()
        untilReport()
        assertEquals("span=last7", d.calls("GET", "/api/stats").last().query)
        onNodeWithText("Your week").assertExists()
    }

    @Test fun aServerWithoutTheReportNeedsAnUpdate() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/api/stats") { json(404, JSONObject()) }
        opened()
        until("it says so") { onAllNodesWithText("vega needs an update to show this.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun allServersAsksEveryOneAndAddsThemUp() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/api/stats") { json(200, Samples.full()) }
        val e = FakeDaemon("atlas", lan = true).also { second = it }
        e.snapshot = snapshot("atlas", sessions = emptyList())
        e.on("GET", "/api/stats") { json(200, Samples.full()) }
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers") { Kernel.statuses.size == 2 }
        waitForIdle()
        main {
            shell.page = Page.Statistics
            shell.statsAll = true
        }
        untilReport()
        assertTrue(d.count("GET", "/api/stats") >= 1)
        assertTrue(e.count("GET", "/api/stats") >= 1)
        until("the note") { onAllNodesWithText("Counted from the history on all your servers.").fetchSemanticsNodes().isNotEmpty() }
    }
}
