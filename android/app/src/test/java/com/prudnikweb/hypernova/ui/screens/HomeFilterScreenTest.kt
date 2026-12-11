@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.PrefsKeyValue
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeFilterPref
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's filter (owner, 2026-11-01; ui/home/HomeFilter.kt, HomeFilterSheet.kt): the button beside
 * the search, its sheet, the chip over the list that says what's shown and how many that need you
 * it hides, Clear, the empty result, with one computer and with "All servers".
 */
@RunWith(RobolectricTestRunner::class)
class HomeFilterScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    @Before fun setUp() = resetPrefs()

    private fun only(vararg ids: String): List<Chat> = Samples.sessions().filter { it.ref in ids }

    private fun home(hub: DemoStation, everywhere: Everywhere? = null, servers: ServerChoice? = null, fontScale: Float? = null) {
        rule.setContent {
            Harness(spy) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
                    StartScreen(
                        hub, 
                        project = null, onClearProject = {},
                        onOpen = { spy.opened += "session:$it" },
                        onNewSession = {},
                        settings = {},
                        servers = servers, everywhere = everywhere,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun openSheet() {
        rule.onNode(hasClickLabel(str(R.string.filter_title))).performClick()
        rule.waitForIdle()
    }

    /** A choice in the sheet: a state or the preset (a switch), or one of a row (All, a project, a server). */
    private fun toggle(text: String) = rule.onNode(hasText(text) and isToggleable())
    private fun choice(text: String) = rule.onNode(hasText(text) and isSelectable())

    private fun done() {
        rule.onNodeWithText(str(R.string.filter_done)).performClick()
        rule.waitForIdle()
    }

    private fun chip(said: String) = rule.onNodeWithContentDescription(said)
    private fun showing(what: String) = str(R.string.filter_showing, what)
    private fun hidden(n: Int) = context.resources.getQuantityString(R.plurals.filter_waiting_hidden, n, n)
    private val saved get() = HomeFilter.load(PrefsKeyValue(com.prudnikweb.hypernova.data.AndroidPrefs(context.getSharedPreferences("hypernova_ui", Context.MODE_PRIVATE))))

    @Test fun theButtonOpensTheSheet() {
        home(DemoStation())
        // Off: nothing over the list, and the button isn't lit.
        rule.onNodeWithContentDescription(str(R.string.filter_button_on)).assertDoesNotExist()
        openSheet()
        rule.onNodeWithText(str(R.string.filter_title)).assertExists()
        toggle(str(R.string.filter_active)).assertExists()
        for (g in listOf(R.string.filter_review, R.string.filter_needs_you, R.string.filter_working, R.string.filter_completed)) toggle(str(g)).assertIsOn()
        // Three projects on Home (hypernova, infra, notes): their row, All chosen. One computer: no server row.
        choice("infra").assertExists()
        rule.onNodeWithText(str(R.string.filter_project)).assertExists()
        rule.onNodeWithText(str(R.string.filter_server)).assertDoesNotExist()
        // Claude Code alone here: no agent row.
        rule.onNodeWithText(str(R.string.filter_agent)).assertDoesNotExist()
        rule.snap("home_filter_sheet")
    }

    @Test fun activeShowsNeedsYouAndWorkingAndTheChipSaysSo() {
        home(DemoStation())
        openSheet()
        toggle(str(R.string.filter_active)).performClick()
        rule.waitForIdle()
        toggle(str(R.string.filter_active)).assertIsOn()
        done()
        rule.onNodeWithText("Fix the build").assertExists()
        rule.onNodeWithText("Refactor parser").assertExists()
        rule.onNodeWithText("Zeta cleanup").assertDoesNotExist()
        rule.onNodeWithText("Mid sprint notes").assertDoesNotExist()
        chip(showing("Needs you + Working")).assertExists()
        rule.onNodeWithText(showing("Needs you + Working"), useUnmergedTree = true).assertExists()
        // Nothing that needs you is hidden by it: no amber count.
        rule.onNodeWithText(hidden(2).uppercase(), substring = true, ignoreCase = true).assertDoesNotExist()
        // The button is lit, and the choice is kept on the phone.
        rule.onNodeWithContentDescription(str(R.string.filter_button_on)).assertExists()
        assertEquals(HomeFilter.ACTIVE, saved.groups)
        rule.snap("home_filter_active")
    }

    @Test fun theChipCountsWhatNeedsYouOutsideIt() {
        HomeFilterPref.set(context, HomeFilter(groups = setOf(HomeGroup.Working)))
        home(DemoStation())
        chip(showing("Working")).assertExists()
        rule.onNodeWithText("Refactor parser").assertExists()
        rule.onNodeWithText("Fix the build").assertDoesNotExist()
        // Fix the build and Deploy check wait on the owner, outside the filter.
        rule.onNodeWithText(hidden(2)).assertExists()
    }

    @Config(qualifiers = "+h1900dp")
    @Test fun clearShowsEverythingAgain() {
        HomeFilterPref.set(context, HomeFilter(groups = setOf(HomeGroup.Completed), project = "hypernova"))
        home(DemoStation())
        chip(showing("Completed · hypernova")).assertExists()
        rule.onNodeWithText("Mid sprint notes").assertDoesNotExist()
        chip(showing("Completed · hypernova")).performClick()
        rule.waitForIdle()
        chip(showing("Completed · hypernova")).assertDoesNotExist()
        for (name in listOf("Fix the build", "Refactor parser", "Mid sprint notes")) rule.onNodeWithText(name).assertExists()
        assertEquals(HomeFilter.NONE, saved)
    }

    @Test fun theSheetsClearToo() {
        HomeFilterPref.set(context, HomeFilter(groups = HomeFilter.ACTIVE))
        home(DemoStation())
        openSheet()
        rule.onNodeWithText(str(R.string.filter_clear)).performClick()
        rule.waitForIdle()
        toggle(str(R.string.filter_completed)).assertIsOn()
        assertEquals(HomeFilter.NONE, saved)
    }

    @Test fun nothingLeftSaysSoWithClear() {
        HomeFilterPref.set(context, HomeFilter(groups = setOf(HomeGroup.Completed)))
        home(DemoStation(sessions = only(Samples.BUILD, Samples.PARSER)))
        rule.onNodeWithText(str(R.string.filter_none)).assertExists()
        rule.onNodeWithText("Fix the build").assertDoesNotExist()
        rule.snap("home_filter_empty")
        rule.onNodeWithText(str(R.string.filter_clear)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.filter_none)).assertDoesNotExist()
        rule.onNodeWithText("Fix the build").assertExists()
    }

    @Test fun aSearchLooksOnlyWithinTheFilter() {
        HomeFilterPref.set(context, HomeFilter(groups = HomeFilter.ACTIVE))
        home(DemoStation())
        rule.onNodeWithContentDescription(str(R.string.home_search)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("zeta")
        rule.waitForIdle()
        // Zeta cleanup is Completed: the filter leaves it out, so the search finds nothing.
        rule.onNodeWithText("Zeta cleanup").assertDoesNotExist()
        rule.onNodeWithText(str(R.string.home_no_match)).assertExists()
        chip(showing("Needs you + Working")).assertExists()
    }

    // ─── All servers ───

    private fun everywhere(): Pair<DemoStation, Everywhere> {
        val vega = DemoStation(sessions = only(Samples.BUILD, Samples.ZETA))
        val mini = DemoStation(
            sessions = listOf(Samples.session("s-mini", "Mini backup", ChatState.Busy, 10, project = "backup")),
            approvals = emptyMap(),
        )
        val e = Everywhere(
            listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 1, active = true) to vega,
                ServerStatus("mini", "mini", ReachState.Open, needsYou = 0, active = false) to mini,
            ),
            pickedName = "vega",
            onOpen = { server, id -> spy.opened += "$server:$id" },
            onNewSession = {},
        )
        return vega to e
    }

    @Test fun allServersOffersEachServerAndShowsOnlyIts() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        openSheet()
        rule.onNodeWithText(str(R.string.filter_server)).assertExists()
        // Both computers' projects: backup (mini's) and hypernova (vega's).
        choice("backup").assertExists()
        choice("mini").performClick()
        rule.waitForIdle()
        choice("mini").assertIsSelected()
        rule.snap("home_filter_sheet_all_servers")
        done()
        rule.onNodeWithText("Mini backup").assertExists()
        rule.onNodeWithText("Fix the build").assertDoesNotExist()
        rule.onNodeWithText("Zeta cleanup").assertDoesNotExist()
        chip(showing("mini")).assertExists()
        // vega's Fix the build needs the owner, outside the filter.
        rule.onNodeWithText(hidden(1)).assertExists()
        assertEquals("mini", saved.server)
        rule.snap("home_filter_all_servers")
    }

    @Test fun aServerKeptForAllServersWaitsWithOneComputer() {
        HomeFilterPref.set(context, HomeFilter(server = "mini"))
        home(DemoStation())
        // One computer: no server filter applies, nothing is narrowed, no chip.
        rule.onNodeWithText("Fix the build").assertExists()
        chip(showing("mini")).assertDoesNotExist()
        rule.onNodeWithContentDescription(str(R.string.filter_button_on)).assertDoesNotExist()
        // A change here keeps it for All servers.
        openSheet()
        toggle(str(R.string.filter_active)).performClick()
        rule.waitForIdle()
        assertEquals(HomeFilter(groups = HomeFilter.ACTIVE, server = "mini"), saved)
    }

    // ─── The top bar still fits ───

    /**
     * [text] is drawn whole: as wide as its words and not cut in height.
     */
    private fun assertWhole(text: String) {
        val node = rule.onNode(hasText(text) and hasAnyAncestor(hasClickLabel(str(R.string.servers_chip_label))) and isPlaced() and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val l = layouts.single()
        assertTrue("\"$text\" is cut short", l.size.width >= kotlin.math.ceil(l.multiParagraph.intrinsics.maxIntrinsicWidth) - 0.5f && !l.didOverflowHeight)
    }

    private fun placed(matcher: SemanticsMatcher) = rule.onNode(matcher and isPlaced(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /**
     * The Console look's bar (2026-11-10): usage, the filter, the sort, the lens, New session's plus and the chip, each a
     * whole 44dp target, in reading order (left to right on a line, or on a later line where they wrap), none over the
     * next or over the mark, the chip's name whole and on screen. Returns the targets in order.
     */
    private fun assertBarInOrder(chip: String): List<androidx.compose.ui.geometry.Rect> {
        val keys = listOf(
            placed(hasClickLabel(str(R.string.allowance))),
            placed(hasClickLabel(str(R.string.filter_title))),
            placed(hasClickLabel(str(R.string.sort_title))),
            placed(hasClickLabel(str(R.string.home_search))),
            placed(hasClickLabel(str(R.string.fresh_chat))),
            placed(hasClickLabel(str(R.string.servers_chip_label))),
        )
        val px = rule.density.density
        val mark = placed(hasContentDescription(str(R.string.home_mark_label)))
        val width = rule.onNode(isRoot()).fetchSemanticsNode().boundsInRoot.right
        for (k in keys) {
            // 44dp since 2026-11-10, so the bar is one line on the owner's 378dp phone (ConsoleKey's small).
            assertTrue("a whole 44dp target: $k", k.width >= 44 * px - 1f && k.height >= 44 * px - 1f)
            assertTrue("on screen: $k of $width", k.left >= 0f && k.right <= width + 0.5f)
            assertTrue("not over the mark: $k, $mark", !k.overlaps(mark) || k.top >= mark.bottom - 1f)
        }
        for ((a, b) in keys.zipWithNext()) {
            val sameLine = kotlin.math.abs(a.top - b.top) < 1f
            assertTrue("in order, none over the next: $a, $b", (sameLine && a.right <= b.left + 0.5f) || b.top >= a.bottom - 1f)
        }
        // The chip's own name: every card names its server too since 2026-11-10.
        val name = placed(hasText(chip) and hasAnyAncestor(hasClickLabel(str(R.string.servers_chip_label))))
        assertTrue("the chip's name is on screen", name.right <= width && name.width > 0f)
        assertWhole(chip)
        return keys
    }

    /** All on one line: every key's target at the first one's height. */
    private fun assertOneLine(keys: List<androidx.compose.ui.geometry.Rect>) =
        assertTrue("one line: $keys", keys.all { kotlin.math.abs(it.top - keys.first().top) < 1f })

    /** At the usual font, on the tests' 392dp phone, the six keys fit on one line beside the mark. */
    @Test fun theTopBarFitsAtTheUsualFont() {
        home(DemoStation())
        assertOneLine(assertBarInOrder("vega"))
    }

    /** With All servers the chip says "All", on one line too. */
    @Test fun theTopBarFitsAtTheUsualFontWithAllServers() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        assertOneLine(assertBarInOrder(str(R.string.servers_all_chip)))
    }

    /** At the owner's width (about 378dp, 354dp between the margins), with All servers: one line (owner, 2026-11-10). */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun theTopBarIsOneLineAtTheOwnersWidthWithAllServers() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        rule.snap("home_top_bar_owner_all")
        assertOneLine(assertBarInOrder(str(R.string.servers_all_chip)))
    }

    /** At the owner's width with one server shown and another needing the owner (the chip's badge): one line. */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun theTopBarIsOneLineAtTheOwnersWidthWithABadge() {
        val servers = listOf(
            ServerStatus("ox", "ox", ReachState.Open, needsYou = 0, active = true),
            ServerStatus("juniper", "juniper", ReachState.Open, needsYou = 1, active = false),
        )
        home(DemoStation(mac = Samples.mac().copy(name = "ox")), servers = ServerChoice(servers, {}, {}))
        rule.snap("home_top_bar_owner_badge")
        assertOneLine(assertBarInOrder("ox"))
    }

    /**
     * At 420dp (the emulator DEV-SETUP sizes as the Nothing Phone 3) there's room for the full gaps: 6dp between targets,
     * 18dp clear between the drawn squares.
     */
    @Config(qualifiers = "+w420dp")
    @Test fun aWiderPhoneHasTheFullGapsBetweenKeys() {
        home(DemoStation())
        val keys = assertBarInOrder("vega")
        assertOneLine(keys)
        val px = rule.density.density
        for ((a, b) in keys.take(5).zipWithNext()) assertEquals("6dp between targets", 6 * px, b.left - a.right, 1f)
    }

    /**
     * The owner's rule (the server menu had names squeezed out before): at a large font, with All, the chip still says
     * "All" whole, on screen; the keys keep their targets and wrap rather than squeeze.
     */
    @Test fun theTopBarFitsAtALargeFontWithAllServers() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true), fontScale = 1.3f)
        assertBarInOrder(str(R.string.servers_all_chip))
        rule.snap("home_filter_top_bar_large_font")
    }
}
