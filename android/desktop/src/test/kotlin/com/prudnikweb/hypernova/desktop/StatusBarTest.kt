package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The status bar over the box, the phone's own, through the real screen over [FakeDaemon] on real mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class StatusBarTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"
    private fun word(key: Str) = DesktopStrings.getString(key)

    private fun working(more: JSONObject.() -> Unit = {}) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "busy", title = name) {
            put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("stage", "working").put("busyWith", "Bash: npm test && npm run build --workspace invoices")
            put("roundLaunchTime", System.currentTimeMillis() - 90_000)
            more()
        }))
    }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    @Test fun aTurnHasTheBarWithItsStop() = runDesktopComposeUiTest(1400, 1000) {
        working()
        up()
        until("the bar") { runCatching { inPane(word(Str.progress_halt)).assertIsDisplayed() }.isSuccess }
        inPane(word(Str.progress_halt)).performClick()
        until("the interrupt") { d.count("POST", "/api/chats/s1/halt") > 0 }
        inPane(word(Str.progress_halting)).assertIsDisplayed()
        assertEquals("a second Esc opens Claude Code's rewind menu", 1, d.count("POST", "/api/chats/s1/halt"))
    }

    @Test fun theBarOpensWithoutRepeatingTheCommand() = runDesktopComposeUiTest(1400, 1000) {
        working()
        up()
        until("the bar") { runCatching { inPane(word(Str.progress_halt)).assertIsDisplayed() }.isSuccess }
        // The last: the card over the chat says what it's doing too, and the bar is under it.
        onAllNodes(hasText("npm test", substring = true) and hasAnyAncestor(hasTestTag(PANE_TAG))).onLast().performClick()
        // The pane's facts say "This turn" too: the panel's is the last.
        until("its details") { runCatching { onAllNodes(hasText(word(Str.status_detail_turn)) and hasAnyAncestor(hasTestTag(PANE_TAG))).onLast().assertIsDisplayed() }.isSuccess }
        inPane("$ npm test && npm run build --workspace invoices").assertDoesNotExist()
    }

    @Test fun itsTodosAreCountedAndListed() = runDesktopComposeUiTest(1400, 1000) {
        d.ok(
            "GET", "/api/chats/s1/checklist",
            JSONObject().put("checklist", JSONArray().put(JSONObject().put("content", "Parse the rows").put("standing", "completed")).put(JSONObject().put("content", "Write the file").put("standing", "in_progress"))),
        )
        working()
        up()
        until("the tally") { runCatching { inPane("1/2").assertIsDisplayed() }.isSuccess }
        inPane("1/2").performClick()
        until("the list") { runCatching { inPane("Parse the rows").assertIsDisplayed() }.isSuccess }
    }

    @Test fun noTurnNoBar() = runDesktopComposeUiTest(1400, 1000) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name)))
        up()
        inPane(word(Str.progress_halt)).assertDoesNotExist()
    }
}
