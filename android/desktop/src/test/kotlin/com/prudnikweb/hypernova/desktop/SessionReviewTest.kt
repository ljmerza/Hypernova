package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.ReviewCalls
import com.prudnikweb.hypernova.data.ReviewPart
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.json
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.REVIEW_PANE_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SidePane
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.review.ReviewTags
import com.prudnikweb.hypernova.ui.session.REVIEW_TAG
import okhttp3.mockwebserver.MockResponse
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Review changes of an isolated session, through the real screen over [FakeDaemon] on real mutual TLS (docs/PROTOCOL.md, "Review and bring back"):
 * where it opens from, what it lists (the commits, the files with their counts, the files that must not change at the top), a file's diff
 * beside the list, the patch, and the way back (the server's ask in its words before anything is written, each refusal in its words).
 * The answers are the contract's own fixtures (`protocol/fixtures`).
 */
@OptIn(ExperimentalTestApi::class)
class SessionReviewTest {
    private val shell get() = DesktopRig.shell
    private lateinit var d: FakeDaemon
    private val boxed = "Boxed in"
    private val plain = "An ordinary one"
    private val chat = "s2"
    private val at = ReviewCalls.path(chat)
    private val billing = "/home/me/Projects/billing"
    private fun word(key: Str) = DesktopStrings.getString(key)

    private fun fixture(name: String): JSONObject = JSONObject(File("../../protocol/fixtures/$name.json").readText())

    /** A refusal fixture as the server sends it: its status, and its words. */
    private fun refusal(name: String): MockResponse {
        val f = fixture(name)
        val r = f.getJSONObject("refusal")
        return FakeDaemon.refusal(f.getInt("status"), r.getString("cause"), r.getString("sentence"))
    }

    private val sent = mutableListOf<JSONObject>()
    private var review: JSONObject = JSONObject()
    private var answers: (JSONObject) -> MockResponse = { refusal("rest-isolated-bring-ask") }

    @Before fun fresh() {
        DesktopRig.reset()
        sent.clear()
        review = fixture("rest-isolated-review").put("real", billing)
        answers = { b -> if (b.optBoolean("sure")) json(200, fixture("rest-isolated-bring-apply")) else refusal("rest-isolated-bring-ask") }
        d = FakeDaemon("vega", lan = true)
        val isolation = JSONObject().put("network", "internet").put("directories", JSONArray().put(JSONObject().put("location", "$billing-copy").put("isWritable", true)))
        d.snapshot = snapshot(
            "vega",
            sessions = listOf(
                session("s1", state = "resting", title = plain) { put("workspaceName", "billing").put("workFolder", billing).put("llm", "claude-opus") },
                session(chat, state = "resting", title = boxed) { put("workspaceName", "billing-copy").put("workFolder", "$billing-copy").put("llm", "claude-opus").put("isolation", isolation) },
            ),
        )
        for (id in listOf("s1", chat)) {
            d.ok("GET", "/api/chats/$id/spend", JSONObject().put("spend", JSONObject().put("llm", "claude-opus").put("windowTokens", JSONObject().put("consumed", 84_200).put("bucket", 200_000).put("percentUsed", 42).put("precise", true))))
        }
        d.ok("GET", "/api/chats/$chat/isolated-checks", fixture("rest-isolated-checks"))
        d.on("GET", at) { json(200, review) }
        d.on("GET", "$at/diff") { r ->
            val part = r.query.substringAfter("part=").substringBefore('&')
            json(200, fixture(if (part == "uncommitted") "rest-isolated-review-diff-new" else "rest-isolated-review-diff"))
        }
        d.on("POST", "$at/bring") { r ->
            sent += r.json
            answers(r.json)
        }
        d.on("POST", "$at/patch") { json(200, fixture("rest-isolated-review-patch")) }
        DesktopRig.main {
            shell.side.set(SideWidth.DEFAULT)
            SidePane.close()
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up(name: String = boxed) {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 2 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.opens(text: String) = until("$text is on screen") { runCatching { onNodeWithText(text).assertIsDisplayed() }.isSuccess }
    private fun ComposeUiTest.tagged(tag: String) = onNodeWithTag(tag, useUnmergedTree = true)
    private fun ComposeUiTest.there(tag: String): Boolean {
        waitForIdle()
        return onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** The session sheet's Session tab, where an isolated session's part is. */
    private fun ComposeUiTest.openSheetTab() {
        val said = DesktopStrings.getString(Str.thread_window_spoken, 42)
        until("the strip") { runCatching { onNode(hasContentDescription(said, substring = true)).assertIsDisplayed() }.isSuccess }
        onNode(hasContentDescription(said, substring = true)).performClick()
        waitForIdle()
        onNodeWithText(word(Str.session_sheet_title)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openReview() {
        openSheetTab()
        until("the entry") { there(REVIEW_TAG) }
        tagged(REVIEW_TAG).performScrollTo().performClick()
        waitForIdle()
        opens("feat: tax on an invoice".substringBefore(":").let { "invoice.ts" })
    }

    private fun ComposeUiTest.file(part: ReviewPart, location: String) = tagged(ReviewTags.file(part, location))

    /** A word inside the server's ask, which stands under the buttons that brought it up. */
    private fun ComposeUiTest.inAsk(text: String) = onNode(hasText(text) and hasAnyAncestor(hasTestTag(ReviewTags.ask)), useUnmergedTree = true)
    private fun ComposeUiTest.asked(): Boolean = there(ReviewTags.ask)

    /** The text box inside the tagged field. */
    private fun ComposeUiTest.box(tag: String) = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

    // 1. Where it opens from.

    @Test fun anIsolatedSessionsSheetHasTheEntryAndAnOrdinaryOnesHasNot() = runDesktopComposeUiTest(1700, 1100) {
        up(plain)
        openSheetTab()
        until("the sheet's Session tab") { runCatching { onNodeWithText(word(Str.session_sheet_id)).performScrollTo().assertIsDisplayed() }.isSuccess }
        assertFalse("nothing isolated on this one", there(REVIEW_TAG))
        assertEquals("and the server wasn't asked", 0, d.count("GET", at))
    }

    @Test fun theEntryOpensTheReviewBesideTheChatAndTheSheetGoesAway() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openReview()
        assertTrue(there(REVIEW_PANE_TAG))
        assertEquals(1, d.count("GET", at))
        assertTrue("the chat is still here", onAllNodes(hasText(word(Str.request_cue), substring = true)).fetchSemanticsNodes().isNotEmpty())
        assertFalse("the sheet went when it came", onAllNodes(hasText(word(Str.session_sheet_tab_overview))).fetchSemanticsNodes().isNotEmpty())
    }

    // 2. What it lists.

    @Test fun itListsTheCommitsAndTheFilesWithCountsAndTheFilesThatMustNotChangeFirst() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openReview()
        onNodeWithText("b66a5e0 feat: tax on an invoice").assertIsDisplayed()
        onNodeWithText(Ui.desk_review_commit_one.text()).assertIsDisplayed()
        // The files, each with its counts.
        file(ReviewPart.Committed, "invoice.ts").assertIsDisplayed()
        file(ReviewPart.Committed, "migrations/0002.sql").assertIsDisplayed()
        file(ReviewPart.Uncommitted, "notes.md").assertIsDisplayed()
        onNodeWithText("+3 −1").assertIsDisplayed()
        onNodeWithText(Ui.desk_review_committed.format(2)).assertIsDisplayed()
        onNodeWithText(Ui.desk_review_uncommitted.format(1)).assertIsDisplayed()
        // The protected file is said at the top, above every list, with why.
        onNodeWithText(Ui.desk_review_flag_title.format(1)).assertIsDisplayed()
        onNodeWithText(Ui.desk_review_flag_protected.text()).assertIsDisplayed()
        val flagged = tagged(ReviewTags.flagged).getBoundsInRoot()
        assertTrue("above the commits", flagged.bottom <= tagged(ReviewTags.commits).getBoundsInRoot().top)
        assertTrue("above the files", flagged.bottom <= tagged(ReviewTags.committed).getBoundsInRoot().top)
    }

    @Test fun aReviewWithNothingFlaggedHasNoSuchBox() = runDesktopComposeUiTest(1700, 1100) {
        review.put("flagged", JSONArray())
        up()
        openReview()
        assertFalse(there(ReviewTags.flagged))
    }

    @Test fun aFileThatRunsByItselfIsFlaggedWithItsOwnReason() = runDesktopComposeUiTest(1700, 1100) {
        review.put("flagged", JSONArray().put(JSONObject().put("location", ".claude/settings.json").put("why", "runs")))
        up()
        openReview()
        onNodeWithText(Ui.desk_review_flag_runs.text()).assertIsDisplayed()
        onNodeWithText(".claude/settings.json").assertIsDisplayed()
    }

    // 3. A file's diff, beside the list where there's room, and in its place where there isn't.

    @Test fun aFilesLinesOpenInThePanesPlaceAndTheKeysStepBack() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openReview()
        file(ReviewPart.Committed, "invoice.ts").performScrollTo().performClick()
        until("its lines") { onAllNodes(hasText("tax = 0", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, d.calls("GET", "$at/diff").size)
        assertTrue("part and file named", d.calls("GET", "$at/diff").single().path.contains("part=committed&location=invoice.ts"))
        assertFalse("the pane's width is the phone's: one page after the other", there(ReviewTags.committed))
        // Escape steps back from the file, a second one puts the pane away.
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue("back to the review", there(ReviewTags.committed))
        // An uncommitted file asks for its own part.
        file(ReviewPart.Uncommitted, "notes.md").performScrollTo().performClick()
        until("the new file's lines") { onAllNodes(hasText("Left to do: the credit note.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(d.calls("GET", "$at/diff").last().path.contains("part=uncommitted&location=notes.md"))
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(there(REVIEW_PANE_TAG))
    }

    @Test fun inAWiderPaneTheListAndTheChosenFilesLinesStandSideBySide() = runDesktopComposeUiTest(1800, 1100) {
        DesktopRig.main { shell.side.set(1000.dp) }
        up()
        openReview()
        onNodeWithText(Ui.desk_changes_pick.text()).assertIsDisplayed()
        file(ReviewPart.Committed, "invoice.ts").performClick()
        until("its lines") { onAllNodes(hasText("tax = 0", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the list is still there beside it", there(ReviewTags.committed))
        assertTrue("the lines are to the right of the list", onNodeWithText("tax = 0", substring = true).getBoundsInRoot().left >= file(ReviewPart.Committed, "invoice.ts").getBoundsInRoot().right)
    }

    @Test fun inANarrowWindowTheFileTakesTheListsPlaceAndBackBringsItBack() = runDesktopComposeUiTest(600, 700) {
        up()
        openReview()
        assertTrue(there(ReviewTags.committed))
        file(ReviewPart.Committed, "invoice.ts").performScrollTo().performClick()
        until("its lines") { onAllNodes(hasText("tax = 0", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse("the list gave way", there(ReviewTags.committed))
        onNodeWithText(Ui.go_previous.text()).performClick()
        waitForIdle()
        assertTrue(there(ReviewTags.committed))
    }

    // 4. Bring back: the server's ask in its words, nothing written before the yes.

    @Test fun applyAsksInTheServersWordsAndWritesOnlyAfterTheYes() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openReview()
        // The folder was suggested by the server.
        tagged(ReviewTags.apply).performScrollTo().performClick()
        until("the ask") { asked() }
        onNodeWithText("Applies the copy’s 1 commit onto main in $billing, as new commits there. Nothing is pushed.").performScrollTo().assertIsDisplayed()
        assertTrue("under the buttons that brought it up, not in a window of its own", tagged(ReviewTags.ask).getBoundsInRoot().top >= tagged(ReviewTags.apply).getBoundsInRoot().bottom)
        assertEquals("the ask was without the yes", listOf(false), sent.map { it.getBoolean("sure") })
        assertEquals(listOf("apply", billing, "b66a5e0cbf9d"), listOf(sent.single().getString("how"), sent.single().getString("folder"), sent.single().getString("head")))
        // No is no.
        inAsk(Ui.abort.text()).performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, sent.size)
        assertFalse(asked())
        // Escape is no too.
        tagged(ReviewTags.apply).performScrollTo().performClick()
        until("the ask again") { asked() }
        inAsk(Ui.abort.text()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals("only the second ask", 2, sent.size)
        assertFalse(asked())
        // Yes writes, saying what it did.
        tagged(ReviewTags.apply).performScrollTo().performClick()
        until("the ask a third time") { asked() }
        inAsk(Ui.desk_review_confirm_yes.text()).performScrollTo().performClick()
        until("the answer") { there(ReviewTags.notice) }
        assertEquals(listOf(false, false, false, true), sent.map { it.getBoolean("sure") })
        onNodeWithText(Ui.desk_review_done_apply.format(1, "main", billing)).assertIsDisplayed()
    }

    @Test fun aNewBranchGoesWithItsNameAndNoFolderIsWrittenToByTheApp() = runDesktopComposeUiTest(1700, 1100) {
        answers = { b -> if (b.optBoolean("sure")) json(200, fixture("rest-isolated-bring-branch")) else FakeDaemon.refusal(403, "confirm_needed", "Makes the branch tax in $billing from the copy’s 1 commit. It isn’t checked out, and nothing is pushed.") }
        up()
        openReview()
        tagged(ReviewTags.branch).performScrollTo()
        box(ReviewTags.branch).performTextClearance()
        box(ReviewTags.branch).performTextInput("tax")
        tagged(ReviewTags.newBranch).performScrollTo().performClick()
        until("the ask") { asked() }
        inAsk(Ui.desk_review_confirm_yes.text()).performScrollTo().performClick()
        until("the answer") { there(ReviewTags.notice) }
        assertEquals(listOf("branch", "tax", true), listOf(sent.last().getString("how"), sent.last().getString("branch"), sent.last().getBoolean("sure")))
        onNodeWithText(Ui.desk_review_done_branch.format("tax", billing, 1)).assertIsDisplayed()
    }

    @Test fun aRefusalIsShownInTheServersWordsAndNothingElseHappens() = runDesktopComposeUiTest(1700, 1100) {
        answers = { refusal("rest-isolated-bring-dirty") }
        up()
        openReview()
        tagged(ReviewTags.apply).performScrollTo().performClick()
        until("the refusal") { there(ReviewTags.notice) }
        onNodeWithText("$billing has uncommitted changes in files the copy’s work changes (invoice.ts). Commit or put them away first.").assertIsDisplayed()
        assertFalse("no ask to say yes to", asked())
        assertEquals(1, sent.size)
    }

    @Test fun theFolderIsNeededAndMergesCanOnlyBecomeABranch() = runDesktopComposeUiTest(1700, 1100) {
        review.remove("real")
        review.put("hasMerges", true)
        up()
        openReview()
        tagged(ReviewTags.apply).performScrollTo().assertIsNotEnabled()
        tagged(ReviewTags.newBranch).performScrollTo().assertIsNotEnabled()
        tagged(ReviewTags.folder).performScrollTo()
        box(ReviewTags.folder).performTextInput(billing)
        waitForIdle()
        tagged(ReviewTags.apply).assertIsNotEnabled()
        tagged(ReviewTags.newBranch).assertIsEnabled()
        onNodeWithText(Ui.desk_review_merges.text()).assertIsDisplayed()
    }

    // 5. The uncommitted changes as a patch, never applied.

    @Test fun theUncommittedChangesCanBeSavedAsAPatchOnTheServer() = runDesktopComposeUiTest(1700, 1100) {
        up()
        openReview()
        tagged(ReviewTags.patch).performScrollTo().performClick()
        until("the answer") { there(ReviewTags.notice) }
        assertEquals(1, d.count("POST", "$at/patch"))
        onNodeWithText(Ui.desk_review_patch_saved.format("/tmp/hn/support/iso/kept/review-00000000-0000-4000-8000-000000000001/uncommitted.patch", 1)).assertIsDisplayed()
        assertEquals("a patch writes nothing in any folder", 0, sent.size)
    }

    // 6. A copy with nothing to bring back.

    @Test fun aCopyThatIsNotARepositoryOrHasNoRecordSaysSoAndOffersNoWayBack() = runDesktopComposeUiTest(1700, 1100) {
        review = JSONObject().put("isRepo", false).put("cannot", "it isn’t a git repository of its own").put("folder", "$billing-copy")
        up()
        openSheetTab()
        until("the entry") { there(REVIEW_TAG) }
        tagged(REVIEW_TAG).performScrollTo().performClick()
        until("the words") { onAllNodes(hasText(Ui.desk_review_not_repo.format("it isn’t a git repository of its own"))).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(there(ReviewTags.apply))
    }

    @Test fun aSessionTheServerHasNoRecordOfTheStartOfCannotBeBroughtBack() = runDesktopComposeUiTest(1700, 1100) {
        review.remove("since")
        review.put("commits", JSONArray())
        up()
        openReview()
        onNodeWithText(Ui.desk_review_no_record.text()).assertIsDisplayed()
        assertFalse(there(ReviewTags.apply))
        onNodeWithText(Ui.desk_review_no_bring.text()).assertExists()
    }
}
