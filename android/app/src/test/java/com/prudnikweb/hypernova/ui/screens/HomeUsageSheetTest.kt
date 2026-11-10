@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.ClaudeState
import com.prudnikweb.hypernova.data.CodexAccount
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.CodexUsage
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.ModelWeek
import com.prudnikweb.hypernova.data.ModelWeeks
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.Window
import com.prudnikweb.hypernova.ui.home.AllUsage
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.home.SettingsPageBar
import com.prudnikweb.hypernova.ui.home.Tab
import com.prudnikweb.hypernova.ui.home.UsageSheetBody
import com.prudnikweb.hypernova.ui.home.usageClock
import com.prudnikweb.hypernova.ui.home.usageSection
import com.prudnikweb.hypernova.ui.platform.ClockStyle
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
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

    private val codexAlone get() = ClaudeState(available = false, version = null)

    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes()

    private fun assertShown(text: String) = assertTrue("shown: $text", shown(text).isNotEmpty())

    private fun assertNotShown(text: String) = assertTrue("not shown: $text", shown(text).isEmpty())

    /** What TalkBack hears of the row called [name] (its comma tells it from that row's line under Resets). */
    private fun said(name: String): String =
        rule.onNode(hasContentDescription("$name, ", substring = true)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")

    private val fixedNow = ZonedDateTime.of(2026, 11, 5, 14, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    /** The real sheet over Home, at a fixed moment: a snapshot may show no clock made from real time ([Samples]). */
    private fun snapPopUp(hub: Hub, name: String) {
        val clock = usageClock(ClockStyle(Locale.US, is24Hour = false), ZoneOffset.UTC)
        val sections = AllUsage.of(hub, hub.claude, hub.codex).mapNotNull { usageSection(it, Samples.NOW, context.resources, clock) }
        rule.setContent {
            Harness(spy) {
                HomeScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                UsageSheetBody(sections, Samples.NOW, clock, onDismiss = {})
            }
        }
        rule.waitForIdle()
        rule.snap(name)
    }

    // ─── The pop-up ───

    @Test fun theCardsAreGoneFromTheListAndTheButtonOpensClaudesAlone() {
        home(FakeHub(sessions = only(Samples.MID), usage = Samples.usage()))
        // Under the sessions there's nothing of usage any more.
        assertNotShown(str(R.string.usage_agent_claude))
        assertNotShown(str(R.string.five_hours))
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
        assertNotShown(str(R.string.usage_agent_codex))
        assertShown(str(R.string.five_hours))
        assertShown(str(R.string.seven_days))
        // The week is a section with its reset, and one section's name isn't in front of it.
        assertShown("Resets")
        assertShown("in 2h")
        assertNotShown("Claude Code ${str(R.string.five_hours)}")
    }

    @Test fun theSnapshotsOfThePopUp() {
        Samples.NOW = fixedNow
        val models = listOf(ModelWeek("Fable", 0.4f, Samples.NOW + 5 * 24 * 3_600_000L))
        val base = FakeHub(sessions = only(Samples.MID), usage = Samples.usage().copy(models = models))
        snapPopUp(object : Hub by base {
            override val account get() = Account(plan = "max")
            override val codex = codexUsage.copy(
                usage = codexUsage.usage!!.copy(
                    fiveHour = Window(40.0, Samples.NOW + 2 * 3_600_000L),
                    sevenDay = Window(65.0, Samples.NOW + 3 * 3_600_000L),
                ),
            )
        }, "home_usage_popup_both")
    }

    @Test fun theSnapshotOfAWaitingPopUp() {
        Samples.NOW = fixedNow
        val base = FakeHub(sessions = only(Samples.MID), usage = Samples.usage().copy(known = false, weekReported = false))
        snapPopUp(base, "home_usage_popup")
    }

    @Test fun bothAgentsEachHaveTheirSectionWithItsOwnResets() {
        val base = FakeHub(sessions = only(Samples.MID), usage = Samples.usage())
        home(object : Hub by base { override val codex = codexUsage })
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
        assertShown(str(R.string.usage_agent_codex))
        // Each section's resets name only the window: its heading says whose it is.
        assertNotShown("Claude Code ${str(R.string.five_hours)}")
        assertNotShown("Codex ${str(R.string.seven_days)}")
        assertEquals(2, rule.onAllNodes(androidx.compose.ui.test.hasText("Resets"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun codexAloneHasItsOwnSection() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val codex = codexUsage
            override val claude = codexAlone
        })
        openUsage()
        assertNotShown(str(R.string.usage_agent_claude))
        assertShown(str(R.string.usage_agent_codex))
        assertShown(str(R.string.seven_days))
    }

    @Test fun allServersShowsEveryComputersSectionNamedAndTheOfflineOnesTagged() {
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
        assertNotShown(str(R.string.servers_tag_offline, "mini"))
        openUsage()
        assertEquals("each computer's section", 2, rule.onAllNodes(hasText(str(R.string.usage_agent_claude)) and isHeading(), useUnmergedTree = false).fetchSemanticsNodes().size)
        assertShown("z2")
        assertShown(str(R.string.servers_tag_offline, "mini"))
    }

    /** An offline computer's Codex numbers say when they're from, in the way the panel says a reset. */
    @Test fun anOfflineCodexSaysWhenItsNumbersAreFrom() {
        val from = Samples.NOW - 3_600_000L
        val z2 = FakeHub(sessions = emptyList())
        val mini = object : Hub by FakeHub(sessions = emptyList()) {
            override val claude = codexAlone
            override val codex = codexUsage.copy(usage = codexUsage.usage!!.copy(observedAt = from))
        }
        val e = Everywhere(
            listOf(
                ServerStatus("z2", "z2", LinkState.Connected, needsYou = 0, active = true) to z2,
                ServerStatus("mini", "mini", LinkState.Offline, needsYou = 0, active = false) to mini,
            ),
            pickedName = "z2", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(z2, e)
        openUsage()
        assertShown(str(R.string.usage_numbers_from, usageClock(ClockStyle(Locale.getDefault(), is24Hour = false)).resetWords(from, Samples.NOW)))
    }

    /** Home's search hides nothing of the pop-up: it's Home's list the words narrow, and the button stays. */
    @Test fun aSearchStillLeavesTheButtonAndThePopUp() {
        home(FakeHub(sessions = only(Samples.MID), usage = Samples.usage()))
        rule.onNode(hasContentDescription(str(R.string.home_search))).performClick()
        rule.waitForIdle()
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
    }

    // ─── Its rows ───

    @Test fun aModelsWeekIsARowLikeTheOthers() {
        val models = listOf(ModelWeek("Fable", 0.4f, Samples.NOW + 5 * 24 * 3_600_000L), ModelWeek("Sonnet", 1f, Samples.NOW + 2 * 24 * 3_600_000L))
        home(FakeHub(sessions = only(Samples.MID), usage = Samples.usage().copy(models = models)))
        openUsage()
        assertShown(str(R.string.usage_model_week, "Fable", str(R.string.seven_days)))
        assertShown("Sonnet, ${str(R.string.seven_days)}")
        val row = said("Fable, 7 days")
        assertTrue(row, row.contains("40 percent used"))
        // A model at its limit reads as the others' windows do.
        val full = said("Sonnet, 7 days")
        assertTrue(full, full.contains("100 percent used") && full.contains("at its limit"))
        assertShown("At its limit")
    }

    @Test fun aLimitedWindowSaysSo() {
        val usage = Samples.usage().copy(fiveHour = 1f, limitedAt = Samples.NOW)
        home(FakeHub(sessions = only(Samples.MID), usage = usage))
        openUsage()
        assertShown("At its limit")
        val row = said(str(R.string.five_hours))
        assertTrue(row, row.contains("100 percent used") && row.contains("at its limit"))
    }

    @Test fun aCodexWindowAtItsLimitSaysSo() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val claude = codexAlone
            override val codex = codexUsage.copy(usage = CodexUsage(Window(100.0, Samples.NOW + 3_600_000L), Window(10.0, Samples.NOW + 3 * 24 * 3_600_000L), limited = true, observedAt = Samples.NOW))
        })
        openUsage()
        assertShown("At its limit")
        // The limit shows on its row, so no second word for it.
        assertNotShown(str(R.string.cx_usage_limited))
    }

    /** Codex says it's limited with no one window used up: the note carries it. */
    @Test fun codexLimitedWithNoFullWindowSaysSoInItsNote() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val claude = codexAlone
            override val codex = codexUsage.copy(usage = codexUsage.usage!!.copy(limited = true))
        })
        openUsage()
        assertShown(str(R.string.cx_usage_limited))
    }

    @Test fun waitingForNumbersSaysSoAndSaysNoResetItCantKnow() {
        val usage = Samples.usage().copy(known = false, weekReported = false)
        home(FakeHub(sessions = only(Samples.MID), usage = usage))
        openUsage()
        assertShown(str(R.string.usage_unknown_note))
        assertShown(str(R.string.seven_days))
        // The windows' stand-in resets aren't resets: no pace, no reset line.
        assertNotShown("Day ")
        assertNotShown("Resets")
    }

    @Test fun signedOutOrStoppedShowsNoNumbersAndWhy() {
        val base = FakeHub(sessions = only(Samples.MID), usage = Samples.usage().copy(stale = true))
        home(object : Hub by base { override val account get() = Account(state = Account.LOGGED_OUT) })
        openUsage()
        assertShown(str(R.string.usage_stale_signed_out))
        assertNotShown(str(R.string.five_hours))
        assertNotShown("Resets")
    }

    @Test fun codexSignedOutOrWithNoNumbersSaysOneQuietLine() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val claude = codexAlone
            override val codex = CodexState(available = true, enabled = true, connected = true, account = CodexAccount(signedIn = false, type = null, planType = null))
        })
        openUsage()
        assertShown(str(R.string.cx_usage_signed_out))
        assertNotShown("Resets")
    }

    @Test fun codexWithNoNumbersYetSaysSo() {
        val base = FakeHub(sessions = only(Samples.MID))
        home(object : Hub by base {
            override val claude = codexAlone
            override val codex = CodexState(available = true, enabled = true, connected = true)
        })
        openUsage()
        assertShown(str(R.string.cx_usage_none))
        assertNotShown(str(R.string.five_hours))
    }

    // ─── A reset's time (usageClock's forms; the words themselves are in AllUsageTest) ───

    private fun assertResetIsTheClocks(is24: Boolean) {
        val usage = Samples.usage()
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, if (is24) "24" else "12")
        try {
            home(FakeHub(sessions = only(Samples.MID), usage = usage))
            openUsage()
            assertShown(ModelWeeks.weekdayTime(usage.sevenDayResetAt, is24))
        } finally {
            Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, null)
        }
    }

    @Test fun aResetFollowsATwentyFourHourPhone() = assertResetIsTheClocks(true)

    @Test fun aResetFollowsATwelveHourPhone() = assertResetIsTheClocks(false)

    /** More sections than the window has room for: the sheet scrolls to the last. */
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
        rule.onNode(hasText("s5"), useUnmergedTree = true).performScrollTo()
        rule.onNode(hasText("s5"), useUnmergedTree = true).assertExists()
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
        assertShown(str(R.string.usage_agent_claude))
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

    @Test fun theSettingsTabHasASmallDotBesideItsWordOnlyWhileAnAgentHasAnUpdate() {
        var dot by androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { Harness(spy) { SettingsPageBar(visible = true, onSelect = {}, settingsDot = dot) } }
        rule.waitForIdle()
        val said = hasContentDescription(str(R.string.tab_update_dot))
        val mark = rule.onNode(said).fetchSemanticsNode().boundsInRoot
        val word = rule.onNode(hasText(str(R.string.settings)), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val share = rule.onNode(tab(R.string.settings)).fetchSemanticsNode().boundsInRoot
        val px = rule.density.density
        assertEquals("small", 6f * px, mark.width, 1f)
        assertTrue("after the word's end: $mark, $word", mark.left >= word.right - 1f)
        assertTrue("within its tab: $mark, $share", mark.right <= share.right + 1f && mark.top >= share.top - 1f && mark.bottom <= word.bottom + 1f)
        rule.snap("home_bottom_nav_update_dot")
        dot = false
        rule.waitForIdle()
        rule.onNode(said).assertDoesNotExist()
    }
}
