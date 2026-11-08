package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.data.activity.Samples
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.App
import com.prudnikweb.hypernova.ui.activity.ActivityTags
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
        d = FakeDaemon("z2", lan = true)
        d.snapshot = snapshot("z2", sessions = emptyList())
    }

    @After fun tearDown() {
        main { shell.statsAll = false }
        DesktopRig.reset()
        d.close()
        second?.close()
    }

    private fun ComposeUiTest.opened() {
        setContent { App(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        main { shell.page = Page.Statistics }
        waitForIdle()
    }

    private fun ComposeUiTest.untilReport() = until("the report") {
        onAllNodesWithTag(ActivityTags.Hours, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun itAsksTheServerForTheWeekAndShowsTheReport() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/v2/activity") { json(200, Samples.full()) }
        opened()
        untilReport()
        assertEquals("period=week", d.calls("GET", "/v2/activity").last().query)
        onNodeWithText("Your week").assertExists()
    }

    @Test fun aServerWithoutTheReportNeedsAnUpdate() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/v2/activity") { json(404, JSONObject()) }
        opened()
        until("it says so") { onAllNodesWithText("z2 needs an update to show this.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun allServersAsksEveryOneAndAddsThemUp() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/v2/activity") { json(200, Samples.full()) }
        val e = FakeDaemon("gym", lan = true).also { second = it }
        e.snapshot = snapshot("gym", sessions = emptyList())
        e.on("GET", "/v2/activity") { json(200, Samples.full()) }
        setContent { App(shell, reduced = true) }
        pairedWith(d)
        pairedWith(e)
        until("two servers") { Core.statuses.size == 2 }
        waitForIdle()
        main {
            shell.page = Page.Statistics
            shell.statsAll = true
        }
        untilReport()
        assertTrue(d.count("GET", "/v2/activity") >= 1)
        assertTrue(e.count("GET", "/v2/activity") >= 1)
        until("the note") { onAllNodesWithText("Counted from the history on all your servers.").fetchSemanticsNodes().isNotEmpty() }
    }
}
