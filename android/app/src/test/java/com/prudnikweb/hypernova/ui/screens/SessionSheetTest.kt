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
import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.WAgent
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

    private fun sheet(hub: com.prudnikweb.hypernova.data.Hub, id: String) {
        val s = hub.session(id)!!
        rule.setContent {
            Harness(spy) {
                SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
    }

    private fun tab(label: Int) {
        // The tabs scroll sideways on a narrow phone: the last ones come into view first.
        rule.onNode(hasText(str(label)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun opensOnOverviewAndEachTabSwitches() {
        sheet(FakeHub(), Samples.ZETA)
        // Overview: the model part, and the plan's windows (it runs on the subscription).
        rule.onNodeWithText(str(R.string.session_sheet_usage).uppercase(), useUnmergedTree = true).assertExists()
        rule.snap("sheet_overview")
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.rules_seam).uppercase(), useUnmergedTree = true).assertExists()
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_no_agents)).assertExists()
        tab(R.string.session_sheet_tab_mcp)
        rule.onNodeWithText(str(R.string.smt_seam).uppercase(), useUnmergedTree = true).assertExists()
        tab(R.string.session_sheet_tab_commands)
        rule.onNodeWithText("/compact", substring = true, useUnmergedTree = true).assertExists()
        rule.snap("sheet_commands")
        tab(R.string.session_sheet_title)
        rule.onNodeWithText(str(R.string.session_sheet_where).uppercase(), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("j-zeta", useUnmergedTree = true).assertExists()
        // No picture of this tab: its "Started" is a wall-clock time.
    }

    @Test fun itKeepsOneHeightFromTabToTab() {
        sheet(FakeHub(), Samples.ZETA)
        // The sheet rises from the bottom, so its height shows at its top: the tab row's.
        fun rowTop() = rule.onNodeWithText(str(R.string.session_sheet_agents)).getUnclippedBoundsInRoot().top
        val first = rowTop()
        for (t in listOf(R.string.session_sheet_agents, R.string.session_sheet_tab_mcp, R.string.session_sheet_permissions, R.string.session_sheet_title, R.string.session_sheet_tab_commands)) {
            tab(t)
            assertEquals("the sheet's top stays where it was on ${str(t)}", first, rowTop())
        }
    }

    @Test fun pullingASheetDownPutsItAway() {
        sheet(FakeHub(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.chat_close)).performTouchInput { swipe(center, center.copy(y = center.y + 400f), 200L) }
        rule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test fun aSmallPullLeavesASheetWhereItIs() {
        sheet(FakeHub(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.chat_close)).performTouchInput { swipe(center, center.copy(y = center.y + 30f), 600L) }
        rule.waitForIdle()
        assertEquals(0, dismissed)
    }

    @Test fun aSheetKeepsTheAppsTextSize() {
        var seen = 0f
        rule.setContent {
            Harness(spy) {
                val d = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 0.85f)) {
                    com.prudnikweb.hypernova.ui.components.GlassSheet("A sheet", {}) {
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
        val hub = FakeHub()
        val s = hub.session(Samples.ZETA)!!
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
        hub.board = AgentBoard(
            mapOf(
                "a1" to WAgent(
                    id = "a1", sessionId = Samples.ZETA, toolUseId = null, parentAgentId = null, workflowId = null, phase = null, label = "Integrate the branches",
                    type = "general-purpose", model = null, background = true, status = "running", activity = line,
                    startedAt = Samples.NOW - 60_000L, endedAt = null, lastActivityAt = Samples.NOW - 60_000L, tokens = null, toolUses = null, result = null,
                ),
            ),
            emptyMap(),
        )
        val s = hub.base.session(Samples.ZETA)!!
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
        hub.board = AgentBoard(
            emptyMap(), emptyMap(),
            mapOf(
                shell("b1", "npm run dev", "running", Samples.NOW - 720_000L, null, null),
                shell("b2", "API_TOKEN=••• sleep 900", "unknown", Samples.NOW - 7_200_000L, null, null),
                shell("b3", "./gradlew build", "error", Samples.NOW - 600_000L, Samples.NOW - 300_000L, 3),
                shell("b4", "sleep 800", "stopped", Samples.NOW - 500_000L, Samples.NOW - 400_000L, null),
                shell("b5", "make docs", "done", Samples.NOW - 500_000L, Samples.NOW - 480_000L, 0),
            ),
        )
        val s = hub.base.session(Samples.ZETA)!!
        rule.setContent {
            Harness(spy) {
                SessionSheet(hub, s, usage = null, onModel = {}, onSwitchAgent = {}, onRetried = {}, onDismiss = { dismissed++ })
            }
        }
        rule.waitForIdle()
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_shells).uppercase(), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("npm run dev", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_running), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_finished), useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.session_sheet_shell_stopped), useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Failed (exit 3)", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("not known if it's still running", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Started", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun noBackgroundCommandsNoSeam() {
        sheet(FakeHub(), Samples.ZETA)
        tab(R.string.session_sheet_agents)
        rule.onNodeWithText(str(R.string.session_sheet_shells).uppercase(), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun closeDismisses() {
        sheet(FakeHub(), Samples.ZETA)
        rule.onNodeWithText(str(R.string.chat_close)).performClick()
        assertEquals(1, dismissed)
    }

    @Test fun rulesInEffectFoldOpen() {
        sheet(FakeHub(), Samples.ZETA)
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
        val hub = FakeHub()
        sheet(hub, Samples.BUILD)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.several_seam).uppercase()).assertExists()
        rule.onNodeWithText("npm run lint", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Lint fixer", useUnmergedTree = true).assertExists()
        // Why each asked, under its command (two waiting: no separate part).
        rule.onNodeWithText("overrides auto mode", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("No allow rule matches", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText(str(R.string.why_seam).uppercase()).assertDoesNotExist()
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
        sheet(FakeHub(), Samples.DEPLOY)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.why_seam).uppercase()).assertExists()
        rule.onNodeWithText("kubectl get pods -n prod", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Ask rule Bash(kubectl:*) overrides auto mode", substring = true, useUnmergedTree = true).assertExists()
        // One ask: no "Allow these".
        rule.onNodeWithText(str(R.string.several_seam).uppercase()).assertDoesNotExist()
        rule.snap("sheet_why_asked")
    }

    @Test fun aRefusedModeChangeSaysWhyInTheSheet() {
        val words = "Claude is showing something in the terminal. Answer it first, then change the mode."
        val base = FakeHub()
        val hub = object : com.prudnikweb.hypernova.data.Hub by base {
            override suspend fun setMode(sessionId: String, mode: String): Result<Boolean> = Result.failure(IllegalStateException(words))
        }
        sheet(hub, Samples.ZETA)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.mode_plan), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
    }

    @Test fun modePickerChangesTheMode() {
        val hub = FakeHub()
        sheet(hub, Samples.ZETA)
        tab(R.string.session_sheet_permissions)
        rule.onNodeWithText(str(R.string.mode_plan), useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("setMode(${Samples.ZETA}, plan)"), hub.calls)
    }
}
