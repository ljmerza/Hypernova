package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.top
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.FILTER_TAG
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SORT_TAG
import com.prudnikweb.hypernova.ui.home.FilterAgent
import com.prudnikweb.hypernova.ui.home.HomeFilter
import com.prudnikweb.hypernova.ui.home.HomeGroup
import com.prudnikweb.hypernova.ui.home.HomeSort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The session list's filter and sort (owner, 2026-12-16), the phone's own rules on the desktop's list: two keys beside the search
 * box, a box under each, a line saying what's shown. Through the real screen and hub over real mutual TLS, as
 * SessionSearchTest does (docs/PLATFORMS.md, the Home table).
 */
@OptIn(ExperimentalTestApi::class)
class SessionFilterSortTest {
    private lateinit var d: FakeDaemon

    private val stream = "Stream invoice exports"
    private val approve = "Approve the schema change"
    private val widget = "Fix the widget crash"
    private val landing = "Landing page copy"
    private val notes = "Release notes"
    private val links = "Check the links"
    private val zeta = "Zeta cleanup"

    /**
     * Ready for review: Zeta. Needs you: Approve. Working: Stream, and Notes, which stands there because Links (an isolated session it
     * started, so under it) works. Completed: Widget (a Codex session) and Landing. Recent activity runs Landing, Widget, the reverse of
     * the names' order in Completed; in Working, Notes comes before Stream by name and by recent activity, after it by project.
     */
    private fun sessions(codex: Boolean = true) = listOf(
        session("s1", state = "busy", title = stream, lastActivityAt = 1_000) { put("workspaceName", "invoices") },
        session("s2", state = "your_turn", title = approve, lastActivityAt = 2_000) { put("workspaceName", "ledger") },
        session("s3", state = "resting", title = widget, lastActivityAt = 1_000) {
            put("workspaceName", "hypernova")
            if (codex) put("engine", "codex")
        },
        session("s4", state = "resting", title = landing, lastActivityAt = 5_000) { put("workspaceName", "alpha") },
        session("s5", state = "resting", title = notes, lastActivityAt = 3_000) { put("workspaceName", "site") },
        session("s6", state = "busy", title = links, lastActivityAt = 7_000) {
            put("workspaceName", "pages")
            put("isolation", JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", "s5"))
        },
        session("s7", state = "resting", title = zeta, lastActivityAt = 4_000) { put("workspaceName", "parcelkit").put("reviewPrCount", 2) },
    )

    @Before fun fresh() {
        DesktopRig.reset()
        main {
            shell.filterTo(HomeFilter.NONE)
            shell.sortTo(HomeSort.DEFAULT)
        }
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions(), approvals = listOf(approval("a2", "s2", kind = "inquiry")))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        main {
            shell.filterTo(HomeFilter.NONE)
            shell.sortTo(HomeSort.DEFAULT)
        }
        d.close()
    }

