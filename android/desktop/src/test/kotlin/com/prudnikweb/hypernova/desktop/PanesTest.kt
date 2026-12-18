package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.approval
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.msg
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.LIST_TAG
import com.prudnikweb.hypernova.desktop.ui.Scaled
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The list and the chosen session beside it, through the real screen and hub, over real mutual TLS on loopback. */
@OptIn(ExperimentalTestApi::class)
class PanesTest {
    private lateinit var d: FakeDaemon
    private val others = mutableListOf<FakeDaemon>()

    private val migrate = "Migrate the payments table"
    private val stream = "Stream invoice exports"
    private val toc = "Table of contents in PDFs"
    private val command = "npm run db:migrate -- --env staging"

    private fun sessions() = listOf(
        session("s1", state = "your_turn", title = migrate) { put("workspaceName", "ledgerline").put("busyWith", "Bash: npm run") },
        session("s2", state = "busy", title = stream) {
            put("workspaceName", "invoices").put("workFolder", "/home/dev/invoices").put("busyWith", "Bash: gh run watch").put("llm", "claude-opus-5-5").put("busyWorkerCount", 2)
            put("todo", JSONObject().put("ongoing", "Running the soak test").put("finishedCount", 3).put("count", 7))
        },
        session("s3", state = "resting", title = toc) { put("workspaceName", "quillpad").put("busyWith", "Done. Headings link to their pages.") },
    )

