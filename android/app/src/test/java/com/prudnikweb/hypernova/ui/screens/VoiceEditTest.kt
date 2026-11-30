package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextRange
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.voice.SpeechSettings
import com.prudnikweb.hypernova.ui.home.NewSessionSheet
import com.prudnikweb.hypernova.ui.session.SessionScreen
import com.prudnikweb.hypernova.ui.voice.TalkWords
import com.prudnikweb.hypernova.ui.voice.atlasGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * Voice's way out of a hands-free listening, in the boxes that use it (ui/voice/VoiceHost.kt): the panel's
 * Discard, Edit and Send it, and no tick on the key (owner, 2026-11-10: "you would either press send it to
 * immediately send it or [an edit] button to edit it instead"). Edit's keyboard is the host's: it focuses the box.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceEditTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val started = mutableListOf<String>()
    private lateinit var focusManager: FocusManager
    private var keyboard: SoftwareKeyboardController? = null

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
        // The mic's first tip would sit over the box in one test and not the next.
        SpeechSettings.of(context.storage).firstTipShown = true
        // The phone has a recognizer, and the mic may be used.
        val app = context as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(RecognitionService.SERVICE_INTERFACE),
            ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = "recognizer"; name = "Recognizer" } },
        )
    }

    private fun said(words: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words)) }

    private fun recognizer() = Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    private fun chat(hub: DemoStation) {
        rule.setContent {
            Harness(spy) {
                focusManager = LocalFocusManager.current
                keyboard = LocalSoftwareKeyboardController.current
                SessionScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }, gitOf = { Result.failure(Exception("no git here")) })
            }
        }
        rule.waitForIdle()
    }

    private fun sheet(hub: DemoStation) {
        rule.setContent {
            Harness(spy) {
                focusManager = LocalFocusManager.current
                keyboard = LocalSoftwareKeyboardController.current
                NewSessionSheet(hub, initialProject = "/home/owner/projects/hypernova", onStarted = { started += it })
            }
        }
        rule.waitForIdle()
    }

    private fun box() = rule.onNode(hasSetTextAction())

    private fun keyboardUp(): Boolean = shadowOf(context.getSystemService(InputMethodManager::class.java)).isSoftInputVisible

    /** Nothing focused, the keyboard down: what Edit is to change. */
    private fun unfocus() {
        rule.runOnIdle {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
        rule.waitForIdle()
        box().assertIsNotFocused()
        assertFalse("the keyboard is down", keyboardUp())
    }

    /** The key's screen-reader click on an empty box: the mic opens with no finger on it, as a tap does. */
    private fun listenHandsFree(words: String) {
        rule.onNode(hasContentDescription(TalkWords.SPEAK)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        recognizer().triggerOnReadyForSpeech(Bundle())
        recognizer().triggerOnPartialResults(said(words))
        rule.waitForIdle()
    }

    /** The panel's button [label]: the panel is hidden from the screen reader, so it's found in the unmerged tree. */
    private fun panelButton(label: String): SemanticsNodeInteraction {
        val nodes = rule.onAllNodesWithText(label, useUnmergedTree = true)
        val placed = nodes.fetchSemanticsNodes().indices.filter { nodes[it].fetchSemanticsNode().layoutInfo.isPlaced }
        assertEquals("one $label on screen", 1, placed.size)
        return nodes[placed.single()]
    }

    private fun panelHas(label: String) = rule.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().any { it.layoutInfo.isPlaced }

    private fun keyActions(): List<String> =
        rule.onNode(hasContentDescription(TalkWords.SPEAK)).fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun assertBoxHolds(text: String) {
        box().assert(hasText(text))
        assertEquals("the cursor is at the end", TextRange(text.length), box().fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
    }

    // ─── The session's box ───

    @Test fun editPutsTheWordsInTheBoxAndOpensItsKeyboardSendingNothing() {
        val hub = DemoStation()
        chat(hub)
        unfocus()
        listenHandsFree("look at the auth")
        panelButton(TalkWords.EDIT).performClick()
        rule.waitForIdle()
        // Stopped, waiting for the last words: the box isn't handed over before they land.
        box().assertIsNotFocused()
        recognizer().triggerOnResults(said("look at the auth changes"))
        rule.waitForIdle()
        assertBoxHolds("look at the auth changes")
        box().assertIsFocused()
        assertTrue("the keyboard is asked for", keyboardUp())
        assertTrue(hub.calls.toString(), hub.calls.none { it.startsWith("send(") })
        assertFalse("the panel has gone", panelHas(TalkWords.EDIT))
    }

    @Test fun whileListeningThePanelHasDiscardEditAndSendItAndTheKeyNoTick() {
        chat(DemoStation())
        listenHandsFree("ship it")
        // In this order, start to end.
        val lefts = listOf(TalkWords.DISCARD, TalkWords.EDIT, TalkWords.SEND_IT).map { panelButton(it).fetchSemanticsNode().boundsInRoot.left }
        assertEquals(lefts.sorted(), lefts)
        assertFalse(panelHas("Finish"))
        // The tick's way out is gone from the key; its screen-reader actions are the panel's buttons.
        assertEquals(listOf(TalkWords.DISCARD_RECORDING, TalkWords.EDIT, TalkWords.SEND_IT), keyActions())
        rule.snap("chat_voice_hands_free")
    }

    @Test fun theKeyHasNoTickToDraw() {
        // Every face the voice part can ask the phone for, and none is the check mark.
        assertTrue(com.prudnikweb.hypernova.ui.voice.TalkGlyph.entries.map(::atlasGlyph).none { it == com.prudnikweb.hypernova.ui.components.Glyph.Check })
    }

    @Test fun sendItStillSendsTheWordsOnceTheyLand() {
        val hub = DemoStation()
        chat(hub)
        unfocus()
        listenHandsFree("ship")
        panelButton(TalkWords.SEND_IT).performClick()
        rule.waitForIdle()
        assertTrue("it waits for the last words: ${hub.calls}", hub.calls.none { it.startsWith("send(") })
        recognizer().triggerOnResults(said("ship it"))
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, ship it)"), hub.calls.filter { it.startsWith("send(") })
        box().assertIsNotFocused()
    }

    @Test fun discardStillLeavesTheBoxAsItWas() {
        val hub = DemoStation()
        chat(hub)
        unfocus()
        listenHandsFree("never mind")
        panelButton(TalkWords.DISCARD).performClick()
        rule.waitForIdle()
        recognizer().triggerOnResults(said("never mind that"))
        rule.waitForIdle()
        box().assert(hasText(""))
        box().assertIsNotFocused()
        assertTrue(hub.calls.toString(), hub.calls.none { it.startsWith("send(") })
        assertFalse(panelHas(TalkWords.DISCARD))
    }

    // ─── The New session sheet: its box doesn't send ───

    @Test fun theSheetOffersDiscardAndEditAndEditGivesThePromptItsKeyboard() {
        val hub = DemoStation()
        sheet(hub)
        // Past the sheet's arrival, which gives the prompt its keyboard by itself.
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        unfocus()
        listenHandsFree("review the parser")
        assertTrue(panelHas(TalkWords.DISCARD))
        assertFalse("the sheet's box doesn't send", panelHas(TalkWords.SEND_IT))
        assertFalse(panelHas("Finish"))
        assertEquals(listOf(TalkWords.DISCARD_RECORDING, TalkWords.EDIT), keyActions())
        panelButton(TalkWords.EDIT).performClick()
        rule.waitForIdle()
        box().assertIsNotFocused()
        assertFalse(keyboardUp())
        recognizer().triggerOnResults(said("review the parser changes"))
        rule.waitForIdle()
        assertBoxHolds("review the parser changes")
        box().assertIsFocused()
        assertTrue("the keyboard is asked for", keyboardUp())
        assertTrue("nothing starts: ${hub.calls}", hub.calls.isEmpty())
        assertTrue(started.isEmpty())
        // Start is still the way to go.
        assertTrue(rule.onAllNodesWithText(str(R.string.start)).fetchSemanticsNodes().isNotEmpty())
    }
}
