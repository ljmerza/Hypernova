@file:Suppress("DEPRECATION")

package io.github.ljmerza.nebrio.ui.voice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.voice.BoxVoice
import io.github.ljmerza.nebrio.data.voice.FakeDelays
import io.github.ljmerza.nebrio.data.voice.FakeHearing
import io.github.ljmerza.nebrio.data.voice.FakeMemory
import io.github.ljmerza.nebrio.data.voice.KeyInput
import io.github.ljmerza.nebrio.data.voice.TalkFault
import io.github.ljmerza.nebrio.data.voice.TalkNote
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TalkSlotsTest {
    @get:Rule val rule = createComposeRule()

    private val delays = FakeDelays()
    private val hearings = mutableListOf<FakeHearing>()
    private val voice = BoxVoice(FakeMemory(firstTipShown = true), delays) { rule.mainClock.currentTime }.apply {
        micAllowed = { true }
        speechAvailable = true
        startHearing = { FakeHearing(rule.mainClock.currentTime).also { hearings += it } }
    }

    private fun text(t: String) = rule.onNodeWithText(t, useUnmergedTree = true)

    @Test fun panelSlotAppearsAndGoes() {
        rule.setContent { Box(Modifier.width(360.dp)) { TalkPanelSlot(voice, testLook()) } }
        text("Hearing you").assertDoesNotExist()
        rule.runOnIdle { voice.input(KeyInput.Touch(rule.mainClock.currentTime, false, true, true, true)) }
        text("Hearing you").assertExists()
        rule.runOnIdle { voice.input(KeyInput.Lift(rule.mainClock.currentTime + 1_000)) }
        rule.waitForIdle()
        text("Hearing you").assertDoesNotExist()
    }

    @Test fun panelSlotFoldsAwayAnimated() {
        rule.mainClock.autoAdvance = false
        rule.setContent { Box(Modifier.width(360.dp)) { TalkPanelSlot(voice, testLook()) } }
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true)) }
        rule.mainClock.advanceTimeBy(400)
        text("Mic open").assertExists()
        rule.runOnIdle { voice.input(KeyInput.Drop) }
        rule.mainClock.advanceTimeBy(64)
        text("Go ahead…").assertExists()
        rule.mainClock.advanceTimeBy(400)
        text("Go ahead…").assertDoesNotExist()
    }

    @Test fun panelSlotUnderReducedMotion() {
        rule.setContent { Box(Modifier.width(360.dp)) { TalkPanelSlot(voice, testLook(reducedMotion = true)) } }
        rule.runOnIdle { voice.input(KeyInput.ReaderStart(adding = false, micAllowed = true)) }
        text("Mic open").assertExists()
        rule.runOnIdle { voice.input(KeyInput.End) }
        rule.waitForIdle()
        text("Mic open").assertDoesNotExist()
    }

    private var note by mutableStateOf<TalkNote?>(null)
    private var dismissed = 0
    private var allowed = 0
    private var settings = 0

    private fun showNotes() {
        rule.setContent {
            Box(Modifier.width(400.dp)) {
                TalkNoteSlot(note, testLook(), { dismissed++ }, { allowed++ }, { settings++ })
            }
        }
    }

    @Test fun eachNoteSaysItsWords() {
        showNotes()
        val cases = listOf(
            TalkNote.FirstTip to "Hold to speak, or tap once to keep the mic open.",
            TalkNote.HeardNothing to "Heard nothing that time.",
            TalkNote.MicNeeded(false) to "Voice typing needs the microphone.",
            TalkNote.MicNeeded(true) to "The microphone is switched off in system settings.",
            TalkNote.Fault(TalkFault.NoRecognizer) to "No voice typing on this phone.",
            TalkNote.Fault(TalkFault.OverLimit) to "Stopped at the two-minute limit.",
            TalkNote.Fault(TalkFault.MicTaken) to "The microphone is busy with another app.",
            TalkNote.Fault(TalkFault.MicFailed) to "Lost the microphone. Please try again.",
        )
        for ((n, words) in cases) {
            note = n
            text(words).assertExists()
        }
        note = null
        rule.waitForIdle()
        text("Lost the microphone. Please try again.").assertDoesNotExist()
    }

    @Test fun tappingTheNoteDismissesIt() {
        note = TalkNote.HeardNothing
        showNotes()
        val pill = rule.onNodeWithText("Heard nothing that time.")
        val click = pill.fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals("Close note", click.label)
        assertEquals(Role.Button, pill.fetchSemanticsNode().config[SemanticsProperties.Role])
        assertTrue(pill.fetchSemanticsNode().size.height >= 44)
        pill.performClick()
        assertEquals(1, dismissed)
    }

    @Test fun micNeededButtons() {
        note = TalkNote.MicNeeded(permanentlyOff = false)
        showNotes()
        text("Open settings").assertDoesNotExist()
        rule.onNodeWithText("Turn on").performClick()
        assertEquals(1, allowed)
        assertEquals(0, dismissed)
        note = TalkNote.MicNeeded(permanentlyOff = true)
        rule.waitForIdle()
        text("Turn on").assertDoesNotExist()
        rule.onNodeWithText("Open settings").performClick()
        assertEquals(1, settings)
        assertEquals(0, dismissed)
    }

    @Test fun theLastNoteStaysWhileFolding() {
        rule.mainClock.autoAdvance = false
        note = TalkNote.FirstTip
        showNotes()
        rule.mainClock.advanceTimeBy(500)
        note = null
        rule.mainClock.advanceTimeBy(48)
        text("Hold to speak, or tap once to keep the mic open.").assertExists()
        rule.mainClock.advanceTimeBy(500)
        text("Hold to speak, or tap once to keep the mic open.").assertDoesNotExist()
    }

    @Test fun theNoteCarriesItsGapBelow() {
        rule.setContent {
            Column(Modifier.width(400.dp)) {
                TalkNoteSlot(note, testLook(), { dismissed++ }, { allowed++ }, { settings++ })
                Box(Modifier.size(40.dp).testTag("box"))
            }
        }
        // No note: the box underneath moves by nothing.
        assertEquals(0.dp, rule.onNodeWithTag("box").getBoundsInRoot().top)
        note = TalkNote.HeardNothing
        rule.waitForIdle()
        val pill = rule.onNodeWithText("Heard nothing that time.").getBoundsInRoot()
        assertEquals(0.dp, pill.top)
        assertEquals(pill.bottom + 10.dp, rule.onNodeWithTag("box").getBoundsInRoot().top)
        note = null
        rule.waitForIdle()
        assertEquals(0.dp, rule.onNodeWithTag("box").getBoundsInRoot().top)
    }

    @Test fun wordsAreExact() {
        assertEquals("Speak a message", TalkWords.SPEAK)
        assertEquals("Hearing you", TalkWords.HEARING_YOU)
        assertEquals("0:15 to go", TalkWords.toGo(TalkWords.clock(15_000)))
        assertEquals("2:00", TalkWords.clock(120_000))
        assertEquals("In the box: Hi there", TalkWords.inTheBox("Hi there"))
        assertEquals("Discard", TalkWords.DISCARD)
        assertEquals("Edit", TalkWords.EDIT)
        assertEquals("Send it", TalkWords.SEND_IT)
        assertEquals("Discard recording", TalkWords.DISCARD_RECORDING)
        assertEquals("Close note", TalkWords.CLOSE_NOTE)
    }
}
