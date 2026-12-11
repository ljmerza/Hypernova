@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.CodexAllowance
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.JobRestart
import com.prudnikweb.hypernova.data.MarkReadOnScreen
import com.prudnikweb.hypernova.data.LlmWeek
import com.prudnikweb.hypernova.data.OutdatedClaude
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendLlms
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.Bucket
import com.prudnikweb.hypernova.data.Servers
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.LlmWeekMeters
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's Sessions tab beyond its cards: the unread dot as the read marks keep it,
 * the long-press menu with its rename sheet and confirms, the notice for jobs on an older
 * Claude Code and the cards above the sessions.
 */
@RunWith(RobolectricTestRunner::class)
class HomeMoreTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    /** A [DemoStation] with what these tests add: prompts whose session is gone, and the restarts. */
    private class HomeHub(val base: DemoStation) : Station by base {
        var orphans by mutableStateOf<List<Post.Mine>>(emptyList())
        override fun strayPrompts() = orphans
        override suspend fun startFromPending(waitingId: String): Result<String> {
            base.calls += "startFromWaiting($waitingId)"
            orphans = orphans.filter { it.pendingId != waitingId }
            return Result.success("new-session")
        }
        override fun removePending(waitingId: String) {
            base.calls += "removeWaiting($waitingId)"
            orphans = orphans.filter { it.pendingId != waitingId }
        }
        override suspend fun respawnSession(sessionId: String): Result<Unit> {
            base.calls += "respawnSession($sessionId)"
            return Result.success(Unit)
        }
        override suspend fun respawnOutdated(sessionIds: List<String>): Result<List<JobRestart>> {
            base.calls += "respawnOutdated($sessionIds)"
            return Result.success(sessionIds.map { JobRestart(it, ok = it != Samples.ALPHA, said = if (it == Samples.ALPHA) "Job is busy" else "Done") })
        }
    }

    @Before fun setUp() {
        resetPrefs()
        CalloutStore.restore("provider:or-1")
    }

    @After fun tearDown() {
        ReadState.serverOf = { (it as? com.prudnikweb.hypernova.data.NetStation)?.serverId }
        CalloutStore.restore("provider:or-1")
    }

    private fun only(vararg ids: String): List<Chat> = Samples.sessions().filter { it.ref in ids }

    private fun home(hub: Station, onScreen: () -> String? = { null }) {
        rule.setContent {
            Harness(spy) {
                StartScreen(
                    hub, 
                    project = null, onClearProject = {},
                    onOpen = { spy.opened += "session:$it" }, onNewSession = {}, settings = {},
                )
                // As RootScreen.kt does for the chat on screen.
                MarkReadOnScreen(hub, onScreen())
            }
        }
        rule.waitForIdle()
    }

    // The unread point is said in the card's first line since 2026-11-10.
    private fun dots() = rule.onAllNodesWithContentDescription(str(R.string.unread_said), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    // ─── H4: the unread dot, as the read marks have it ───

    @Test fun completedCardsAreUnreadTillOpenedAndAReplyAfterBringsTheDotBack() {
        val server = "test-vega"
        ReadState.serverOf = { server }
        // This phone has kept marks for its server since before any of these finished.
        context.getSharedPreferences(Servers.scoped("hypernova.read", server), Context.MODE_PRIVATE).edit().clear().putString("since", "0").commit()
        val hub = DemoStation(sessions = only(Samples.ZETA, Samples.MID, Samples.ALPHA, Samples.PARSER))
        var open by mutableStateOf<String?>(null)
        home(hub) { open }
        // Every Completed card (and only those) has its dot.
        assertEquals(3, dots())
        rule.snap("home_unread_dots")

        // The owner opens Mid sprint notes and comes back: its dot is gone, the others stay.
        open = Samples.MID
        rule.waitForIdle()
        open = null
        rule.waitForIdle()
        assertEquals(2, dots())
        assertTrue(ReadState.of(context.storage, server).readUpTo(Samples.MID) != null)

        // A reply comes in while he's away from it: unread again.
        hub.sessionList = hub.sessionList.map { if (it.ref == Samples.MID) it.copy(touchedTime = Samples.NOW) else it }
        rule.waitForIdle()
        assertEquals(3, dots())

        // A reply while its chat is on screen stays read.
        open = Samples.ZETA
        rule.waitForIdle()
        hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(touchedTime = Samples.NOW + 1) else it }
        rule.waitForIdle()
        open = null
        rule.waitForIdle()
        assertEquals(2, dots())
    }

    @Test fun aHubWithoutAServerKeepsNoMarksAndShowsNoDots() {
        home(DemoStation(sessions = only(Samples.ZETA, Samples.MID)))
        assertEquals(0, dots())
    }

    // ─── H5: the long-press menu, its rename sheet and its confirms ───

    private fun longPress(name: String) {
        rule.onNode(hasText(name)).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun theMenuRenamesWithItsSheet() {
        val hub = DemoStation(sessions = only(Samples.ZETA))
        home(hub)
        longPress("Zeta cleanup")
        rule.onNodeWithText(str(R.string.session_rename)).assertExists()
        rule.onNodeWithText(str(R.string.session_stop)).assertExists()
        rule.snap("home_menu_sheet")
        rule.onNodeWithText(str(R.string.session_rename)).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("Flags gone")
        rule.snap("home_menu_rename")
        rule.onNodeWithText(str(R.string.store)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("renameSession(${Samples.ZETA}, Flags gone)"), hub.calls)
    }

    @Test fun theMenusStopGoesAtOnce() {
        val hub = DemoStation(sessions = only(Samples.ZETA))
        home(hub)
        longPress("Zeta cleanup")
        rule.onNodeWithText(str(R.string.session_stop)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("stopSession(${Samples.ZETA})"), hub.calls)
    }

    /** A Codex session at work has no End session: it would only stop the turn, as the panel's Stop does (owner, 2026-12-07). */
    @Test fun aCodexSessionsMenuHasNoEndSession() {
        val codex = only(Samples.PARSER).single().copy(engine = com.prudnikweb.hypernova.data.EngineKind.CODEX)
        home(DemoStation(sessions = listOf(codex)))
        longPress("Refactor parser")
        rule.onNodeWithText(str(R.string.session_rename)).assertExists()
        rule.onNodeWithText(str(R.string.session_stop)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun theMenusDeleteAsksFirst() {
        val hub = DemoStation(sessions = only(Samples.ALPHA))
        home(hub)
        longPress("Alpha release")
        rule.onNodeWithText(str(R.string.session_remove)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.session_delete_q, "Alpha release")).assertExists()
        rule.onNodeWithText(str(R.string.session_delete_body)).assertExists()
        assertTrue("nothing asked yet", hub.calls.isEmpty())
        rule.snap("home_menu_delete_confirm")
        rule.onNode(hasText(str(R.string.session_remove_short)) and androidx.compose.ui.test.hasClickAction(), useUnmergedTree = false).performClick()
        rule.waitForIdle()
        assertEquals(listOf("deleteSession(${Samples.ALPHA})"), hub.calls)
    }

    /** Samples' Mid sprint notes (no job), as [how]. */
    private fun midAs(how: (com.prudnikweb.hypernova.data.Chat) -> com.prudnikweb.hypernova.data.Chat) =
        DemoStation(sessions = only(Samples.MID).map(how))

    private fun pressDelete() {
        rule.onNode(hasText(str(R.string.session_remove)) and androidx.compose.ui.test.hasClickAction(), useUnmergedTree = false).performClick()
        rule.waitForIdle()
    }

    /** The confirm's button. */
    private fun confirmRemove() {
        rule.onNode(hasText(str(R.string.session_remove_short)) and androidx.compose.ui.test.hasClickAction(), useUnmergedTree = false).performClick()
        rule.waitForIdle()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun anIdleTerminalSessionHasDeleteAndSaysItsTerminalCloses() {
        val hub = midAs { it.copy(startedIn = "tty", tty = TtyLine("t1", computerCols = 1, handsetCols = 0)) }
        home(hub)
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_rename)).assertExists()
        pressDelete()
        rule.onNodeWithText(str(R.string.session_delete_q, "Mid sprint notes")).assertExists()
        rule.onNodeWithText(str(R.string.session_delete_body_terminal)).assertExists()
        assertTrue("nothing asked yet", hub.calls.isEmpty())
        confirmRemove()
        assertEquals(listOf("deleteSession(${Samples.MID})"), hub.calls)
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aRunningJobsDeleteSaysItStops() {
        home(DemoStation(sessions = only(Samples.ZETA)))
        longPress("Zeta cleanup")
        pressDelete()
        rule.onNodeWithText(str(R.string.session_delete_body_running)).assertExists()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aSessionWithNothingRunningSaysWhereItGoes() {
        val hub = midAs { it.copy(startedIn = "this_app") }
        home(hub)
        longPress("Mid sprint notes")
        pressDelete()
        rule.onNodeWithText(str(R.string.session_delete_body_plain)).assertExists()
        confirmRemove()
        assertEquals(listOf("deleteSession(${Samples.MID})"), hub.calls)
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aTerminalItDoesntHoldSaysWhyItCantBeDeleted() {
        val hub = midAs { it.copy(startedIn = "tty", tty = null) }
        home(hub)
        longPress("Mid sprint notes")
        pressDelete()
        rule.onNodeWithText(str(R.string.session_delete_cant_q, "Mid sprint notes")).assertExists()
        rule.onNodeWithText(str(R.string.session_delete_cant_body)).assertExists()
        rule.onNodeWithText(str(R.string.documents_ok)).performClick()
        rule.waitForIdle()
        assertTrue("nothing went to the server", hub.calls.isEmpty())
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aTerminalItDoesntHoldOnANewerServerIsRemovedAndItsTerminalStaysOpen() {
        val hub = midAs { it.copy(startedIn = "tty", tty = null, removeLeavesOpen = true) }
        home(hub)
        longPress("Mid sprint notes")
        pressDelete()
        rule.onNodeWithText(str(R.string.session_delete_q, "Mid sprint notes")).assertExists()
        rule.onNodeWithText(str(R.string.session_delete_body_leave_open)).assertExists()
        rule.onNodeWithText(str(R.string.session_delete_cant_body)).assertDoesNotExist()
        confirmRemove()
        assertEquals(listOf("deleteSession(${Samples.MID})"), hub.calls)
    }

    @Test fun aSessionAtWorkThatIsNoJobHasNoDelete() {
        home(DemoStation(sessions = only(Samples.PARSER)))
        longPress("Refactor parser")
        rule.onNodeWithText(str(R.string.session_rename)).assertExists()
        rule.onNodeWithText(str(R.string.session_remove)).assertDoesNotExist()
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun anOutdatedJobsMenuRestartsItAtOnceWhenItsAtRest() {
        val base = DemoStation(sessions = only(Samples.ALPHA).map { it.copy(agentOutdated = OutdatedClaude("2.1.312", "2.1.316")) })
        val hub = HomeHub(base)
        home(hub)
        longPress("Alpha release")
        rule.onNodeWithText(str(R.string.session_restart_line)).assertExists()
        rule.onNodeWithText(str(R.string.session_restart_full)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("respawnSession(${Samples.ALPHA})"), base.calls)
        assertEquals(listOf(str(R.string.session_restarting, "Alpha release")), spy.toasts)
    }

    // ─── H5: Restart session ───

    @Config(qualifiers = "+h1600dp")
    @Test fun anIdleTerminalRestartsAtOnceWithAToast() {
        val hub = midAs { it.copy(startedIn = "tty", tty = TtyLine("t1", computerCols = 0, handsetCols = 0)) }
        home(hub)
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_restart_full)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("restartSession(${Samples.MID})"), hub.calls)
        assertEquals(listOf(str(R.string.session_restarting, "Mid sprint notes")), spy.toasts)
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aTerminalAtWorkAsksFirstSayingTheTurnStops() {
        val hub = midAs { it.copy(startedIn = "tty", tty = TtyLine("t1", computerCols = 0, handsetCols = 0), condition = com.prudnikweb.hypernova.data.ChatState.Busy, stage = com.prudnikweb.hypernova.data.ChatStage.Busy) }
        home(hub)
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_restart_full)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.session_restart_q, "Mid sprint notes")).assertExists()
        rule.onNodeWithText(str(R.string.session_restart_body_work)).assertExists()
        assertTrue("nothing asked yet", hub.calls.isEmpty())
        rule.onNode(hasText(str(R.string.session_restart)) and androidx.compose.ui.test.hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals(listOf("restartSession(${Samples.MID})"), hub.calls)
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aTerminalOpenOnTheServerAsksFirstSayingItCloses() {
        val hub = midAs { it.copy(startedIn = "tty", tty = TtyLine("t1", computerCols = 1, handsetCols = 0)) }
        home(hub)
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_restart_full)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.session_restart_body_watched)).assertExists()
        assertTrue(hub.calls.isEmpty())
    }

    @Config(qualifiers = "+h1600dp")
    @Test fun aTerminalItDoesntHoldSaysWhyItCantRestart() {
        val hub = midAs { it.copy(startedIn = "tty", tty = null) }
        home(hub)
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_restart_full)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.session_restart_cant_body)).assertExists()
        rule.onNodeWithText(str(R.string.documents_ok)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun aSessionWithNothingRunningHasNoRestart() {
        home(midAs { it.copy(startedIn = "this_app") })
        longPress("Mid sprint notes")
        rule.onNodeWithText(str(R.string.session_restart_full)).assertDoesNotExist()
    }

    // ─── H9: Restart all for jobs on an older Claude Code ───

    @Test fun theOutdatedJobsNoticeLinksToWhatThatVersionBrings() {
        val outdated = OutdatedClaude("2.1.312", "2.1.316")
        val base = DemoStation(sessions = only(Samples.ZETA, Samples.ALPHA, Samples.MID).map { if (it.agentJob != null) it.copy(agentOutdated = outdated) else it })
        home(HomeHub(base))
        rule.onNodeWithText(str(R.string.jobs_release_notes, "2.1.316")).performClick()
        rule.waitForIdle()
        val page = org.robolectric.Shadows.shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals("https://github.com/anthropics/claude-code/releases/tag/v2.1.316", page.dataString)
        assertTrue(base.calls.isEmpty())
    }

    @Test fun theOutdatedJobsNoticeRestartsThemAllAfterAskingAndSaysWhichRefused() {
        val outdated = OutdatedClaude("2.1.312", "2.1.316")
        val base = DemoStation(sessions = only(Samples.ZETA, Samples.ALPHA, Samples.MID).map { if (it.agentJob != null) it.copy(agentOutdated = outdated) else it })
        val hub = HomeHub(base)
        home(hub)
        rule.onNodeWithText(context.resources.getQuantityString(R.plurals.jobs_outdated_title, 2, 2)).assertExists()
        rule.onNodeWithText(str(R.string.jobs_outdated_line, "2.1.316")).assertExists()
        rule.snap("home_outdated_jobs")
        rule.onNodeWithText(str(R.string.jobs_restart_all)).performClick()
        rule.waitForIdle()
        // Asked first: nothing restarted until he says so.
        val c = spy.confirms.single()
        assertEquals(context.resources.getQuantityString(R.plurals.jobs_restart_q, 2, 2), c.heading)
        assertTrue(base.calls.isEmpty())
        c.onYes()
        rule.waitForIdle()
        assertEquals(1, base.calls.size)
        assertTrue(base.calls.single(), base.calls.single().startsWith("respawnOutdated(") && Samples.ZETA in base.calls.single() && Samples.ALPHA in base.calls.single())
        assertEquals(listOf(context.resources.getQuantityString(R.plurals.jobs_restart_refused, 1, 1, "Job is busy").trim()), spy.toasts)
    }

    // ─── H10: the cards above the sessions ───

    @Test fun aPromptWhoseSessionEndedStartsANewSessionOrGoes() {
        val base = DemoStation(sessions = only(Samples.MID))
        val hub = HomeHub(base)
        hub.orphans = listOf(
            Post.Mine("w1", "Check the deploy again", delivery = Delivery.ChatGone, pendingId = "w1"),
            Post.Mine("w2", "And the logs", delivery = Delivery.ChatGone, pendingId = "w2"),
        )
        home(hub)
        rule.onNodeWithText("Check the deploy again").assertExists()
        rule.snap("home_gone_prompts")
        rule.onAllNodesWithText(str(R.string.pending_begin_fresh)).onFirstNode().performClick()
        rule.waitForIdle()
        assertEquals(listOf("startFromWaiting(w1)"), base.calls)
        assertEquals(listOf("session:new-session"), spy.opened)
        rule.onNodeWithText(str(R.string.pending_drop)).performClick()
        rule.waitForIdle()
        assertEquals("removeWaiting(w2)", base.calls.last())
        rule.onNodeWithText("And the logs").assertDoesNotExist()
    }

    @Test fun aProvidersTroubleIsACardThatGoesWithASwipeAndComesBackWithUndo() {
        val bad = BackendInfo("or-1", "OpenRouter", "openrouter", "https://openrouter.ai/api", secretStored = true, llms = BackendLlms(), shipped = false, standing = BackendStatus(BackendStatus.KEY_REFUSED, "Key refused", Samples.NOW))
        val hub = DemoStation(sessions = only(Samples.MID), backends = Samples.providers() + bad)
        home(hub)
        val title = str(R.string.backend_panel_invalid_secret, "OpenRouter")
        rule.onNodeWithText(title).assertExists()
        rule.snap("home_provider_card")
        rule.onNode(hasText(title), useUnmergedTree = false).performCustomAccessibilityActionWithLabel(str(R.string.callout_putaway))
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.callout_revert)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(title).assertExists()
    }

    // ─── H11: usage cards ───

    private fun openUsage() {
        rule.onNode(hasClickLabel(str(R.string.allowance))).performClick()
        rule.waitForIdle()
    }

    @Test fun whereOnlyCodexIsInUseHomesUsageCardIsCodexs() {
        val base = DemoStation(sessions = only(Samples.MID))
        val codexHub = object : Station by base {
            override val codex = CodexFacts(
                present = true, isOn = true, linked = true,
                allowance = CodexAllowance(Bucket(40.0, Samples.NOW + 2 * 3_600_000L + 30_000), Bucket(65.0, Samples.NOW + 5 * 3_600_000L + 30_000), capped = false, seenTime = Samples.NOW),
            )
            override val claude = ClaudeFacts(present = false, release = null)
        }
        home(codexHub)
        openUsage()
        rule.onAllNodes(hasText(str(R.string.short_span), substring = true, ignoreCase = true) or androidx.compose.ui.test.hasContentDescription(str(R.string.short_span), substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("Codex's five hours", it.isNotEmpty()) }
        rule.onAllNodes(hasText(str(R.string.week_span), substring = true, ignoreCase = true) or androidx.compose.ui.test.hasContentDescription(str(R.string.week_span), substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("Codex's week", it.isNotEmpty()) }
        rule.onNodeWithText(str(R.string.engine_allowance_none)).assertDoesNotExist()
    }

    @Test fun theUsageCardSaysItsAgentAndPlan() {
        val base = DemoStation(sessions = only(Samples.MID), usage = Samples.usage())
        home(object : Station by base { override val identity get() = com.prudnikweb.hypernova.data.Identity(tier = "max") })
        openUsage()
        rule.onNodeWithText("Claude Code", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Max", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("official").assertDoesNotExist()
    }

    @Test fun aPlanItDoesntKnowIsStillSaid() {
        val base = DemoStation(sessions = only(Samples.MID), usage = Samples.usage())
        home(object : Station by base { override val identity get() = com.prudnikweb.hypernova.data.Identity(tier = "ultra") })
        openUsage()
        rule.onNodeWithText("Ultra", useUnmergedTree = true).assertExists()
    }

    @Test fun theUsageCardSaysJustTheAgentWithoutAPlan() {
        home(DemoStation(sessions = only(Samples.MID), usage = Samples.usage()))
        openUsage()
        rule.onNodeWithText("Claude Code", useUnmergedTree = true).assertExists()
    }

    @Test fun codexsUsageCardSaysItsPlan() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val codex = CodexFacts(
                present = true, isOn = true, linked = true,
                identity = com.prudnikweb.hypernova.data.CodexIdentity(loggedIn = true, variety = "chatgpt", tier = "pro"),
                allowance = CodexAllowance(null, Bucket(65.0, Samples.NOW + 5 * 3_600_000L + 30_000), capped = false, seenTime = null),
            )
            override val claude = ClaudeFacts(present = false, release = null)
        })
        openUsage()
        rule.onNodeWithText("Codex", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Pro", useUnmergedTree = true).assertExists()
    }

    @Test fun eachModelsOwnWeekHasItsMeter() {
        rule.setContent {
            Harness(spy) {
                androidx.compose.foundation.layout.Column {
                    LlmWeekMeters(listOf(LlmWeek("Sonnet", 0.12f, Samples.NOW + 3 * 3_600_000L + 30_000), LlmWeek("Opus", 1f, Samples.NOW + 2 * 3_600_000L + 30_000)), Samples.NOW)
                }
            }
        }
        for (m in listOf("Sonnet", "Opus")) rule.onAllNodes(hasText(m, substring = true, ignoreCase = true) or androidx.compose.ui.test.hasContentDescription(m, substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(m, it.isNotEmpty()) }
        rule.snap("home_model_weeks")
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirstNode() = this[0]
