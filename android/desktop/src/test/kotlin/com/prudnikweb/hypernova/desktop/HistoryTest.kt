package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.render
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.BOX_TAG
import com.prudnikweb.hypernova.desktop.ui.PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.Scaled
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs

/** History in the desktop's two panes, through the real screen and hub, over real mutual TLS on loopback. */
@OptIn(ExperimentalTestApi::class)
class HistoryTest {
    private lateinit var d: FakeDaemon
    private val day = 86_400_000L
    private val at = System.currentTimeMillis()

    private val live = "Stream invoice exports"
    private val cut = "Cut by a restart"
    private val fixed = "Fix the widget crash"
    private val copy = "Landing page copy"
    private val notes = "Old release notes"

    private fun sessions() = listOf(
        session("s1", state = "busy", title = live) { put("workspaceName", "invoices") },
        session("s2", state = "over", title = cut) { put("closedBy", "computer_restart") },
        session("e1", state = "over", title = fixed, lastActivityAt = at - 1_000) { put("workspaceName", "hypernova").put("latestWords", "No more crashes on a cold start.").put("workFolder", "/home/dev/hypernova") },
        session("e2", state = "over", title = copy, lastActivityAt = at - 2_000) { put("workspaceName", "site").put("latestWords", "Pushed to main.") },
        session("e3", state = "over", title = notes, lastActivityAt = at - 3 * day) { put("workspaceName", "hypernova") },
    )


    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions())
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(scale: Float? = null) {
        setContent { if (scale != null) Scaled(scale) { RootScreen(shell, reduced = true) } else RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { Kernel.running?.chats?.isNotEmpty() == true }
        waitForIdle()
    }

    private fun ComposeUiTest.toHistory() {
        onNodeWithText(Ui.past.text()).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.type(text: String) {
        onNode(hasSetTextAction() and !hasTestTag(BOX_TAG)).performTextInput(text)
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    @Test fun itListsWhatEndedAndNothingElseByTheDayItEnded() = runDesktopComposeUiTest(1200, 800) {
        up()
        row(fixed).assertDoesNotExist()
        toHistory()
        row(fixed).assertIsDisplayed()
        row(copy).assertIsDisplayed()
        row(notes).assertIsDisplayed()
        row(live).assertDoesNotExist()
        row(cut).assertDoesNotExist()
        onNode(hasText(Ui.past_trail.format(3))).assertIsDisplayed()
        onNode(hasText(Ui.past_today.text().uppercase())).assertIsDisplayed()
        val top = { t: String -> row(t).getBoundsInRoot().top }
        assertTrue("most recent first", top(fixed) < top(copy) && top(copy) < top(notes))
        render("40-history-none-chosen")
    }

    @Test fun choosingOneShowsItsDetailsAndOnlyReadsIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
        choose(fixed)
        row(fixed).assertIsSelected()
        inPane(fixed).assertIsDisplayed()
        inPane("/home/dev/hypernova").assertIsDisplayed()
        inPane(Ui.session_sheet_ran_for.text()).assertIsDisplayed()
        inPane(Ui.condition_concluded.text().uppercase()).assertIsDisplayed()
        inPane(Ui.desk_pane_in_history.text()).assertIsDisplayed()
        inPane(Ui.desk_pane_phone_only.text()).assertDoesNotExist()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        render("41-history-chosen")
        // Starts nothing: the owner's rule is that only writing in it resumes it.
        assertEquals(0, d.count("POST", "/api/chats/e1/pick-up"))
        until("it reads its chat") { d.count("GET", "/api/chats/e1/posts") >= 1 }
        assertEquals(0, d.count("POST", "/api/chats/e1/say"))
    }

    @Test fun theChosenRowsOutlineIsSquareLikeTheRow() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        choose(fixed)
        val card = onNode(isSelected() and hasText(fixed) and hasAnyAncestor(hasTestTag(LIST_TAG))).captureToImage().toPixelMap()
        val w = card.width
        val h = card.height
        val near = { a: Color, b: Color -> abs(a.red - b.red) < 0.06f && abs(a.green - b.green) < 0.06f && abs(a.blue - b.blue) < 0.06f }
        val edge = card[w / 2, 0]
        assertTrue("the outline is drawn at all", !near(edge, card[w / 2, h / 2]))
        assertTrue("its side is the same outline", near(edge, card[0, h / 2]))
        listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1).forEach { (x, y) ->
            assertTrue("the corner at $x,$y is the outline's, not cut round: ${card[x, y]} vs $edge", near(card[x, y], edge))
        }
    }

    @Test fun nothingEndedSaysSo() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "busy", title = live)))
        up()
        toHistory()
        onNode(hasText(Ui.past_blank.text())).assertIsDisplayed()
        onNode(hasSetTextAction() and !hasTestTag(BOX_TAG)).assertDoesNotExist()
        onNode(hasTestTag(PANE_TAG)).assertDoesNotExist()
    }

    @Test fun eachListKeepsItsOwnChoiceAndSettingsComesBack() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(live)
        toHistory()
        inPane(live).assertDoesNotExist()
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
        choose(copy)
        onNodeWithText(Ui.chats.text()).performClick()
        waitForIdle()
        inPane(live).assertIsDisplayed()
        toHistory()
        inPane(copy).assertIsDisplayed()
        onNodeWithText(Ui.desk_settings.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        inPane(copy).assertIsDisplayed()
    }

    @Test fun theSearchFindsByTitleProjectAndLastLineAndSaysWhenNothing() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        type("pushed")
        row(copy).assertIsDisplayed()
        row(fixed).assertDoesNotExist()
        onNode(hasSetTextAction() and !hasTestTag(BOX_TAG)).performClickToEmpty()
        type("zzzq")
        until("the server's answer") { runCatching { onNode(hasText(Ui.past_no_match.format("zzzq"))).assertExists() }.isSuccess }
        onNode(hasText(Ui.past_no_match.format("zzzq"))).assertIsDisplayed()
    }

    @Test fun fromThreeLettersTheServerLooksInsideAndWhatItFoundShows() = runDesktopComposeUiTest(1200, 800) {
        d.ok(
            "GET", "/api/past/find",
            JSONObject().put("incomplete", true).put(
                "hits",
                JSONArray().put(JSONObject().put("ref", "e3").put("snippet", "the cold start crash").put("speaker", "assistant").put("hitCount", 1).put("highlights", JSONArray().put(JSONObject().put("begin", 4).put("finish", 8)))),
            ),
        )
        up()
        toHistory()
        type("co")
        assertEquals("two letters don't ask", 0, d.count("GET", "/api/past/find"))
        type("ld")
        until("the server's asked") { d.count("GET", "/api/past/find") == 1 }
        until("its hit") { runCatching { row("the cold start crash").assertExists() }.isSuccess }
        assertEquals("find=cold", d.calls("GET", "/api/past/find").last().query)
        row("the cold start crash").assertIsDisplayed()
        onNode(hasText(Ui.history_partial.text())).assertIsDisplayed()
        render("42-history-found-inside")
    }

    @Test fun anOlderServerFiltersHereAlone() = runDesktopComposeUiTest(1200, 800) {
        d.on("GET", "/api/past/find") { FakeDaemon.json(404, JSONObject().put("refusal", "nothing_there")) }
        up()
        toHistory()
        type("widget")
        until("the server's asked") { d.count("GET", "/api/past/find") == 1 }
        until("it's done looking") { runCatching { onNode(hasText(Ui.history_searching.text())).assertDoesNotExist() }.isSuccess }
        row(fixed).assertIsDisplayed()
    }

    @Test fun aProjectChipNarrowsItAndATapOnItAgainShowsAll() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        // The project chip: the first "site" in the list (a card names its project too).
        onAllNodes(hasText("site") and hasAnyAncestor(hasTestTag(LIST_TAG))).onFirst().performClick()
        waitForIdle()
        row(copy).assertIsDisplayed()
        row(fixed).assertDoesNotExist()
        onAllNodes(hasText("site") and hasAnyAncestor(hasTestTag(LIST_TAG))).onFirst().assertIsSelected().performClick()
        waitForIdle()
        row(fixed).assertIsDisplayed()
    }

    @Test fun theArrowsWalkTheListFromTheSearchToo() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        key(Key.DirectionDown)
        inPane(fixed).assertIsDisplayed()
        key(Key.DirectionDown)
        inPane(copy).assertIsDisplayed()
        onNode(hasSetTextAction() and !hasTestTag(BOX_TAG)).performClick()
        waitForIdle()
        key(Key.DirectionDown)
        inPane(notes).assertIsDisplayed()
        key(Key.DirectionUp)
        inPane(copy).assertIsDisplayed()
        key(Key.Escape)
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
    }

    @Test fun whatsResumedElsewhereLeavesTheListAndThePaneFollows() = runDesktopComposeUiTest(1200, 800) {
        up()
        toHistory()
        choose(fixed)
        d.push(FakeDaemon.msg("chat.changed") { put("chat", session("e1", state = "busy", title = fixed) { put("workspaceName", "hypernova") }) })
        until("back at work") { Kernel.running?.chat("e1")?.occupied == true }
        waitForIdle()
        row(fixed).assertDoesNotExist()
        inPane(fixed).assertIsDisplayed()
        inPane(Ui.desk_pane_phone_only.text()).assertIsDisplayed()
    }

    // 640 tall: at 600 wide the top bar's six buttons take two lines, and the pane's note is below 600.
    @Test fun narrowIsOnePaneAtATimeAndBackFindsTheList() = runDesktopComposeUiTest(600, 640) {
        up()
        toHistory()
        onNode(hasTestTag(PANE_TAG)).assertDoesNotExist()
        choose(copy)
        inPane(copy).assertIsDisplayed()
        // Under Resume ("Resume from History, idle"), and with the bar's buttons wrapping at 600 by 640, the pane's note may be below the fold: scroll to it.
        inPane(Ui.desk_pane_in_history.text()).performScrollTo().assertIsDisplayed()
        row(fixed).assertDoesNotExist()
        render("43-history-narrow")
        inPane(Ui.go_previous.text()).performClick()
        waitForIdle()
        row(fixed).assertIsDisplayed()
        render("44-history-narrow-list")
    }

    @Test fun theSmallestWindowStillHasTheList() = runDesktopComposeUiTest(520, 420) {
        up()
        toHistory()
        row(fixed).assertExists()
        render("45-history-smallest")
    }

    @Test fun a4kWindowAt2xHasBothPanes() = runDesktopComposeUiTest(3840, 2160) {
        up(scale = 2f)
        toHistory()
        choose(fixed)
        row(fixed).assertIsSelected()
        inPane(fixed).assertIsDisplayed()
        render("46-history-4k")
    }

    /** The field's text, gone: a real person would press its cross. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performClickToEmpty() {
        performKeyInput { pressKey(Key.Escape) }
    }
}
