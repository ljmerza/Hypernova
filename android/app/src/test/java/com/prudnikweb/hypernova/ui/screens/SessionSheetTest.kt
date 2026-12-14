package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performTouchInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.WorkerBoard
import com.prudnikweb.hypernova.data.WorkerRecord
import com.prudnikweb.hypernova.data.WShell
import com.prudnikweb.hypernova.ui.components.LocalToastNow
import com.prudnikweb.hypernova.ui.components.ToastNow
import com.prudnikweb.hypernova.ui.session.SessionSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The session sheet (ui/session/SessionSheet.kt): its tabs, and the Permissions tab's parts. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+h1400dp")
class SessionSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var dismissed = 0

    @Before fun setUp() = resetPrefs()

    private fun sheet(hub: com.prudnikweb.hypernova.data.Station, id: String, usage: com.prudnikweb.hypernova.data.ChatSpend? = null) {
        val s = hub.chat(id)!!
        rule.setContent {
            Harness(spy) {
                SessionSheet(hub, s, usage = usage, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
    }

    private fun tab(label: Int) {
        // The tabs wrap onto a second line on a narrow phone (the Console look, 2026-11-10): every one is in view.
        rule.onNode(hasText(str(label)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        rule.waitForIdle()
    }

    @Test fun opensOnOverviewAndEachTabSwitches() {
        sheet(DemoStation(), Samples.ZETA)
        // Overview: the model part, and the plan's windows (it runs on the subscription).
        rule.onNodeWithText(str(R.string.session_sheet_usage), useUnmergedTree = true).assertExists()
        rule.snap("sheet_overview")
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.rules_seam), useUnmergedTree = true).assertExists()
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_no_agents)).assertExists()
        tab(R.string.session_sheet_tab_mcp)
        rule.onNodeWithText(str(R.string.smt_seam), useUnmergedTree = true).assertExists()
        tab(R.string.session_sheet_tab_commands)
        rule.onNodeWithText("/compact", substring = true, useUnmergedTree = true).assertExists()
        rule.snap("sheet_commands")
        tab(R.string.session_sheet_title)
        rule.onNodeWithText(str(R.string.session_sheet_where), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("j-zeta", useUnmergedTree = true).assertExists()
        // No picture of this tab: its "Started" is a wall-clock time.
    }

    private fun spend(used: Long?, size: Long?, percent: Int?, exact: Boolean) =
        com.prudnikweb.hypernova.data.ChatSpend("claude-opus-5-5", "Opus 5.5", used, size, percent, exact, 0L, 0L, 0L, 0L, 0L, null, true)

    /** The context's size goes under the model: the strip has only how full it is. */
    @Test fun theModelSaysHowBigItsContextIs() {
        sheet(DemoStation(), Samples.ZETA, spend(84_200L, 200_000L, 42, exact = true))
        rule.onNodeWithText("Context: 84k of 200k tokens, 42% full", useUnmergedTree = true).assertExists()
        rule.snap("sheet_overview_context")
    }

    @Test fun aWorkedOutContextSaysAbout() {
        sheet(DemoStation(), Samples.ZETA, spend(310_000L, 1_000_000L, 31, exact = false))
        rule.onNodeWithText("Context: about 310k of 1M tokens, 31% full", useUnmergedTree = true).assertExists()
    }

    @Test fun anUnknownContextHasNoLine() {
        sheet(DemoStation(), Samples.ZETA, spend(null, null, null, exact = false))
        rule.onNodeWithText("Context:", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun itKeepsOneHeightFromTabToTab() {
        sheet(DemoStation(), Samples.ZETA)
        // The sheet rises from the bottom, so its height shows at its top: the tab row's.
        fun rowTop() = rule.onNode(hasText(str(R.string.session_sheet_agents)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).getUnclippedBoundsInRoot().top
        val first = rowTop()
        for (t in listOf(R.string.session_sheet_agents, R.string.session_sheet_tab_mcp, R.string.session_sheet_permissions, R.string.session_sheet_title, R.string.session_sheet_tab_commands, R.string.session_sheet_tab_btw)) {
            tab(t)
            assertEquals("the sheet's top stays where it was on ${str(t)}", first, rowTop())
        }
    }

    @Test fun pullingASheetDownPutsItAway() {
        sheet(DemoStation(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.thread_dismiss)).performTouchInput { swipe(center, center.copy(y = center.y + 400f), 200L) }
        rule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test fun aSmallPullLeavesASheetWhereItIs() {
        sheet(DemoStation(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.thread_dismiss)).performTouchInput { swipe(center, center.copy(y = center.y + 30f), 600L) }
        rule.waitForIdle()
        assertEquals(0, dismissed)
    }

    @Test fun aSheetKeepsTheAppsTextSize() {
        var seen = 0f
        rule.setContent {
            Harness(spy) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    com.prudnikweb.hypernova.ui.components.FrostedSheet("A sheet", {}) {
                        seen = androidx.compose.ui.platform.LocalDensity.current.fontScale
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(0.85f, seen, 0.001f)
    }

    @Test fun theAppsMessageShowsOnTheSheetAndATapPutsItAway() {
        val words = "The terminal didn’t answer. Try again in a moment."
        val said = mutableStateOf<String?>(null)
        val hub = DemoStation()
        val s = hub.chat(Samples.ZETA)!!
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(LocalToastNow provides ToastNow({ said.value }, { said.value = null })) {
                    SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(words).assertDoesNotExist()
        said.value = words
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
        rule.snap("sheet_app_message")
        rule.onNodeWithText(words).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(words).assertDoesNotExist()
        assertEquals("a tap on it isn't a tap outside the sheet", 0, dismissed)
    }

    @Test fun anAgentWaitingOnItsBackgroundCommandIsAtWorkAndSaysSo() {
        val line = "Waiting for its background command"
        val hub = FeatureHub()
        hub.board = WorkerBoard(
            mapOf(
                "a1" to WorkerRecord(
                    ref = "a1", chatRef = Samples.ZETA, callRef = null, parentWorkerRef = null, pipelineRef = null, stage = null, caption = "Integrate the branches",
                    variety = "general-purpose", llm = null, detached = true, progress = "in_flight", busyWith = line,
                    launchTime = Samples.NOW - 60_000L, closeTime = null, recentTime = Samples.NOW - 60_000L, units = null, callCount = null, finalWords = null,
                ),
            ),
            emptyMap(),
        )
        val s = hub.base.chat(Samples.ZETA)!!
        rule.setContent {
            Harness(spy) {
                SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(line, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Integrate the branches", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_no_agents)).assertDoesNotExist()
    }

    @Test fun backgroundCommandsAreListedUnderTheAgentsAsTheyStand() {
        val shell = { id: String, command: String?, status: String, started: Long, ended: Long?, code: Int? ->
            id to WShell(id, Samples.ZETA, monitor = false, command = command, description = "desc", status = status, startedAt = started, endedAt = ended, exitCode = code)
        }
        val hub = FeatureHub()
        hub.board = WorkerBoard(
            emptyMap(), emptyMap(),
            mapOf(
                shell("b1", "npm run dev", "in_flight", Samples.NOW - 720_000L, null, null),
                shell("b2", "API_TOKEN=••• sleep 900", "unclear", Samples.NOW - 7_200_000L, null, null),
                shell("b3", "./gradlew build", "broke", Samples.NOW - 600_000L, Samples.NOW - 300_000L, 3),
                shell("b4", "sleep 800", "halted", Samples.NOW - 500_000L, Samples.NOW - 400_000L, null),
                shell("b5", "make docs", "finished", Samples.NOW - 500_000L, Samples.NOW - 480_000L, 0),
            ),
        )
        val s = hub.base.chat(Samples.ZETA)!!
        rule.setContent {
            Harness(spy) {
                SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_shells), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("npm run dev", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_running), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_finished), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_stopped), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Failed (exit 3)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("not known if it's still running", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Started", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun noBackgroundCommandsNoSeam() {
        sheet(DemoStation(), Samples.ZETA)
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_shells), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun closeDismisses() {
        sheet(DemoStation(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.thread_dismiss)).performClick()
        assertEquals(1, dismissed)
    }

    @Test fun rulesInEffectFoldOpen() {
        sheet(DemoStation(), Samples.ZETA)
        tab(R.string.session_sheet_permissions)
        val title = str(R.string.rules_seam)
        // Folded, the seam says how many of each (1 deny, 1 ask, 3 allow across project and user).
        rule.onNode(hasContentDescription(str(R.string.rules_said, title, 1, 1, 3))).assertExists()
        rule.onNode(hasClickLabel(str(R.string.rules_open))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.rules_precedence)).assertExists()
        rule.snap("sheet_rules_open")
    }

    @Test fun allowTheseNAllowsEveryWaitingAskAfterAsking() {
        val hub = DemoStation()
        sheet(hub, Samples.BUILD)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.several_seam)).assertExists()
        rule.onNodeWithText("npm run lint", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Lint fixer", useUnmergedTree = true).assertExists()
        // Why each asked, under its command (two waiting: no separate part).
        rule.onNodeWithText("overrides auto mode", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("No allow rule matches", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.why_seam)).assertDoesNotExist()
        rule.snap("sheet_allow_these")
        val allow = context.resources.getQuantityString(R.plurals.several_allow, 2, 2)
        rule.onNodeWithText(allow).performClick()
        rule.waitForIdle()
        assertTrue("asks first", hub.calls.isEmpty())
        // The dialog's own button is the last one so named.
        rule.onAllNodesWithText(allow).onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("allowSeveral(${Samples.BUILD}, [ap-test, ap-lint])"), hub.calls)
    }

    @Test fun whyItAskedForTheTerminalDialog() {
        sheet(DemoStation(), Samples.DEPLOY)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.why_seam)).assertExists()
        rule.onNodeWithText("kubectl get pods -n prod", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Ask rule Bash(kubectl:*) overrides auto mode", substring = true, useUnmergedTree = true).assertExists()
        // One ask: no "Allow these".
        rule.onNodeWithText(str(R.string.several_seam)).assertDoesNotExist()
        rule.snap("sheet_why_asked")
    }

    @Test fun aRefusedModeChangeSaysWhyInTheSheet() {
        val words = "Claude is showing something in the terminal. Answer it first, then change the mode."
        val base = DemoStation()
        val hub = object : com.prudnikweb.hypernova.data.Station by base {
            override suspend fun changeMode(sessionId: String, mode: String): Result<Boolean> = Result.failure(IllegalStateException(words))
        }
        sheet(hub, Samples.ZETA)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.level_plan), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
    }

    @Test fun modePickerChangesTheMode() {
        val hub = DemoStation()
        sheet(hub, Samples.ZETA)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.level_plan), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, plan)"), hub.calls)
    }
}
