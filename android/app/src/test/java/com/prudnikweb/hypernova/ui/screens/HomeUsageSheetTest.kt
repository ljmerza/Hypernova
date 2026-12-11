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
import androidx.compose.ui.test.hasAnyAncestor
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
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexIdentity
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.CodexAllowance
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.LlmWeek
import com.prudnikweb.hypernova.data.LlmWeeks
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Bucket
import com.prudnikweb.hypernova.ui.home.AllUsage
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.home.SettingsPageBar
import com.prudnikweb.hypernova.ui.home.Pane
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

    private fun only(vararg ids: String): List<Chat> = Samples.sessions().filter { it.ref in ids }

    private val usageButton = hasClickLabel(str(R.string.allowance))

    private fun home(hub: Station, everywhere: Everywhere? = null, fontScale: Float? = null) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
                    StartScreen(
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

    private val codexUsage = CodexFacts(
        present = true, isOn = true, linked = true,
        allowance = CodexAllowance(Bucket(40.0, Samples.NOW + 2 * 3_600_000L + 30_000), Bucket(65.0, Samples.NOW + 5 * 3_600_000L + 30_000), capped = false, seenTime = Samples.NOW),
    )

    private val codexAlone get() = ClaudeFacts(present = false, release = null)

    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes()

    private fun assertShown(text: String) = assertTrue("shown: $text", shown(text).isNotEmpty())

    private fun assertNotShown(text: String) = assertTrue("not shown: $text", shown(text).isEmpty())

    /** What TalkBack hears of the row called [name] (its comma tells it from that row's line under Resets). */
    private fun said(name: String): String =
        rule.onNode(hasContentDescription("$name, ", substring = true)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")

    private val fixedNow = ZonedDateTime.of(2026, 11, 5, 14, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    /** The real sheet over Home, at a fixed moment: a snapshot may show no clock made from real time ([Samples]). */
    private fun snapPopUp(hub: Station, name: String) {
        val clock = usageClock(ClockStyle(Locale.US, is24Hour = false), ZoneOffset.UTC)
        val sections = AllUsage.of(hub, hub.claude, hub.codex).mapNotNull { usageSection(it, Samples.NOW, context.resources, clock) }
        rule.setContent {
            Harness(spy) {
                StartScreen(hub, project = null, onClearProject = {}, onOpen = {}, onNewSession = {}, settings = {})
                UsageSheetBody(sections, Samples.NOW, clock, onDismiss = {})
            }
        }
        rule.waitForIdle()
        rule.snap(name)
    }

    // ─── The pop-up ───

    @Test fun theCardsAreGoneFromTheListAndTheButtonOpensClaudesAlone() {
        home(DemoStation(sessions = only(Samples.MID), usage = Samples.usage()))
        // Under the sessions there's nothing of usage any more.
        assertNotShown(str(R.string.usage_agent_claude))
        assertNotShown(str(R.string.short_span))
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
        assertNotShown(str(R.string.usage_agent_codex))
        assertShown(str(R.string.short_span))
        assertShown(str(R.string.week_span))
        // The week is a section with its reset, and one section's name isn't in front of it.
        assertShown("Resets")
        assertShown("in 2h")
        assertNotShown("Claude Code ${str(R.string.short_span)}")
    }

    @Test fun theSnapshotsOfThePopUp() {
        Samples.NOW = fixedNow
        val models = listOf(LlmWeek("Fable", 0.4f, Samples.NOW + 5 * 24 * 3_600_000L))
        val base = DemoStation(sessions = only(Samples.MID), usage = Samples.usage().copy(perLlm = models))
        snapPopUp(object : Station by base {
            override val identity get() = Identity(tier = "max")
            override val codex = codexUsage.copy(
                allowance = codexUsage.allowance!!.copy(
                    shortWindow = Bucket(40.0, Samples.NOW + 2 * 3_600_000L),
                    weeklyWindow = Bucket(65.0, Samples.NOW + 3 * 3_600_000L),
                ),
            )
        }, "home_usage_popup_both")
    }

    @Test fun theSnapshotOfAWaitingPopUp() {
        // Home's card behind the blur counts its age from the real clock: its session is made from it too,
        // or the age (and so the picture) grows by a day each day. Only the pop-up's own times are fixed.
        val real = Samples.NOW
        val sessions = only(Samples.MID)
        Samples.NOW = fixedNow
        try {
            val base = DemoStation(sessions = sessions, usage = Samples.usage().copy(heard = false, weekReported = false))
            snapPopUp(base, "home_usage_popup")
        } finally {
            Samples.NOW = real
        }
    }

    @Test fun bothAgentsEachHaveTheirSectionWithItsOwnResets() {
        val base = DemoStation(sessions = only(Samples.MID), usage = Samples.usage())
        home(object : Station by base { override val codex = codexUsage })
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
        assertShown(str(R.string.usage_agent_codex))
        // Each section's resets name only the window: its heading says whose it is.
        assertNotShown("Claude Code ${str(R.string.short_span)}")
        assertNotShown("Codex ${str(R.string.week_span)}")
        assertEquals(2, rule.onAllNodes(androidx.compose.ui.test.hasText("Resets"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun codexAloneHasItsOwnSection() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val codex = codexUsage
            override val claude = codexAlone
        })
        openUsage()
        assertNotShown(str(R.string.usage_agent_claude))
        assertShown(str(R.string.usage_agent_codex))
        assertShown(str(R.string.week_span))
    }

    @Test fun allServersShowsEveryComputersSectionNamedAndTheOfflineOnesTagged() {
        val vega = DemoStation(sessions = emptyList())
        val mini = DemoStation(sessions = emptyList())
        val e = Everywhere(
            listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true) to vega,
                ServerStatus("mini", "mini", ReachState.Cut, needsYou = 0, active = false) to mini,
            ),
            pickedName = "vega", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(vega, e)
        assertNotShown(str(R.string.servers_tag_offline, "mini"))
        openUsage()
        assertEquals("each computer's section", 2, rule.onAllNodes(hasText(str(R.string.usage_agent_claude)) and isHeading(), useUnmergedTree = false).fetchSemanticsNodes().size)
        assertShown("vega")
        assertShown(str(R.string.servers_tag_offline, "mini"))
    }

    /** An offline computer's Codex numbers say when they're from, in the way the panel says a reset. */
    @Test fun anOfflineCodexSaysWhenItsNumbersAreFrom() {
        val from = Samples.NOW - 3_600_000L
        val vega = DemoStation(sessions = emptyList())
        val mini = object : Station by DemoStation(sessions = emptyList()) {
            override val claude = codexAlone
            override val codex = codexUsage.copy(allowance = codexUsage.allowance!!.copy(seenTime = from))
        }
        val e = Everywhere(
            listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true) to vega,
                ServerStatus("mini", "mini", ReachState.Cut, needsYou = 0, active = false) to mini,
            ),
            pickedName = "vega", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(vega, e)
        openUsage()
        assertShown(str(R.string.usage_numbers_from, usageClock(ClockStyle(Locale.getDefault(), is24Hour = false)).resetWords(from, Samples.NOW)))
    }

    /** Home's search hides nothing of the pop-up: it's Home's list the words narrow, and the button stays. */
    @Test fun aSearchStillLeavesTheButtonAndThePopUp() {
        home(DemoStation(sessions = only(Samples.MID), usage = Samples.usage()))
        rule.onNode(hasContentDescription(str(R.string.home_search))).performClick()
        rule.waitForIdle()
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
    }

    // ─── Its rows ───

    @Test fun aModelsWeekIsARowLikeTheOthers() {
        val models = listOf(LlmWeek("Fable", 0.4f, Samples.NOW + 5 * 24 * 3_600_000L), LlmWeek("Sonnet", 1f, Samples.NOW + 2 * 24 * 3_600_000L))
        home(DemoStation(sessions = only(Samples.MID), usage = Samples.usage().copy(perLlm = models)))
        openUsage()
        assertShown(str(R.string.usage_model_week, "Fable", str(R.string.week_span)))
        assertShown("Sonnet, ${str(R.string.week_span)}")
        val row = said("Fable, 7 days")
        assertTrue(row, row.contains("40 percent used"))
        // A model at its limit reads as the others' windows do.
        val full = said("Sonnet, 7 days")
        assertTrue(full, full.contains("100 percent used") && full.contains("at its limit"))
        assertShown("At its limit")
    }

    @Test fun aLimitedWindowSaysSo() {
        val usage = Samples.usage().copy(shortWindow = 1f, cappedAt = Samples.NOW)
        home(DemoStation(sessions = only(Samples.MID), usage = usage))
        openUsage()
        assertShown("At its limit")
        val row = said(str(R.string.short_span))
        assertTrue(row, row.contains("100 percent used") && row.contains("at its limit"))
    }

    @Test fun aCodexWindowAtItsLimitSaysSo() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val claude = codexAlone
            override val codex = codexUsage.copy(allowance = CodexAllowance(Bucket(100.0, Samples.NOW + 3_600_000L), Bucket(10.0, Samples.NOW + 3 * 24 * 3_600_000L), capped = true, seenTime = Samples.NOW))
        })
        openUsage()
        assertShown("At its limit")
        // The limit shows on its row, so no second word for it.
        assertNotShown(str(R.string.engine_allowance_capped))
    }

    /** Codex says it's limited with no one window used up: the note carries it. */
    @Test fun codexLimitedWithNoFullWindowSaysSoInItsNote() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val claude = codexAlone
            override val codex = codexUsage.copy(allowance = codexUsage.allowance!!.copy(capped = true))
        })
        openUsage()
        assertShown(str(R.string.engine_allowance_capped))
    }

    @Test fun waitingForNumbersSaysSoAndSaysNoResetItCantKnow() {
        val usage = Samples.usage().copy(heard = false, weekReported = false)
        home(DemoStation(sessions = only(Samples.MID), usage = usage))
        openUsage()
        assertShown(str(R.string.allowance_unclear_remark))
        assertShown(str(R.string.week_span))
        // The windows' stand-in resets aren't resets: no pace, no reset line.
        assertNotShown("Day ")
        assertNotShown("Resets")
    }

    @Test fun signedOutOrStoppedShowsNoNumbersAndWhy() {
        val base = DemoStation(sessions = only(Samples.MID), usage = Samples.usage().copy(old = true))
        home(object : Station by base { override val identity get() = Identity(condition = Identity.SIGNED_OUT) })
        openUsage()
        assertShown(str(R.string.allowance_dated_logged_out))
        assertNotShown(str(R.string.short_span))
        assertNotShown("Resets")
    }

    @Test fun codexSignedOutOrWithNoNumbersSaysOneQuietLine() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val claude = codexAlone
            override val codex = CodexFacts(present = true, isOn = true, linked = true, identity = CodexIdentity(loggedIn = false, variety = null, tier = null))
        })
        openUsage()
        assertShown(str(R.string.engine_allowance_logged_out))
        assertNotShown("Resets")
    }

    @Test fun codexWithNoNumbersYetSaysSo() {
        val base = DemoStation(sessions = only(Samples.MID))
        home(object : Station by base {
            override val claude = codexAlone
            override val codex = CodexFacts(present = true, isOn = true, linked = true)
        })
        openUsage()
        assertShown(str(R.string.engine_allowance_none))
        assertNotShown(str(R.string.short_span))
    }

    // ─── A reset's time (usageClock's forms; the words themselves are in AllUsageTest) ───

    private fun assertResetIsTheClocks(is24: Boolean) {
        val usage = Samples.usage()
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, if (is24) "24" else "12")
        try {
            home(DemoStation(sessions = only(Samples.MID), usage = usage))
            openUsage()
            assertShown(LlmWeeks.dayAndTime(usage.weeklyRefillTime, is24))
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
        val hubs = names.map { it to DemoStation(sessions = emptyList()) }
        val e = Everywhere(
            hubs.map { (n, h) -> ServerStatus(n, n, ReachState.Open, needsYou = 0, active = false) to h },
            pickedName = "s0", onOpen = { _, _ -> }, onNewSession = {},
        )
        home(hubs.first().second, e)
        openUsage()
        rule.onNode(hasText("s5"), useUnmergedTree = true).performScrollTo()
        rule.onNode(hasText("s5"), useUnmergedTree = true).assertExists()
    }

    // ─── The top bar with one more button ───

    private fun node(m: SemanticsMatcher): SemanticsNode = rule.onNode(m and isPlaced(), useUnmergedTree = true).fetchSemanticsNode()

    private fun bar() = listOf(
        usageButton,
        hasClickLabel(str(R.string.filter_title)),
        hasClickLabel(str(R.string.sort_title)),
        hasClickLabel(str(R.string.home_search)),
        hasClickLabel(str(R.string.fresh_chat)),
    )

    private fun markRight() = node(hasContentDescription(str(R.string.home_mark_label))).boundsInRoot.right

    /**
     * The Console look's bar (2026-11-10): every key keeps its whole 44dp target, in order, never running over the mark
     * or the chip's name; short of room the keys wrap onto a second line rather than scrolling or squeezing.
     */
    private fun assertBarWhole(chip: String) {
        val px = rule.density.density
        val keys = bar().map { node(it).boundsInRoot }
        // 44dp targets since 2026-11-10, so the bar is one line on the owner's 378dp phone (ConsoleKey's small).
        for (k in keys) assertTrue("a key's target isn't squeezed: $k", k.width >= 44 * px - 1f && k.height >= 44 * px - 1f)
        val mark = markRight()
        val width = rule.onRoot().fetchSemanticsNode().boundsInRoot.right
        for (k in keys) assertTrue("on screen and past the mark, or under it: $k", k.right <= width + 0.5f && (k.left >= mark - 1f || k.top > keys.first().top))
        // The chip's own name: every card names its server too since 2026-11-10.
        val name = node(hasText(chip) and hasAnyAncestor(hasClickLabel(str(R.string.servers_chip_label)))).boundsInRoot
        val new = keys.last()
        assertTrue("in order, before the chip", (kotlin.math.abs(new.top - name.top) < 48 * px && new.right <= name.left + 1f) || name.top >= new.bottom - 1f)
        assertTrue("the chip's name is on screen", name.width > 0f && name.right <= width)
    }

    @Config(qualifiers = "w360dp-h640dp-hdpi")
    @Test fun aNarrowPhoneKeepsEveryButtonsTargetAndItsCircle() {
        home(DemoStation(sessions = only(Samples.MID)))
        assertBarWhole("vega")
        rule.snap("home_top_bar_narrow")
    }

    @Config(qualifiers = "w320dp-h640dp-hdpi")
    @Test fun aVeryNarrowPhoneScrollsTheButtonsRatherThanRunningOverTheMark() {
        // The Console bar wraps its keys onto a second line here instead of scrolling them (2026-11-10): every one in view.
        home(DemoStation(sessions = only(Samples.MID)))
        assertBarWhole("vega")
        assertTrue("the usage key is in view", node(usageButton).boundsInRoot.width > 0f)
        openUsage()
        assertShown(str(R.string.usage_agent_claude))
    }

    @Config(qualifiers = "w360dp-h640dp-hdpi")
    @Test fun aLargeFontOnANarrowPhoneKeepsEveryButtonsTarget() {
        home(DemoStation(sessions = only(Samples.MID)), fontScale = 2f)
        assertBarWhole("vega")
    }
    // ─── The bottom navigation ───

    private fun tab(name: Int) = hasText(str(name)) and isSelectable()

    @Test fun theBottomNavChangesHomesTab() {
        home(DemoStation(sessions = only(Samples.MID)))
        rule.onNode(tab(R.string.chats) and isSelected()).assertExists()
        rule.onNode(tab(R.string.past)).performClick()
        rule.waitForIdle()
        rule.onNode(tab(R.string.past) and isSelected()).assertExists()
        rule.onNode(tab(R.string.prefs_page)).performClick()
        rule.waitForIdle()
        rule.onNode(tab(R.string.prefs_page) and isSelected()).assertExists()
        rule.snap("home_bottom_nav_settings")
    }

    @Test fun theBottomNavOverSettingsPagesHasSettingsSelectedAndPassesEveryTap() {
        val picked = mutableListOf<Pane>()
        rule.setContent { Harness(spy) { SettingsPageBar(visible = true, onSelect = { picked += it }) } }
        rule.waitForIdle()
        rule.onNode(tab(R.string.prefs_page) and isSelected()).assertExists()
        rule.onNode(tab(R.string.chats)).performClick()
        rule.onNode(tab(R.string.prefs_page)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Pane.Chats, Pane.Options), picked)
    }

    @Test fun theSettingsTabHasASmallDotBesideItsWordOnlyWhileAnAgentHasAnUpdate() {
        var dot by androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { Harness(spy) { SettingsPageBar(visible = true, onSelect = {}, settingsDot = dot) } }
        rule.waitForIdle()
        // The Console tabs' mark (2026-11-10): a 6dp square after Settings' word, its words in the tab's own sentence
        // (where it's drawn is ConsoleTabs' own test's, in :desktop; the picture shows it).
        val said = tab(R.string.prefs_page) and hasContentDescription(str(R.string.tab_update_dot), substring = true)
        rule.onNode(said).assertExists()
        rule.snap("home_bottom_nav_update_dot")
        dot = false
        rule.waitForIdle()
        rule.onNode(said).assertDoesNotExist()
    }
}
