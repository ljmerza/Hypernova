package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.ljmerza.nebrio.data.EncloseDrafts
import io.github.ljmerza.nebrio.data.Enclosure
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.DraftDocument
import io.github.ljmerza.nebrio.data.live.FakeDaemon
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.json
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.msg
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.desktop.DesktopRig.choose
import io.github.ljmerza.nebrio.desktop.DesktopRig.pairedWith
import io.github.ljmerza.nebrio.desktop.DesktopRig.shell
import io.github.ljmerza.nebrio.desktop.DesktopRig.until
import io.github.ljmerza.nebrio.desktop.ui.RootScreen
import io.github.ljmerza.nebrio.desktop.ui.BOX_TAG
import io.github.ljmerza.nebrio.desktop.ui.ChatDrafts
import org.json.JSONArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Send later on the desktop: the other mouse button on Send, the waiting rows and their sheet, through the real screen over mutual TLS. */
@OptIn(ExperimentalTestApi::class)
class SendLaterTest {
    private lateinit var d: FakeDaemon
    private val name = "Stream invoice exports"

    private fun item(id: String, text: String, status: String = "queued_up", why: String? = null, files: List<Enclosure> = emptyList()) = JSONObject()
        .put("ref", id).put("chatRef", "s1").put("content", text).put("progress", status)
        .put("schedule", JSONObject().put("category", "resting")).put("madeTime", 1).put("revisedTime", 1)
        .put("because", why ?: JSONObject.NULL)
        .put("documents", JSONArray(files.map { JSONObject().put("location", it.location).put("handle", it.name).put("mediaType", it.mediaType).put("byteCount", it.byteCount) }))

    private fun attachment(name: String) = Enclosure("/support/attachments/0123456789ab/$name", name, "application/pdf", 1200)

    /** A file in the box: on the server, or still on its way, or one that failed. */
    private fun inBox(name: String = "notes.pdf", onServer: Boolean = true, failed: String? = null): DraftDocument = DraftDocument(EncloseDrafts.freshId(), name, false).also {
        if (onServer) it.upload = attachment(name)
        it.broke = failed
        EncloseDrafts.put("s1", it)
    }

    private fun answers(vararg items: JSONObject) = d.on("GET", "/api/later") { json(200, JSONObject().put("scheduled", JSONArray(items.toList()))) }