    private fun ComposeUiTest.up(count: Int = 7, on: Shell = shell) {
        setContent { RootScreen(on, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= count }
        waitForIdle()
    }

    private fun word(k: Str) = DesktopStrings.text(k)

    /** The search box above the list. */
    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(LIST_TAG)))

    /** The filter key: in whatever state with no argument, else off (false) or lit (true). */
    private fun ComposeUiTest.filterKey(on: Boolean? = null) = when (on) {
        null -> onNode(hasContentDescription(Ui.filter_title.text(), substring = true))
        else -> onNodeWithContentDescription((if (on) Ui.filter_button_on else Ui.filter_title).text())
    }

    /** The sort key: in whatever state with no argument, else off, or lit with this sort's words. */
    private fun ComposeUiTest.sortKey(by: HomeSort? = null, off: Boolean = false) = when {
        off -> onNodeWithContentDescription(Ui.sort_title.text())
        by == null -> onNode(hasContentDescription(Ui.sort_title.text(), substring = true))
        else -> onNodeWithContentDescription(Ui.sort_button_on.format(word(sortStr(by))))
    }

    private fun sortStr(s: HomeSort) = when (s) {
        HomeSort.Name -> Str.sort_name
        HomeSort.Recent -> Str.sort_recent
        HomeSort.Project -> Str.sort_project
        HomeSort.Server -> Str.sort_server
    }

    private fun ComposeUiTest.inFilter(text: String) = onNode(hasText(text, ignoreCase = true) and hasAnyAncestor(hasTestTag(FILTER_TAG)))
    private fun ComposeUiTest.inSort(text: String) = onNode(hasText(text, ignoreCase = true) and hasAnyAncestor(hasTestTag(SORT_TAG)))
    private fun ComposeUiTest.filterBox() = onNode(hasTestTag(FILTER_TAG))
    private fun ComposeUiTest.sortBox() = onNode(hasTestTag(SORT_TAG))

    private fun ComposeUiTest.openFilter() {
        filterKey().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openSort() {
        sortKey().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        top().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun ComposeUiTest.ctrlF() {
        top().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.F)
            keyUp(Key.CtrlLeft)
        }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.typed(): String = fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ComposeUiTest.counts(): List<String> =
        onAllNodes(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasText("", substring = true)).fetchSemanticsNodes()
            .mapNotNull { it.config.takeIf { c -> SemanticsProperties.Text in c }?.get(SemanticsProperties.Text)?.joinToString("") { t -> t.text } }

    private fun showing(vararg pieces: String) = Ui.filter_showing.format(pieces.joinToString(" · "))
    private val activeWords = "Needs you + Working"

    private fun above(a: SemanticsNodeInteraction, b: SemanticsNodeInteraction) = a.getBoundsInRoot().top < b.getBoundsInRoot().top

    private fun hidden(n: Int) = DesktopStrings.quantityNamed("filter_waiting_hidden", n).format(n)

    private val DpRect.w get() = right - left
    private val DpRect.h get() = bottom - top
    private val DpRect.cy get() = (top + bottom) / 2

    private fun ComposeUiTest.assertInside(r: DpRect, w: Int, h: Int) {
        assertTrue("$r in ${w}x$h", r.left.value >= 0f && r.top.value >= 0f && r.right.value <= w && r.bottom.value <= h)
    }

    // ── 2. Two square keys on the search box's line ──────────────────────────────────────────────

    @Test fun twoSquareKeysSitBesideTheSearchBoxOnItsLineWithThePhonesWords() = runDesktopComposeUiTest(1200, 1200) {
        up()
        val box = box().getBoundsInRoot()
        val f = filterKey().getBoundsInRoot()
        val s = sortKey().getBoundsInRoot()
        filterKey().assertIsDisplayed()
        sortKey().assertIsDisplayed()
        assertTrue("the filter key's right of the box", f.left >= box.right - 0.5f.dp)
        assertTrue("the sort key's right of the filter key", s.left >= f.right - 0.5f.dp)
        assertEquals("on the box's line", box.cy.value, f.cy.value, 2f)
        assertEquals("on the box's line", box.cy.value, s.cy.value, 2f)
        assertEquals("square", f.w.value, f.h.value, 1f)
        assertEquals("square", s.w.value, s.h.value, 1f)
        assertEquals("Filter sessions", Ui.filter_title.text())
        assertEquals("Filter sessions, on", Ui.filter_button_on.text())
        assertEquals("Sort sessions", Ui.sort_title.text())
    }

    @Test fun theKeysAreLitWithTheirWordsOnlyWhileSomethingIsChosen() = runDesktopComposeUiTest(1200, 1200) {
        up()
        filterKey(on = true).assertDoesNotExist()
        sortKey(HomeSort.Recent).assertDoesNotExist()
        openFilter()
        inFilter(Ui.filter_title.text()).assertDoesNotExist()
        inFilter(word(Str.filter_active)).performClick()
        filterKey(on = true).assertIsDisplayed()
        key(Key.Escape)
        openSort()
        inSort(word(Str.sort_name)).performClick()
        // The default isn't a choice: not lit.
        sortKey(off = true).assertIsDisplayed()
        openSort()
        inSort(word(Str.sort_recent)).performClick()
        sortKey(HomeSort.Recent).assertIsDisplayed()
        assertEquals("Sort sessions, Recent activity, newest first", Ui.sort_button_on.format(word(Str.sort_recent)))
    }

    @Test fun aKeySaysWhatItIsOnHover() = runDesktopComposeUiTest(1200, 1200) {
        up()
        onAllNodesWithText(Ui.filter_title.text()).assertCountEquals(0)
        filterKey().performMouseInput { moveTo(center) }
        until("its words") { onAllNodesWithText(Ui.filter_title.text()).fetchSemanticsNodes().isNotEmpty() }
        sortKey().performMouseInput { moveTo(center) }
        until("the sort key's words") { onAllNodesWithText(Ui.sort_title.text()).fetchSemanticsNodes().isNotEmpty() }
    }

    // ── 3. The filter's box ──────────────────────────────────────────────────────────────────────

    @Test fun theFilterKeyOpensABoxUnderItWithThePhonesChoices() = runDesktopComposeUiTest(1200, 1200) {
        up()
        filterBox().assertDoesNotExist()
        openFilter()
        filterBox().assertIsDisplayed()
        inFilter(word(Str.filter_active)).assertIsDisplayed()
        inFilter(word(Str.filter_state)).assertIsDisplayed()
        for (k in listOf(Str.filter_review, Str.filter_needs_you, Str.filter_working, Str.filter_completed)) inFilter(word(k)).assertIsDisplayed()
        // Two agents are in use (a Codex session is there), and there are several projects. A server isn't offered: one is shown at a time.
        inFilter(word(Str.filter_agent)).assertIsDisplayed()
        inFilter(word(Str.filter_agent_codex)).assertIsDisplayed()
        inFilter(word(Str.filter_project)).assertIsDisplayed()
        inFilter("hypernova").assertIsDisplayed()
        inFilter(word(Str.filter_server)).assertDoesNotExist()
        val key = filterKey().getBoundsInRoot()
        val under = filterBox().getBoundsInRoot()
        assertTrue("under its key", under.top >= key.bottom - 1.dp)
        assertTrue("under its key, not across the window", under.left <= key.right && under.right >= key.left)
        render("filter-sort-0-box")
    }

    @Test fun agentAndProjectAreOfferedOnlyWhereTheyMatter() = runDesktopComposeUiTest(1200, 1200) {
        d.snapshot = snapshot("vega", sessions = listOf(sessions(codex = false)[0], sessions(codex = false)[1].also { it.put("workspaceName", "invoices") }))
        up(2)
        openFilter()
        inFilter(word(Str.filter_state)).assertIsDisplayed()
        inFilter(word(Str.filter_agent)).assertDoesNotExist()
        inFilter(word(Str.filter_project)).assertDoesNotExist()
    }

    @Test fun eachClickAppliesAtOnceAndTheBoxStaysOpen() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_working)).performClick()
        filterBox().assertIsDisplayed()
        row(stream).assertDoesNotExist()
        row(approve).assertIsDisplayed()
        row(widget).assertIsDisplayed()
        inFilter(word(Str.filter_active)).performClick()
        filterBox().assertIsDisplayed()
        row(stream).assertIsDisplayed()
        row(approve).assertIsDisplayed()
        row(widget).assertDoesNotExist()
        row(landing).assertDoesNotExist()
        // One project, then one agent, narrow by what's chosen.
        inFilter(word(Str.filter_active)).performClick()
        inFilter("site").performClick()
        row(notes).assertIsDisplayed()
        row(landing).assertDoesNotExist()
        filterBox().assertIsDisplayed()
        inFilter(word(Str.filter_agent_codex)).performClick()
        row(notes).assertDoesNotExist()
        inFilter(word(Str.filter_clear)).performClick()
        row(notes).assertIsDisplayed()
        row(widget).assertIsDisplayed()
        row(stream).assertIsDisplayed()
    }

    @Test fun escapeAndAClickOutsideCloseItAndTheOtherBoxClosesIt() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        key(Key.Escape)
        filterBox().assertDoesNotExist()
        openFilter()
        inPane(Ui.desk_pane_none.text()).performClick()
        waitForIdle()
        filterBox().assertDoesNotExist()
        openFilter()
        openSort()
        filterBox().assertDoesNotExist()
        sortBox().assertIsDisplayed()
        key(Key.Escape)
        sortBox().assertDoesNotExist()
    }

    @Test fun manyProjectsScrollInsideTheBoxAndItFitsASmallWindow() = runDesktopComposeUiTest(600, 500) {
        d.snapshot = snapshot("vega", sessions = (0 until 25).map { i -> session("p%02d".format(i), state = "resting", title = "Job %02d".format(i)) { put("workspaceName", "proj-%02d".format(i)) } })
        up(25)
        openFilter()
        val last = inFilter("proj-24")
        last.performScrollTo()
        last.assertIsDisplayed()
        assertInside(filterBox().getBoundsInRoot(), 600, 500)
        last.performClick()
        row("Job 24").assertIsDisplayed()
        row("Job 00").assertDoesNotExist()
    }

    // ── 4. The sort's box ────────────────────────────────────────────────────────────────────────

    @Test fun theSortKeyOpensABoxUnderItWithThreeChoicesTheChosenOneTickedAndTheLineAboutGroups() = runDesktopComposeUiTest(1200, 1200) {
        up()
        sortBox().assertDoesNotExist()
        openSort()
        sortBox().assertIsDisplayed()
        inSort(word(Str.sort_name)).assertIsSelected()
        inSort(word(Str.sort_recent)).assertIsNotSelected()
        inSort(word(Str.sort_project)).assertIsDisplayed()
        inSort(word(Str.sort_server)).assertDoesNotExist()
        inSort(Ui.sort_within_groups.text()).assertIsDisplayed()
        assertEquals("Within each group: Ready for review, Needs input, Working, Completed.", Ui.sort_within_groups.text())
        val key = sortKey().getBoundsInRoot()
        val under = sortBox().getBoundsInRoot()
        assertTrue("under its key", under.top >= key.bottom - 1.dp)
        assertTrue("under its key", under.left <= key.right && under.right >= key.left)
        render("filter-sort-1-sort-box")
    }

    @Test fun aChoiceOfSortAppliesAtOnceAndClosesTheBox() = runDesktopComposeUiTest(1200, 1200) {
        up()
        // By name: Widget, Landing in Completed; Notes, Stream in Working.
        assertTrue(above(row(widget), row(landing)) && above(row(notes), row(stream)))
        openSort()
        inSort(word(Str.sort_recent)).performClick()
        sortBox().assertDoesNotExist()
        assertTrue("newest first: Landing, Widget; Notes, Stream", above(row(landing), row(widget)) && above(row(notes), row(stream)))
        openSort()
        inSort(word(Str.sort_recent)).assertIsSelected()
        inSort(word(Str.sort_project)).performClick()
        sortBox().assertDoesNotExist()
        // By project: alpha (Landing), hypernova (Widget); invoices (Stream), site (Notes).
        assertTrue(above(row(landing), row(widget)) && above(row(stream), row(notes)))
        // The groups keep their order whatever the sort.
        assertTrue(above(row(zeta), row(approve)) && above(row(approve), row(stream)) && above(row(stream), row(landing)))
    }

    // ── 5. "Showing: …" ──────────────────────────────────────────────────────────────────────────

    @Test fun whileAFilterIsOnALineUnderTheBoxSaysWhatIsShownAndItsCrossClearsIt() = runDesktopComposeUiTest(1200, 1200) {
        up()
        onAllNodesWithText("Showing", substring = true).assertCountEquals(0)
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        val line = onNodeWithText(showing(activeWords))
        line.assertIsDisplayed()
        assertEquals("Showing: Needs you + Working", showing(activeWords))
        assertTrue("under the search box", line.getBoundsInRoot().top >= box().getBoundsInRoot().bottom - 1.dp)
        render("filter-sort-2-chip")
        line.performClick()
        waitForIdle()
        onAllNodesWithText("Showing", substring = true).assertCountEquals(0)
        row(widget).assertIsDisplayed()
        filterKey(on = true).assertDoesNotExist()
    }

    @Test fun theLineNamesTheAgentAndTheProjectToo() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_completed)).performClick()
        inFilter(word(Str.filter_agent_codex)).performClick()
        inFilter("hypernova").performClick()
        key(Key.Escape)
        val pieces = HomeFilter(groups = setOf(HomeGroup.ReadyForReview, HomeGroup.NeedsInput, HomeGroup.Working), agent = FilterAgent.Codex, project = "hypernova")
        assertEquals(pieces, shell.filter)
        onNodeWithText(showing("Ready for review + Needs you + Working", "Codex", "hypernova")).assertIsDisplayed()
    }

    @Test fun inAmberItSaysHowManyNeedYouAndAreHiddenAndAClickShowsThem() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        // Needs you is shown by Active: nothing hidden to say.
        onAllNodesWithText(hidden(1), substring = true).assertCountEquals(0)
        openFilter()
        inFilter(word(Str.filter_needs_you)).performClick()
        key(Key.Escape)
        row(approve).assertDoesNotExist()
        assertEquals("1 needs you, hidden", hidden(1))
        val amber = onNodeWithText(hidden(1))
        amber.assertIsDisplayed()
        assertTrue("on the line of the words", kotlin.math.abs(amber.getBoundsInRoot().cy.value - onNodeWithText(showing("Working")).getBoundsInRoot().cy.value) < 40f)
        amber.performClick()
        waitForIdle()
        row(approve).assertIsDisplayed()
        onAllNodesWithText("Showing", substring = true).assertCountEquals(0)
    }

    // ── 6. The search among what the filter shows ────────────────────────────────────────────────

    @Test fun theSearchLooksOnlyAmongWhatTheFilterShows() = runDesktopComposeUiTest(1200, 1200) {
        d.ok("GET", "/api/past/find", JSONObject().put("incomplete", false).put("hits", JSONArray()))
        up()
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        // Landing page copy is Completed: not among what Active shows, so it isn't found.
        box().performTextInput("landing")
        until("the server's asked") { d.count("GET", "/api/past/find") == 1 }
        until("it's done looking") { runCatching { onNodeWithText(Ui.home_no_match.text()).assertExists() }.isSuccess }
        row(landing).assertDoesNotExist()
        row(notes).assertDoesNotExist()
        onNodeWithText(Ui.home_no_match.text()).assertIsDisplayed()
    }

    @Test fun serverHitsOutsideTheFilterAreLeftOut() = runDesktopComposeUiTest(1200, 1200) {
        d.ok("GET", "/api/past/find", JSONObject().put("incomplete", false).put("hits", JSONArray(listOf("s1", "s4").map { ref ->
            JSONObject().put("ref", ref).put("snippet", "the cold start crash").put("speaker", "assistant").put("hitCount", 1)
                .put("highlights", JSONArray().put(JSONObject().put("begin", 4).put("finish", 8)))
        })))
        up()
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        box().performTextInput("cold")
        until("the server's asked") { d.count("GET", "/api/past/find") >= 1 }
        until("the one it shows") { runCatching { row(stream).assertExists() }.isSuccess }
        row(landing).assertDoesNotExist()
        row(widget).assertDoesNotExist()
    }

    @Test fun nothingLeftByTheFilterAloneSaysSoAndKeepsTheBoxTheKeysAndTheLine() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter("ledger").performClick()
        inFilter(word(Str.filter_needs_you)).performClick()
        key(Key.Escape)
        assertEquals("No sessions match this filter", Ui.filter_none.text())
        onNodeWithText(Ui.filter_none.text()).assertIsDisplayed()
        onNodeWithText(Ui.home_no_match.text()).assertDoesNotExist()
        onNodeWithText(Ui.group_done.text()).assertDoesNotExist()
        onNodeWithText(word(Str.blank_heading)).assertDoesNotExist()
        box().assertIsDisplayed()
        filterKey(on = true).assertIsDisplayed()
        // With words typed, it's the search that found nothing.
        box().performTextInput("zzzq")
        waitForIdle()
        onNodeWithText(Ui.filter_none.text()).assertDoesNotExist()
        render("filter-sort-3-none")
    }

    @Test fun countsAndEmptyGroupsAreAsWithTheSearch() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_review)).performClick()
        inFilter(word(Str.filter_needs_you)).performClick()
        inFilter(word(Str.filter_working)).performClick()
        key(Key.Escape)
        onNodeWithText(Ui.group_working.text()).assertDoesNotExist()
        onNodeWithText(Ui.group_needs.text()).assertDoesNotExist()
        onNodeWithText(Ui.group_review.text()).assertDoesNotExist()
        onNodeWithText(Ui.group_done.text()).assertExists()
        // Completed: Widget and Landing (Notes is in Working while its isolated session works).
        assertEquals("the group's count is what's shown", 1, counts().count { it == "2" })
    }

    @Test fun theArrowsWalkOnlyWhatIsShown() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_review)).performClick()
        inFilter(word(Str.filter_needs_you)).performClick()
        inFilter(word(Str.filter_working)).performClick()
        key(Key.Escape)
        // Completed alone: Widget, Landing (Notes is in Working while its isolated session works).
        key(Key.DirectionDown)
        inPane(widget).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(landing).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(landing).assertIsDisplayed()
        inPane(notes).assertDoesNotExist()
    }

    // ── 7. An isolated session under its starter ─────────────────────────────────────────────────

    private fun twoChildren() = sessions() + session("s8", state = "busy", title = "Archive the logs", lastActivityAt = 2_000) {
        put("workspaceName", "pages")
        put("isolation", JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", "s5"))
    }

    @Test fun anIsolatedSessionUnderItsStarterFollowsTheChosenOrder() = runDesktopComposeUiTest(1200, 1200) {
        d.snapshot = snapshot("vega", sessions = twoChildren(), approvals = listOf(approval("a2", "s2", kind = "inquiry")))
        up(8)
        // Its isolated sessions are under it once its fold is open (data/AgentFold.kt).
        DesktopRig.openFold("s5")
        waitForIdle()
        val archive = "Archive the logs"
        assertTrue("under its starter", above(row(notes), row(archive)))
        assertTrue("by name: Archive, then Check", above(row(archive), row(links)))
        openSort()
        inSort(word(Str.sort_recent)).performClick()
        assertTrue("under its starter", above(row(notes), row(links)))
        assertTrue("newest first: Check, then Archive", above(row(links), row(archive)))
    }

    @Test fun withTheStarterFilteredOutItStandsAloneWithItsFromLine() = runDesktopComposeUiTest(1200, 1200) {
        up()
        DesktopRig.openFold("s5")
        waitForIdle()
        assertTrue(above(row(notes), row(links)))
        // Both are in Working, so its own project (pages) is what leaves the starter out.
        openFilter()
        inFilter("pages").performClick()
        key(Key.Escape)
        row(notes).assertDoesNotExist()
        row(links).assertIsDisplayed()
        onNode(hasText("from", substring = true) and hasText(notes, substring = true), useUnmergedTree = true).assertExists()
    }

    // ── 8. Kept on this computer ─────────────────────────────────────────────────────────────────

    @Test fun whatIsChosenIsKeptBetweenStartsForEveryServerWithThePhonesKeys() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        openSort()
        inSort(word(Str.sort_recent)).performClick()
        waitForIdle()
        val kept = DesktopRig.platform.storage.prefs("hypernova_ui")
        assertEquals("Recent", kept.getString("home_sort", null))
        assertEquals("NeedsInput,Working", kept.getString("home_filter_groups", null))
        val next = Shell(DesktopRig.platform)
        assertEquals(HomeFilter(groups = HomeFilter.ACTIVE), next.filter)
        assertEquals(HomeSort.Recent, next.sort)
    }

    @Test fun aWindowOpensWithWhatWasKept() = runDesktopComposeUiTest(1200, 1200) {
        val kept = DesktopRig.platform.storage.prefs("hypernova_ui")
        kept.edit().putString("home_sort", "Recent").putString("home_filter_groups", "NeedsInput,Working").apply()
        up(on = Shell(DesktopRig.platform))
        onNodeWithText(showing(activeWords)).assertIsDisplayed()
        sortKey(HomeSort.Recent).assertIsDisplayed()
        row(widget).assertDoesNotExist()
        row(stream).assertIsDisplayed()
    }

    @Test fun theLogoLeavesBothAsTheyAre() = runDesktopComposeUiTest(1200, 1200) {
        up()
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        key(Key.Escape)
        openSort()
        inSort(word(Str.sort_project)).performClick()
        onNodeWithContentDescription(Kernel.platform.strings.text(Str.home_mark_label)).performClick()
        waitForIdle()
        onNodeWithText(showing(activeWords)).assertIsDisplayed()
        sortKey(HomeSort.Project).assertIsDisplayed()
        assertEquals(HomeFilter(groups = HomeFilter.ACTIVE), shell.filter)
        assertEquals(HomeSort.Project, shell.sort)
    }

    // ── 9. Nothing else moves ────────────────────────────────────────────────────────────────────

    @Test fun theOpenSessionThePanesAndTheCursorInTheBoxStayWhileAFilterAndASortChange() = runDesktopComposeUiTest(1200, 1200) {
        up()
        choose(widget)
        box().performClick()
        box().performTextInput("e")
        waitForIdle()
        box().assertIsFocused()
        val pane = onNode(hasTestTag(PANE_TAG)).getBoundsInRoot()
        val list = onNode(hasTestTag(LIST_TAG)).getBoundsInRoot()
        openFilter()
        box().assertIsFocused()
        inFilter(word(Str.filter_active)).performClick()
        box().assertIsFocused()
        // Its own row is filtered out, and it stays open.
        row(widget).assertDoesNotExist()
        inPane(widget).assertIsDisplayed()
        key(Key.Escape)
        box().assertIsFocused()
        assertEquals("e", box().typed())
        openSort()
        inSort(word(Str.sort_recent)).performClick()
        box().assertIsFocused()
        assertEquals("e", box().typed())
        inPane(widget).assertIsDisplayed()
        assertEquals(pane, onNode(hasTestTag(PANE_TAG)).getBoundsInRoot())
        assertEquals(list, onNode(hasTestTag(LIST_TAG)).getBoundsInRoot())
    }

    @Test fun aFilterThatLeavesNothingDoesNotTakeThePanesAway() = runDesktopComposeUiTest(1200, 1200) {
        up()
        choose(widget)
        val pane = onNode(hasTestTag(PANE_TAG)).getBoundsInRoot()
        openFilter()
        inFilter("ledger").performClick()
        inFilter(word(Str.filter_needs_you)).performClick()
        key(Key.Escape)
        onNodeWithText(Ui.filter_none.text()).assertIsDisplayed()
        inPane(widget).assertIsDisplayed()
        assertEquals(pane, onNode(hasTestTag(PANE_TAG)).getBoundsInRoot())
    }

    // ── The keyboard ─────────────────────────────────────────────────────────────────────────────

    @Test fun fromTheSearchBoxTabReachesTheKeysAndEnterOpensABoxThatTheKeysWork() = runDesktopComposeUiTest(1200, 1200) {
        up()
        ctrlF()
        box().assertIsFocused()
        key(Key.Tab)
        filterKey().assertIsFocused()
        key(Key.Enter)
        filterBox().assertIsDisplayed()
        inFilter(word(Str.filter_active)).assertIsFocused()
        key(Key.Enter)
        row(widget).assertDoesNotExist()
        key(Key.Escape)
        filterBox().assertDoesNotExist()
        filterKey(on = true).assertIsFocused()
        key(Key.Tab)
        sortKey().assertIsFocused()
        key(Key.Enter)
        sortBox().assertIsDisplayed()
        inSort(word(Str.sort_name)).assertIsFocused()
        key(Key.DirectionDown)
        inSort(word(Str.sort_recent)).assertIsFocused()
        key(Key.Enter)
        sortBox().assertDoesNotExist()
        sortKey(HomeSort.Recent).assertIsFocused()
    }

    @Test fun aTabFromTheListStillNeverStopsAtTheKeys() = runDesktopComposeUiTest(1200, 1200) {
        up()
        key(Key.DirectionDown)
        key(Key.Tab)
        onNodeWithText(Ui.fresh_chat.text()).assertIsFocused()
        filterKey().assertIsNotFocused()
        sortKey().assertIsNotFocused()
    }

    // ── Pictures to look at ──────────────────────────────────────────────────────────────────────

    /** The keys, both boxes, the line and the line with a hidden count, in build/renders; and nothing drawn outside the window. */
    private fun ComposeUiTest.pictures(size: String, w: Int, h: Int, open: Boolean = true, count: Int = 7) {
        up(count)
        if (open) choose(widget)
        openFilter()
        inFilter(word(Str.filter_active)).performClick()
        assertInside(filterBox().getBoundsInRoot(), w, h)
        render("filter-sort-$size-0-filter")
        key(Key.Escape)
        assertInside(sortKey().getBoundsInRoot(), w, h)
        render("filter-sort-$size-1-line")
        openSort()
        assertInside(sortBox().getBoundsInRoot(), w, h)
        render("filter-sort-$size-2-sort")
        inSort(word(Str.sort_recent)).performClick()
        render("filter-sort-$size-3-sorted")
        openFilter()
        inFilter(word(Str.filter_needs_you)).performClick()
        render("filter-sort-$size-4-hidden")
        key(Key.Escape)
        render("filter-sort-$size-5-hidden-line")
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { pictures("wide", 1600, 900) }

    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { pictures("ordinary", 1200, 800) }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) {
        d.snapshot = snapshot("vega", sessions = sessions().take(4), approvals = listOf(approval("a2", "s2", kind = "inquiry")))
        pictures("narrow", 600, 700, open = false, count = 4)
    }
}