    private fun allowable() = approval("a1", "s1", summary = "Bash: npm run") { put("function", "Bash").put("toolArgs", JSONObject().put("command", command)) }

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = sessions(), approvals = listOf(allowable()))
    }

    @After fun tearDown() {
        shell.settings = false
        DesktopRig.reset()
        d.close()
        others.forEach { it.close() }
    }

    private fun ComposeUiTest.up(scale: Float? = null) {
        setContent { if (scale != null) Scaled(scale) { RootScreen(shell, reduced = true) } else RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 3 }
        waitForIdle()
    }

    private fun ComposeUiTest.key(k: Key) {
        onRoot().performKeyInput { pressKey(k) }
        waitForIdle()
    }

    // ─── The settings form ───

    /** The phone's rows over real mutual TLS, in this window's frame. What runs code asks one tap here too: there's no fingerprint on either. */
    @Test fun settingsOpensTheFormAndItAsksOneTapBeforeRunningCode() = runDesktopComposeUiTest(1200, 800) {
        val rows = """[
            {"field":"hooks","group":"commands","groupTitle":"Commands that run","heading":"Hooks","about":"Lifecycle hooks.","widget":"freeform","condition":"applied","setTo":{"Stop":[]},"content":"{\n  \"Stop\": []\n}","wantsConfirm":"executes","removable":true},
            {"field":"verbose","group":"look","groupTitle":"Look and feel","title":"Verbose","about":"Full output.","widget":"toggle","condition":"unset","default":false,"wantsConfirm":null,"removable":false}]"""
        val form = JSONObject("""{"engine":"claude","reach":"user","comesFrom":{"startPoint":"SchemaStore","checkedAgainst":"Claude Code 2.1.318"},"maskText":"<hidden on the server>","condition":"fine","digest":"h1","whyNot":null,"undo":null,"hiddenKeys":0,"fields":$rows}""")
        val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        d.ok("GET", "/api/engines/preferences/all-fields", form)
        d.on("PUT", "/api/engines/preferences/all-fields") { req ->
            val body = JSONObject(req.body)
            sent += body
            if (body.getString("field") == "hooks" && !body.optBoolean("sure")) {
                FakeDaemon.json(403, JSONObject().put("refusal", JSONObject().put("cause", "confirm_needed").put("sentence", "hooks\n\nThis can run a command on the server.")))
            } else FakeDaemon.json(200, JSONObject().put("success", true).put("altered", true).put("digest", "h2"))
        }
        up()
        shell.settings = true
        waitForIdle()
        onNodeWithText(com.prudnikweb.hypernova.desktop.DesktopStrings.text(com.prudnikweb.hypernova.data.Str.sf_title_claude)).performScrollTo().performClick()
        until("the rows") { onAllNodesWithText("verbose").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Hooks").performClick()
        waitForIdle()
        onNodeWithText(com.prudnikweb.hypernova.desktop.DesktopStrings.text(com.prudnikweb.hypernova.data.Str.sf_remove)).performClick()
        until("the first ask") { sent.size == 1 }
        until("the confirm") { onAllNodesWithText("hooks\n\nThis can run a command on the server.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("nothing's claimed before the tap", false, sent[0].optBoolean("sure"))
        onNodeWithText(com.prudnikweb.hypernova.desktop.DesktopStrings.text(com.prudnikweb.hypernova.data.Str.sf_change_action)).performClick()
        until("the second ask") { sent.size == 2 }
        assertEquals(true, sent[1].getBoolean("sure"))
        assertTrue(sent[1].isNull("setTo"))
    }

    // ─── Choosing ───

    @Test fun nothingChosenSaysSoAndOffersNothing() = runDesktopComposeUiTest(1200, 800) {
        up()
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        onNodeWithText(Ui.refuse.text()).assertDoesNotExist()
        row(migrate).assertIsNotSelected()
    }

    @Test fun choosingShowsThatSessionAndAnotherReplacesIt() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(stream)
        row(stream).assertIsSelected()
        inPane(stream).assertIsDisplayed()
        inPane("invoices").assertIsDisplayed()
        inPane("Running the soak test 3/7").assertIsDisplayed()
        inPane("/home/dev/invoices").assertIsDisplayed()
        inPane("Opus 5.5").assertIsDisplayed()
        inPane(Ui.workers_live.format(2)).assertIsDisplayed()
        inPane(Ui.condition_active.text().uppercase()).assertIsDisplayed()
        // And says what isn't here, rather than a panel with nothing in it.
        inPane(Ui.desk_pane_phone_only.text()).assertIsDisplayed()
        inPane(Ui.desk_pane_none.text()).assertDoesNotExist()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()

        choose(toc)
        row(toc).assertIsSelected()
        row(stream).assertIsNotSelected()
        inPane(toc).assertIsDisplayed()
        inPane(stream).assertDoesNotExist()
    }

    @Test fun theListKeepsItsGroups() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(stream)
        val top = { t: String -> onNode(hasText(t) and hasAnyAncestor(hasTestTag(LIST_TAG))).getBoundsInRoot().top }
        val needs = top(Ui.group_needs.text())
        val working = top(Ui.group_working.text())
        val done = top(Ui.group_done.text())
        assertTrue(needs < working && working < done)
    }

    @Test fun aJobWithPullRequestsWaitingIsReadyForReviewFirst() = runDesktopComposeUiTest(1200, 800) {
        // The server sends reviewPrCount only while Claude Code's rule puts the job in Ready for review.
        val review = "Sort the widgets"
        d.snapshot = snapshot(
            "vega",
            sessions = sessions() + session("s5", state = "resting", title = review) {
                put("workspaceName", "widgets").put("runsAsJob", "review01").put("engineBusy", false).put("reviewPrCount", 6)
            },
            approvals = listOf(allowable()),
        )
        up()
        row(review).assertExists()
        val top = { t: String -> onNode(hasText(t) and hasAnyAncestor(hasTestTag(LIST_TAG))).getBoundsInRoot().top }
        val ready = top(Ui.group_review.text())
        val needs = top(Ui.group_needs.text())
        val working = top(Ui.group_working.text())
        val done = top(Ui.group_done.text())
        assertTrue(ready < top(review) && top(review) < needs && needs < working && working < done)
        assertTrue("the quiet one stays Completed", top(toc) > done)
        onNode(hasText("6 PRs") and hasAnyAncestor(hasTestTag(LIST_TAG))).assertIsDisplayed()
    }

    @Test fun allowIsBesideTheWholeCommandAndAnswersTheChosenOne() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot(
            "vega",
            sessions = sessions() + session("s4", state = "your_turn", title = "Another ask"),
            approvals = listOf(allowable(), approval("a4", "s4", summary = "Bash: rm") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "rm -rf build")) }),
        )
        d.ok("POST", "/api/permits/a1")
        up()
        // Nothing to press beside a row, whose line can be cut.
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        row(migrate).assertExists()
        choose(migrate)
        inPane("$ $command").assertIsDisplayed()
        inPane(Ui.let.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", d.calls("POST", "/api/permits/a1").last().json.getString("verdict"))
        assertEquals("the other one's still waiting", 0, d.count("POST", "/api/permits/a4"))
    }

    @Test fun aLongCommandIsWholeInThePaneAndCutInTheRow() = runDesktopComposeUiTest(1000, 900) {
        val long = "echo " + (1..30).joinToString(" ") { "word$it" }
        d.snapshot = snapshot("vega", sessions = sessions(), approvals = listOf(approval("a1", "s1", summary = "Bash: echo") { put("function", "Bash").put("toolArgs", JSONObject().put("command", long)) }))
        up()
        choose(migrate)
        inPane("$ $long").assertIsDisplayed()
        inPane(Ui.let.text()).assertIsDisplayed()
        // The same words on one line of the row, however many the pane takes.
        val inRow = row(long).getBoundsInRoot()
        val whole = inPane("$ $long").getBoundsInRoot()
        assertTrue("a row is three short lines: ${inRow.bottom - inRow.top}", inRow.bottom - inRow.top < 130.dp)
        assertTrue("the command wraps: ${whole.bottom - whole.top}", whole.bottom - whole.top > 40.dp)
    }

    /** Was "whatCantBeReadWholeSaysWhyInThePane": an edit has Allow now, so there's no "can't be read whole" line; its file and its change are in the pane. */
    @Test fun anEditHasItsFileAndAllowInThePane() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = sessions(), approvals = listOf(approval("a1", "s1", summary = "Edit: /p/a.kt") { put("function", "Edit").put("toolArgs", JSONObject().put("file_path", "/p/a.kt").put("old_string", "a").put("new_string", "b")) }))
        up()
        choose(migrate)
        inPane("/p/a.kt", substring = true).assertIsDisplayed()
        inPane(Ui.refuse.text()).assertIsDisplayed()
        inPane(Ui.let.text()).assertIsDisplayed()
    }

    @Test fun moreThanOneAskSaysHowManyMore() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot(
            "vega", sessions = sessions(),
            approvals = listOf(allowable(), approval("a2", "s1", summary = "Bash: ls") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "ls")) }),
        )
        up()
        choose(migrate)
        inPane(Ui.desk_more_asks.format(1)).assertIsDisplayed()
    }

    @Test fun whatStopsItIsSaid() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot(
            "vega",
            sessions = sessions() + session("s5", state = "resting", title = "Resting") {
                put("heldUp", JSONObject().put("cause", "cap_hit").put("content", "You've hit your session limit").put("refillTime", System.currentTimeMillis() + 3_600_000))
            },
        )
        up()
        choose("Resting")
        inPane(Ui.condition_suspended.text().uppercase()).assertIsDisplayed()
        inPane("You've hit your session limit").assertIsDisplayed()
    }

    // ─── The list stays put ───

    private fun many() = (1..30).map { session("m%02d".format(it), state = "busy", title = "Session number %02d".format(it)) { put("busyWith", "Bash: step $it") } }

    /** The rows showing, and where. A list keeps a row or so past its edges that nobody can see. */
    private fun ComposeUiTest.boundsOf(names: List<String>): Map<String, Rect> =
        names.filter { n -> runCatching { row(n).assertIsDisplayed() }.isSuccess }.associateWith { row(it).getBoundsInRoot().let { b -> Rect(b.left.value, b.top.value, b.right.value, b.bottom.value) } }

    @Test fun choosingDoesntMoveARow() = runDesktopComposeUiTest(1200, 700) {
        d.snapshot = snapshot("vega", sessions = many())
        up()
        onNode(hasScrollToIndexAction()).performScrollToIndex(12)
        waitForIdle()
        val names = (1..30).map { "Session number %02d".format(it) }
        val before = boundsOf(names)
        assertTrue("some rows on screen: ${before.keys}", before.size in 3..12)
        // The last one showing too, by what shows of it: a row half under the edge stays where it is.
        for (name in listOf(before.keys.elementAt(1), before.keys.elementAt(before.size / 2), before.keys.last())) {
            row(name).performMouseInput { click(Offset(width / 2f, 4f)) }
            waitForIdle()
            inPane(name).assertExists()
            assertEquals("after choosing $name", before, boundsOf(names))
        }
    }

    @Test fun aRowsHeightIsTheSameChosenOrNot() = runDesktopComposeUiTest(1200, 800) {
        up()
        val before = boundsOf(listOf(migrate, stream, toc))
        choose(stream)
        assertEquals(before, boundsOf(listOf(migrate, stream, toc)))
    }

    @Test fun nothingTheOtherSessionsDoTouchesTheChoice() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(toc)
        // Another session comes to need an answer: the pane stays on what was chosen, and no Allow appears.
        d.push(msg("chat.changed") { put("chat", session("s2", state = "your_turn", title = stream)) })
        d.push(msg("permit.opened") { put("permit", approval("a2", "s2", summary = "Bash: ls") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "ls")) }) })
        until("the other ask") { Kernel.running?.approval("s2") != null }
        waitForIdle()
        row(toc).assertIsSelected()
        inPane(toc).assertIsDisplayed()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
    }

    @Test fun whatEndedIsLeftOffTheListAsOnThePhone() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot(
            "vega",
            sessions = sessions() +
                session("s6", state = "over", title = "Closed long ago") +
                session("s7", state = "over", title = "Cut by a restart") { put("closedBy", "computer_restart") } +
                session("s8", state = "resting", title = "Went to Codex") { put("movedTo", "s1") },
        )
        up()
        row(migrate).assertExists()
        row("Cut by a restart").assertExists()
        row("Closed long ago").assertDoesNotExist()
        row("Went to Codex").assertDoesNotExist()
    }

    /** The chip's words grow as the link changes: what's under the pointer, Allow most of all, stays where it was. */
    private fun panesStayPut(width: Int) = runDesktopComposeUiTest(width, 800) {
        d.ok("POST", "/api/permits/a1")
        up()
        choose(migrate)
        val before = inPane(Ui.let.text()).getBoundsInRoot().top
        d.down = true
        d.closeSocket()
        until("the link to say so") { Kernel.running?.reach?.condition == ReachState.Reopening || Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
        if (Kernel.running?.reach?.condition == ReachState.Reopening) assertEquals(before, inPane(Ui.let.text()).getBoundsInRoot().top)
    }

    @Test fun theLinksWordsDontMoveThePanesInAWindowWithRoomForOneLine() = panesStayPut(1200)
    @Test fun theLinksWordsDontMoveThePanesJustUnderThat() = panesStayPut(900)
    @Test fun theLinksWordsDontMoveThePanesWhereTheButtonsWrap() = panesStayPut(800)

    @Test fun theChosenOneChangingGroupIsFollowed() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(stream)
        d.push(msg("chat.changed") { put("chat", session("s2", state = "your_turn", title = stream)) })
        d.push(msg("permit.opened") { put("permit", approval("a2", "s2", summary = "Bash: ls") { put("function", "Bash").put("toolArgs", JSONObject().put("command", "ls -l")) }) })
        until("its ask") { Kernel.running?.approval("s2") != null }
        waitForIdle()
        row(stream).assertIsSelected()
        inPane("$ ls -l").assertIsDisplayed()
        inPane(Ui.let.text()).assertIsDisplayed()
    }

    // ─── It goes ───

    @Test fun theChosenOneVanishingSaysSoAndChoosesNothingElse() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(migrate)
        inPane(Ui.let.text()).assertIsDisplayed()
        d.push(msg("chat.gone") { put("ref", "s1") })
        until("it gone") { Kernel.running?.chat("s1") == null }
        waitForIdle()
        inPane(Ui.desk_pane_gone.text()).assertIsDisplayed()
        inPane(Ui.desk_pane_gone_body.text()).assertIsDisplayed()
        onNodeWithText(Ui.let.text()).assertDoesNotExist()
        row(stream).assertIsNotSelected()
        row(toc).assertIsNotSelected()
        // And another can be chosen.
        choose(toc)
        inPane(toc).assertIsDisplayed()
        inPane(Ui.desk_pane_gone.text()).assertDoesNotExist()
    }

    @Test fun whenEverySessionGoesItStillSaysWhatHappened() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "The only one")))
        up0()
        choose("The only one")
        d.push(msg("chat.gone") { put("ref", "s1") })
        until("it gone") { Kernel.running?.chat("s1") == null }
        waitForIdle()
        inPane(Ui.desk_pane_gone.text()).assertIsDisplayed()
        onNodeWithText(DesktopStrings.text(Str.blank_heading)).assertIsDisplayed()
    }

    private fun ComposeUiTest.up0() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
    }

    @Test fun noSessionsAtAllIsOnePlainCardWithNoPane() = runDesktopComposeUiTest(1200, 800) {
        d.snapshot = snapshot("vega")
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        waitForIdle()
        onNodeWithText(DesktopStrings.text(Str.blank_heading)).assertIsDisplayed()
        onNodeWithText(Ui.desk_pane_none.text()).assertDoesNotExist()
    }

    @Test fun aRewindsCopyGoesOnAsTheChosenOne() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(toc)
        d.push(msg("chat.changed") { put("chat", session("s3b", state = "resting", title = "$toc again")) })
        d.push(msg("chat.gone") { put("ref", "s3").put("replacedBy", "s3b") })
        until("the copy") { Kernel.running?.chat("s3") == null && Kernel.running?.chat("s3b") != null }
        waitForIdle()
        inPane("$toc again").assertIsDisplayed()
        row("$toc again").assertIsSelected()
    }

    @Test fun offlineKeepsThePaneAsLastHeard() = runDesktopComposeUiTest(1200, 900) {
        up()
        choose(migrate)
        d.down = true
        d.closeSocket()
        until("offline", timeoutMs = 90_000) { Kernel.running?.reach?.condition == ReachState.Cut }
        waitForIdle()
        onNodeWithText(Ui.unable_contact.format("vega")).assertIsDisplayed()
        inPane("$ $command").assertIsDisplayed()
        row(migrate).assertIsSelected()
    }

    // ─── A narrow window ───

    @Test fun narrowIsOnePaneAtATimeAndBackIsWhereItWas() = runDesktopComposeUiTest(600, 500) {
        d.snapshot = snapshot("vega", sessions = many())
        up()
        // Only the list, with nothing to say about a pane that isn't there.
        onNodeWithText(Ui.desk_pane_none.text()).assertDoesNotExist()
        onNode(hasScrollToIndexAction()).performScrollToIndex(14)
        waitForIdle()
        val names = (1..30).map { "Session number %02d".format(it) }
        val before = boundsOf(names)
        val name = before.keys.elementAt(1)
        row(name).performClick()
        waitForIdle()
        // Only the session, with a way back.
        inPane(name).assertIsDisplayed()
        inPane(Ui.go_previous.text()).assertIsDisplayed()
        row(name).assertDoesNotExist()
        inPane(Ui.go_previous.text()).performClick()
        waitForIdle()
        inPane(name).assertDoesNotExist()
        assertEquals("the list as it was", before, boundsOf(names))
        onNodeWithText(Ui.desk_pane_none.text()).assertDoesNotExist()
    }

    // 560 tall, not 500: the list has its search box over it now, and the last row must still fit.
    @Test fun narrowAndTheSessionGoesThereIsStillAWayBack() = runDesktopComposeUiTest(600, 560) {
        up()
        choose(toc)
        d.push(msg("chat.gone") { put("ref", "s3") })
        until("it gone") { Kernel.running?.chat("s3") == null }
        waitForIdle()
        inPane(Ui.desk_pane_gone.text()).assertIsDisplayed()
        inPane(Ui.go_previous.text()).performClick()
        waitForIdle()
        row(stream).assertIsDisplayed()
    }

    @Test fun theSmallestWindowStillAnswers() = runDesktopComposeUiTest(520, 420) {
        d.ok("POST", "/api/permits/a1")
        up()
        choose(migrate)
        inPane(Ui.let.text()).performClick()
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
    }

    // ─── The scale ───

    @Test fun a4kWindowAt2xHasBothPanes() = runDesktopComposeUiTest(3840, 2160) {
        up(scale = 2f)
        choose(migrate)
        row(migrate).assertIsDisplayed()
        inPane("$ $command").assertIsDisplayed()
        val pill = inPane(Ui.let.text()).getBoundsInRoot()
        val rowBox = row(migrate).getBoundsInRoot()
        assertTrue("the pane is beside the list", pill.left > rowBox.right)
    }

    @Test fun aClickLandsOnTheRowAtEveryScale() = runDesktopComposeUiTest(3840, 2160) {
        up(scale = 3f)
        choose(stream)
        row(stream).assertIsSelected()
        inPane(stream).assertIsDisplayed()
    }

    // 1260 tall, not 1080 (360 dp at 3 times, now 420): the list has its search box over it, and the second row must still fit.
    @Test fun zoomedUpANarrowWindowIsOnePane() = runDesktopComposeUiTest(1920, 1260) {
        // 640 dp wide at 3 times: what's narrow goes by dp, not pixels.
        up(scale = 3f)
        onNodeWithText(Ui.desk_pane_none.text()).assertDoesNotExist()
        choose(stream)
        row(stream).assertDoesNotExist()
        inPane(Ui.go_previous.text()).assertIsDisplayed()
    }

    // ─── The keys ───

    @Test fun theArrowsChooseAndEscapeLetsGo() = runDesktopComposeUiTest(1200, 800) {
        up()
        key(Key.DirectionDown)
        row(migrate).assertIsSelected()
        inPane("$ $command").assertIsDisplayed()
        key(Key.DirectionDown)
        row(stream).assertIsSelected()
        inPane(stream).assertIsDisplayed()
        key(Key.DirectionUp)
        row(migrate).assertIsSelected()
        key(Key.Escape)
        row(migrate).assertIsNotSelected()
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
    }

    @Test fun theArrowsBringAnOffScreenRowIntoView() = runDesktopComposeUiTest(1200, 500) {
        d.snapshot = snapshot("vega", sessions = many())
        up()
        repeat(12) { key(Key.DirectionDown) }
        row("Session number 12").assertIsSelected()
        row("Session number 12").assertIsDisplayed()
        inPane("Session number 12").assertIsDisplayed()
    }

    @Test fun tabGoesFromTheListToThePills() = runDesktopComposeUiTest(1200, 800) {
        d.ok("POST", "/api/permits/a1")
        up()
        key(Key.DirectionDown)
        key(Key.Tab)
        onNodeWithText(Ui.fresh_chat.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.chats.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.past.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.tally_heading.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.scheduled_title.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.desk_settings.text()).assertIsFocused()
        key(Key.Tab)
        onNodeWithText(Ui.desk_pair_another.text()).assertIsFocused()
        key(Key.Tab)
        inPane(Ui.refuse.text()).assertIsFocused()
        key(Key.Tab)
        inPane(Ui.let.text()).assertIsFocused()
        key(Key.Enter)
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        assertEquals("grant", d.calls("POST", "/api/permits/a1").last().json.getString("verdict"))
    }

    @Test fun theArrowsStillWorkAfterAnAnswerTookThePillsAway() = runDesktopComposeUiTest(1200, 800) {
        d.ok("POST", "/api/permits/a1")
        up()
        choose(migrate)
        repeat(9) { key(Key.Tab) }
        inPane(Ui.let.text()).assertIsFocused()
        key(Key.Enter)
        until("the answer") { d.count("POST", "/api/permits/a1") == 1 }
        d.push(msg("permit.settled") { put("ref", "a1").put("chatRef", "s1").put("verdict", "grant").put("actor", "this") })
        until("the ask gone") { Kernel.running?.approval("s1") == null }
        waitForIdle()
        key(Key.DirectionDown)
        row(stream).assertIsSelected()
    }

    @Test fun theKeysStillWorkAfterARefusalBroughtThePillsBack() = runDesktopComposeUiTest(600, 600) {
        d.on("POST", "/api/permits/a1") { FakeDaemon.refusal(500, "boom", "No") }
        up()
        choose(migrate)
        // New session, Sessions, History, Statistics, Scheduled, Settings, Pair another, Back, Deny, Allow.
        repeat(10) { key(Key.Tab) }
        inPane(Ui.let.text()).assertIsFocused()
        key(Key.Enter)
        until("the refusal") { shell.toast != null }
        waitForIdle()
        inPane(Ui.desk_answer_failed.text()).assertIsDisplayed()
        key(Key.Escape)
        row(migrate).assertIsDisplayed()
    }

    @Test fun anArrowOnAPillDoesntPressItAndEnterOnAnotherSessionPressesNothing() = runDesktopComposeUiTest(1200, 800) {
        d.ok("POST", "/api/permits/a1")
        up()
        choose(migrate)
        repeat(8) { key(Key.Tab) }
        inPane(Ui.refuse.text()).assertIsFocused()
        key(Key.DirectionDown)
        row(stream).assertIsSelected()
        key(Key.Enter)
        waitForIdle()
        assertEquals(0, d.count("POST", "/api/permits/a1"))
    }

    @Test fun narrowTheArrowsMoveAMarkAndEnterOpens() = runDesktopComposeUiTest(600, 600) {
        up()
        key(Key.DirectionDown)
        // Still the list.
        row(migrate).assertIsDisplayed()
        key(Key.DirectionDown)
        row(stream).assertIsDisplayed()
        key(Key.Enter)
        row(stream).assertDoesNotExist()
        inPane(stream).assertIsDisplayed()
        key(Key.Escape)
        inPane(stream).assertDoesNotExist()
        row(stream).assertIsDisplayed()
    }

    // ─── Other screens and servers ───

    @Test fun eachServerKeepsItsOwnChoice() = runDesktopComposeUiTest(1200, 800) {
        val b = FakeDaemon("juniper", lan = true).also { others += it }
        b.snapshot = snapshot("juniper", sessions = listOf(session("j1", state = "resting", title = "On juniper")))
        up()
        choose(toc)
        pairedWith(b)
        until("juniper") { Kernel.running?.chat("j1") != null }
        waitForIdle()
        inPane(Ui.desk_pane_none.text()).assertIsDisplayed()
        choose("On juniper")
        onNodeWithText("vega", substring = true).performClick()
        until("vega again") { Kernel.running?.chat("s3") != null }
        waitForIdle()
        inPane(toc).assertIsDisplayed()
        row(toc).assertIsSelected()
    }

    @Test fun settingsComesBackToTheSameChoice() = runDesktopComposeUiTest(1200, 800) {
        up()
        choose(toc)
        onNodeWithText(Ui.desk_settings.text()).performClick()
        waitForIdle()
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        inPane(toc).assertIsDisplayed()
        row(toc).assertIsSelected()
        // And the keys are back too.
        key(Key.DirectionUp)
        row(stream).assertIsSelected()
    }
}
