package com.prudnikweb.hypernova.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.StationException
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.home.AllHistoryTab
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HistoryTab
import com.prudnikweb.hypernova.ui.session.SessionScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Resume with nothing sent (owner, 2026-11-16; docs/DECISIONS.md, "Resume from History, idle"): Resume in a History card's
 * long-press menu and on an ended session's screen, each busy while the server starts it and saying the server's own words
 * when it refuses; once started the session is idle and on Home, out of History by its state. At the owner's width (about
 * 378dp) and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h1100dp")
class ResumeIdleTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() {
        resetPrefs()
        // The mic's first tip shows once per install: off, so the pictures don't depend on which test ran first.
        com.prudnikweb.hypernova.data.voice.SpeechSettings.of(context.storage).firstTipShown = true
    }

    /**
     * A [DemoStation] that answers [reopen] as the server does: held until [gate] completes when it's set, then refused with
     * [refusal] when there's one, else the session idle (not ended) under the id [runsAs] gives.
     */
    private class ReopenHub(val base: DemoStation) : Station by base {
        var gate: CompletableDeferred<Unit>? = null
        var refusal: String? = null
        var runsAs: (String) -> String = { it }
        override suspend fun reopen(sessionId: String): Result<String> {
            base.calls += "reopen($sessionId)"
            gate?.await()
            refusal?.let { return Result.failure(StationException(it)) }
            val id = runsAs(sessionId)
            base.sessionList = base.sessionList.map { if (it.ref == sessionId) it.copy(ref = id, stage = ChatStage.Idle, condition = ChatState.Idle) else it }
            return Result.success(id)
        }
    }

    private companion object {
        const val SMALL = 0.85f
        const val GONE = "The folder it ran in is gone from the server: /home/owner/projects/old-worktree"
    }

    private fun ended(id: String, name: String, agoMin: Long): Chat =
        Samples.session(id, name, ChatState.Idle, agoMin).copy(stage = ChatStage.Ended, agentJob = null, agentRunning = null)

    private fun historyHub() = ReopenHub(DemoStation(sessions = Samples.sessions() + listOf(ended("h-today", "Tidy the README", 1), ended("h-yday", "Port the plugin", 24 * 60))))

    private fun history(hub: Station) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    HistoryTab(hub, top = 0.dp, bottom = 0.dp, now = Samples.NOW, onOpen = {})
                }
            }
        }
        rule.waitForIdle()
    }

    private fun longPress(name: String) {
        rule.onNode(hasText(name)).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    private fun resumeKey() = rule.onNode(hasText(str(R.string.reopen)) and hasClickAction(), useUnmergedTree = false)
    private fun busyKey() = rule.onNode(hasText(str(R.string.reopen_busy)) and hasClickAction())

    // ─── History's menu ───

    @Test fun historyLongPressOffersResumeAndItStartsTheSessionIdle() {
        val hub = historyHub()
        history(hub)
        longPress("Tidy the README")
        resumeKey().assertIsEnabled()
        rule.onNode(hasText(str(R.string.reopen_line))).assertExists()
        rule.snap("history_resume_menu")
        assertTrue("the menu alone starts nothing", hub.base.calls.isEmpty())
        resumeKey().performClick()
        rule.waitForIdle()
        assertEquals(listOf("reopen(h-today)"), hub.base.calls)
        assertEquals(listOf(context.getString(R.string.reopen_done, "Tidy the README")), spy.toasts)
        // Out of History by its state: idle now, so the card's gone from the list, and the menu with it.
        rule.onNode(hasText("Tidy the README")).assertDoesNotExist()
        rule.onNode(hasText(str(R.string.reopen))).assertDoesNotExist()
        rule.onNode(hasText("Port the plugin")).assertExists()
    }

    @Test fun historyResumeIsBusyWhileTheServerStartsIt() {
        val hub = historyHub().apply { gate = CompletableDeferred() }
        history(hub)
        longPress("Tidy the README")
        resumeKey().performClick()
        rule.waitForIdle()
        busyKey().assertIsNotEnabled()
        rule.snap("history_resume_busy")
        // A second press while busy asks nothing more.
        busyKey().performClick()
        rule.waitForIdle()
        assertEquals(listOf("reopen(h-today)"), hub.base.calls)
        hub.gate!!.complete(Unit)
        rule.waitForIdle()
        rule.onNode(hasText("Tidy the README")).assertDoesNotExist()
    }

    @Test fun historyResumeRefusedSaysTheServersWordsAndStays() {
        val hub = historyHub().apply { refusal = GONE }
        history(hub)
        longPress("Tidy the README")
        resumeKey().performClick()
        rule.waitForIdle()
        rule.onNode(hasText(GONE)).assertExists()
        resumeKey().assertIsEnabled()
        rule.snap("history_resume_refused")
        assertTrue("no toast: the words are in the sheet", spy.toasts.isEmpty())
        // Still in History, still ended.
        assertEquals(ChatStage.Ended, hub.chat("h-today")!!.stage)
    }

    @Test fun anOfflineRowHasNoMenu() {
        val z2 = ReopenHub(DemoStation(sessions = listOf(ended("h-z2", "Removed on z2", 1))))
        val k1 = ReopenHub(DemoStation(sessions = listOf(ended("h-k1", "Removed on k1", 2)), link = Reach(ReachState.Offline)))
        val e = Everywhere(
            servers = listOf(ServerStatus("z2", "z2", ReachState.Connected, needsYou = 0, active = true) to z2, ServerStatus("k1", "k1", ReachState.Offline, needsYou = 0, active = false) to k1),
            pickedName = "z2", onOpen = { _, _ -> }, onNewSession = {},
        )
        rule.setContent { Harness(spy) { AllHistoryTab(e, top = 0.dp, bottom = 0.dp, now = Samples.NOW) } }
        rule.waitForIdle()
        val longClick = SemanticsMatcher("has a long press") { it.config.getOrNull(SemanticsActions.OnLongClick) != null }
        rule.onNode(hasText("Removed on k1", substring = true) and longClick, useUnmergedTree = false).assertDoesNotExist()
        // The linked one does, and resumes on its own computer.
        longPress("Removed on z2")
        resumeKey().performClick()
        rule.waitForIdle()
        assertEquals(listOf("reopen(h-z2)"), z2.base.calls)
        assertTrue(k1.base.calls.isEmpty())
    }

    // ─── An ended session's screen ───

    private fun endedChatHub() = ReopenHub(
        DemoStation(sessions = Samples.sessions().map { if (it.ref == Samples.MID) it.copy(stage = ChatStage.Ended, agentJob = null, agentRunning = null) else it }),
    )

    private fun chat(hub: Station, id: String) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, SMALL)) {
                    Box(Modifier.fillMaxSize()) { SessionScreen(hub, id, onBack = {}, usageOf = { _, _ -> null }, todosOf = { Result.success(emptyList()) }, gitOf = { Result.failure(IllegalStateException("no git here")) }) }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun anEndedSessionHasResumeAboveTheBoxAndItGoesOnceStarted() {
        val hub = endedChatHub()
        chat(hub, Samples.MID)
        resumeKey().assertIsEnabled()
        rule.onNode(hasText(str(R.string.prompt_hint_ended)), useUnmergedTree = true).assertExists()
        rule.snap("chat_resume_key")
        assertTrue("opening it starts nothing", hub.base.calls.isEmpty())
        resumeKey().performClick()
        rule.waitForIdle()
        assertEquals(listOf("reopen(${Samples.MID})"), hub.base.calls)
        assertTrue("nothing typed or sent", hub.base.calls.none { it.startsWith("send(") || it.startsWith("resume(") })
        rule.onNode(hasText(str(R.string.reopen))).assertDoesNotExist()
        assertTrue("the same session: nothing to switch to", spy.opened.none { it.startsWith("switch:") })
    }

    @Test fun theKeyIsBusyThenSaysTheServersWords() {
        val hub = endedChatHub().apply { gate = CompletableDeferred(); refusal = GONE }
        chat(hub, Samples.MID)
        resumeKey().performClick()
        rule.waitForIdle()
        busyKey().assertIsNotEnabled()
        rule.snap("chat_resume_key_busy")
        hub.gate!!.complete(Unit)
        rule.waitForIdle()
        rule.onNode(hasText(GONE)).assertExists()
        resumeKey().assertIsEnabled()
        rule.snap("chat_resume_key_refused")
    }

    @Test fun resumedAsAnotherSessionOpensThatOne() {
        val hub = endedChatHub().apply { runsAs = { "s-copy" } }
        chat(hub, Samples.MID)
        resumeKey().performClick()
        rule.waitForIdle()
        assertEquals(listOf("switch:s-copy"), spy.opened.filter { it.startsWith("switch:") })
    }

    @Test fun aRunningSessionHasNoResume() {
        val hub = endedChatHub()
        chat(hub, Samples.ZETA)
        rule.onNode(hasText(str(R.string.reopen))).assertDoesNotExist()
        // The words a refusal shows aren't there either.
        assertTrue(rule.onAllNodes(hasText(str(R.string.reopen_line))).fetchSemanticsNodes().isEmpty())
    }
}
