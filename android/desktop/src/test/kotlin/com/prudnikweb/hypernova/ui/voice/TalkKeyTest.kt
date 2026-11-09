@file:Suppress("DEPRECATION")

package com.prudnikweb.hypernova.ui.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.FakeDelays
import com.prudnikweb.hypernova.data.voice.FakeHearing
import com.prudnikweb.hypernova.data.voice.FakeMemory
import com.prudnikweb.hypernova.data.voice.Feel
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.KeyPhase
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TalkKeyTest {
    @get:Rule val rule = createComposeRule()

    private val delays = FakeDelays()
    private val hearings = mutableListOf<FakeHearing>()
    private var box = ""
    private val sends = mutableListOf<String>()
    private val feels = mutableListOf<Feel>()
    private var micRequests = 0
    private val voice = BoxVoice(FakeMemory(firstTipShown = true, moreTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        requestMic = { micRequests++ }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime).also { hearings += it } }
        haptic = { feels += it }
    }

    private var showsSend by mutableStateOf(false)
    private var sendAllowed by mutableStateOf(true)
    private var uploading by mutableStateOf(false)
    private var longSends = 0
    private var withLongSend by mutableStateOf(false)

    private fun show(reduced: Boolean = false) {
        rule.setContent {
            TalkKey(
                voice = voice,
                showsSend = showsSend,
                sendAllowed = sendAllowed,
                sendLabel = "Send message",
                look = testLook(reduced),
                parts = fakeParts,
                modifier = Modifier.testTag("key"),
                uploading = uploading,
                onLongSend = if (withLongSend) ({ longSends++ }) else null,
                longSendLabel = if (withLongSend) "New chat" else null,
            )
        }
    }

    private fun tagged(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true)
    private fun assertFace(disc: String, inner: String) {
        rule.waitForIdle()
        tagged("disc:$disc").assertExistsOnce()
        tagged(inner).assertExistsOnce()
    }

    private fun SemanticsNodeInteraction.assertExistsOnce() = assertExists()

    private val key get() = rule.onNodeWithTag("key")

    @Test fun micFaceWhenSpeechIsAvailable() {
        show()
        assertFace("accent", "glyph:Mic:accent:20")
        tagged("disc:accent:filled").assertDoesNotExist()
    }

    @Test fun idleFaceWithoutSpeech() {
        voice.speechAvailable = false
        show()
        assertFace("plain", "glyph:Send:faint:16")
    }

    @Test fun sendFaces() {
        showsSend = true
        show()
        assertFace("accent:filled", "glyph:Send:accent:16")
        sendAllowed = false
        assertFace("plain", "glyph:Send:faint:16")
        uploading = true
        assertFace("plain", "spinner")
    }

    @Test fun holdingFaceAndAboutToDrop() {
        show()
        key.performTouchInput { down(center) }
        assertTrue(voice.fingerDown)
        assertFace("accent:filled", "glyph:Mic:accent:20")
        key.performTouchInput { moveBy(Offset(0f, -90.dp.toPx())) }
        assertTrue(voice.aboutToDrop)
        assertFace("danger:filled", "glyph:Mic:danger:20")
        key.performTouchInput { moveBy(Offset(0f, 30.dp.toPx())) }
        assertFalse(voice.aboutToDrop)
        assertFace("accent:filled", "glyph:Mic:accent:20")
        key.performTouchInput { up() }
    }

    @Test fun openMicFace() {
        show()
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true)) }
        assertFace("accent:filled", "glyph:Tick:accent:18")
    }

    @Test fun holdingBeatsSendAndOpenMicBeatsAll() {
        showsSend = true
        show()
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = true, micAllowed = true)) }
        assertFace("accent:filled", "glyph:Tick:accent:18")
    }

    @Test fun quietWrapUpFace() {
        show()
        rule.runOnIdle {
            voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true))
            voice.input(KeyInput.End)
            hearings.last().emit(HearingPhase.WrappingUp("", 0))
        }
        assertFace("accent", "spinner")
        tagged("disc:accent:filled").assertDoesNotExist()
        rule.runOnIdle { hearings.last().emit(HearingPhase.Finished("")) }
        assertFace("accent", "glyph:Mic:accent:20")
    }

    @Test fun reducedMotionFacesStillShow() {
        show(reduced = true)
        key.performTouchInput { down(center) }
        assertFace("accent:filled", "glyph:Mic:accent:20")
        key.performTouchInput { up() }
    }

    @Test fun aQuickTapLeavesTheMicOpen() {
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(100)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(voice.openMic)
        assertEquals(0, hearings.single().wrapUps)
        assertEquals(listOf(Feel.Began), feels)
        // A second tap stops it and keeps the words.
        key.performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(listOf(Feel.Began, Feel.Kept), feels)
    }

    @Test fun holdingPastTheThresholdThenLettingGoKeeps() {
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(400)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(listOf(Feel.Began, Feel.Kept), feels)
    }

    @Test fun slidingAwayAndLettingGoDiscards() {
        show()
        key.performTouchInput { down(center) }
        key.performTouchInput { moveBy(Offset(100.dp.toPx(), 0f)) }
        assertTrue(voice.aboutToDrop)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().discards)
        assertTrue(voice.discarded)
        assertEquals(listOf(Feel.Began, Feel.NearDrop, Feel.Dropped), feels)
    }

    @Test fun aCancelledGestureKeepsTheWords() {
        var present by mutableStateOf(true)
        rule.setContent {
            if (present) {
                TalkKey(voice, false, true, "Send message", testLook(), fakeParts, Modifier.testTag("key"))
            }
        }
        key.performTouchInput { down(center) }
        assertTrue(voice.fingerDown)
        present = false
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(0, hearings.single().discards)
    }

    @Test fun aCancelledGestureWhileAboutToDropStillKeeps() {
        var present by mutableStateOf(true)
        rule.setContent {
            if (present) {
                TalkKey(voice, false, true, "Send message", testLook(), fakeParts, Modifier.testTag("key"))
            }
        }
        key.performTouchInput { down(center) }
        key.performTouchInput { moveBy(Offset(0f, 120.dp.toPx())) }
        assertTrue(voice.aboutToDrop)
        present = false
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(0, hearings.single().discards)
    }

    @Test fun tappingSendSends() {
        box = "Hello"
        showsSend = true
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(100)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("Hello"), sends)
        assertTrue(hearings.isEmpty())
    }

    @Test fun holdingSendAddsByVoice() {
        box = "Hello"
        showsSend = true
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        assertTrue(voice.keyPhase is KeyPhase.SendDown)
        rule.mainClock.advanceTimeBy(150)
        rule.waitForIdle()
        val phase = voice.keyPhase
        assertTrue(phase is KeyPhase.Pressing && phase.adding, "$phase")
        assertEquals(1, hearings.size)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, hearings.single().wrapUps)
        assertTrue(sends.isEmpty())
    }

    @Test fun holdingSendWithoutSpeechDoesNothingButSend() {
        box = "Hello"
        showsSend = true
        voice.speechAvailable = false
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_000)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(hearings.isEmpty())
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun longSendWinsAndDoesNotAlsoSend() {
        box = "Hello"
        showsSend = true
        withLongSend = true
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        assertEquals(1, longSends)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, longSends)
        assertTrue(sends.isEmpty())
        assertTrue(hearings.isEmpty())
    }

    @Test fun aShortTapWithLongSendStillSends() {
        box = "Hello"
        showsSend = true
        withLongSend = true
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(100)
        key.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(0, longSends)
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun pressingWithoutMicPermissionAsks() {
        voice.micAllowed = { false }
        show()
        key.performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(1, micRequests)
        assertTrue(hearings.isEmpty())
    }

    private fun actionLabels(): List<String> =
        key.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun runAction(label: String) {
        val action = key.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnIdle { action.action() }
        rule.waitForIdle()
    }

    @Test fun accessibilityOnAnEmptyBox() {
        show()
        key.assertContentDescriptionEquals("Speak a message")
        val config = key.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertNull(config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(emptyList(), actionLabels())
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(voice.openMic)
        assertEquals(listOf(Feel.Began), feels)
    }

    @Test fun accessibilityWhileListening() {
        show()
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        key.assertContentDescriptionEquals("Speak a message")
        assertEquals("Hearing you", key.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals(listOf("Stop and keep words", "Discard recording"), actionLabels())
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
    }

    @Test fun accessibilityStopAction() {
        show()
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        runAction("Stop and keep words")
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
    }

    @Test fun accessibilityDiscardAction() {
        show()
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        runAction("Discard recording")
        assertEquals(1, hearings.single().discards)
        assertTrue(voice.discarded)
    }

    @Test fun accessibilityOnSend() {
        box = "Hi"
        showsSend = true
        withLongSend = true
        show()
        key.assertContentDescriptionEquals("Send message")
        assertEquals(listOf("Add by voice", "New chat"), actionLabels())
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf("Hi"), sends)
        runAction("New chat")
        assertEquals(1, longSends)
        runAction("Add by voice")
        assertTrue(voice.openMic)
        assertEquals(1, hearings.size)
        key.assertContentDescriptionEquals("Speak a message")
    }

    @Test fun longSendActionWithoutSpeech() {
        box = "Hi"
        showsSend = true
        withLongSend = true
        voice.speechAvailable = false
        show()
        assertEquals(listOf("New chat"), actionLabels())
        runAction("New chat")
        assertEquals(1, longSends)
        assertTrue(hearings.isEmpty())
    }

    @Test fun longSendActionOnAnEmptyBox() {
        withLongSend = true
        show()
        assertEquals(listOf("New chat"), actionLabels())
        runAction("New chat")
        assertEquals(1, longSends)
        assertTrue(sends.isEmpty())
    }

    @Test fun noLongSendActionWhileListening() {
        withLongSend = true
        show()
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf("Stop and keep words", "Discard recording"), actionLabels())
    }

    @Test fun accessibilityOnSendNotAllowed() {
        box = "Hi"
        showsSend = true
        sendAllowed = false
        voice.speechAvailable = false
        show()
        assertEquals(emptyList(), actionLabels())
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(sends.isEmpty())
    }
}
