package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.changes.ChangesWords
import com.prudnikweb.hypernova.data.changes.readChangeList
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.ui.changes.EditsDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The phone's frame for the Changes pages (`ui/changes/ChangesHost.kt`): its window, the top bar's way back, the real routes
 * through a [FakeDaemon] answering with the contract fixtures, and Commit going to the session. What the pages draw and do is
 * the part's own tests, in `:desktop`.
 */
@RunWith(RobolectricTestRunner::class)
class ChangesScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val mac = FakeDaemon("vega")
    private var closed = 0

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(context as android.app.Application)
        mac.ok("GET", "/api/chats/${Samples.ZETA}/git-status", ScreenFixtures.json("rest-changes"))
        mac.ok("GET", "/api/chats/${Samples.ZETA}/git-status/patch", ScreenFixtures.json("rest-changes-diff"))
        Kernel.enrolled(Enrolment(mac.base, "tok-vega", "vega", "m-vega", "dev-1"))
        val deadline = System.nanoTime() + 10_000_000_000L
        while (Kernel.running?.reach?.condition != ReachState.Open) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > deadline) fail("not linked")
            Thread.sleep(3)
        }
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        mac.close()
    }

    private val session: Chat get() = Samples.sessions().first { it.ref == Samples.ZETA }.copy(workFolder = "/home/me/Projects/app-parser-fix")

    private val listAnswer get() = readChangeList(ScreenFixtures.json("rest-changes").getJSONObject("gitStatus"))

    private fun open(hub: DemoStation, s: Chat = session) {
        rule.setContent { Harness(spy) { EditsDialog(hub, s, onDismiss = { closed++ }) } }
        waitFor("the list") { mac.count("GET", "/api/chats/${Samples.ZETA}/git-status") >= 1 }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("parser.ts", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun waitFor(what: String, cond: () -> Boolean) = rule.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); cond() }

    private fun back() = rule.onAllNodes(hasContentDescription(str(R.string.go_previous))).onFirst().performClick()

    @Test fun itOpensOnTheSessionsOwnFilesThenAFilesDifferencesAndBackOutTwoSteps() {
        open(DemoStation())
        assertEquals("only the session's own", "", mac.calls("GET", "/api/chats/${Samples.ZETA}/git-status").last().query)
        rule.onNode(isDialog()).assertExists()
        rule.onNodeWithText(ChangesWords.title).assertExists()
        rule.onNodeWithText("parser-fix in app-parser-fix").assertExists()
        captureScreenRoboImage("src/test/snapshots/changes_list.png")

        rule.onAllNodesWithText("parser.ts", useUnmergedTree = true).onFirst().performClick()
        waitFor("the diff") { mac.count("GET", "/api/chats/${Samples.ZETA}/git-status/patch") == 1 }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("export const parse = (s: string) => s.trim()", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("location=parser.ts", mac.calls("GET", "/api/chats/${Samples.ZETA}/git-status/patch").single().query)
        rule.waitForIdle()
        captureScreenRoboImage("src/test/snapshots/changes_diff.png")

        back()
        rule.waitForIdle()
        assertEquals("the first back only goes to the list", 0, closed)
        rule.onNodeWithText(ChangesWords.title).assertExists()
        back()
        rule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test fun showEveryChangeAsksForTheWholeFolder() {
        open(DemoStation())
        rule.onAllNodesWithText(ChangesWords.showEveryChange, substring = true, useUnmergedTree = true).onFirst().performClick()
        waitFor("everything") { mac.calls("GET", "/api/chats/${Samples.ZETA}/git-status").any { it.query == "everything=1" } }
    }

    @Test fun committingGoesToTheSessionAndClosesTheWindow() {
        val hub = DemoStation()
        open(hub)
        rule.onAllNodesWithText(ChangesWords.askToCommit(str(R.string.anthropic_agent))).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, ${ChangesWords.commitRequest(listAnswer)})"), hub.calls)
        assertEquals(1, closed)
    }

    @Test fun whileTheAgentWorksCommittingWaitsAndNothingIsSent() {
        val hub = DemoStation()
        open(hub, session.copy(condition = ChatState.Busy, stage = ChatStage.from(ChatState.Busy), turnStartedAt = Samples.NOW))
        rule.onNodeWithText(ChangesWords.commitWaits(str(R.string.anthropic_agent))).assertExists()
        rule.onAllNodesWithText(ChangesWords.askToCommit(str(R.string.anthropic_agent))).onFirst().performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
        assertEquals(0, closed)
    }
}
