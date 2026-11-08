@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ClaudeState
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.CodexUsage
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.Window
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.home.SettingsPageBar
import com.prudnikweb.hypernova.ui.home.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's usage button and its pop-up (owner, 2026-11-08), the top bar with one more button in it,
 * and the bottom navigation where Home and Settings' pages show it.
 */
@RunWith(RobolectricTestRunner::class)
class HomeUsageSheetTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private fun only(vararg ids: String): List<Session> = Samples.sessions().filter { it.id in ids }

    private val usageButton = hasClickLabel(str(R.string.usage))

    private fun home(hub: Hub, everywhere: Everywhere? = null, fontScale: Float? = null) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
                    HomeScreen(
                        hub,
                        project = null, onClearProject = {},
                        onOpen = {}, onNewSession = {}, settings = {},
                        servers = everywhere?.let { e -> ServerChoice(e.servers.map { it.first }, {}, {}, all = true) },
                        everywhere = everywhere,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun openUsage() {
        rule.onNode(usageButton).performClick()
        rule.waitForIdle()
    }

    private val codexUsage = CodexState(
        available = true, enabled = true, connected = true,
        usage = CodexUsage(Window(40.0, Samples.NOW + 2 * 3_600_000L + 30_000), Window(65.0, Samples.NOW + 5 * 3_600_000L + 30_000), limited = false, observedAt = Samples.NOW),
    )

    private fun seam(text: Int) = str(text).uppercase()

    /** A meter's label or the words TalkBack hears of it, in the pop-up. */
    private fun assertMeter(name: Int) {
        val found = rule.onAllNodes(hasText(str(name), substring = true, ignoreCase = true) or hasContentDescription(str(name), substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(str(name), found.isNotEmpty())
    }

    // ─── The pop-up ───

    @Test fun theCardsAreGoneFromTheListAndTheButtonOpensClaudesAlone() {
        home(FakeHub(sessions = only(Samples.MID), usage = Samples.usage()))
        // Under the sessions there's nothing of usage any more: no trail, no meters.
        rule.onNodeWithText(str(R.string.usage_agent_claude)).assertDoesNotExist()
        rule.onNodeWithText(seam(R.string.usage)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.five_hours).uppercase(), useUnmergedTree = true).assertDoesNotExist()
        openUsage()
        rule.onNodeWithText(str(R.string.usage_agent_claude)).assertExists()
        rule.onNodeWithText(seam(R.string.usage)).assertExists()
        assertMeter(R.string.five_hours)
        assertMeter(R.string.seven_days)
        rule.snap("home_usage_popup")
    }

    @Test fun bothAgentsEachHaveTheirCardNamed() {
        val base = FakeHub(sessions = only(Samples.MID), usage = Samples.usage())
        home(object : Hub by base { override val codex = codexUsage })
        openUsage()
        rule.onNodeWithText(seam(R.string.usage_claude)).assertExists()
        rule.onNodeWithText(seam(R.string.cx_usage)).assertExists()
        rule.onNodeWithText(str(R.string.usage_agent_codex)).assertExists()
        rule.snap("home_usage_popup_both")
    }

    @Test fun codexAloneHasItsOwnCard() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val codex = codexUsage
            override val claude = ClaudeState(available = false, version = null)
        })
        openUsage()
        rule.onNodeWithText(seam(R.string.usage)).assertExists()
        rule.onNodeWithText(str(R.string.usage_agent_claude)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.usage_agent_codex)).assertExists()
        assertMeter(R.string.seven_days)
    }

    @Test fun allServersShowsEveryComputersCardsNamedAndTheOfflineOnesTagged() {
        val z2 = FakeHub(sessions = emptyList())
        val mini = FakeHub(sessions = emptyList())
        val e = Everywhere(
            listOf(
                ServerStatus("z2", "z2", LinkState.Connected, needsYou = 0, active = true) to z2,
                ServerStatus("mini", "mini", LinkState.Offline, needsYou = 0, active = false) to mini,
            ),
            pickedName = "z2", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(z2, e)
        rule.onNodeWithText(str(R.string.servers_tag_offline, "mini")).assertDoesNotExist()
        openUsage()
        assertEquals("each computer's card", 2, rule.onAllNodesWithText(seam(R.string.usage)).fetchSemanticsNodes().size)
        rule.onNode(hasText("z2")).assertExists()
        rule.onNodeWithText(str(R.string.servers_tag_offline, "mini")).assertExists()
    }

    /** Home's search hides nothing of the pop-up: it's Home's list the words narrow, and the button stays. */
    @Test fun aSearchStillLeavesTheButtonAndThePopUp() {
        home(FakeHub(sessions = only(Samples.MID), usage = Samples.usage()))
        rule.onNode(hasContentDescription(str(R.string.home_search))).performClick()
        rule.waitForIdle()
        openUsage()
        rule.onNodeWithText(str(R.string.usage_agent_claude)).assertExists()
    }

    /** More cards than the window has room for: the sheet scrolls to the last. */
    @Config(qualifiers = "w392dp-h460dp-hdpi")
    @Test fun aTallPopUpScrolls() {
        val names = listOf("s0", "s1", "s2", "s3", "s4", "s5")
        val hubs = names.map { it to FakeHub(sessions = emptyList()) }
        val e = Everywhere(
            hubs.map { (n, h) -> ServerStatus(n, n, LinkState.Connected, needsYou = 0, active = false) to h },
            pickedName = "s0", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(hubs.first().second, e)
        openUsage()
        rule.onNode(hasText("s5")).performScrollTo()
        rule.onNode(hasText("s5")).assertExists()
    }

    // ─── The top bar with one more button ───

    private val buttonW = 40.dp

    private fun node(m: SemanticsMatcher): SemanticsNode = rule.onNode(m and isPlaced(), useUnmergedTree = true).fetchSemanticsNode()

    private fun bar() = listOf(
        usageButton,
        hasClickLabel(str(R.string.filter_title)),
        hasClickLabel(str(R.string.sort_title)),
        hasContentDescription(str(R.string.home_search)),
    )

    private fun markRight() = node(hasContentDescription(str(R.string.home_mark_label))).boundsInRoot.right

    /** Every round button keeps its 40dp target, in order, never running over the mark or the chip's name. */
    private fun assertBarWhole(chip: String) {
        val px = with(Density(context.resources.displayMetrics.density)) { buttonW.toPx() }
        val buttons = bar().map { node(it) }
        for (b in buttons) assertEquals("a button's target isn't squeezed", px, b.size.width.toFloat(), 1f)
        val mark = markRight()
        val name = node(hasText(chip)).boundsInRoot
        // A button scrolled wholly out of view has empty bounds: the first that shows is the one to check.
        val first = buttons.map { it.boundsInRoot }.first { !it.isEmpty }
        assertTrue("the mark isn't run over: $mark, $first", first.left >= mark - 1f)
        val new = rule.onNode(newSessionButton()).fetchSemanticsNode().boundsInRoot
        assertTrue("in order, before the chip", new.right <= name.left + 1f)
        assertTrue("the chip's name is on screen", name.width > 0f && name.right <= rule.onRoot().fetchSemanticsNode().boundsInRoot.right)
    }

    @Config(qualifiers = "w360dp-h640dp-hdpi")
    @Test fun aNarrowPhoneKeepsEveryButtonsTargetAndItsCircle() {
        home(FakeHub(sessions = only(Samples.MID)))
        assertBarWhole("z2")
        val usage = node(usageButton).boundsInRoot
        val px = context.resources.displayMetrics.density
        assertTrue("the usage button is on screen: $usage", usage.width >= 30 * px)
        rule.snap("home_top_bar_narrow")
    }

    @Config(qualifiers = "w320dp-h640dp-hdpi")
    @Test fun aVeryNarrowPhoneScrollsTheButtonsRatherThanRunningOverTheMark() {
        home(FakeHub(sessions = only(Samples.MID)))
        assertBarWhole("z2")
        rule.onNode(usageButton).performScrollTo()
        rule.waitForIdle()
        assertTrue("scrolled into view, past the mark", node(usageButton).boundsInRoot.let { it.width > 0f && it.left >= markRight() - 1f })
        openUsage()
        rule.onNodeWithText(str(R.string.usage_agent_claude)).assertExists()
    }

    @Config(qualifiers = "w360dp-h640dp-hdpi")
    @Test fun aLargeFontOnANarrowPhoneKeepsEveryButtonsTarget() {
        home(FakeHub(sessions = only(Samples.MID)), fontScale = 2f)
        assertBarWhole("z2")
    }

    // ─── The bottom navigation ───

    private fun tab(name: Int) = hasText(str(name)) and isSelectable()

    @Test fun theBottomNavChangesHomesTab() {
        home(FakeHub(sessions = only(Samples.MID)))
        rule.onNode(tab(R.string.sessions) and isSelected()).assertExists()
        rule.onNode(tab(R.string.history)).performClick()
        rule.waitForIdle()
        rule.onNode(tab(R.string.history) and isSelected()).assertExists()
        rule.onNode(tab(R.string.settings)).performClick()
        rule.waitForIdle()
        rule.onNode(tab(R.string.settings) and isSelected()).assertExists()
        rule.snap("home_bottom_nav_settings")
    }

    @Test fun theBottomNavOverSettingsPagesHasSettingsSelectedAndPassesEveryTap() {
        val picked = mutableListOf<Tab>()
        rule.setContent { Harness(spy) { SettingsPageBar(visible = true, onSelect = { picked += it }) } }
        rule.waitForIdle()
        rule.onNode(tab(R.string.settings) and isSelected()).assertExists()
        rule.onNode(tab(R.string.sessions)).performClick()
        rule.onNode(tab(R.string.settings)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Tab.Sessions, Tab.Settings), picked)
    }
}
