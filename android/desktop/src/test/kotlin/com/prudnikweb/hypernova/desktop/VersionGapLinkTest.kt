package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.test.ExperimentalTestApi

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.linkOf
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.takesCode
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A paired server and this app that stop speaking the same protocol (door-spec.md 2.2 and 2.3), on the desktop, through
 * the real shell over [FakeDaemon] on real mutual TLS: the link word and the note over the sessions list say which side
 * to update, the server gets nothing but the version check meanwhile, and the link comes back by itself. Pairing a server
 * out of step pairs nothing and says the same.
 */
@OptIn(ExperimentalTestApi::class)
class VersionGapLinkTest {
    private lateinit var d: FakeDaemon
    private fun word(key: Str) = DesktopStrings.text(key)

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "Tune the encoder")))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    /** The server changes to speak protocol [wire] and drops the socket; the link settles on [problem]. */
    private fun androidx.compose.ui.test.ComposeUiTest.serverBecomes(wire: Int, problem: Issue) {
        d.wire = wire
        d.closeSocket()
        until("the link on $problem") { Kernel.running?.reach?.condition == ReachState.Cut && Kernel.running?.reach?.issue == problem }
        waitForIdle()
    }

    @Test fun aServerUpdatedBackwardsSaysUpdateThisServerThenComesBackByItself() = runDesktopComposeUiTest(1100, 800) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        serverBecomes(wire = 1, problem = Issue.ServerOutdated)
        // The link word and the note's title.
        onNodeWithText(Ui.desk_link_gap_server.text().uppercase(), useUnmergedTree = true).assertExists()
        onNodeWithText(word(Str.gap_server_title), substring = true, useUnmergedTree = true).assertExists()
        onNodeWithText(String.format(DesktopStrings.locale, word(Str.gap_server_body), "vega"), substring = true).assertExists()
        onNodeWithText(word(Str.gap_server_step_auto), substring = true).assertExists()
        onNodeWithText(Ui.desk_link_offline.text(), ignoreCase = true, useUnmergedTree = true).assertDoesNotExist()
        // Meanwhile it was only asked which protocol it speaks.
        val since = d.requests.size
        main { Kernel.running?.tryAgain() }
        until("asked again") { d.requests.drop(since).any { it.bare == "/v1/health" } }
        val asked = d.requests.drop(since).map { it.bare }.toSet()
        assertTrue(asked.toString(), (asked - setOf("/api/health", "/v1/health")).isEmpty())
        // Updated: it links again by itself, and the note goes.
        d.wire = 2
        main { Kernel.running?.tryAgain() }
        until("linked again") { Kernel.running?.reach?.condition == ReachState.Open }
        waitForIdle()
        onNodeWithText(Ui.desk_link_gap_server.text(), substring = true, ignoreCase = true, useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("Tune the encoder").assertExists()
    }

    @Test fun anOpenChatsStatusSaysWhichToUpdateNotOffline() = runDesktopComposeUiTest(1400, 900) {
        // At work, so the chat's status line is up and says where the link is.
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "busy", title = "Tune the encoder")))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        DesktopRig.run { choose("Tune the encoder") }
        serverBecomes(wire = 1, problem = Issue.ServerOutdated)
        assertTrue(
            "the pane's status says Update this server: " + onAllNodes(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(com.prudnikweb.hypernova.desktop.ui.PANE_TAG)), useUnmergedTree = true)
                .fetchSemanticsNodes().mapNotNull { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString() }.joinToString(" | "),
            onAllNodes(androidx.compose.ui.test.hasText(word(Str.gap_server_title), substring = true, ignoreCase = true) and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(com.prudnikweb.hypernova.desktop.ui.PANE_TAG)), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test fun aNewerServerSaysUpdateTheAppWithGetClient() = runDesktopComposeUiTest(1100, 800) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        d.latestApk = 2_000_000_000 to "9.9.9"
        serverBecomes(wire = 3, problem = Issue.AppOutdated)
        onNodeWithText(Ui.desk_link_gap_app.text().uppercase(), useUnmergedTree = true).assertExists()
        onNodeWithText(String.format(DesktopStrings.locale, word(Str.gap_app_body), "vega"), substring = true).assertExists()
        onNodeWithText(Ui.desk_gap_app_step.text(), substring = true).assertExists()
        // The desktop never takes the phone's update.
        onNodeWithText(word(Str.gap_app_get)).assertDoesNotExist()
        assertTrue("still paired", Kernel.enrolment != null)
    }

    @Test fun pairingAnOldServerPairsNothingAndSaysUpdateThisServer() = runDesktopComposeUiTest(1100, 800) {
        d.wire = 1
        d.takesCode()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        val failed = shell.pair as PairState.Failed
        assertEquals(word(Str.gap_server_title), failed.title)
        assertTrue(failed.body, failed.body.contains("vega runs an older Hypernova"))
        assertTrue("no code went to it", d.calls("POST", "/api/link-phone").isEmpty())
        assertNull("nothing paired", Kernel.enrolment)
        onNodeWithText(word(Str.gap_server_title)).assertExists()
    }

    @Test fun pairingANewerServerPairsNothingAndSaysUpdateTheApp() = runDesktopComposeUiTest(1100, 800) {
        d.wire = 3
        d.takesCode()
        setContent { RootScreen(shell, reduced = true) }
        main { shell.link = linkOf(d); shell.submit() }
        until("it to fail") { shell.pair is PairState.Failed }
        waitForIdle()
        val failed = shell.pair as PairState.Failed
        assertEquals(word(Str.gap_app_title), failed.title)
        assertTrue(failed.body, failed.body.contains(Ui.desk_gap_app_step.text()))
        assertTrue("no code went to it", d.calls("POST", "/api/link-phone").isEmpty())
        assertNull("nothing paired", Kernel.enrolment)
    }
}
