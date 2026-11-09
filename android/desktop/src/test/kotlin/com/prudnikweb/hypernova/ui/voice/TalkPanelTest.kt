@file:Suppress("DEPRECATION")

package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.FakeDelays
import com.prudnikweb.hypernova.data.voice.FakeHearing
import com.prudnikweb.hypernova.data.voice.FakeMemory
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.KeyPhase
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TalkPanelTest {
    @get:Rule val rule = createComposeRule()

    private val delays = FakeDelays()
    private val hearings = mutableListOf<FakeHearing>()
    private var box = ""
    private val sends = mutableListOf<String>()
    /** Where the next hearing says it started, relative to now. */
    private var startedAgoMs = 0L
    private val voice = BoxVoice(FakeMemory(firstTipShown = true, moreTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        boxText = { box }
        setBoxText = { box = it }
        sendBox = { sends += box }
        micAllowed = { true }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime - startedAgoMs).also { hearings += it } }
    }
    private val hearing get() = hearings.last()

    private fun text(t: String, substring: Boolean = false) = rule.onNodeWithText(t, substring = substring, useUnmergedTree = true)

    /** Records, in order, keyboard hides and sends. */
    private val events = mutableListOf<String>()
    private var keyboardShown = true
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() { keyboardShown = true; events += "show" }
        override fun hide() { keyboardShown = false; events += "hide:${hearings.lastOrNull()?.wrapUps}" }
    }

    private fun holding() = voice.input(KeyInput.Touch(rule.mainClock.currentTime, false, true, true, true))
    private fun openMic() = voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true))

    private fun showPanel(tight: Boolean = false, solid: Boolean = false, rtl: Boolean = false, reduced: Boolean = false) {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalSoftwareKeyboardController provides keyboard,
            ) {
                Box(Modifier.width(360.dp)) {
                    TalkPanel(voice, testLook(reduced), Modifier.testTag("panel"), tight = tight, solid = solid)
                }
            }
        }
    }

    @Test fun statusWords() {
        holding()
        showPanel()
        text("Hearing you").assertExists()
        rule.runOnIdle { voice.input(KeyInput.Slide(100f)) }
        text("Release to discard").assertExists()
        rule.runOnIdle {
            voice.input(KeyInput.Slide(10f))
            voice.input(KeyInput.Lift(rule.mainClock.currentTime))
        }
        assertTrue(voice.openMic)
        text("Mic open").assertExists()
    }

    @Test fun placeholderThenFirmAndTentativeWords() {
        holding()
        showPanel()
        text("Go ahead…").assertExists()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("", "")) }
        text("Go ahead…").assertExists()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Hello there.", "How are")) }
        text("Go ahead…").assertDoesNotExist()
        val node = text("Hello there. How are").fetchSemanticsNode()
        val shown = node.config[SemanticsProperties.Text].first()
        val colors = shown.spanStyles.associate { shown.text.substring(it.start, it.end) to it.item.color }
        assertEquals(Ink, colors["Hello there."])
        assertEquals(Soft, colors["How are"])
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("", "Only tentative")) }
        text("Only tentative").assertExists()
    }

    @Test fun wordsFadeAStepWhenAboutToDrop() {
        holding()
        showPanel()
        rule.runOnIdle {
            hearing.emit(HearingPhase.Capturing("Firm", "maybe"))
            voice.input(KeyInput.Slide(100f))
        }
        val shown = text("Firm maybe").fetchSemanticsNode().config[SemanticsProperties.Text].first()
        val colors = shown.spanStyles.associate { shown.text.substring(it.start, it.end) to it.item.color }
        assertEquals(Soft, colors["Firm"])
        assertEquals(Faint, colors["maybe"])
        text("Drag off to discard").assertDoesNotExist()
    }

    @Test fun wordsFreezeWhenThePhaseMovesOn() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Frozen", "words")) }
        rule.runOnIdle { hearing.emit(HearingPhase.WrappingUp("Frozen words and more", 21)) }
        text("Frozen words").assertExists()
    }

    @Test fun manyLinesKeepTheNewest() {
        holding()
        showPanel()
        val long = (1..80).joinToString(" ") { "word$it" }
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing(long, "")) }
        text(long).assertExists()
    }

    @Test fun timerCountsUp() {
        startedAgoMs = 65_000
        holding()
        showPanel()
        text("1:05").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("1:06").assertExists()
        rule.mainClock.advanceTimeBy(3_000)
        text("1:09").assertExists()
    }

    @Test fun timerCountsDownNearTheLimit() {
        startedAgoMs = 104_000
        holding()
        showPanel()
        text("1:44").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("0:15 to go").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        text("0:14 to go").assertExists()
    }

    @Test fun timerStopsAtZero() {
        startedAgoMs = 130_000
        holding()
        showPanel()
        text("0:00 to go").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        text("0:00 to go").assertExists()
    }

    @Test fun buttonsWhileOpenMic() {
        box = "Hi"
        openMic()
        showPanel()
        text("Drag off to discard").assertDoesNotExist()
        text("Discard").assertExists()
        text("Send it").assertExists()
        rule.runOnIdle { voice.boxSends = false }
        text("Finish").assertExists()
        text("Send it").assertDoesNotExist()
        text("Finish").performClick()
        rule.waitForIdle()
        assertEquals(KeyPhase.Resting, voice.keyPhase)
        assertEquals(1, hearing.wrapUps)
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
    }

    @Test fun sendItHidesTheKeyboardFirst() {
        box = "Hi"
        voice.sendBox = { events += "send"; sends += box }
        openMic()
        showPanel()
        text("Send it").performClick()
        rule.waitForIdle()
        assertFalse(keyboardShown)
        // The keyboard went before the hearing was told to wrap up.
        assertEquals(listOf("hide:0"), events)
        assertEquals(1, hearing.wrapUps)
        rule.runOnIdle { hearing.emit(HearingPhase.Finished("there")) }
        assertEquals(listOf("Hi there"), sends)
        assertEquals(listOf("hide:0", "send"), events)
    }

    @Test fun finishLeavesTheKeyboardAlone() {
        box = "Hi"
        openMic()
        rule.runOnIdle { voice.boxSends = false }
        showPanel()
        text("Finish").performClick()
        rule.waitForIdle()
        assertTrue(keyboardShown)
        assertTrue(events.isEmpty())
        assertEquals(1, hearing.wrapUps)
    }

    @Test fun discardButton() {
        openMic()
        showPanel()
        text("Discard").performClick()
        rule.waitForIdle()
        assertTrue(voice.discarded)
        assertEquals(1, hearing.discards)
    }

    @Test fun hintWhileAFingerHolds() {
        holding()
        showPanel()
        text("Drag off to discard").assertExists()
        text("Discard").assertDoesNotExist()
    }

    @Test fun tightHasNoHint() {
        holding()
        showPanel(tight = true)
        text("Drag off to discard").assertDoesNotExist()
        text("Hearing you").assertExists()
    }

    @Test fun invisibleToAccessibility() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.emit(HearingPhase.Capturing("Secret", "words")) }
        assertEquals(0, rule.onAllNodesWithText("Hearing you").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Secret", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Drag off to discard").fetchSemanticsNodes().size)
    }

    private fun fillAtTop(): Color {
        val image = rule.onNodeWithTag("panel", useUnmergedTree = true).captureToImage().toPixelMap()
        return image[image.width / 2, 4]
    }

    @Test fun fillAndSolidFill() {
        holding()
        showPanel()
        assertEquals(PanelFill, fillAtTop())
    }

    @Test fun solidFill() {
        holding()
        showPanel(solid = true)
        assertEquals(PanelSolid, fillAtTop())
    }

    @Test fun rightToLeftAndReducedMotionStillDraw() {
        holding()
        showPanel(rtl = true, reduced = true)
        rule.runOnIdle {
            hearing.level = 0.7f
            hearing.emit(HearingPhase.Capturing("Shalom", ""))
        }
        rule.mainClock.advanceTimeBy(1_000)
        text("Shalom").assertExists()
        text("Hearing you").assertExists()
    }

    @Test fun levelReadingsDoNotRecompose() {
        holding()
        showPanel()
        rule.runOnIdle { hearing.level = 1f }
        rule.mainClock.advanceTimeBy(3_000)
        rule.runOnIdle { hearing.level = 0f }
        rule.mainClock.advanceTimeBy(500)
        text("Hearing you").assertExists()
    }
}