    @Before fun fresh() {
        DesktopRig.reset()
        // One for the whole process, kept per session.
        ChatDrafts.set("s1", "")
        EncloseDrafts.claim("s1")
        d = FakeDaemon("vega", lan = true)
        d.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = name)))
        answers()
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the session") { (Kernel.running?.chats?.size ?: 0) >= 1 }
        waitForIdle()
        choose(name)
        waitForIdle()
    }

    private fun ComposeUiTest.typed(words: String) {
        onNode(hasTestTag(BOX_TAG)).performTextInput(words)
        waitForIdle()
    }

    private fun ComposeUiTest.chooser() {
        onNodeWithText(Ui.deliver.text()).performMouseInput { rightClick(center) }
        waitForIdle()
    }

    private fun ComposeUiTest.seen(words: String) = until("\"$words\"") { onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun theOtherButtonOnSendOffersItAndChoosingKeepsTheWordsOnTheServer() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/later", JSONObject().put("planned", item("d1", "later please")))
        up()
        typed("later please")
        chooser()
        onNodeWithText("When this finishes").performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        val body = d.calls("POST", "/api/later").last().json
        assertEquals("s1", body.getString("chatRef"))
        assertEquals("later please", body.getString("content"))
        assertEquals("resting", body.getJSONObject("schedule").getString("category"))
        until("the box is cleared") { ChatDrafts.of("s1").isEmpty() }
    }

    @Test fun aServerWithoutItSaysSoInTheSheetAndTheWordsStay() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/later") { json(404, JSONObject()) }
        up()
        typed("later please")
        chooser()
        onNodeWithText("When this finishes").performClick()
        seen("needs updating before it can send later")
        assertEquals("later please", ChatDrafts.of("s1"))
    }

    @Test fun nothingToSendOffersNothing() = runDesktopComposeUiTest(1200, 900) {
        up()
        onNodeWithText(Ui.deliver.text()).performMouseInput { rightClick(center) }
        waitForIdle()
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aFileWithNoWordsIsOfferedAndItsPathGoesWithTheMessageAndTheBoxEmpties() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/later", JSONObject().put("planned", item("d1", "", files = listOf(attachment("notes.pdf")))))
        inBox("notes.pdf")
        up()
        chooser()
        onNodeWithText("When this finishes").performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        val body = d.calls("POST", "/api/later").last().json
        assertEquals("", body.getString("content"))
        assertEquals(attachment("notes.pdf").location, body.getJSONArray("uploads").getString(0))
        assertEquals(1, body.getJSONArray("uploads").length())
        until("the file has gone from the box") { EncloseDrafts.forKey("s1").isEmpty() }
    }

    @Test fun wordsAndAFileGoTogetherAndBothLeaveTheBox() = runDesktopComposeUiTest(1200, 900) {
        d.ok("POST", "/api/later", JSONObject().put("planned", item("d1", "later please", files = listOf(attachment("notes.pdf")))))
        inBox("notes.pdf")
        up()
        typed("later please")
        chooser()
        onNodeWithText("When this finishes").performClick()
        until("it's kept") { d.count("POST", "/api/later") == 1 }
        val body = d.calls("POST", "/api/later").last().json
        assertEquals("later please", body.getString("content"))
        assertEquals(1, body.getJSONArray("uploads").length())
        until("the box is cleared") { ChatDrafts.of("s1").isEmpty() && EncloseDrafts.forKey("s1").isEmpty() }
    }

    @Test fun aRefusalStaysInTheSheetAndTheWordsAndFilesStay() = runDesktopComposeUiTest(1200, 900) {
        d.on("POST", "/api/later") { refusal(409, "over_count", "Too many messages are waiting already.") }
        val file = inBox("notes.pdf")
        up()
        typed("later please")
        chooser()
        onNodeWithText("When this finishes").performClick()
        seen("Too many messages are waiting already.")
        assertEquals("later please", ChatDrafts.of("s1"))
        assertEquals(listOf(file), EncloseDrafts.forKey("s1"))
    }

    @Test fun whileAFileIsStillUploadingItIsNotOffered() = runDesktopComposeUiTest(1200, 900) {
        inBox("big.pdf", onServer = false)
        up()
        typed("later please")
        chooser()
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
    }

    @Test fun afterAFailedUploadItIsNotOffered() = runDesktopComposeUiTest(1200, 900) {
        inBox("big.pdf", onServer = false, failed = "It didn't go.")
        up()
        typed("later please")
        chooser()
        assertTrue(onAllNodesWithText("When this finishes").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aRowShowsItsFilesAndARowOfNoWordsSaysTheirNames() = runDesktopComposeUiTest(1200, 900) {
        answers(
            item("d1", "read these", files = listOf(attachment("a.pdf"))),
            item("d2", "", files = listOf(attachment("b.pdf"), attachment("c.pdf"))),
        )
        up()
        seen("read these")
        seen("a.pdf")
        // The row's line (never empty) and each tile's name.
        seen("b.pdf, c.pdf")
        assertTrue(onAllNodesWithText("b.pdf").fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithText("c.pdf").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun inTheDetailEachFileCanBeRemovedAndTheCallNamesWhatStays() = runDesktopComposeUiTest(1200, 900) {
        answers(item("d1", "the words", files = listOf(attachment("a.pdf"), attachment("b.pdf"))))
        d.ok("PUT", "/api/later/d1", JSONObject().put("planned", item("d1", "the words")))
        up()
        seen("the words")
        onNodeWithText("the words").performClick()
        waitForIdle()
        onNode(hasContentDescription(DesktopStrings.text(io.github.ljmerza.nebrio.data.Str.enclose_drop).format("a.pdf"))).performClick()
        until("the edit") { d.count("PUT", "/api/later/d1") == 1 }
        val body = d.calls("PUT", "/api/later/d1").last().json
        assertEquals(1, body.getJSONArray("uploads").length())
        assertEquals(attachment("b.pdf").location, body.getJSONArray("uploads").getString(0))
        assertTrue("the words aren't sent", !body.has("content"))
    }

    @Test fun aWaitingMessageIsListedAndItsSheetSendsItNow() = runDesktopComposeUiTest(1200, 900) {
        answers(item("d1", "the waiting words"))
        d.ok("POST", "/api/later/d1/deliver-now", JSONObject().put("success", true))
        up()
        seen("the waiting words")
        onNodeWithText("the waiting words").performClick()
        waitForIdle()
        onNodeWithText("Send now").performClick()
        until("sent") { d.count("POST", "/api/later/d1/deliver-now") == 1 }
    }

    @Test fun aHeldOneTriesAgainInsteadOfSendingNow() = runDesktopComposeUiTest(1200, 900) {
        answers(item("d1", "the held words", status = "stalled", why = "capped"))
        d.ok("POST", "/api/later/d1/again", JSONObject().put("success", true))
        up()
        seen("the held words")
        onNodeWithText("the held words").performClick()
        waitForIdle()
        onNodeWithText("Send it").performClick()
        until("retried") { d.count("POST", "/api/later/d1/again") == 1 }
        assertEquals(0, d.count("POST", "/api/later/d1/deliver-now"))
    }

    @Test fun aLiveUpdateAddsARowAndARefusalIsShownInTheSheet() = runDesktopComposeUiTest(1200, 900) {
        d.on("DELETE", "/api/later/d2") { refusal(409, "too_late", "It has already gone.") }
        up()
        d.push(msg("later.changed") { put("scheduled", JSONArray().put(item("d2", "from elsewhere"))) })
        seen("from elsewhere")
        onNodeWithText("from elsewhere").performClick()
        waitForIdle()
        onNodeWithText("Cancel it").performClick()
        waitForIdle()
        onAllNodesWithText("Cancel it").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onNodeWithText("Cancel it").performClick()
        seen("It has already gone.")
    }

    // The session's own list is asked for as it opens. A live update that arrives while that answer is on its way is
    // newer than the answer: the older answer mustn't take the row away again (on a busy CI runner it did).
    @Test fun aListAnswerOlderThanALiveUpdateDoesNotUndoIt() = runDesktopComposeUiTest(1200, 900) {
        val asked = CountDownLatch(1)
        val pushed = CountDownLatch(1)
        d.on("GET", "/api/later") {
            asked.countDown()
            pushed.await(20, TimeUnit.SECONDS)
            json(200, JSONObject().put("scheduled", JSONArray()))
        }
        up()
        assertTrue("the session's list was asked for", asked.await(20, TimeUnit.SECONDS))
        d.push(msg("later.changed") { put("scheduled", JSONArray().put(item("d2", "from elsewhere"))) })
        seen("from elsewhere")
        pushed.countDown()
        until("the older answer") { d.count("GET", "/api/later") >= 1 }
        // The answer is read on the client's own time: watch for a while that the row stays.
        val end = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < end) {
            waitForIdle()
            assertTrue("the live row is still there", onAllNodesWithText("from elsewhere", substring = true).fetchSemanticsNodes().isNotEmpty())
            Thread.sleep(50)
        }
    }
}
