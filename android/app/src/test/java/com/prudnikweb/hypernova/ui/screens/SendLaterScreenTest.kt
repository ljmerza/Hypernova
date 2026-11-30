package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.data.DeferredTooOld
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Send later on the phone: a long press on Send, the waiting rows and their sheet, with a fake hub. */
@RunWith(RobolectricTestRunner::class)
class SendLaterScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val hub = FeatureHub()
    private val id = Samples.BUILD

    @Before fun setUp() = resetPrefs()

    @After fun clearBox() { EncloseDrafts.claim(id) }

    private fun item(key: String, text: String, status: String = "queued_up", why: String? = null, files: List<Enclosure> = emptyList()) = JSONObject()
        .put("ref", key).put("chatRef", id).put("content", text).put("progress", status)
        .put("schedule", JSONObject().put("category", "resting")).put("madeTime", 1).put("revisedTime", 1)
        .put("because", why ?: JSONObject.NULL)
        .put("documents", JSONArray(files.map { JSONObject().put("location", it.location).put("handle", it.name).put("mediaType", it.mediaType).put("byteCount", it.byteCount) }))

    private fun attachment(name: String) = Enclosure("/support/attachments/0123456789ab/$name", name, "application/pdf", 1200)

    /** A file in the box: on the server, or still on its way, or one that failed. */
    private fun inBox(name: String = "notes.pdf", onServer: Boolean = true, failed: String? = null): DraftDocument = DraftDocument(EncloseDrafts.freshId(), name, false).also {
        if (onServer) it.upload = attachment(name)
        it.broke = failed
        EncloseDrafts.put(id, it)
    }

    private fun holdSend() {
        rule.onNode(hasContentDescription(str(R.string.send))).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    private fun chat() {
        rule.setContent { Harness(spy) { SessionScreen(hub, id, onBack = {}, usageOf = { _, _ -> null }) } }
        rule.waitForIdle()
    }

    private fun longPressSend() {
        rule.onNode(hasSetTextAction()).performTextInput("later please")
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.send))).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    @Test fun aLongPressOnSendOffersItAndChoosingKeepsTheWordsOnTheServer() {
        chat()
        longPressSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        assertEquals(listOf("""addDeferred($id, later please, {"category":"resting"})"""), hub.calls.filter { it.startsWith("addDeferred") })
        rule.onNode(hasSetTextAction()).assertTextEquals("")
        assertTrue(spy.toasts.isEmpty())
    }

    @Test fun aServerWithoutItSaysSoInTheSheetAndTheWordsStay() {
        hub.deferredAnswer = Result.failure(DeferredTooOld("z2 needs updating before it can send later."))
        chat()
        longPressSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("z2 needs updating before it can send later.").assertExists()
        rule.onNode(hasSetTextAction()).assertTextEquals("later please")
    }

    @Test fun aLongPressOnAnEmptyBoxOffersNothing() {
        chat()
        rule.onNode(hasContentDescription(com.prudnikweb.hypernova.ui.voice.TalkWords.SPEAK)).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
    }

    @Test fun aFileWithNoWordsIsOfferedAndItsPathGoesWithTheMessageAndTheBoxEmpties() {
        inBox("notes.pdf")
        chat()
        holdSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        assertEquals(listOf("addDeferred($id, , {\"category\":\"resting\"}, [${attachment("notes.pdf").location}])"), hub.calls.filter { it.startsWith("addDeferred") })
        assertTrue("the files have gone from the box", EncloseDrafts.forKey(id).isEmpty())
        rule.onNodeWithText("notes.pdf").assertDoesNotExist()
    }

    /** A file picked on the server (docs/DECISIONS.md, "Files in Attach"): a mention before the words, never an attachment's path. */
    @Test fun aServerFileGoesAsAMentionAndAnUploadAsItsPath() {
        inBox("notes.pdf")
        com.prudnikweb.hypernova.data.ServerFiles.add(id, listOf("/home/owner/projects/hypernova/plan b.md" to 40L))
        chat()
        longPressSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        assertEquals(
            listOf("addDeferred($id, @\"/home/owner/projects/hypernova/plan b.md\"\n\nlater please, {\"category\":\"resting\"}, [${attachment("notes.pdf").location}])"),
            hub.calls.filter { it.startsWith("addDeferred") },
        )
        assertTrue(EncloseDrafts.forKey(id).isEmpty())
    }

    @Test fun wordsAndAFileGoTogetherAndBothLeaveTheBox() {
        inBox("notes.pdf")
        chat()
        longPressSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        assertEquals(listOf("addDeferred($id, later please, {\"category\":\"resting\"}, [${attachment("notes.pdf").location}])"), hub.calls.filter { it.startsWith("addDeferred") })
        rule.onNode(hasSetTextAction()).assertTextEquals("")
        assertTrue(EncloseDrafts.forKey(id).isEmpty())
    }

    @Test fun aRefusalStaysInTheSheetAndTheWordsAndFilesStay() {
        hub.deferredAnswer = Result.failure(Exception("Too many are waiting."))
        val file = inBox("notes.pdf")
        chat()
        longPressSend()
        rule.onNodeWithText("When this finishes").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Too many are waiting.").assertExists()
        rule.onNode(hasSetTextAction()).assertTextEquals("later please")
        assertEquals(listOf(file), EncloseDrafts.forKey(id))
    }

    @Test fun whileAFileIsStillUploadingItIsNotOffered() {
        inBox("big.pdf", onServer = false)
        chat()
        holdSend()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
        assertTrue(hub.calls.none { it.startsWith("addDeferred") })
    }

    @Test fun afterAFailedUploadItIsNotOffered() {
        inBox("big.pdf", onServer = false, failed = "It didn't go.")
        chat()
        holdSend()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
        assertTrue(hub.calls.none { it.startsWith("addDeferred") })
    }

    @Test fun aRowShowsItsFilesAndARowOfNoWordsSaysTheirNames() {
        hub.deferredList = JSONArray()
            .put(item("d1", "read these", files = listOf(attachment("a.pdf"))))
            .put(item("d2", "", files = listOf(attachment("b.pdf"), attachment("c.pdf"))))
            .toString()
        chat()
        rule.onNodeWithText("read these").assertExists()
        rule.onNodeWithText("a.pdf").assertExists()
        // The row's line (never empty) and each tile's name.
        rule.onNodeWithText("b.pdf, c.pdf").assertExists()
        rule.onNodeWithText("b.pdf").assertExists()
        rule.onNodeWithText("c.pdf").assertExists()
    }

    @Test fun inTheDetailEachFileCanBeRemovedAndARefusalShowsThere() {
        hub.deferredList = JSONArray().put(item("d1", "the words", files = listOf(attachment("a.pdf"), attachment("b.pdf")))).toString()
        chat()
        rule.onNodeWithText("the words").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.attach_remove, "a.pdf"))).performClick()
        rule.waitForIdle()
        assertEquals(listOf("editDeferred(d1, null, null, [${attachment("b.pdf").location}])"), hub.calls.filter { it.startsWith("editDeferred") })
        hub.deferredAnswer = Result.failure(Exception("It needs words or a file."))
        rule.onNode(hasContentDescription(str(R.string.attach_remove, "b.pdf"))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("It needs words or a file.").assertExists()
    }

    @Test fun aSentMessageShowsItsFilesWithNoWayToRemoveThem() {
        hub.deferredList = JSONArray().put(item("d1", "the words", status = "delivered", files = listOf(attachment("a.pdf")))).toString()
        chat()
        rule.onNodeWithText("the words").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.attach_remove, "a.pdf"))).assertDoesNotExist()
    }

    @Test fun aWaitingMessageIsListedAndSendsNow() {
        hub.deferredList = JSONArray().put(item("d1", "the waiting words")).toString()
        chat()
        rule.onNodeWithText("the waiting words").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Send now").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.toString(), hub.calls.contains("sendDeferredNow(d1)"))
    }

    @Test fun aRefusedSaveStopsSendNowGoingWithTheOldWords() {
        hub.deferredList = JSONArray().put(item("d1", "the old words")).toString()
        hub.deferredAnswer = Result.failure(Exception("Not saved."))
        chat()
        rule.onNodeWithText("the old words").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(com.prudnikweb.hypernova.data.later.LaterWords.messageText())).performTextReplacement("the new words")
        rule.waitForIdle()
        rule.onNodeWithText("Send now").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.toString(), hub.calls.any { it.startsWith("editDeferred(d1, the new words") })
        assertTrue(hub.calls.toString(), hub.calls.none { it.startsWith("sendDeferredNow") })
        rule.onNodeWithText("Not saved.").assertExists()
    }

    @Test fun aSavedEditGoesBeforeSendNow() {
        hub.deferredList = JSONArray().put(item("d1", "the old words")).toString()
        chat()
        rule.onNodeWithText("the old words").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(com.prudnikweb.hypernova.data.later.LaterWords.messageText())).performTextReplacement("the new words")
        rule.waitForIdle()
        rule.onNodeWithText("Send now").performClick()
        rule.waitForIdle()
        assertEquals(listOf("editDeferred(d1, the new words, null)", "sendDeferredNow(d1)"), hub.calls.filter { it.contains("(d1") })
    }

    @Test fun aHeldOneTriesAgainAndARefusalStaysInTheSheet() {
        hub.deferredList = JSONArray().put(item("d1", "the held words", status = "stalled", why = "capped")).toString()
        hub.deferredAnswer = Result.failure(Exception("It has already gone."))
        chat()
        rule.onNodeWithText("the held words").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Send it").performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.toString(), hub.calls.contains("retryDeferred(d1)"))
        rule.onNodeWithText("It has already gone.").assertExists()
    }
}
