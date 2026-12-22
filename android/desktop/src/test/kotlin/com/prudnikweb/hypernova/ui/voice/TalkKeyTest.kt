@file:Suppress("DEPRECATION")

package com.prudnikweb.hypernova.ui.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import com.prudnikweb.hypernova.data.voice.TalkLimits
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
    private val voice = BoxVoice(FakeMemory(firstTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        requestMic = { micRequests++ }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime).also { hearings += it } }
        haptic = { feels += it }
    }

    private val edits = mutableListOf<String>()
    init {
        voice.editBox = { edits += box }
    }
    private var keyboardShown = true
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() { keyboardShown = true }
        override fun hide() { keyboardShown = false }
    }

    private var showsSend by mutableStateOf(false)
    private var sendAllowed by mutableStateOf(true)
    private var uploading by mutableStateOf(false)
    private var longSends = 0
    private var withLongSend by mutableStateOf(false)

    private fun show(reduced: Boolean = false) {
        rule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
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
        // The microphone, lit and filled: no tick.
        assertFace("accent:filled", "glyph:Mic:accent:20")
    }

    @Test fun theOpenMicFaceDoesNotGrow() {
        show()
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true)) }
        rule.mainClock.advanceTimeBy(1_000)
        val open = tagged("disc:accent:filled").getBoundsInRoot()
        assertEquals(44f, (open.right - open.left).value, 0.5f)
        rule.runOnIdle {
            voice.input(KeyInput.End)
            hearings.last().emit(HearingPhase.Finished(""))
        }
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_000)
        assertTrue(voice.fingerDown)
        val held = tagged("disc:accent:filled").getBoundsInRoot()
        assertEquals(44f * 1.12f, (held.right - held.left).value, 0.5f)
        key.performTouchInput { up() }
    }

    @Test fun noTickAnywhere() {
        assertFalse(TalkGlyph.entries.any { it.name == "Tick" })
        show()
        fun noTick() {
            rule.waitForIdle()
            assertEquals(
                0,
                rule.onAllNodes(SemanticsMatcher("a tick glyph") { n ->
                    n.config.getOrNull(SemanticsProperties.TestTag)?.contains("Tick") == true
                }, useUnmergedTree = true).fetchSemanticsNodes().size,
            )
        }
        noTick()
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true)) }
        noTick()
        rule.runOnIdle { voice.input(KeyInput.End) }
        noTick()
        rule.runOnIdle { hearings.last().emit(HearingPhase.Finished("")) }
        key.performTouchInput { down(center) }
        noTick()
        key.performTouchInput { moveBy(Offset(0f, -90.dp.toPx())) }
        noTick()
        key.performTouchInput { up() }
        showsSend = true
        noTick()
    }

    @Test fun holdingBeatsSendAndOpenMicBeatsAll() {
        showsSend = true
        show()
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = true, micAllowed = true)) }
        assertFace("accent:filled", "glyph:Mic:accent:20")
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
        // A second tap stops it and keeps the words: no edit, no send, no keyboard.
        key.performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(listOf(Feel.Began, Feel.Kept), feels)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("kept words")) }
        rule.runOnIdle { delays.advance(TalkLimits.BOX_WAIT_MS * 2) }
        assertEquals("kept words", box)
        assertTrue(edits.isEmpty())
        assertTrue(sends.isEmpty())
        assertTrue(keyboardShown)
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
        assertEquals(listOf("Discard recording", "Edit", "Send it"), actionLabels())
        rule.runOnIdle { voice.boxSends = false }
        assertEquals(listOf("Discard recording", "Edit"), actionLabels())
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("words")) }
        assertTrue(edits.isEmpty())
        assertTrue(sends.isEmpty())
    }

    @Test fun accessibilityActionsWithAFingerOnTheKey() {
        show()
        key.performTouchInput { down(center) }
        rule.waitForIdle()
        assertEquals(listOf("Discard recording", "Edit", "Send it"), actionLabels())
        key.performTouchInput { moveBy(Offset(0f, -90.dp.toPx())) }
        rule.waitForIdle()
        assertEquals(listOf("Discard recording", "Edit", "Send it"), actionLabels())
        key.performTouchInput { up() }
    }

    private fun accessibilityEdit(sendsBox: Boolean, holding: Boolean) {
        box = "Hi"
        voice.boxSends = sendsBox
        show()
        if (holding) key.performTouchInput { down(center) } else key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(voice.micOpen)
        runAction("Edit")
        assertFalse(voice.micOpen)
        assertEquals(1, hearings.single().wrapUps)
        assertTrue(edits.isEmpty(), "not before the words land")
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("there")) }
        assertEquals("Hi there", box)
        assertEquals(listOf("Hi there"), edits)
        rule.runOnIdle { delays.advance(TalkLimits.BOX_WAIT_MS * 2) }
        assertEquals(1, edits.size)
        assertTrue(sends.isEmpty())
        assertTrue(keyboardShown, "Edit doesn't touch the keyboard")
        if (holding) key.performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(sends.isEmpty())
        assertEquals(1, edits.size)
    }

    @Test fun accessibilityEditInABoxThatSends() = accessibilityEdit(sendsBox = true, holding = false)

    @Test fun accessibilityEditInABoxThatDoesNotSend() = accessibilityEdit(sendsBox = false, holding = false)

    @Test fun accessibilityEditWithAFingerOnTheKey() = accessibilityEdit(sendsBox = true, holding = true)

    @Test fun accessibilitySendIt() {
        box = "Hi"
        show()
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        runAction("Send it")
        assertFalse(keyboardShown)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertTrue(sends.isEmpty(), "not before the words land")
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
        assertTrue(edits.isEmpty())
    }

    @Test fun accessibilitySendItWithAFingerOnTheKey() {
        box = "Hi"
        show()
        key.performTouchInput { down(center) }
        rule.waitForIdle()
        runAction("Send it")
        assertFalse(voice.micOpen)
        assertFalse(keyboardShown)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("Hi there"), sends)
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
        assertEquals(listOf("Discard recording", "Edit", "Send it"), actionLabels())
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

    // Change 4: from the end of listening until its words land, the key is Send, never the mic.

    /** The host's way: the key shows Send exactly when the box has words. */
    private fun boxDrivesTheKey() {
        voice.setBoxText = { box = it; showsSend = it.isNotEmpty() }
    }

    private fun tap() {
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(80)
        key.performTouchInput { up() }
        rule.waitForIdle()
    }

    /** Hold the empty key to talk, then let go: listening ends, the words are still to come. */
    private fun holdAndLetGo() {
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(500)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertTrue(voice.wordsLanding)
    }

    @Test fun tapStraightAfterTalkingSendsOnceTheWordsLand() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        assertFace("accent:filled", "glyph:Send:accent:16")
        key.assertContentDescriptionEquals("Send message")
        tap()
        assertEquals(1, hearings.size)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertTrue(sends.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.WrappingUp("Hello there", 6)) }
        rule.runOnIdle { assertTrue(sends.isEmpty()) }
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Hello there")) }
        rule.waitForIdle()
        assertEquals(listOf("Hello there"), sends)
        assertFalse(voice.wordsLanding)
        delays.advance(10_000)
        assertEquals(listOf("Hello there"), sends)
    }

    @Test fun tapAfterTappingToStopSendsDuringTheQuietWrapUp() {
        boxDrivesTheKey()
        show()
        tap()
        assertTrue(voice.openMic)
        tap() // stops, keeps the words: unchanged
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        rule.runOnIdle { hearings.single().emit(HearingPhase.WrappingUp("", 0)) }
        assertFace("accent", "spinner")
        tap()
        assertEquals(1, hearings.size)
        assertTrue(sends.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("On my way")) }
        rule.waitForIdle()
        assertEquals(listOf("On my way"), sends)
    }

    @Test fun severalTapsSendOnce() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        repeat(4) { tap() }
        assertEquals(1, hearings.size)
        assertTrue(sends.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Hello")) }
        rule.waitForIdle()
        delays.advance(10_000)
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun nothingHeardSendsNothingAndTheMicComesBack() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        tap()
        tap()
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("")) }
        rule.waitForIdle()
        delays.advance(10_000)
        assertTrue(sends.isEmpty())
        assertFalse(voice.wordsLanding)
        assertFace("accent", "glyph:Mic:accent:20")
        key.assertContentDescriptionEquals("Speak a message")
        // And it is the microphone again.
        key.performTouchInput { down(center) }
        rule.waitForIdle()
        assertEquals(2, hearings.size)
        assertTrue(voice.fingerDown)
        key.performTouchInput { up() }
    }

    @Test fun aTapOrAHoldNeverBeginsANewListenWhileWordsLand() {
        boxDrivesTheKey()
        withLongSend = true
        show()
        holdAndLetGo()
        feels.clear()
        tap()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_500) // past SEND_HOLD_MS: nothing special
        rule.waitForIdle()
        assertEquals(1, hearings.size)
        assertEquals(0, longSends)
        assertFalse(voice.micOpen)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, hearings.size)
        assertEquals(0, longSends)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertTrue(feels.isEmpty())
        assertTrue(sends.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Hi")) }
        rule.waitForIdle()
        assertEquals(listOf("Hi"), sends)
    }

    @Test fun aTapWhileWordsLandWaitsNoLongerThanTheTimeLimit() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        tap()
        rule.runOnIdle { hearings.single().emit(HearingPhase.WrappingUp("Hi there", 2)) }
        delays.advance(3_499)
        assertTrue(sends.isEmpty())
        delays.advance(1)
        assertEquals(listOf("Hi there"), sends)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Hi there")) }
        rule.waitForIdle()
        assertEquals(listOf("Hi there"), sends)
    }

    @Test fun aTimedOutTapWithNothingHeardSendsNothing() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        tap()
        delays.advance(3_500)
        assertTrue(sends.isEmpty())
    }

    @Test fun withTextAlreadyInTheBoxATapStillSendsOnce() {
        box = "Hello"
        showsSend = true
        boxDrivesTheKey()
        show()
        // Hold Send to add by voice, then let go.
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        assertTrue(voice.fingerDown)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(voice.wordsLanding)
        assertFace("accent:filled", "glyph:Send:accent:16")
        tap()
        tap()
        assertEquals(1, hearings.size)
        assertTrue(sends.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("there")) }
        rule.waitForIdle()
        delays.advance(10_000)
        assertEquals(listOf("Hello there"), sends)
    }

    @Test fun withTextAlreadyInTheBoxItSendsEvenIfNothingWasHeard() {
        box = "Hello"
        showsSend = true
        boxDrivesTheKey()
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        key.performTouchInput { up() }
        rule.waitForIdle()
        tap()
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("")) }
        rule.waitForIdle()
        assertEquals(listOf("Hello"), sends)
    }

    @Test fun accessibilityClickWhileWordsLandSendsAndNeverListens() {
        boxDrivesTheKey()
        show()
        holdAndLetGo()
        key.performSemanticsAction(SemanticsActions.OnClick)
        key.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, hearings.size)
        assertFalse(voice.micOpen)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Yes")) }
        rule.waitForIdle()
        assertEquals(listOf("Yes"), sends)
    }

    @Test fun aTapWhileListeningWithNoFingerStillStops() {
        boxDrivesTheKey()
        show()
        tap()
        assertTrue(voice.openMic)
        tap()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(listOf(Feel.Began, Feel.Kept), feels)
        assertTrue(sends.isEmpty())
    }

    // Change 8: finishThen ends a held microphone; the finger leaving afterwards does nothing.

    @Test fun finishThenWhileAFingerHoldsTheKeyThenTheFingerLeaves() {
        boxDrivesTheKey()
        show()
        key.performTouchInput { down(center) }
        rule.waitForIdle()
        assertTrue(voice.fingerDown)
        val seen = mutableListOf<String>()
        rule.runOnIdle { voice.finishThen { seen += box } }
        assertFalse(voice.micOpen)
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.single().wrapUps)
        // A quick lift that would otherwise have left the microphone open.
        rule.mainClock.advanceTimeBy(80)
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearings.size, "no new hearing")
        assertEquals(1, hearings.single().wrapUps)
        assertEquals(0, hearings.single().discards)
        assertTrue(seen.isEmpty())
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Hello")) }
        rule.waitForIdle()
        assertEquals(listOf("Hello"), seen)
        rule.runOnIdle { delays.advance(TalkLimits.BOX_WAIT_MS * 2) }
        assertEquals(1, seen.size)
        assertTrue(sends.isEmpty())
        assertTrue(keyboardShown, "never touches the keyboard")
    }

    @Test fun finishThenWhileHeldLongThenLettingGoSendsNothing() {
        boxDrivesTheKey()
        show()
        key.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(500)
        var calls = 0
        rule.runOnIdle { voice.finishThen { calls++ } }
        assertFalse(voice.micOpen)
        assertEquals(1, hearings.single().wrapUps)
        rule.runOnIdle { hearings.single().emit(HearingPhase.Finished("Words")) }
        key.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, calls)
        assertEquals("Words", box)
        assertEquals(1, hearings.size)
        assertTrue(sends.isEmpty())
        assertEquals(KeyPhase.Resting, voice.keyPhase)
    }
}
