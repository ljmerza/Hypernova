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
import com.prudnikweb.hypernova.data.DeferredTooOld
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.json.JSONArray
import org.json.JSONObject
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

    private fun item(key: String, text: String, status: String = "waiting", why: String? = null) = JSONObject()
        .put("id", key).put("sessionId", id).put("text", text).put("status", status)
        .put("when", JSONObject().put("kind", "idle")).put("createdAt", 1).put("updatedAt", 1)
        .put("why", why ?: JSONObject.NULL)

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
        assertEquals(listOf("""addDeferred($id, later please, {"kind":"idle"})"""), hub.calls.filter { it.startsWith("addDeferred") })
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
        rule.onNode(hasContentDescription(str(R.string.voice_mic))).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("When this finishes").assertDoesNotExist()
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
        hub.deferredList = JSONArray().put(item("d1", "the held words", status = "held", why = "limited")).toString()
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
