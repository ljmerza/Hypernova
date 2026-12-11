package com.prudnikweb.hypernova.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.HostWords
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.theme.TextSize
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A rename while Claude Code asks (owner, 2026-12-08: "just queue it up so that once I answer the question or whatever
 * then it renames the session"): Rename is offered on a card with an Allow/Deny open, the server takes it as pending, and
 * Home shows the new name with "renames after you answer" on the card and under Rename in its menu until the session
 * says it's renamed. Through the real hub, from a FakeDaemon over mutual TLS, at the owner's width and small text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class HomeRenamePendingTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val daemons = mutableListOf<FakeDaemon>()

    private val asking = "Answer me"
    private val later = "Parser fix"

    @Before fun setUp() {
        resetPrefs()
        AndroidCore.init(RuntimeEnvironment.getApplication())
        HostWords.reset(AndroidCore.app.storage)
    }

    @After fun tearDown() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        Kernel.holdReach(true)
        shadowOf(Looper.getMainLooper()).idle()
        daemons.forEach { it.close() }
    }

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what (${Kernel.statuses})")
            Thread.sleep(3)
        }
    }

    private fun home(hub: Station) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, TextSize.SMALL)) {
                    StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                }
            }
        }
        rule.waitForIdle()
    }

    private fun card(more: JSONObject.() -> Unit = {}) = session("s-ask", state = "your_turn", title = asking) {
        put("tty", JSONObject().put("ref", "t-ask"))
        more()
    }

    private fun linked(d: FakeDaemon): Station {
        Kernel.enrolled(Enrolment(d.base, "tok-vega", "vega", "m-vega", "dev-vega"))
        until("linked") { Kernel.allHubs.isNotEmpty() && Kernel.allHubs.all { it.reach.condition == ReachState.Open && it.synced } }
        return Kernel.allHubs.single()
    }

    private fun menu() {
        rule.onNode(hasText(asking)).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    private val renameRow get() = rule.onNode(hasText(str(R.string.session_rename)) and hasClickAction())
    private val said get() = str(R.string.pending_name_said, later)
    private val note get() = hasText(str(R.string.pending_name_note), substring = true)

    @Test fun renameIsOfferedWhileAnAllowIsOpenAndTheNewNameShowsAsPendingUntilItLands() {
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot("vega", sessions = listOf(card()), approvals = listOf(approval("p-ask", "s-ask", "Bash: touch marker")))
        // As the server: the session carries the waiting name from then on, in the answer and in the overview.
        d.on("POST", "/api/chats/s-ask/retitle") {
            val waiting = card { put("pendingHeading", later) }
            d.snapshot = snapshot("vega", sessions = listOf(waiting), approvals = listOf(approval("p-ask", "s-ask", "Bash: touch marker")))
            FakeDaemon.json(200, JSONObject().put("chat", waiting).put("pending", true))
        }
        val hub = linked(d)
        home(hub)

        // Rename is there with the Allow/Deny open, and takes the new name as it would at the prompt.
        menu()
        renameRow.performClick()
        rule.waitForIdle()
        val field = rule.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput(later)
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.store), ignoreCase = true) and hasClickAction()).performClick()
        until("the rename") { d.count("POST", "/api/chats/s-ask/retitle") == 1 }
        assertEquals(later, d.calls("POST", "/api/chats/s-ask/retitle").single().json.getString("handle"))
        rule.waitUntil(10_000) { hub.chat("s-ask")?.pendingName == later }
        rule.waitForIdle()

        // No sheet left open, no error: the card keeps its name and says the new one waits for the answer.
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNode(hasText(asking)).assertExists()
        rule.onNode(hasContentDescription("$said.")).assertExists()

        // Its menu says so under Rename, and Rename is still there to change it again.
        menu()
        renameRow.assertExists()
        rule.onNode(hasContentDescription(said)).assertExists()

        // Answered: the server types /rename and the session has its new name, nothing waiting, on the card or in the
        // menu still open.
        d.push(FakeDaemon.msg("chat.changed") { put("chat", session("s-ask", state = "busy", title = later) { put("tty", JSONObject().put("ref", "t-ask")) }) })
        until("renamed") { hub.chat("s-ask")?.name == later && hub.chat("s-ask")?.pendingName == null }
        rule.waitForIdle()
        rule.onAllNodes(hasText(later)).fetchSemanticsNodes().let { check(it.isNotEmpty()) { "the new name on the card" } }
        rule.onNode(hasContentDescription("$said.")).assertDoesNotExist()
        rule.onNode(hasContentDescription(said)).assertDoesNotExist()
        rule.onNode(note, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aSessionWithNoRenameWaitingHasNoNote() {
        val d = FakeDaemon("vega").also(daemons::add)
        d.snapshot = snapshot("vega", sessions = listOf(card()), approvals = listOf(approval("p-ask", "s-ask")))
        home(linked(d))
        rule.onNode(note, useUnmergedTree = true).assertDoesNotExist()
        menu()
        renameRow.assertExists()
        rule.onNode(note, useUnmergedTree = true).assertDoesNotExist()
    }
}
