package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpRect
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.main
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.ui.theme.Hue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** The session list's search, through the real screen and hub over real mutual TLS (docs/PLATFORMS.md, the Home table). */
@OptIn(ExperimentalTestApi::class)
class SessionSearchTest {
    private lateinit var d: FakeDaemon

    private val stream = "Stream invoice exports"
    private val approve = "Approve the schema change"
    private val widget = "Fix the widget crash"
    private val landing = "Landing page copy"
    private val notes = "Release notes"
    private val links = "Check the links"
    private val zeta = "Zeta cleanup"

    private fun sessions() = listOf(
        session("s1", state = "busy", title = stream) { put("workspaceName", "invoices").put("latestWords", "Writing the export files") },
        session("s2", state = "your_turn", title = approve) { put("workspaceName", "ledger").put("latestWords", "Which database should it use") },
        session("s3", state = "resting", title = widget) { put("workspaceName", "hypernova").put("latestWords", "No more crashes on a cold start.") },
        session("s4", state = "resting", title = landing) { put("workspaceName", "site").put("latestWords", "Pushed to main.") },
        session("s5", state = "resting", title = notes) { put("workspaceName", "site") },
        session("s6", state = "busy", title = links) {
            put("workspaceName", "pages")
            put("isolation", JSONObject().put("network", "internet").put("directories", JSONArray()).put("startedBy", "s5"))
        },
        session("s7", state = "resting", title = zeta) { put("workspaceName", "parcelkit") },
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions(), approvals = listOf(approval("a2", "s2", kind = "inquiry")))
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(count: Int = 7) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= count }
        waitForIdle()
    }

    /** The search box above the list (the chat's box and the forms' fields are in the pane). */
    private fun ComposeUiTest.box() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(LIST_TAG)))

    private fun ComposeUiTest.type(text: String) {
        box().performTextInput(text)
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.typed(): String = fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ComposeUiTest.counts(): List<String> =
        onAllNodes(hasAnyAncestor(hasTestTag(LIST_TAG)) and hasText("", substring = true)).fetchSemanticsNodes()
            .mapNotNull { it.config.takeIf { c -> SemanticsProperties.Text in c }?.get(SemanticsProperties.Text)?.joinToString("") { t -> t.text } }

    private fun found(vararg refs: String, snippet: String = "the cold start crash", marks: IntRange = 4..7, incomplete: Boolean = false) = JSONObject().put("incomplete", incomplete).put(
        "hits",
        JSONArray(refs.map { ref ->
            JSONObject().put("ref", ref).put("snippet", snippet).put("speaker", "assistant").put("hitCount", 1)
                .put("highlights", JSONArray().put(JSONObject().put("begin", marks.first).put("finish", marks.last + 1)))
        }),
    )

    // ── 1. A box over the list, always there ─────────────────────────────────────────────────────

    @Test fun aSearchBoxIsAlwaysOverTheListWithThePhonesWords() = runDesktopComposeUiTest(1200, 800) {
        up()
        box().assertIsDisplayed()
        onNodeWithContentDescription(Ui.home_search.text()).assertIsDisplayed()
        assertEquals("Search sessions", Ui.home_search.text())
        row(widget).assertIsDisplayed()
    }

    @Test fun itStaysPutWhileTheListScrolls() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = (0 until 30).map { i -> session("n%02d".format(i), state = "busy", title = "Session %02d".format(i)) })
        up(30)
        val before = box().getBoundsInRoot()
        onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag(LIST_TAG))).performScrollToIndex(25)
        waitForIdle()
        row("Session 00").assertDoesNotExist()
        box().assertIsDisplayed()
        assertEquals(before, box().getBoundsInRoot())
    }

    // ── 2. Typing narrows ────────────────────────────────────────────────────────────────────────

    @Test fun typingNarrowsTheListAtOnceAndAGroupWithNoneIsHidden() = runDesktopComposeUiTest(1200, 800) {
        up()
        onNodeWithText(Ui.group_working.text()).assertExists()
        onNodeWithText(Ui.group_needs.text()).assertExists()
        type("site")
        row(landing).assertIsDisplayed()
        row(notes).assertIsDisplayed()
        row(widget).assertDoesNotExist()
        row(stream).assertDoesNotExist()
        row(approve).assertDoesNotExist()
        // Release notes stands in Working (its isolated session works), Landing in Completed; Needs input has none.
        onNodeWithText(Ui.group_working.text()).assertExists()
        onNodeWithText(Ui.group_needs.text()).assertDoesNotExist()
        onNodeWithText(Ui.group_done.text()).assertExists()
        assertEquals("each group's count is its matches", 2, counts().count { it == "1" })
    }

    @Test fun twoLettersNeverAskTheServerAndThreeDo() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found(incomplete = false))
        up()
        type("si")
        row(landing).assertIsDisplayed()
        assertEquals(0, d.count("GET", "/api/past/find"))
        type("t")
        until("the server's asked") { d.count("GET", "/api/past/find") == 1 }
        assertEquals("find=sit", d.calls("GET", "/api/past/find").last().query)
    }

    @Test fun whatTheServerFoundInsideConversationsJoinsTheLocalMatches() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s7"))
        up()
        type("cold")
        until("the server's hit") { runCatching { row("the cold start crash").assertExists() }.isSuccess }
        row(zeta).assertIsDisplayed()
        row(widget).assertIsDisplayed()
        row(stream).assertDoesNotExist()
    }

    @Test fun anIsolatedSessionWhoseStarterWasNotFoundStandsByItselfWithItsFromLine() = runDesktopComposeUiTest(1200, 800) {
        up()
        // Unnarrowed, with its starter's fold open, it sits under it, whose name it doesn't repeat.
        DesktopRig.openFold("s5")
        waitForIdle()
        assertTrue(row(links).getBoundsInRoot().top > row(notes).getBoundsInRoot().top)
        type("links")
        row(links).assertIsDisplayed()
        row(notes).assertDoesNotExist()
        onNode(hasText("from", substring = true) and hasText(notes, substring = true), useUnmergedTree = true).assertExists()
    }

    @Test fun anIsolatedSessionStaysUnderItsStarterWhenBothAreFound() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s5", "s6"))
        up()
        type("cold")
        until("the server's hits") { runCatching { row(links).assertExists() }.isSuccess }
        assertTrue(row(links).getBoundsInRoot().top > row(notes).getBoundsInRoot().top)
        onNode(hasText("from", substring = true) and hasText(notes, substring = true), useUnmergedTree = true).assertDoesNotExist()
    }

    // ── 3. The snippet of a find ─────────────────────────────────────────────────────────────────

    @Test fun aRowFoundByItsTextShowsTheSnippetWithTheFoundWordsInTheHighlight() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s4"))
        up()
        type("cold")
        until("its snippet") { runCatching { row("the cold start crash").assertExists() }.isSuccess }
        row("the cold start crash").assertIsDisplayed()
        row("Pushed to main.").assertDoesNotExist()
        val text = row("the cold start crash").fetchSemanticsNode().config[SemanticsProperties.Text].first { it.text == "the cold start crash" }
        val marked = text.spanStyles.filter { it.item.color == Hue.highlight }.map { it.start until it.end }
        assertEquals(listOf(4 until 8), marked)
        render("search-0-snippet")
    }

    @Test fun aQuestionAndWorkUnderWayKeepWhatTheyAlreadySay() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s1", "s2", "s4", snippet = "words about the cold start"))
        up()
        type("cold")
        until("the snippet of the quiet one") { runCatching { row("words about the cold start").assertExists() }.isSuccess }
        // Exactly one row shows the snippet: the resting one. The ask and the work stay as they were.
        assertEquals(1, onAllNodes(hasText("words about the cold start") and hasAnyAncestor(hasTestTag(LIST_TAG))).fetchSemanticsNodes().size)
        row(Ui.desk_ask_question.text()).assertIsDisplayed()
        // What a Working row says, as the list says it without a search.
        val doing = rowLine(null, checkNotNull(Kernel.running?.chat("s1"))).text
        if (doing.isNotBlank()) row(doing).assertIsDisplayed()
    }

    // ── 4. What it says while it looks ───────────────────────────────────────────────────────────

    @Test fun whileItLooksInsideConversationsItSaysSoPolitely() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/api/past/find") { json(200, found()).setHeadersDelay(2_500, TimeUnit.MILLISECONDS) }
        up()
        type("zzzq")
        until("the note") { runCatching { onNodeWithText(Ui.history_searching.text()).assertExists() }.isSuccess }
        assertEquals(LiveRegionMode.Polite, onNodeWithText(Ui.history_searching.text()).fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        // Nothing found, but it is still looking: it doesn't say nothing matches yet.
        onNodeWithText(Ui.home_no_match.text()).assertDoesNotExist()
    }

    @Test fun aPartialAnswerSaysSoPolitely() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s7", incomplete = true))
        up()
        type("cold")
        until("the note") { runCatching { onNodeWithText(Ui.history_partial.text()).assertExists() }.isSuccess }
        assertEquals(LiveRegionMode.Polite, onNodeWithText(Ui.history_partial.text()).fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        render("search-1-partial")
    }

    @Test fun nothingFoundAndNotLookingSaysNoSessionsMatch() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found())
        up()
        type("zzzq")
        until("the server's asked") { d.count("GET", "/api/past/find") == 1 }
        until("it's done looking") { runCatching { onNodeWithText(Ui.history_searching.text()).assertDoesNotExist() }.isSuccess }
        onNodeWithText(Ui.home_no_match.text()).assertIsDisplayed()
        assertEquals("No sessions match", Ui.home_no_match.text())
        onNodeWithText(DesktopStrings.text(Str.blank_heading)).assertDoesNotExist()
        render("search-2-nothing")
    }

    // ── 5. Keys ──────────────────────────────────────────────────────────────────────────────────

    @Test fun controlFPutsTheCursorInTheBox() = runDesktopComposeUiTest(1200, 800) {
        up()
        box().assertIsNotFocused()
        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.F)
            keyUp(Key.CtrlLeft)
        }
        waitForIdle()
        box().assertIsFocused()
    }

    @Test fun aClickPutsTheCursorInTheBoxAndATabMovesOnFromItButNeverStopsAtIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        box().performClick()
        waitForIdle()
        box().assertIsFocused()
        key(Key.Tab)
        box().assertIsNotFocused()
        // It goes on to the filter key and the sort key beside the box (SessionFilterSortTest), and then out of the line.
        key(Key.Tab)
        key(Key.Tab)
        // From the list, a Tab goes on to the top bar, never to the box: PanesTest has the whole round.
        key(Key.DirectionDown)
        key(Key.Tab)
        box().assertIsNotFocused()
        onNodeWithText(Ui.fresh_chat.text()).assertIsFocused()
    }

    @Test fun controlFFromTheOpenSessionsMessageBoxReachesTheSearchAndLeavesTheWordsThere() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(widget)
        val message = onNode(hasTestTag(BOX_TAG))
        message.performTextInput("carry on")
        waitForIdle()
        message.assertIsFocused()
        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.F)
            keyUp(Key.CtrlLeft)
        }
        waitForIdle()
        box().assertIsFocused()
        message.assertIsNotFocused()
        assertEquals("what was typed there stays there", "carry on", message.typed())
        assertEquals("and nothing went into the search", "", box().typed())
        inPane(widget).assertIsDisplayed()
    }

    @Test fun commandFOnAMacAndControlFElsewhere() {
        assertTrue(findKey(Key.F, ctrl = true, alt = false, meta = false, mac = false))
        assertFalse(findKey(Key.F, ctrl = false, alt = false, meta = true, mac = false))
        assertTrue(findKey(Key.F, ctrl = false, alt = false, meta = true, mac = true))
        assertFalse(findKey(Key.F, ctrl = true, alt = false, meta = false, mac = true))
        assertFalse(findKey(Key.F, ctrl = true, alt = true, meta = false, mac = false))
        assertFalse(findKey(Key.G, ctrl = true, alt = false, meta = false, mac = false))
    }

    @Test fun theArrowsFromTheBoxWalkOnlyTheRowsThatAreShown() = runDesktopComposeUiTest(1200, 800) {
        up()
        type("site")
        // Release notes in Working, then Landing page copy in Completed.
        key(Key.DirectionDown)
        inPane(notes).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(landing).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(landing).assertIsDisplayed()
        inPane(zeta).assertDoesNotExist()
        key(Key.DirectionUp)
        inPane(notes).assertIsDisplayed()
    }

    @Test fun inANarrowWindowEnterOpensTheMarkedRow() = runDesktopComposeUiTest(600, 640) {
        up()
        type("site")
        key(Key.DirectionDown)
        key(Key.DirectionDown)
        onNode(hasTestTag(PANE_TAG)).assertDoesNotExist()
        key(Key.Enter)
        // The second row shown: Landing page copy, under Release notes (in Working).
        inPane(landing).assertIsDisplayed()
    }

    @Test fun theFirstEscapeClearsTheWordsTheNextGivesTheKeysBackAndTheSessionStaysOpen() = runDesktopComposeUiTest(1200, 800) {
        up()
        type("site")
        // The first row shown: Release notes, in Working.
        key(Key.DirectionDown)
        inPane(notes).assertIsDisplayed()
        box().performClick()
        waitForIdle()
        key(Key.Escape)
        assertEquals("", box().typed())
        row(widget).assertIsDisplayed()
        inPane(notes).assertIsDisplayed()
        key(Key.Escape)
        box().assertIsNotFocused()
        inPane(notes).assertIsDisplayed()
        // The list has the keys: an arrow chooses the next row from the one that's open.
        key(Key.DirectionDown)
        inPane(notes).assertDoesNotExist()
        // And a further Escape closes the session, as before.
        key(Key.Escape)
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
    }

    // ── 6. The open session and the panes ────────────────────────────────────────────────────────

    private fun ComposeUiTest.panes(): Pair<DpRect, DpRect> =
        onNode(hasTestTag(LIST_TAG)).getBoundsInRoot() to onNode(hasTestTag(PANE_TAG)).getBoundsInRoot()

    @Test fun theOpenSessionStaysOpenWhenTheSearchDoesNotFindItAndNothingMoves() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(widget)
        inPane(widget).assertIsDisplayed()
        val before = panes()
        box().performClick()
        for (c in "zzzq") {
            type(c.toString())
            box().assertIsFocused()
            inPane(widget).assertIsDisplayed()
            assertEquals(before, panes())
        }
        row(widget).assertDoesNotExist()
        until("it's done looking") { runCatching { onNodeWithText(Ui.home_no_match.text()).assertExists() }.isSuccess }
        inPane(widget).assertIsDisplayed()
        render("search-3-open-not-found")
    }

    @Test fun withNothingOpenTheTwoPanesStayWhenNothingMatchesAndWhenTheLastMatchGoes() = runDesktopComposeUiTest(1200, 800) {
        up()
        val before = onNode(hasTestTag(LIST_TAG)).getBoundsInRoot()
        onNodeWithText(Ui.desk_pane_none.text()).assertExists()
        for (c in "widge") {
            type(c.toString())
            box().assertIsFocused()
            assertEquals(before, onNode(hasTestTag(LIST_TAG)).getBoundsInRoot())
        }
        row(widget).assertIsDisplayed()
        // The last match goes.
        type("x")
        box().assertIsFocused()
        row(widget).assertDoesNotExist()
        assertEquals(before, onNode(hasTestTag(LIST_TAG)).getBoundsInRoot())
        onNodeWithText(Ui.desk_pane_none.text()).assertExists()
    }

    // ── 7. The words are kept for a server, in the window only ───────────────────────────────────

    @Test fun theWordsSurviveATripToHistoryAndToSettingsAndTheLogoClearsThem() = runDesktopComposeUiTest(1200, 800) {
        up()
        type("widget")
        row(stream).assertDoesNotExist()
        onNodeWithText(Ui.past.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.chats.text()).performClick()
        waitForIdle()
        assertEquals("widget", box().typed())
        row(stream).assertDoesNotExist()
        onNodeWithText(Ui.desk_settings.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertEquals("widget", box().typed())
        row(widget).assertIsDisplayed()
        // Nothing of it on disk.
        assertTrue(DesktopRig.home.toFile().walkTopDown().filter { it.isFile }.none { runCatching { it.readText().contains("widget") }.getOrDefault(false) })
        onNodeWithContentDescription(Kernel.platform.strings.text(Str.home_mark_label)).performClick()
        waitForIdle()
        assertEquals("", box().typed())
        row(stream).assertIsDisplayed()
    }

    @Test fun eachServerHasItsOwnWords() = runDesktopComposeUiTest(1200, 800) {
        up()
        val first = Kernel.activeId!!
        type("widget")
        val other = FakeDaemon("sirius", lan = true)
        try {
            other.snapshot = snapshot("sirius", sessions = listOf(session("t1", state = "resting", title = "Other server's work")))
            pairedWith(other)
            until("it is on screen") { Kernel.activeId != first && Kernel.running?.chats?.isNotEmpty() == true }
            waitForIdle()
            assertEquals("", box().typed())
            main { Kernel.switchTo(first) }
            until("back") { Kernel.activeId == first && (Kernel.running?.chats?.size ?: 0) >= 7 }
            waitForIdle()
            assertEquals("widget", box().typed())
        } finally {
            other.close()
        }
    }

    // ── 8. A server with nothing on it ───────────────────────────────────────────────────────────

    @Test fun aServerWithNoSessionsHasNoBox() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("e1", state = "over", title = "Ended long ago")))
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session list") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
        // Only an ended session: the phone's blank card says it's calm and points to what ended.
        onNodeWithText(DesktopStrings.text(Str.blank_calm_heading)).assertIsDisplayed()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(LIST_TAG))).assertDoesNotExist()
    }

    // ── Pictures for someone to look at ──────────────────────────────────────────────────────────

    @Test fun picturesWideAndNarrow() = runDesktopComposeUiTest(1200, 800) {
        d.ok("GET", "/api/past/find", found("s4"))
        up()
        type("cold")
        until("its snippet") { runCatching { row("the cold start crash").assertExists() }.isSuccess }
        render("search-wide-found")
        d.ok("GET", "/api/past/find", found())
        type("zzzq")
        until("nothing") { runCatching { onNodeWithText(Ui.home_no_match.text()).assertExists() }.isSuccess }
        render("search-wide-nothing")
    }

    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 640) {
        d.ok("GET", "/api/past/find", found("s4"))
        up()
        type("cold")
        until("its snippet") { runCatching { row("the cold start crash").assertExists() }.isSuccess }
        render("search-narrow-found")
        d.ok("GET", "/api/past/find", found())
        type("zzzq")
        until("nothing") { runCatching { onNodeWithText(Ui.home_no_match.text()).assertExists() }.isSuccess }
        render("search-narrow-nothing")
    }
}
